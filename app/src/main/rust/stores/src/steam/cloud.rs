//! Steam Cloud for a game that Black runs. Before the game opens, what changed in the cloud comes down; once it
//! closed, what the game wrote goes up. The state of the last time both sides agreed tells which of them changed.
//! When both did, nothing is touched until the player picks one, and whatever is replaced is kept in a backup.

use crate::steam::crypto::sha1;
use crate::steam::pb::ccloud::Pending;
use crate::steam::vdf::KVNode;
use serde_json::{json, Map, Value};
use std::collections::{BTreeMap, HashMap};
use std::fs::{self, File};
use std::io::{self, Read, Write};
use std::path::{Path, PathBuf};
use std::time::{Duration, SystemTime, UNIX_EPOCH};

const WINDOWS: u32 = 1;
/// More than any game's quota; a rule that reaches this many files matches something that is not a save.
const MAX_FILES: usize = 10_000;
const MAX_DEPTH: usize = 16;
const BACKUPS_KEPT: usize = 10;
/// What the key of a save in the game's own folder starts with.
const INSIDE: &str = "%gameinstall%";
/// Begins the file each account leaves in that folder, which tells what was agreed on about its saves. If it is missing or tells another thing,
/// the game was installed again or this is another copy of it: the player neither erased nor wrote what differs.
const MARK: &str = ".cloud-";

pub type Sha = [u8; 20];

/// A file as the cloud lists it, under its whole name: `%WinSavedGames%Hades II/Profile1.sav`.
#[derive(Clone, Debug, PartialEq)]
pub struct Remote {
    pub name: String,
    pub sha: Sha,
    pub time: u64,
    pub size: u64,
    pub machine: String,
}

#[derive(Clone, Debug, Default, PartialEq)]
pub struct Listing {
    pub change: u64,
    pub files: Vec<Remote>,
}

/// Steam's side, so the rules can be tried without it.
pub trait Service {
    fn appinfo(&self) -> Result<KVNode, String>;
    fn list(&self) -> Result<Listing, String>;
    /// The file's bytes, already checked against `sha`.
    fn download(&self, file: &Remote) -> Result<Vec<u8>, String>;
    /// All of them, in their order, or none.
    fn download_all(&self, files: &[&Remote]) -> Result<Vec<Vec<u8>>, String> {
        files.iter().map(|file| self.download(file)).collect()
    }
    /// All or nothing; the change number of the cloud afterwards.
    fn upload(&self, files: &[Outgoing], delete: &[String]) -> Result<u64, String>;
    /// Tells Steam the game opens, and learns what another device left undone.
    fn opening(&self, ignore_pending: bool) -> Result<Vec<Pending>, String>;
    fn closed(&self, uploaded: bool, needed: bool);
}

pub struct Outgoing {
    pub name: String,
    pub sha: Sha,
    pub time: u64,
    pub path: PathBuf,
}

#[derive(Clone, Copy, Debug, PartialEq)]
pub enum Phase {
    Opening,
    Closed,
}

#[derive(Clone, Copy, Debug, PartialEq)]
pub enum Choice {
    Ask,
    Local,
    Cloud,
}

pub struct Request {
    pub phase: Phase,
    pub choice: Choice,
    /// The player accepted to play although another device has not uploaded its progress.
    pub ignore_pending: bool,
    pub build: String,
    pub account: u32,
    pub steam_id: u64,
    /// The folder behind each of Steam's roots, by its name in lower case; "" is the game's own remote folder.
    pub roots: HashMap<String, PathBuf>,
    pub state: PathBuf,
    pub backups: PathBuf,
}

/// Names of the roots as the cloud spells them.
const ROOTS: [&str; 8] = [
    "GameInstall", "WinMyDocuments", "WinAppDataLocal", "WinAppDataLocalLow", "WinAppDataRoaming", "WinSavedGames",
    "WinProgramData", "SteamCloudDocuments",
];

/// One entry of the game's Auto-Cloud settings.
#[derive(Clone, Debug, PartialEq)]
struct Rule {
    root: String,
    path: String,
    pattern: String,
    recursive: bool,
}

#[derive(Clone, Debug, Default, PartialEq)]
struct State {
    build: String,
    rules: Vec<Rule>,
    change: u64,
    /// By key, what both sides had the last time they agreed.
    files: BTreeMap<String, Sha>,
}

struct Local {
    name: String,
    path: PathBuf,
    sha: Sha,
    time: u64,
}

#[derive(Clone, Copy, Debug, PartialEq)]
enum Act {
    Nothing,
    Take,
    Drop,
    Give,
    Remove,
    Conflict,
}

/// Windows does not tell names apart by case.
fn key(name: &str) -> String {
    name.replace('\\', "/").to_lowercase()
}

fn hex(sha: &Sha) -> String {
    sha.iter().map(|b| format!("{b:02x}")).collect()
}

fn unhex(text: &str) -> Option<Sha> {
    if text.len() != 40 || !text.is_ascii() {
        return None;
    }
    let mut sha = [0; 20];
    for (i, byte) in sha.iter_mut().enumerate() {
        *byte = u8::from_str_radix(&text[i * 2..i * 2 + 2], 16).ok()?;
    }
    Some(sha)
}

fn rules(appinfo: &KVNode) -> Vec<Rule> {
    let text = |node: &KVNode, key: &str| node.child(key).map(|n| n.as_string("")).unwrap_or_default();
    let Some(files) = appinfo.child("ufs").and_then(|u| u.child("savefiles")) else {
        return Vec::new();
    };
    files
        .children
        .iter()
        .filter(|rule| {
            rule.child("platforms").is_none_or(|p| {
                p.children.is_empty() || p.children.iter().any(|c| ["windows", "all"].contains(&c.as_string("").to_lowercase().as_str()))
            })
        })
        .filter_map(|rule| {
            let root = text(rule, "root");
            Some(Rule {
                root: ROOTS.iter().find(|r| r.eq_ignore_ascii_case(&root))?.to_string(),
                path: text(rule, "path").replace('\\', "/").trim_matches('/').trim_start_matches("./").to_string(),
                pattern: Some(text(rule, "pattern")).filter(|p| !p.is_empty()).unwrap_or_else(|| "*".into()),
                recursive: rule.child("recursive").is_some_and(|r| r.as_uint(0) != 0),
            })
        })
        .collect()
}

impl State {
    fn load(path: &Path) -> Self {
        let Some(saved) = fs::read(path).ok().and_then(|b| serde_json::from_slice::<Value>(&b).ok()) else {
            return Self::default();
        };
        let text = |v: &Value, key: &str| v[key].as_str().unwrap_or_default().to_string();
        Self {
            build: text(&saved, "build"),
            rules: saved["rules"].as_array().into_iter().flatten().map(|r| Rule {
                root: text(r, "root"),
                path: text(r, "path"),
                pattern: text(r, "pattern"),
                recursive: r["recursive"].as_bool().unwrap_or(false),
            }).collect(),
            change: saved["change"].as_u64().unwrap_or(0),
            files: saved["files"].as_object().into_iter().flatten()
                .filter_map(|(name, sha)| Some((name.clone(), unhex(sha.as_str()?)?))).collect(),
        }
    }

    fn save(&self, path: &Path) -> io::Result<()> {
        let files: Map<String, Value> = self.files.iter().map(|(name, sha)| (name.clone(), json!(hex(sha)))).collect();
        let rules: Vec<Value> = self.rules.iter()
            .map(|r| json!({"root": r.root, "path": r.path, "pattern": r.pattern, "recursive": r.recursive})).collect();
        write_whole(path, json!({"build": self.build, "rules": rules, "change": self.change, "files": files}).to_string().as_bytes(), None)
    }

    /// What the mark tells; None without saves in the game's folder.
    fn inside(&self) -> Option<String> {
        let own: String = self.files.iter().filter(|(name, _)| name.starts_with(INSIDE)).map(|(name, sha)| format!("{name}\n{}\n", hex(sha))).collect();
        (!own.is_empty()).then(|| hex(&sha1(own.as_bytes())))
    }
}

/// The file appears whole or not at all.
fn write_whole(path: &Path, bytes: &[u8], time: Option<u64>) -> io::Result<()> {
    let folder = path.parent().ok_or(io::ErrorKind::InvalidInput)?;
    fs::create_dir_all(folder)?;
    let partial = folder.join(format!(".{}.steamroid", path.file_name().unwrap_or_default().to_string_lossy()));
    let write = || {
        let mut file = File::create(&partial)?;
        file.write_all(bytes)?;
        if let Some(time) = time {
            file.set_modified(UNIX_EPOCH + Duration::from_secs(time))?;
        }
        file.sync_all()?;
        fs::rename(&partial, path)
    };
    write().inspect_err(|_| {
        let _ = fs::remove_file(&partial);
    })
}

/// Before a game's folder is deleted, which can stop half way: what is missing then was not erased by the player.
pub fn unmark(folder: &Path) -> io::Result<()> {
    for entry in fs::read_dir(folder)? {
        let entry = entry?;
        if entry.file_name().to_string_lossy().starts_with(MARK) {
            fs::remove_file(entry.path())?;
        }
    }
    Ok(())
}

fn wildcard(pattern: &[char], name: &[char]) -> bool {
    match pattern.first() {
        None => name.is_empty(),
        Some('*') => (0..=name.len()).any(|i| wildcard(&pattern[1..], &name[i..])),
        Some('?') => !name.is_empty() && wildcard(&pattern[1..], &name[1..]),
        Some(c) => name.first() == Some(c) && wildcard(&pattern[1..], &name[1..]),
    }
}

fn matches(pattern: &str, name: &str) -> bool {
    // To Windows "*.*" is every file, with a dot or without.
    let pattern = if pattern == "*.*" { "*" } else { pattern };
    let mut wanted: Vec<char> = pattern.to_lowercase().chars().collect();
    wanted.dedup_by(|a, b| *a == '*' && *b == '*');
    wildcard(&wanted, &name.to_lowercase().chars().collect::<Vec<_>>())
}

/// `relative` below `root`, through folders and files that exist whatever their case. None if it would leave `root`.
fn below(root: &Path, relative: &str) -> Option<PathBuf> {
    let mut at = root.to_path_buf();
    for part in relative.split(['/', '\\']).filter(|p| !p.is_empty() && *p != ".") {
        if part == ".." || part.contains(['\0', ':']) {
            return None;
        }
        let exact = at.join(part);
        at = if fs::symlink_metadata(&exact).is_ok() {
            exact
        } else {
            let wanted = part.to_lowercase();
            fs::read_dir(&at).into_iter().flatten().flatten()
                .find(|e| e.file_name().to_string_lossy().to_lowercase() == wanted)
                .map_or(exact, |e| e.path())
        };
    }
    Some(at)
}

impl Request {
    fn expand(&self, path: &str) -> String {
        path.replace("{64BitSteamID}", &self.steam_id.to_string()).replace("{Steam3AccountID}", &self.account.to_string())
    }

    /// Where a cloud file belongs; None when its root is one Black has no folder for.
    fn place(&self, name: &str) -> Option<PathBuf> {
        let (root, rest) = match name.strip_prefix('%').and_then(|n| n.split_once('%')) {
            Some((root, rest)) => (root.to_lowercase(), rest),
            None => (String::new(), name),
        };
        let path = below(self.roots.get(&root)?, rest)?;
        (path != self.roots[&root]).then_some(path)
    }

    fn scan(&self, rules: &[Rule]) -> io::Result<BTreeMap<String, Local>> {
        let own = Rule { root: String::new(), path: String::new(), pattern: "*".into(), recursive: true };
        let mut found = BTreeMap::new();
        for rule in rules.iter().chain([&own]) {
            let Some(root) = self.roots.get(&rule.root.to_lowercase()) else {
                continue;
            };
            let path = self.expand(&rule.path);
            let Some(folder) = below(root, &path) else {
                continue;
            };
            let mut prefix = if rule.root.is_empty() { String::new() } else { format!("%{}%", rule.root) };
            if !path.is_empty() {
                prefix += &format!("{path}/");
            }
            self.walk(&folder, &prefix, rule, 0, &mut found)?;
        }
        Ok(found)
    }

    fn walk(&self, folder: &Path, prefix: &str, rule: &Rule, depth: usize, found: &mut BTreeMap<String, Local>) -> io::Result<()> {
        let entries = match fs::read_dir(folder) {
            Ok(entries) => entries,
            Err(e) if matches!(e.kind(), io::ErrorKind::NotFound | io::ErrorKind::NotADirectory) => return Ok(()),
            Err(e) => return Err(e),
        };
        for entry in entries {
            let entry = entry?;
            let kind = entry.file_type()?;
            let Ok(file) = entry.file_name().into_string() else {
                continue;
            };
            let name = format!("{prefix}{file}");
            if kind.is_dir() {
                if rule.recursive && depth < MAX_DEPTH {
                    self.walk(&entry.path(), &format!("{name}/"), rule, depth + 1, found)?;
                }
            } else if kind.is_file() && matches(&rule.pattern, &file) && !file.ends_with(".steamroid") && !found.contains_key(&key(&name)) {
                if found.len() >= MAX_FILES {
                    return Err(io::Error::other("the game's settings match too many files"));
                }
                found.insert(key(&name), read_local(name, entry.path())?);
            }
        }
        Ok(())
    }

    fn mark(&self) -> Option<PathBuf> {
        self.roots.get("gameinstall").map(|folder| folder.join(format!("{MARK}{}.steamroid", self.steam_id)))
    }

    fn keep(&self, state: &State) -> io::Result<()> {
        state.save(&self.state)?;
        // If it cannot be left, those saves are only compared again the next time.
        if let (Some(mark), Some(inside)) = (self.mark(), state.inside()) {
            let _ = write_whole(&mark, inside.as_bytes(), None);
        }
        Ok(())
    }

    fn back_up(&self, name: &str, bytes: &[u8], now: u64) -> io::Result<()> {
        let safe = name.replace('%', "").replace(['/', '\\'], "_");
        write_whole(&self.backups.join(now.to_string()).join(safe), bytes, None)
    }

    fn prune_backups(&self) {
        let mut times: Vec<u64> = fs::read_dir(&self.backups).into_iter().flatten().flatten()
            .filter_map(|e| e.file_name().to_str()?.parse().ok()).collect();
        times.sort_unstable();
        for old in times.iter().rev().skip(BACKUPS_KEPT) {
            let _ = fs::remove_dir_all(self.backups.join(old.to_string()));
        }
    }
}

fn read_local(name: String, path: PathBuf) -> io::Result<Local> {
    let mut file = File::open(&path)?;
    let time = file.metadata()?.modified()?.duration_since(UNIX_EPOCH).map_or(0, |d| d.as_secs());
    let mut bytes = Vec::new();
    file.read_to_end(&mut bytes)?;
    Ok(Local { name, path, sha: sha1(&bytes), time })
}

fn decide(local: Option<&Sha>, agreed: Option<&Sha>, cloud: Option<&Sha>) -> Act {
    match (local, cloud) {
        (l, r) if l == r => Act::Nothing,
        (l, Some(_)) if l == agreed => Act::Take,
        (_, None) if local == agreed => Act::Drop,
        (Some(_), r) if r == agreed => Act::Give,
        (None, r) if r == agreed => Act::Remove,
        // One side erased what the other went on writing: the file wins.
        (None, Some(_)) => Act::Take,
        (Some(_), None) => Act::Give,
        _ => Act::Conflict,
    }
}

/// What the player's pick makes of a file both sides do not agree on.
fn picked(choice: Choice, local: bool, agreed: bool, cloud: bool) -> Act {
    match (choice, local, cloud) {
        (Choice::Local, true, _) => Act::Give,
        (Choice::Local, false, _) => if agreed { Act::Remove } else { Act::Take },
        (_, _, true) => Act::Take,
        (_, _, false) => if agreed { Act::Drop } else { Act::Give },
    }
}

pub fn sync(service: &dyn Service, request: &Request) -> Result<Value, String> {
    let disk = |e: io::Error| format!("disk: {e}");
    let mut state = State::load(&request.state);
    if state.build != request.build || state.build.is_empty() {
        state.rules = rules(&service.appinfo()?);
        state.build = request.build.clone();
    }
    let listing = service.list()?;
    let local = request.scan(&state.rules).map_err(disk)?;
    let mut unknown = 0;
    let mut cloud: BTreeMap<String, (&Remote, PathBuf)> = BTreeMap::new();
    for file in &listing.files {
        match request.place(&file.name) {
            Some(path) => { cloud.insert(key(&file.name), (file, path)); }
            None => unknown += 1,
        }
    }
    // Cloud files that no rule covers any more, or that the game keeps through Steam's own calls, count too.
    let mut local = local;
    for (key, (file, path)) in &cloud {
        if !local.contains_key(key) && path.is_file() {
            local.insert(key.clone(), read_local(file.name.clone(), path.clone()).map_err(disk)?);
        }
    }
    // The saves are gone but the state is not: the folder was cleared, nobody erased them one by one.
    let first = state.files.is_empty() || local.is_empty();
    if first {
        state.files.clear();
    } else if request.mark().and_then(|mark| fs::read_to_string(mark).ok()) != state.inside() {
        state.files.retain(|name, _| !name.starts_with(INSIDE));
    }

    let mut names: Vec<&String> = local.keys().chain(cloud.keys()).chain(state.files.keys()).collect();
    names.sort_unstable();
    names.dedup();
    let mut acts: Vec<(String, Act)> = names.into_iter().map(|name| {
        let (l, a, r) = (local.get(name), state.files.get(name), cloud.get(name));
        (name.clone(), decide(l.map(|f| &f.sha), a, r.map(|f| &f.0.sha)))
    }).collect();
    let any = |acts: &[(String, Act)], of: &[Act]| acts.iter().any(|(_, act)| of.contains(act));
    // Files of one save belong together: with some newer here and others newer there, neither side is whole.
    let conflict = any(&acts, &[Act::Conflict])
        || !first && any(&acts, &[Act::Take, Act::Drop]) && any(&acts, &[Act::Give, Act::Remove]);
    if conflict {
        if request.choice == Choice::Ask {
            let side = |count: usize, times: &mut dyn Iterator<Item = u64>| json!({"files": count, "time": times.max().unwrap_or(0)});
            let newest = cloud.values().max_by_key(|(f, _)| f.time).map(|(f, _)| f.machine.clone()).unwrap_or_default();
            let mut theirs = side(cloud.len(), &mut cloud.values().map(|(f, _)| f.time));
            theirs["machine"] = json!(newest);
            if request.phase == Phase::Closed {
                service.closed(false, true);
            }
            return Ok(json!({"ok": true, "conflict": {"local": side(local.len(), &mut local.values().map(|f| f.time)), "cloud": theirs}}));
        }
        for (name, act) in acts.iter_mut().filter(|(_, act)| *act != Act::Nothing) {
            *act = picked(request.choice, local.contains_key(name), state.files.contains_key(name), cloud.contains_key(name));
        }
    }

    let now = SystemTime::now().duration_since(UNIX_EPOCH).map_or(0, |d| d.as_secs());
    let (mut downloaded, mut dropped) = (0, 0);
    let mut waiting = Vec::new();
    if request.phase == Phase::Opening {
        // Everything arrives before anything is replaced, so a lost connection leaves the save as it was.
        let wanted: Vec<_> = acts.iter().filter(|(_, act)| *act == Act::Take).map(|(name, _)| (name, &cloud[name])).collect();
        let arrived = service.download_all(&wanted.iter().map(|(_, (file, _))| *file).collect::<Vec<_>>())?;
        for local in acts.iter().filter(|(_, act)| matches!(act, Act::Take | Act::Drop)).filter_map(|(name, _)| local.get(name)) {
            fs::read(&local.path).and_then(|bytes| request.back_up(&local.name, &bytes, now)).map_err(disk)?;
        }
        for ((name, (file, path)), bytes) in wanted.into_iter().zip(arrived) {
            write_whole(path, &bytes, Some(file.time)).map_err(disk)?;
            state.files.insert(name.clone(), file.sha);
            downloaded += 1;
        }
        for (name, _) in acts.iter().filter(|(_, act)| *act == Act::Drop) {
            fs::remove_file(&local[name].path).map_err(disk)?;
            state.files.remove(name);
            dropped += 1;
        }
        waiting = service.opening(request.ignore_pending)?;
        request.prune_backups();
    }
    for (name, _) in acts.iter().filter(|(_, act)| *act == Act::Nothing) {
        match local.get(name) {
            Some(file) => state.files.insert(name.clone(), file.sha),
            None => state.files.remove(name),
        };
    }

    let give: Vec<&String> = acts.iter().filter(|(_, act)| *act == Act::Give).map(|(name, _)| name).collect();
    let remove: Vec<&String> = acts.iter().filter(|(_, act)| *act == Act::Remove).map(|(name, _)| name).collect();
    let needed = give.len() + remove.len();
    let mut uploaded = 0;
    if conflict {
        for file in give.iter().chain(&remove).filter_map(|name| cloud.get(*name)).map(|(file, _)| *file) {
            request.back_up(&file.name, &service.download(file)?, now).map_err(disk)?;
        }
    }
    // A pick must not be asked again after a crash, so it goes up at once; the rest does when the game closes.
    if needed > 0 && (request.phase == Phase::Closed || conflict) {
        let spelled = |name: &String| cloud.get(name).map(|(f, _)| f.name.clone());
        let files: Vec<Outgoing> = give.iter().map(|name| {
            let file = &local[*name];
            Outgoing { name: spelled(name).unwrap_or_else(|| file.name.clone()), sha: file.sha, time: file.time, path: file.path.clone() }
        }).collect();
        let delete: Vec<String> = remove.iter().filter_map(|name| spelled(name)).collect();
        let confirmed = service.upload(&files, &delete).and_then(|_| {
            let after = service.list()?;
            let saved: BTreeMap<_, _> = after.files.iter().map(|f| (key(&f.name), f.sha)).collect();
            if files.iter().any(|f| saved.get(&key(&f.name)) != Some(&f.sha))
                || delete.iter().any(|name| saved.contains_key(&key(name))) {
                return Err("Steam did not confirm the uploaded save".into());
            }
            Ok(after.change)
        });
        match confirmed {
            Ok(change) => state.change = change,
            Err(e) => {
                request.keep(&state).map_err(disk)?;
                if request.phase == Phase::Closed {
                    service.closed(false, true);
                }
                return Err(e);
            }
        }
        for name in &give {
            state.files.insert((*name).clone(), local[*name].sha);
        }
        for name in &remove {
            state.files.remove(*name);
        }
        uploaded = needed;
    } else {
        state.change = listing.change;
    }
    request.keep(&state).map_err(disk)?;
    if request.phase == Phase::Closed {
        service.closed(uploaded > 0, uploaded > 0);
    }
    Ok(json!({
        "ok": true, "files": cloud.len(), "downloaded": downloaded, "dropped": dropped, "uploaded": uploaded,
        "left": needed - uploaded, "unknown": unknown,
        "pending": waiting.iter().map(|p| json!({"operation": p.operation, "machine": p.machine, "time": p.time})).collect::<Vec<_>>(),
    }))
}

/// Steam packs what compresses well into a zip with one entry.
pub fn unpack(body: Vec<u8>, sha: &Sha) -> Result<Vec<u8>, String> {
    if sha1(&body) == *sha {
        return Ok(body);
    }
    let short = |at: usize| body.get(at..at + 2).map(|b| u16::from_le_bytes([b[0], b[1]]) as usize);
    let entry = || {
        if body.get(..4)? != b"PK\x03\x04" {
            return None;
        }
        let data = body.get(30 + short(26)? + short(28)?..)?;
        let mut out = Vec::new();
        match short(8)? {
            0 => out.extend_from_slice(data.get(..u32::from_le_bytes(body.get(22..26)?.try_into().ok()?) as usize)?),
            8 => { flate2::read::DeflateDecoder::new(data).take(1 << 30).read_to_end(&mut out).ok()?; }
            _ => return None,
        }
        Some(out)
    };
    entry().filter(|out| sha1(out) == *sha).ok_or_else(|| "the cloud file arrived damaged".into())
}

/// Whether Steam keeps the file for Windows.
pub fn for_windows(platforms: u32) -> bool {
    platforms == 0 || platforms & WINDOWS != 0
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::cell::{Cell, RefCell};

    const UFS: &str = r#""appinfo" { "ufs" { "savefiles" {
        "0" { "root" "WinSavedGames" "path" "Hades II" "pattern" "*.sav" }
        "1" { "root" "gameinstall" "path" "/Saves\\{64BitSteamID}/" "pattern" "*" "recursive" "1" "platforms" { "1" "Windows" } }
        "2" { "root" "LinuxHome" "path" "x" "pattern" "*" }
        "3" { "root" "WinMyDocuments" "path" "mac" "pattern" "*" "platforms" { "1" "MacOS" } }
    } } }"#;
    const SAVE: &str = "%WinSavedGames%Hades II/Profile1.sav";
    const OTHER: &str = "%WinSavedGames%Hades II/Profile2.sav";
    const OWN: &str = "%GameInstall%Saves/76561197960265770/deep/a.dat";
    const OWN_PATH: &str = "game/Saves/76561197960265770/deep/a.dat";

    #[derive(Default)]
    struct Fake {
        files: RefCell<BTreeMap<String, (Vec<u8>, u64)>>,
        change: Cell<u64>,
        broken: Cell<bool>,
        ignored: Cell<bool>,
        asked: Cell<u32>,
        pending: Vec<Pending>,
        told: RefCell<Vec<(bool, bool)>>,
    }

    impl Fake {
        fn put(&self, name: &str, bytes: &str, time: u64) {
            self.files.borrow_mut().insert(name.into(), (bytes.into(), time));
            self.change.set(self.change.get() + 1);
        }

        fn get(&self, name: &str) -> Option<String> {
            self.files.borrow().get(name).map(|(b, _)| String::from_utf8(b.clone()).unwrap())
        }
    }

    impl Service for Fake {
        fn appinfo(&self) -> Result<KVNode, String> {
            self.asked.set(self.asked.get() + 1);
            let root = crate::steam::vdf::parse_text(UFS.as_bytes()).unwrap();
            Ok(crate::steam::plan::appinfo_root(&root).clone())
        }
        fn list(&self) -> Result<Listing, String> {
            let files = self.files.borrow().iter().map(|(name, (bytes, time))| Remote {
                name: name.clone(), sha: sha1(bytes), time: *time, size: bytes.len() as u64, machine: "PC".into(),
            }).collect();
            Ok(Listing { change: self.change.get(), files })
        }
        fn download(&self, file: &Remote) -> Result<Vec<u8>, String> {
            // The second file is the one that does not arrive.
            if self.broken.get() && file.name != SAVE {
                return Err("connection".into());
            }
            Ok(self.files.borrow()[&file.name].0.clone())
        }
        fn upload(&self, files: &[Outgoing], delete: &[String]) -> Result<u64, String> {
            if self.broken.get() {
                return Err("connection".into());
            }
            if self.ignored.get() {
                return Ok(self.change.get());
            }
            for file in files {
                self.files.borrow_mut().insert(file.name.clone(), (fs::read(&file.path).unwrap(), file.time));
            }
            for name in delete {
                self.files.borrow_mut().remove(name).unwrap();
            }
            self.change.set(self.change.get() + 1);
            Ok(self.change.get())
        }
        fn opening(&self, ignore: bool) -> Result<Vec<Pending>, String> {
            Ok(if ignore { Vec::new() } else { self.pending.clone() })
        }
        fn closed(&self, uploaded: bool, needed: bool) {
            self.told.borrow_mut().push((uploaded, needed));
        }
    }

    struct Folder(PathBuf);

    impl Drop for Folder {
        fn drop(&mut self) {
            let _ = fs::remove_dir_all(&self.0);
        }
    }

    impl Folder {
        fn new(name: &str) -> Self {
            let path = std::env::temp_dir().join(format!("cloud-{name}-{}", std::process::id()));
            let _ = fs::remove_dir_all(&path);
            fs::create_dir_all(&path).unwrap();
            Self(path)
        }
        fn request(&self, phase: Phase, choice: Choice) -> Request {
            let roots = [("winsavedgames", "Saved Games"), ("gameinstall", "game"), ("", "remote")];
            Request {
                phase, choice, ignore_pending: false, build: "7".into(), account: 42, steam_id: 76561197960265770,
                roots: roots.into_iter().map(|(name, folder)| (name.into(), self.0.join(folder))).collect(),
                state: self.0.join("state/1.json"), backups: self.0.join("backups"),
            }
        }
        fn open(&self, cloud: &Fake) -> Value {
            sync(cloud, &self.request(Phase::Opening, Choice::Ask)).unwrap()
        }
        fn close(&self, cloud: &Fake) -> Value {
            sync(cloud, &self.request(Phase::Closed, Choice::Ask)).unwrap()
        }
        fn write(&self, path: &str, text: &str) {
            let path = self.0.join(path);
            fs::create_dir_all(path.parent().unwrap()).unwrap();
            fs::write(path, text).unwrap();
        }
        fn read(&self, path: &str) -> Option<String> {
            fs::read_to_string(self.0.join(path)).ok()
        }
        fn backed_up(&self) -> Vec<String> {
            fs::read_dir(self.0.join("backups")).into_iter().flatten().flatten()
                .flat_map(|d| fs::read_dir(d.path()).unwrap().flatten().map(|f| fs::read_to_string(f.path()).unwrap())).collect()
        }
    }

    #[test]
    fn a_new_device_gets_the_save_and_gives_back_what_the_game_writes() {
        let (dir, cloud) = (Folder::new("new"), Fake::default());
        cloud.put(SAVE, "one", 1_700_000_000);
        cloud.put("%GameInstall%Saves/76561197960265770/deep/a.dat", "a", 5);
        cloud.put("settings.bin", "own", 6);
        cloud.put("%MacHome%x", "x", 6);
        let opened = dir.open(&cloud);
        assert_eq!((opened["downloaded"].as_u64(), opened["unknown"].as_u64(), opened["left"].as_u64()), (Some(3), Some(1), Some(0)));
        assert_eq!(dir.read("Saved Games/Hades II/Profile1.sav").unwrap(), "one");
        assert_eq!(dir.read("game/Saves/76561197960265770/deep/a.dat").unwrap(), "a");
        assert_eq!(dir.read("remote/settings.bin").unwrap(), "own");
        let time = fs::metadata(dir.0.join("Saved Games/Hades II/Profile1.sav")).unwrap().modified().unwrap();
        assert_eq!(time.duration_since(UNIX_EPOCH).unwrap().as_secs(), 1_700_000_000);

        dir.write("Saved Games/Hades II/Profile1.sav", "two");
        dir.write("Saved Games/Hades II/notes.txt", "no rule names it");
        dir.write("Saved Games/Hades II/Profile2.sav", "new");
        assert_eq!(dir.close(&cloud)["uploaded"], 2);
        assert_eq!((cloud.get(SAVE).unwrap(), cloud.get(OTHER).unwrap()), ("two".into(), "new".into()));
        assert_eq!(cloud.files.borrow().len(), 5);
        assert_eq!(dir.close(&cloud)["uploaded"], 0);
        assert_eq!(*cloud.told.borrow(), [(true, true), (false, false)]);
        assert_eq!(cloud.asked.get(), 1, "the rules are kept for the build");
        assert!(dir.backed_up().is_empty());
    }

    #[test]
    fn progress_from_another_device_replaces_the_old_save_and_keeps_a_copy() {
        let (dir, cloud) = (Folder::new("other"), Fake::default());
        cloud.put(SAVE, "one", 1);
        cloud.put(OTHER, "second", 1);
        dir.open(&cloud);
        cloud.put(SAVE, "two", 2);
        cloud.files.borrow_mut().remove(OTHER);
        let opened = dir.open(&cloud);
        assert_eq!((opened["downloaded"].as_u64(), opened["dropped"].as_u64()), (Some(1), Some(1)));
        assert_eq!(dir.read("Saved Games/Hades II/Profile1.sav").unwrap(), "two");
        assert_eq!(dir.read("Saved Games/Hades II/Profile2.sav"), None);
        let mut kept = dir.backed_up();
        kept.sort();
        assert_eq!(kept, ["one", "second"]);
    }

    #[test]
    fn when_both_changed_nothing_moves_until_the_player_picks() {
        for (choice, winner) in [(Choice::Local, "here"), (Choice::Cloud, "there")] {
            let (dir, cloud) = (Folder::new(winner), Fake::default());
            cloud.put(SAVE, "one", 1);
            dir.open(&cloud);
            cloud.put(SAVE, "there", 9);
            dir.write("Saved Games/Hades II/Profile1.sav", "here");
            assert_eq!(dir.close(&cloud)["conflict"]["cloud"]["time"], 9);
            let asked = dir.open(&cloud);
            assert_eq!((&asked["conflict"]["cloud"]["machine"], &asked["conflict"]["local"]["files"]), (&json!("PC"), &json!(1)));
            assert_eq!((dir.read("Saved Games/Hades II/Profile1.sav").unwrap().as_str(), cloud.get(SAVE).unwrap().as_str()), ("here", "there"));

            sync(&cloud, &dir.request(Phase::Opening, choice)).unwrap();
            assert_eq!((dir.read("Saved Games/Hades II/Profile1.sav").unwrap().as_str(), cloud.get(SAVE).unwrap().as_str()), (winner, winner));
            assert_eq!(dir.backed_up(), [if choice == Choice::Cloud { "here" } else { "there" }], "the other one is kept");
            assert!(dir.open(&cloud)["conflict"].is_null());
        }
    }

    #[test]
    fn files_of_one_save_are_not_mixed_from_two_devices() {
        let (dir, cloud) = (Folder::new("mixed"), Fake::default());
        cloud.put(SAVE, "one", 1);
        cloud.put(OTHER, "one", 1);
        dir.open(&cloud);
        cloud.put(SAVE, "there", 2);
        dir.write("Saved Games/Hades II/Profile2.sav", "here");
        assert!(dir.open(&cloud)["conflict"].is_object());
    }

    #[test]
    fn a_save_that_was_here_before_the_first_time_is_a_conflict_only_if_it_differs() {
        let (dir, cloud) = (Folder::new("before"), Fake::default());
        cloud.put(SAVE, "same", 1);
        cloud.put(OTHER, "cloud", 1);
        dir.write("Saved Games/hades ii/PROFILE1.sav", "same");
        dir.write("Saved Games/hades ii/Profile3.sav", "only here");
        let opened = dir.open(&cloud);
        assert_eq!((opened["downloaded"].as_u64(), opened["left"].as_u64()), (Some(1), Some(1)));
        assert_eq!(dir.read("Saved Games/hades ii/Profile2.sav").unwrap(), "cloud", "in the folder that is there, whatever its case");
        assert_eq!(dir.close(&cloud)["uploaded"], 1);
        dir.write("Saved Games/hades ii/PROFILE1.sav", "later");
        dir.close(&cloud);
        assert_eq!(cloud.get(SAVE).unwrap(), "later", "under the name the cloud has");
        assert_eq!(cloud.files.borrow().len(), 3);
    }

    #[test]
    fn what_the_player_erased_goes_away_but_a_cleared_folder_comes_back() {
        let (dir, cloud) = (Folder::new("erased"), Fake::default());
        cloud.put(SAVE, "one", 1);
        cloud.put(OTHER, "two", 1);
        dir.open(&cloud);
        fs::remove_file(dir.0.join("Saved Games/Hades II/Profile2.sav")).unwrap();
        assert_eq!(dir.close(&cloud)["uploaded"], 1);
        assert_eq!(cloud.get(OTHER), None);
        fs::remove_dir_all(dir.0.join("Saved Games")).unwrap();
        assert_eq!(dir.close(&cloud)["uploaded"], 0);
        assert_eq!(cloud.get(SAVE).unwrap(), "one");
        assert_eq!(dir.open(&cloud)["downloaded"], 1);
    }

    #[test]
    fn a_game_installed_again_gets_back_the_saves_it_kept_in_its_folder() {
        let (dir, cloud) = (Folder::new("again"), Fake::default());
        cloud.put(SAVE, "one", 1);
        cloud.put(OWN, "a", 5);
        dir.open(&cloud);
        dir.close(&cloud);
        fs::remove_dir_all(dir.0.join("game")).unwrap();
        assert_eq!(dir.close(&cloud)["uploaded"], 0, "a retry before the game opens");
        dir.write("game/.cloud-76561197960265771.steamroid", "");
        assert_eq!(dir.open(&cloud)["downloaded"], 1, "only another account has played it since");
        assert_eq!(dir.close(&cloud)["uploaded"], 0);
        assert_eq!(cloud.get(OWN).unwrap(), "a");
        unmark(&dir.0.join("game")).unwrap();
        fs::remove_file(dir.0.join(OWN_PATH)).unwrap();
        assert_eq!(dir.open(&cloud)["downloaded"], 1, "it was being uninstalled");
        fs::remove_file(dir.0.join(OWN_PATH)).unwrap();
        assert_eq!(dir.close(&cloud)["uploaded"], 1, "erased by the player");
        assert_eq!(cloud.get(OWN), None);
    }

    #[test]
    fn a_game_installed_again_asks_when_there_is_also_progress_to_upload() {
        let (dir, cloud) = (Folder::new("again-offline"), Fake::default());
        cloud.put(SAVE, "one", 1);
        cloud.put(OWN, "a", 5);
        dir.open(&cloud);
        dir.write("Saved Games/Hades II/Profile2.sav", "offline");
        cloud.put(OWN, "b", 9);
        fs::remove_dir_all(dir.0.join("game")).unwrap();
        fs::create_dir_all(dir.0.join("game")).unwrap();
        assert!(dir.open(&cloud)["conflict"].is_object());
        assert_eq!((dir.read(OWN_PATH), cloud.get(OTHER)), (None, None));
    }

    #[test]
    fn an_older_copy_of_the_game_does_not_pass_its_saves_for_new_ones() {
        let (dir, cloud) = (Folder::new("copies"), Fake::default());
        cloud.put(OWN, "old", 5);
        dir.open(&cloud);
        let (game, card) = (dir.0.join("game"), dir.0.join("card"));
        fs::rename(&game, &card).unwrap();
        dir.open(&cloud);
        dir.write(OWN_PATH, "new");
        assert_eq!(dir.close(&cloud)["uploaded"], 1, "installed again while the card was out");
        fs::remove_dir_all(&game).unwrap();
        fs::rename(&card, &game).unwrap();
        assert!(dir.open(&cloud)["conflict"].is_object());
        assert_eq!(cloud.get(OWN).unwrap(), "new");
    }

    #[test]
    fn a_state_that_was_not_saved_does_not_erase_what_an_uninstall_took() {
        let (dir, cloud) = (Folder::new("unsaved"), Fake::default());
        cloud.put(OWN, "a", 5);
        cloud.put("%GameInstall%Saves/76561197960265770/b.dat", "b", 5);
        dir.open(&cloud);
        unmark(&dir.0.join("game")).unwrap();
        fs::remove_file(dir.0.join(OWN_PATH)).unwrap();
        let in_the_way = dir.0.join("state/.1.json.steamroid");
        fs::create_dir(&in_the_way).unwrap();
        assert!(sync(&cloud, &dir.request(Phase::Closed, Choice::Ask)).unwrap_err().starts_with("disk"));
        fs::remove_dir(&in_the_way).unwrap();
        dir.close(&cloud);
        assert_eq!(cloud.get(OWN).unwrap(), "a");
        assert_eq!(dir.open(&cloud)["downloaded"], 1);
    }

    #[test]
    fn an_unconfirmed_upload_does_not_make_the_local_save_look_outdated() {
        let (dir, cloud) = (Folder::new("unconfirmed"), Fake::default());
        cloud.put(SAVE, "old", 1);
        dir.open(&cloud);
        dir.write("Saved Games/Hades II/Profile1.sav", "progress");
        cloud.ignored.set(true);
        assert!(sync(&cloud, &dir.request(Phase::Closed, Choice::Ask)).is_err());
        assert_eq!(*cloud.told.borrow(), [(false, true)]);
        assert_eq!(dir.open(&cloud)["left"], 1);
        assert_eq!(dir.read("Saved Games/Hades II/Profile1.sav").unwrap(), "progress");
        cloud.ignored.set(false);
        assert_eq!(dir.close(&cloud)["uploaded"], 1);
        assert_eq!(cloud.get(SAVE).unwrap(), "progress");
    }

    #[test]
    fn a_lost_connection_leaves_everything_as_it_was() {
        let (dir, cloud) = (Folder::new("lost"), Fake::default());
        cloud.put(SAVE, "one", 1);
        cloud.put(OTHER, "one", 1);
        dir.open(&cloud);
        cloud.put(SAVE, "two", 2);
        cloud.put(OTHER, "two", 2);
        cloud.broken.set(true);
        assert_eq!(sync(&cloud, &dir.request(Phase::Opening, Choice::Ask)).unwrap_err(), "connection");
        assert_eq!(dir.read("Saved Games/Hades II/Profile1.sav").unwrap(), "one");
        cloud.broken.set(false);
        dir.open(&cloud);
        dir.write("Saved Games/Hades II/Profile1.sav", "three");
        cloud.broken.set(true);
        assert!(sync(&cloud, &dir.request(Phase::Closed, Choice::Ask)).is_err());
        assert_eq!(cloud.told.borrow().last(), Some(&(false, true)));
        cloud.broken.set(false);
        assert_eq!(dir.open(&cloud)["left"], 1);
        assert_eq!(dir.close(&cloud)["uploaded"], 1);
        assert_eq!(cloud.get(SAVE).unwrap(), "three");
    }

    #[test]
    fn another_device_with_progress_to_upload_is_named() {
        let (dir, cloud) = (Folder::new("pending"), Fake { pending: vec![Pending { operation: 3, machine: "PC".into(), client: 5, time: 8 }], ..Fake::default() });
        assert_eq!(dir.open(&cloud)["pending"], json!([{"operation": 3, "machine": "PC", "time": 8}]));
        let mut again = dir.request(Phase::Opening, Choice::Ask);
        again.ignore_pending = true;
        assert_eq!(sync(&cloud, &again).unwrap()["pending"], json!([]));
    }

    #[test]
    fn a_cloud_name_cannot_leave_its_folder() {
        let dir = Folder::new("escape");
        let request = dir.request(Phase::Opening, Choice::Ask);
        for name in ["%WinSavedGames%../x", "%WinSavedGames%a/../../x", "../x", "%WinSavedGames%", "%Nowhere%x", "%WinSavedGames%C:\\x"] {
            assert_eq!(request.place(name), None, "{name}");
        }
        assert_eq!(request.place("%winsavedgames%a\\b.sav"), Some(dir.0.join("Saved Games/a/b.sav")));
    }

    #[test]
    fn patterns_are_those_of_windows() {
        for (pattern, name, fits) in [
            ("*", "a", true), ("*.*", "noext", true), ("*.sav", "A.SAV", true), ("*.sav", "a.sav.bak", false),
            ("Profile?.sav", "profile1.sav", true), ("save*_*.dat", "save1_2.dat", true), ("a**b", "axxb", true),
        ] {
            assert_eq!(matches(pattern, name), fits, "{pattern} {name}");
        }
    }

    #[test]
    fn a_packed_file_is_unpacked_and_a_damaged_one_refused() {
        let mut deflated = flate2::write::DeflateEncoder::new(Vec::new(), flate2::Compression::default());
        deflated.write_all(b"the save").unwrap();
        let mut zip = b"PK\x03\x04".to_vec();
        zip.extend([20, 0, 0, 0, 8, 0]);
        zip.extend([0; 16]);
        zip.extend([1, 0, 0, 0, b'z']);
        zip.extend(deflated.finish().unwrap());
        zip.extend(b"PK\x01\x02 and the rest");
        let sha = sha1(b"the save");
        assert_eq!(unpack(zip.clone(), &sha).unwrap(), b"the save");
        assert_eq!(unpack(b"the save".to_vec(), &sha).unwrap(), b"the save");
        assert!(unpack(zip, &sha1(b"another")).is_err());
        assert!(unpack(b"PK\x03\x04".to_vec(), &sha).is_err());
    }
}
