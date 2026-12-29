//! What Steam says about people: the account's friends and what they play, its own status and its
//! wallet. The CM pushes most of it after the logon; [`Social`] keeps the newest of each.

use crate::steam::emsg::EMsg;
use crate::steam::proto_wire::{Reader, Tag, Writer};
use serde_json::{json, Value};
use std::collections::BTreeMap;
use std::sync::{Condvar, Mutex};
use std::time::{Duration, Instant};

/// `EClientPersonaStateFlag`, as far as this uses them.
const HAS_NAME: u32 = 2;
const HAS_PRESENCE: u32 = 16;
const HAS_LAST_SEEN: u32 = 64;
const HAS_GAME_EXTRA: u32 = 256;
const HAS_GAME: u32 = 512;
const WANTED: u32 = 1 | HAS_NAME | HAS_PRESENCE | HAS_LAST_SEEN | HAS_GAME_EXTRA | HAS_GAME;
/// `EFriendRelationship`.
const FRIEND: u32 = 3;
/// Steam answers for this many people in one request.
const AT_ONCE: usize = 100;
/// How often to look at what friends do.
const LOOK_EVERY: Duration = Duration::from_secs(30);

#[derive(Clone, Debug, Default, PartialEq)]
struct Person {
    /// `EFriendRelationship`; 0 for someone who is not in the list.
    relation: u32,
    name: String,
    avatar: String,
    /// `EPersonaState`.
    state: u32,
    app: u32,
    game: String,
    seen: u32,
}

#[derive(Default)]
struct State {
    version: u64,
    people: BTreeMap<u64, Person>,
    asked: Vec<u64>,
    /// The status the account shows, and when its friends were last looked at with it.
    showing: u32,
    looked: Option<Instant>,
    wallet: Option<(i64, i32)>,
}

#[derive(Default)]
pub struct Social {
    state: Mutex<State>,
    changed: Condvar,
}

fn fields(body: &[u8], mut field: impl FnMut(&Tag, &mut Reader) -> Option<bool>) -> Option<()> {
    let mut reader = Reader::new(body);
    while !reader.eof() {
        let Some(tag) = reader.next_tag() else {
            return reader.ok().then_some(());
        };
        if !field(&tag, &mut reader)? && !reader.skip(tag.wire_type) {
            return None;
        }
    }
    Some(())
}

/// Clans and game servers share the list with people.
fn is_person(id: u64) -> bool {
    (id >> 52) & 0xF == 1
}

fn hex(bytes: &[u8]) -> String {
    bytes.iter().map(|b| format!("{b:02x}")).collect()
}

/// `CMsgClientFriendsList`: whether it only holds changes, and each relationship.
fn friends_list(body: &[u8]) -> Option<(bool, Vec<(u64, u32)>)> {
    let (mut incremental, mut friends) = (false, Vec::new());
    fields(body, |tag, reader| {
        match tag.field_number {
            1 => incremental = reader.boolean()?,
            2 => {
                let (mut id, mut relation) = (0, 0);
                fields(reader.bytes()?, |tag, reader| {
                    match tag.field_number {
                        1 => id = reader.fixed64()?,
                        2 => relation = reader.u32()?,
                        _ => return Some(false),
                    }
                    Some(true)
                })?;
                friends.push((id, relation));
            }
            _ => return Some(false),
        }
        Some(true)
    })?;
    Some((incremental, friends))
}

#[derive(Default)]
struct Update {
    id: u64,
    state: u32,
    app: u32,
    name: Option<String>,
    avatar: Option<String>,
    last_logoff: u32,
    last_seen: u32,
    game: String,
    game_id: u64,
}

/// `CMsgClientPersonaState`: which facts it brings, and them for each person.
fn persona_state(body: &[u8]) -> Option<(u32, Vec<Update>)> {
    let (mut flags, mut people) = (0, Vec::new());
    fields(body, |tag, reader| {
        match tag.field_number {
            1 => flags = reader.u32()?,
            2 => {
                let mut one = Update::default();
                fields(reader.bytes()?, |tag, reader| {
                    match tag.field_number {
                        1 => one.id = reader.fixed64()?,
                        2 => one.state = reader.u32()?,
                        3 => one.app = reader.u32()?,
                        15 => one.name = Some(reader.string()?),
                        31 => one.avatar = Some(hex(reader.bytes()?)),
                        45 => one.last_logoff = reader.u32()?,
                        47 => one.last_seen = reader.u32()?,
                        55 => one.game = reader.string()?,
                        56 => one.game_id = reader.fixed64()?,
                        _ => return Some(false),
                    }
                    Some(true)
                })?;
                people.push(one);
            }
            _ => return Some(false),
        }
        Some(true)
    })?;
    Some((flags, people))
}

/// What each person of a `CPlayer_GetPlayerLinkDetails_Response` is doing.
fn link_details(body: &[u8]) -> Option<Vec<Update>> {
    let mut people = Vec::new();
    fields(body, |tag, reader| {
        if tag.field_number != 1 {
            return Some(false);
        }
        let mut one = Update::default();
        fields(reader.bytes()?, |tag, reader| {
            let part = tag.field_number;
            if part != 1 && part != 2 {
                return Some(false);
            }
            fields(reader.bytes()?, |tag, reader| {
                match (part, tag.field_number) {
                    (1, 1) => one.id = reader.fixed64()?,
                    (2, 1) => one.state = reader.u32()?,
                    (2, 4) => one.game_id = reader.fixed64()?,
                    (2, 8) => one.game = reader.string()?,
                    (2, 17) => one.last_logoff = reader.u32()?,
                    (2, 18) => one.last_seen = reader.u32()?,
                    _ => return Some(false),
                }
                Some(true)
            })?;
            Some(true)
        })?;
        people.push(one);
        Some(true)
    })?;
    Some(people)
}

/// `CMsgClientWalletInfoUpdate`: the balance in hundredths, and `ECurrencyCode`.
fn wallet(body: &[u8]) -> Option<(i64, i32)> {
    let (mut has, mut small, mut large, mut currency) = (false, 0, None, 0);
    fields(body, |tag, reader| {
        match tag.field_number {
            1 => has = reader.boolean()?,
            2 => small = reader.i32()?,
            3 => currency = reader.i32()?,
            5 => large = Some(reader.i64()?),
            _ => return Some(false),
        }
        Some(true)
    })?;
    has.then(|| (large.unwrap_or(small.into()), currency))
}

impl Person {
    fn leave(&mut self) {
        self.state = 0;
        self.app = 0;
        self.game.clear();
    }

    fn take(&mut self, flags: u32, update: Update) {
        if flags & HAS_NAME != 0 {
            if let Some(name) = update.name {
                self.name = name;
            }
        }
        if flags & HAS_PRESENCE != 0 {
            // An invisible account is told that everyone is offline; `seen_doing` says who is.
            if update.state != 0 {
                self.state = update.state;
            }
            if let Some(avatar) = update.avatar {
                // All zeros stands for no picture.
                self.avatar = if avatar.bytes().all(|b| b == b'0') { String::new() } else { avatar };
            }
        }
        if flags & (HAS_GAME | HAS_GAME_EXTRA) != 0 && update.state != 0 {
            // Something outside Steam has a name and no app.
            self.app = if update.app != 0 { update.app } else { u32::try_from(update.game_id).unwrap_or(0) };
            self.game = update.game;
        }
        if flags & HAS_LAST_SEEN != 0 {
            self.seen = self.seen.max(update.last_logoff).max(update.last_seen);
        }
    }

    fn json(&self, id: u64) -> Value {
        json!({
            "id": id.to_string(), "relation": self.relation, "name": self.name, "avatar": self.avatar,
            "state": self.state, "app": self.app, "game": self.game, "seen": self.seen,
        })
    }
}

impl Social {
    /// The account now shows as `status`; an offline one follows nobody.
    pub fn showing(&self, status: u32) {
        let mut state = self.state.lock().expect("social poisoned");
        if state.showing == status {
            return;
        }
        state.showing = status;
        state.looked = None;
        if status == 0 {
            state.people.values_mut().for_each(Person::leave);
        }
        state.version += 1;
        self.changed.notify_all();
    }

    /// The friends whose status is due to be looked at.
    pub fn due(&self) -> Vec<u64> {
        let mut state = self.state.lock().expect("social poisoned");
        if state.showing == 0 || state.looked.is_some_and(|at| at.elapsed() < LOOK_EVERY) {
            return Vec::new();
        }
        let ids: Vec<u64> = state.people.iter().filter(|(_, p)| p.relation == FRIEND).map(|(id, _)| *id).collect();
        if !ids.is_empty() {
            state.looked = Some(Instant::now());
        }
        ids
    }

    /// Takes a `CPlayer_GetPlayerLinkDetails_Response`.
    pub fn seen_doing(&self, body: &[u8]) {
        let Some(details) = link_details(body) else { return };
        let mut state = self.state.lock().expect("social poisoned");
        if state.showing == 0 {
            return;
        }
        let mut news = false;
        for now in details {
            let Some(person) = state.people.get_mut(&now.id) else { continue };
            let before = person.clone();
            person.leave();
            if now.state != 0 {
                person.state = now.state;
                person.app = u32::try_from(now.game_id).unwrap_or(0);
                person.game = now.game;
                if person.game.is_empty() && person.app == before.app {
                    person.game.clone_from(&before.game);
                }
            }
            person.seen = person.seen.max(now.last_logoff).max(now.last_seen);
            news |= *person != before;
        }
        if news {
            state.version += 1;
            self.changed.notify_all();
        }
    }

    /// A message the CM sent on its own.
    pub fn receive(&self, emsg: EMsg, body: &[u8]) {
        let mut state = self.state.lock().expect("social poisoned");
        let taken = match emsg {
            EMsg::CLIENT_FRIENDS_LIST => friends_list(body).map(|(incremental, friends)| {
                if !incremental {
                    state.people.values_mut().for_each(|p| p.relation = 0);
                }
                for (id, relation) in friends.into_iter().filter(|(id, _)| is_person(*id)) {
                    state.people.entry(id).or_default().relation = relation;
                }
            }),
            EMsg::CLIENT_PERSONA_STATE => persona_state(body).map(|(flags, people)| {
                for update in people.into_iter().filter(|p| is_person(p.id)) {
                    state.people.entry(update.id).or_default().take(flags, update);
                }
            }),
            EMsg::CLIENT_WALLET_INFO_UPDATE => {
                state.wallet = wallet(body);
                Some(())
            }
            _ => return,
        };
        if taken.is_some() {
            state.version += 1;
            self.changed.notify_all();
        }
    }

    /// The people Steam was not asked about yet, the account itself among them.
    pub fn unasked(&self, me: u64) -> Vec<u64> {
        let mut state = self.state.lock().expect("social poisoned");
        let ids: Vec<u64> = std::iter::once(me)
            .chain(state.people.iter().filter(|(_, p)| p.relation != 0).map(|(id, _)| *id))
            .filter(|id| !state.asked.contains(id))
            .take(AT_ONCE)
            .collect();
        state.asked.extend(&ids);
        ids
    }

    /// Everything known, once it is newer than `since`, the wait is over or `gone` says to stop.
    pub fn snapshot(&self, me: u64, since: u64, wait: Duration, gone: impl Fn() -> bool) -> Value {
        let deadline = Instant::now() + wait;
        let mut state = self.state.lock().expect("social poisoned");
        while state.version <= since && !gone() {
            let left = deadline.saturating_duration_since(Instant::now());
            if left.is_zero() {
                break;
            }
            state = self.changed.wait_timeout(state, left.min(Duration::from_secs(1))).expect("social poisoned").0;
        }
        let friends: Vec<Value> = state
            .people
            .iter()
            .filter(|(id, person)| **id != me && person.relation != 0)
            .map(|(id, person)| person.json(*id))
            .collect();
        json!({
            "ok": true,
            "version": state.version,
            "me": state.people.get(&me).map(|person| person.json(me)),
            "wallet": state.wallet.map(|(cents, currency)| json!({"cents": cents, "currency": currency})),
            "friends": friends,
        })
    }
}

/// `CMsgClientRequestFriendData`.
pub fn data_request(ids: &[u64]) -> Vec<u8> {
    let mut out = Vec::new();
    let mut w = Writer::new(&mut out);
    w.uint32_field(1, WANTED);
    ids.iter().for_each(|id| w.fixed64_field(2, *id));
    out
}

/// `CPlayer_GetPlayerLinkDetails_Request`, for as many people as Steam takes at once.
pub fn link_details_requests(ids: &[u64]) -> Vec<Vec<u8>> {
    ids.chunks(AT_ONCE)
        .map(|ids| {
            let mut out = Vec::new();
            let mut w = Writer::new(&mut out);
            ids.iter().for_each(|id| w.uint64_field(1, *id));
            out
        })
        .collect()
}

/// `CMsgClientChangeStatus`: how the account shows to others.
pub fn status_change(state: u32) -> Vec<u8> {
    let mut out = Vec::new();
    let mut w = Writer::new(&mut out);
    w.uint32_field_force(1, state);
    w.bool_field(5, true);
    out
}

/// `CAuthentication_AccessToken_GenerateForApp_Request`. Holds the login's token.
pub fn web_token_request(token: &str, steam_id: u64) -> Vec<u8> {
    let mut out = Vec::new();
    let mut w = Writer::new(&mut out);
    w.string_field(1, token);
    w.fixed64_field(2, steam_id);
    out
}

pub fn web_token(body: &[u8]) -> Option<String> {
    let mut token = None;
    fields(body, |tag, reader| {
        if tag.field_number != 1 {
            return Some(false);
        }
        token = Some(reader.string()?);
        Some(true)
    })?;
    token.filter(|t| !t.is_empty())
}

/// `CPlayer_GetOwnedGames_Request`, with names.
pub fn owned_games_request(steam_id: u64) -> Vec<u8> {
    let mut out = Vec::new();
    let mut w = Writer::new(&mut out);
    w.uint64_field(1, steam_id);
    w.bool_field(2, true);
    w.bool_field(3, true);
    out
}

#[derive(Default)]
struct Played {
    app: u32,
    name: String,
    fortnight: u32,
    minutes: u32,
    last: u32,
}

/// How much the account played, and its latest `recent` games.
pub fn owned_games(body: &[u8], recent: usize) -> Option<Value> {
    let (mut count, mut games) = (0, Vec::new());
    fields(body, |tag, reader| {
        match tag.field_number {
            1 => count = reader.u32()?,
            2 => {
                let mut game = Played::default();
                fields(reader.bytes()?, |tag, reader| {
                    match tag.field_number {
                        1 => game.app = reader.u32()?,
                        2 => game.name = reader.string()?,
                        3 => game.fortnight = reader.u32()?,
                        4 => game.minutes = reader.u32()?,
                        11 => game.last = reader.u32()?,
                        _ => return Some(false),
                    }
                    Some(true)
                })?;
                games.push(game);
            }
            _ => return Some(false),
        }
        Some(true)
    })?;
    let minutes: u64 = games.iter().map(|g| u64::from(g.minutes)).sum();
    let fortnight: u64 = games.iter().map(|g| u64::from(g.fortnight)).sum();
    let played = games.iter().filter(|g| g.minutes > 0).count();
    games.retain(|g| g.last > 0);
    games.sort_by_key(|g| std::cmp::Reverse(g.last));
    let latest: Vec<Value> = games
        .iter()
        .take(recent)
        .map(|g| json!({"app": g.app, "name": g.name, "minutes": g.minutes, "fortnight": g.fortnight, "last": g.last}))
        .collect();
    Some(json!({"ok": true, "count": count, "played": played, "minutes": minutes, "fortnight": fortnight, "recent": latest}))
}

#[cfg(test)]
mod tests {
    use super::*;

    const ME: u64 = 76_561_197_960_265_729;
    const ADA: u64 = ME + 1;
    const CLAN: u64 = 103_582_791_429_521_412;

    fn message(build: impl FnOnce(&mut Writer)) -> Vec<u8> {
        let mut out = Vec::new();
        build(&mut Writer::new(&mut out));
        out
    }

    fn list(incremental: bool, friends: &[(u64, u32)]) -> Vec<u8> {
        message(|w| {
            w.bool_field(1, incremental);
            for (id, relation) in friends {
                w.submessage_field(2, &message(|w| {
                    w.fixed64_field(1, *id);
                    w.uint32_field_force(2, *relation);
                }));
            }
        })
    }

    fn persona(flags: u32, id: u64, build: impl FnOnce(&mut Writer)) -> Vec<u8> {
        let person = message(|w| {
            w.fixed64_field(1, id);
            build(w);
        });
        message(|w| {
            w.uint32_field(1, flags);
            w.submessage_field(2, &person);
        })
    }

    fn doing(id: u64, build: impl FnOnce(&mut Writer)) -> Vec<u8> {
        let person = message(|w| {
            w.submessage_field(1, &message(|w| w.fixed64_field(1, id)));
            w.submessage_field(2, &message(build));
        });
        message(|w| w.submessage_field(1, &person))
    }

    fn now(social: &Social) -> Value {
        social.snapshot(ME, 0, Duration::ZERO, || false)
    }

    #[test]
    fn a_friend_is_known_by_what_each_message_brings() {
        let social = Social::default();
        social.receive(EMsg::CLIENT_FRIENDS_LIST, &list(false, &[(ADA, 3), (CLAN, 3)]));
        social.receive(EMsg::CLIENT_PERSONA_STATE, &persona(WANTED, ADA, |w| {
            w.uint32_field(2, 1);
            w.uint32_field(3, 1145350);
            w.string_field(15, "Ada");
            w.bytes_field(31, &[0xab, 0x01]);
            w.string_field(55, "Hades II");
        }));
        let friends = now(&social)["friends"].clone();
        assert_eq!(friends.as_array().unwrap().len(), 1);
        assert_eq!(friends[0], json!({"id": ADA.to_string(), "relation": 3, "name": "Ada", "avatar": "ab01",
            "state": 1, "app": 1145350, "game": "Hades II", "seen": 0}));

        // Going away says nothing of the name, and ends the game.
        social.showing(7);
        social.seen_doing(&doing(ADA, |w| w.uint32_field(17, 1_798_000_000)));
        let ada = now(&social)["friends"][0].clone();
        assert_eq!((&ada["name"], &ada["state"], &ada["app"], &ada["seen"]), (&json!("Ada"), &json!(0), &json!(0), &json!(1_798_000_000)));
    }

    #[test]
    fn an_invisible_account_still_sees_who_plays() {
        let social = Social::default();
        social.receive(EMsg::CLIENT_FRIENDS_LIST, &list(false, &[(ADA, 3), (ADA + 1, 2)]));
        assert!(social.due().is_empty());
        social.showing(7);
        assert_eq!(social.due(), [ADA]);
        assert!(social.due().is_empty());
        social.seen_doing(&doing(ADA, |w| { w.uint32_field(1, 1); w.fixed64_field(4, 2694490) }));
        // What Steam pushes to an invisible account does not undo it.
        social.receive(EMsg::CLIENT_PERSONA_STATE, &persona(WANTED, ADA, |w| w.string_field(15, "Ada")));
        let ada = now(&social)["friends"][0].clone();
        assert_eq!((&ada["name"], &ada["state"], &ada["app"]), (&json!("Ada"), &json!(1), &json!(2694490)));

        let version = now(&social)["version"].clone();
        social.seen_doing(&doing(ADA, |w| { w.uint32_field(1, 1); w.fixed64_field(4, 2694490) }));
        assert_eq!(now(&social)["version"], version);

        social.showing(0);
        assert_eq!(now(&social)["friends"][0]["state"], 0);
        assert!(social.due().is_empty());
        social.showing(1);
        assert_eq!(social.due(), [ADA]);
    }

    #[test]
    fn a_whole_list_replaces_the_old_one_and_a_change_does_not() {
        let social = Social::default();
        social.receive(EMsg::CLIENT_FRIENDS_LIST, &list(false, &[(ADA, 3)]));
        social.receive(EMsg::CLIENT_FRIENDS_LIST, &list(true, &[(ADA + 1, 2)]));
        assert_eq!(now(&social)["friends"].as_array().unwrap().len(), 2);
        social.receive(EMsg::CLIENT_FRIENDS_LIST, &list(true, &[(ADA, 0)]));
        assert_eq!(now(&social)["friends"][0]["relation"], 2);
        social.receive(EMsg::CLIENT_FRIENDS_LIST, &list(false, &[]));
        assert!(now(&social)["friends"].as_array().unwrap().is_empty());
    }

    #[test]
    fn everyone_is_asked_about_once() {
        let social = Social::default();
        assert_eq!(social.unasked(ME), [ME]);
        social.receive(EMsg::CLIENT_FRIENDS_LIST, &list(false, &[(ADA, 3)]));
        assert_eq!(social.unasked(ME), [ADA]);
        assert!(social.unasked(ME).is_empty());
    }

    #[test]
    fn a_wallet_is_told_from_none() {
        assert_eq!(wallet(&message(|w| { w.bool_field(1, true); w.int32_field(2, 502); w.int32_field(3, 1) })), Some((502, 1)));
        assert_eq!(wallet(&message(|w| { w.bool_field(1, true); w.int32_field(3, 34); w.int64_field(5, 9_000_000_000) })), Some((9_000_000_000, 34)));
        assert_eq!(wallet(&[]), None);
    }

    #[test]
    fn a_wait_ends_with_news_or_with_the_connection() {
        let social = Social::default();
        social.receive(EMsg::CLIENT_FRIENDS_LIST, &list(false, &[(ADA, 3)]));
        assert_eq!(social.snapshot(ME, 0, Duration::from_secs(60), || false)["version"], 1);
        assert_eq!(social.snapshot(ME, 1, Duration::from_secs(60), || true)["version"], 1);
        let before = Instant::now();
        social.snapshot(ME, 1, Duration::from_millis(30), || false);
        assert!(before.elapsed() >= Duration::from_millis(30));
    }

    #[test]
    fn damaged_messages_change_nothing() {
        let social = Social::default();
        social.receive(EMsg::CLIENT_PERSONA_STATE, &[0x12, 0x7f, 0x01]);
        assert_eq!(now(&social)["version"], 0);
    }

    #[test]
    fn games_are_summed_and_the_latest_come_first() {
        let game = |app: u32, minutes: u32, last: u32| message(|w| {
            w.uint32_field(1, app);
            w.string_field(2, "G");
            w.uint32_field(4, minutes);
            w.uint32_field(11, last);
        });
        let body = message(|w| {
            w.uint32_field(1, 3);
            for g in [game(1, 60, 10), game(2, 30, 20), game(3, 0, 0)] {
                w.submessage_field(2, &g);
            }
        });
        let games = owned_games(&body, 1).unwrap();
        assert_eq!((&games["count"], &games["played"], &games["minutes"]), (&json!(3), &json!(2), &json!(90)));
        assert_eq!(games["recent"].as_array().unwrap().len(), 1);
        assert_eq!(games["recent"][0]["app"], 2);
    }

    #[test]
    fn the_web_token_is_the_first_field() {
        assert_eq!(web_token(&message(|w| { w.string_field(1, "abc"); w.string_field(2, "refresh") })), Some("abc".into()));
        assert_eq!(web_token(&[]), None);
    }
}
