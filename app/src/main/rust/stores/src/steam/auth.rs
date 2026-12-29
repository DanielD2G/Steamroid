//! Signs an account in without any Steam client: with a QR code the Steam app scans, or with the
//! account's name and password. One attempt at a time; it ends in a [`SavedLogin`].
//!
//! The exchange (`Authentication.*#1` over a CM connection that is not logged on, asking for a
//! token of the Steam client kind) follows WinNative's `auth_session.rs`.

use crate::steam::cm_client::CMClientCore;
use crate::steam::cm_runtime::CMClientRuntime;
use crate::steam::job_manager::JobResult;
use crate::steam::proto_wire::{Reader, Writer};
use crate::steam::session;
use crate::steam::signin::{jwt_steam_id, SavedLogin};
use rand::rngs::OsRng;
use rsa::{BigUint, Pkcs1v15Encrypt, RsaPublicKey};
use serde_json::{json, Value};
use std::sync::{mpsc, Arc, Mutex};
use std::time::Duration;
use zeroize::{Zeroize, Zeroizing};

const TIMEOUT: Duration = Duration::from_secs(20);
const PLATFORM_STEAM_CLIENT: i32 = 1;
const OS_WINDOWS_10: i32 = 16;
const WEBSITE: &str = "Client";
const OK: i32 = 1;
const DUPLICATE_REQUEST: i32 = 29;

/// `EAuthSessionGuardType`, as far as the player has something to do about it.
const GUARD_EMAIL_CODE: i32 = 2;
const GUARD_APP_CODE: i32 = 3;
const GUARD_APP: i32 = 4;
const GUARD_EMAIL: i32 = 5;

struct Attempt {
    runtime: Arc<CMClientRuntime>,
    client_id: u64,
    request_id: Vec<u8>,
    steam_id: u64,
    account: String,
}

impl Drop for Attempt {
    fn drop(&mut self) {
        self.runtime.disconnect();
    }
}

static ATTEMPT: Mutex<Option<Attempt>> = Mutex::new(None);
static DONE: Mutex<Option<SavedLogin>> = Mutex::new(None);

pub enum Progress {
    /// `url` replaces the QR code's when Steam renewed it.
    Waiting { url: Option<String>, scanned: bool },
    SignedIn,
}

#[derive(Debug, Default, PartialEq)]
struct Started {
    client_id: u64,
    request_id: Vec<u8>,
    interval: f32,
    url: String,
    steam_id: u64,
    guards: Vec<i32>,
    message: String,
}

#[derive(Debug, Default, PartialEq)]
struct Polled {
    client_id: u64,
    url: String,
    token: String,
    scanned: bool,
    account: String,
}

fn call(runtime: &CMClientRuntime, method: &str, body: &[u8]) -> Result<Vec<u8>, String> {
    let core: &Arc<CMClientCore> = runtime.core();
    let job = runtime.next_job_id();
    let (tx, rx) = mpsc::channel::<JobResult>();
    runtime.track_job(job, move |result| drop(tx.send(result)), Some(TIMEOUT));
    let wire = core.build_service_method_call(method, false, job, body);
    if !core.enqueue_wire(wire) {
        return Err("connection".into());
    }
    runtime.flush_outbound();
    let result = rx.recv_timeout(TIMEOUT + Duration::from_secs(1)).map_err(|_| "connection")?;
    match result.eresult {
        _ if result.synthetic_failure => Err("connection".into()),
        OK | DUPLICATE_REQUEST => Ok(result.body),
        eresult => Err(reason(eresult)),
    }
}

/// What the app can tell the player; anything else keeps Steam's number.
fn reason(eresult: i32) -> String {
    match eresult {
        5 | 18 => "wrong_password".into(),
        65 | 88 => "wrong_code".into(),
        9 | 27 => "expired".into(),
        15 => "refused".into(),
        84 | 87 => "too_many_attempts".into(),
        n => format!("eresult={n} {}", session::eresult_name(n)).trim_end().to_string(),
    }
}

fn device(name: &str) -> Vec<u8> {
    let mut out = Vec::new();
    let mut w = Writer::new(&mut out);
    w.string_field(1, name);
    w.int32_field(2, PLATFORM_STEAM_CLIENT);
    w.int32_field(3, OS_WINDOWS_10);
    out
}

fn qr_request(name: &str) -> Vec<u8> {
    let mut out = Vec::new();
    let mut w = Writer::new(&mut out);
    w.string_field(1, name);
    w.int32_field(2, PLATFORM_STEAM_CLIENT);
    w.submessage_field(3, &device(name));
    w.string_field(4, WEBSITE);
    out
}

fn password_request(account: &str, encrypted: &[u8], timestamp: u64, name: &str) -> Vec<u8> {
    let mut out = Vec::new();
    let mut w = Writer::new(&mut out);
    w.string_field(2, account);
    w.string_field(3, &crate::steam::base64::encode(encrypted));
    w.uint64_field(4, timestamp);
    w.int32_field(7, 1); // stays signed in
    w.string_field(8, WEBSITE);
    w.submessage_field(9, &device(name));
    w.int32_field(12, 2);
    out
}

/// Walks a message's fields; `None` when it is damaged.
fn fields(body: &[u8], mut field: impl FnMut(i32, &mut Reader) -> Option<bool>) -> Option<()> {
    let mut reader = Reader::new(body);
    while !reader.eof() {
        let Some(tag) = reader.next_tag() else {
            return reader.ok().then_some(());
        };
        if !field(tag.field_number, &mut reader)? && !reader.skip(tag.wire_type) {
            return None;
        }
    }
    Some(())
}

fn guard(body: &[u8]) -> Option<i32> {
    let mut kind = 0;
    fields(body, |n, r| {
        if n == 1 {
            kind = r.i32()?;
        }
        Some(n == 1)
    })?;
    Some(kind)
}

fn started_by_qr(body: &[u8]) -> Option<Started> {
    let mut s = Started::default();
    fields(body, |n, r| {
        match n {
            1 => s.client_id = r.u64()?,
            2 => s.url = r.string()?,
            3 => s.request_id = r.bytes()?.to_vec(),
            4 => s.interval = f32::from_bits(r.fixed32()?),
            _ => return Some(false),
        }
        Some(true)
    })?;
    Some(s)
}

fn started_by_password(body: &[u8]) -> Option<Started> {
    let mut s = Started::default();
    fields(body, |n, r| {
        match n {
            1 => s.client_id = r.u64()?,
            2 => s.request_id = r.bytes()?.to_vec(),
            3 => s.interval = f32::from_bits(r.fixed32()?),
            4 => s.guards.push(guard(r.bytes()?)?),
            5 => s.steam_id = r.u64()?,
            8 => s.message = r.string()?,
            _ => return Some(false),
        }
        Some(true)
    })?;
    Some(s)
}

fn polled(body: &[u8]) -> Option<Polled> {
    let mut p = Polled::default();
    fields(body, |n, r| {
        match n {
            1 => p.client_id = r.u64()?,
            2 => p.url = r.string()?,
            3 => p.token = r.string()?,
            5 => p.scanned = r.boolean()?,
            6 => p.account = r.string()?,
            _ => return Some(false),
        }
        Some(true)
    })?;
    Some(p)
}

fn encrypt(password: &[u8], modulus: &str, exponent: &str) -> Option<Vec<u8>> {
    let number = |hex: &str| BigUint::parse_bytes(hex.as_bytes(), 16);
    let key = RsaPublicKey::new(number(modulus)?, number(exponent)?).ok()?;
    key.encrypt(&mut OsRng, Pkcs1v15Encrypt, password).ok()
}

fn keep(runtime: Arc<CMClientRuntime>, s: &mut Started, account: &str) -> Result<(), String> {
    if s.client_id == 0 || s.request_id.is_empty() {
        return Err(if s.message.is_empty() { "wrong_password".into() } else { std::mem::take(&mut s.message) });
    }
    *DONE.lock().expect("login poisoned") = None;
    *ATTEMPT.lock().expect("attempt poisoned") = Some(Attempt {
        runtime,
        client_id: s.client_id,
        request_id: std::mem::take(&mut s.request_id),
        steam_id: s.steam_id,
        account: account.to_string(),
    });
    Ok(())
}

fn seconds(interval: f32) -> f32 {
    if interval.is_finite() { interval.clamp(1.0, 30.0) } else { 5.0 }
}

/// Starts an attempt the Steam app approves by scanning the answer's `url` as a QR code.
pub fn begin_qr(device_name: &str, ca_bundle_path: &str) -> Result<Value, String> {
    cancel();
    let runtime = session::connect(ca_bundle_path)?;
    let body = call(&runtime, "Authentication.BeginAuthSessionViaQR#1", &qr_request(device_name))?;
    let mut s = started_by_qr(&body).ok_or("unreadable answer")?;
    keep(runtime, &mut s, "")?;
    Ok(json!({"url": s.url, "interval": seconds(s.interval)}))
}

/// Starts an attempt with a password. The answer's `confirm` lists what Steam still asks for.
pub fn begin_password(account: &str, password: Zeroizing<Vec<u8>>, device_name: &str, ca_bundle_path: &str) -> Result<Value, String> {
    cancel();
    let runtime = session::connect(ca_bundle_path)?;
    let mut request = Vec::new();
    Writer::new(&mut request).string_field(1, account);
    let body = call(&runtime, "Authentication.GetPasswordRSAPublicKey#1", &request)?;
    let (mut modulus, mut exponent, mut timestamp) = (String::new(), String::new(), 0);
    fields(&body, |n, r| {
        match n {
            1 => modulus = r.string()?,
            2 => exponent = r.string()?,
            3 => timestamp = r.u64()?,
            _ => return Some(false),
        }
        Some(true)
    })
    .ok_or("unreadable answer")?;
    let encrypted = encrypt(&password, &modulus, &exponent).ok_or("unreadable answer")?;
    drop(password);
    let request = password_request(account, &encrypted, timestamp, device_name);
    let body = call(&runtime, "Authentication.BeginAuthSessionViaCredentials#1", &request)?;
    let mut s = started_by_password(&body).ok_or("unreadable answer")?;
    keep(runtime, &mut s, account)?;
    Ok(json!({"confirm": confirmations(&s.guards), "interval": seconds(s.interval)}))
}

fn confirmations(guards: &[i32]) -> Vec<&'static str> {
    guards
        .iter()
        .filter_map(|kind| match *kind {
            GUARD_EMAIL_CODE => Some("email_code"),
            GUARD_APP_CODE => Some("app_code"),
            GUARD_APP => Some("app"),
            GUARD_EMAIL => Some("email"),
            _ => None,
        })
        .collect()
}

/// Answers an `email_code` or `app_code` confirmation.
pub fn send_code(code: &str, kind: &str) -> Result<(), String> {
    let guard = ATTEMPT.lock().expect("attempt poisoned");
    let attempt = guard.as_ref().ok_or("no_attempt")?;
    let mut request = Vec::new();
    let mut w = Writer::new(&mut request);
    w.uint64_field(1, attempt.client_id);
    w.fixed64_field(2, attempt.steam_id);
    w.string_field(3, code);
    w.int32_field(4, if kind == "email_code" { GUARD_EMAIL_CODE } else { GUARD_APP_CODE });
    call(&attempt.runtime, "Authentication.UpdateAuthSessionWithSteamGuardCode#1", &request).map(drop)
}

/// Asks Steam how the attempt goes. Call it every `interval` seconds until it signs in or fails.
pub fn poll() -> Result<Progress, String> {
    let mut guard = ATTEMPT.lock().expect("attempt poisoned");
    let attempt = guard.as_mut().ok_or("no_attempt")?;
    let mut request = Vec::new();
    let mut w = Writer::new(&mut request);
    w.uint64_field(1, attempt.client_id);
    w.bytes_field(2, &attempt.request_id);
    let mut body = call(&attempt.runtime, "Authentication.PollAuthSessionStatus#1", &request)?;
    let answer = polled(&body);
    body.zeroize();
    let answer = answer.ok_or("unreadable answer")?;
    if answer.client_id != 0 {
        attempt.client_id = answer.client_id;
    }
    if answer.token.is_empty() {
        return Ok(Progress::Waiting { url: (!answer.url.is_empty()).then_some(answer.url), scanned: answer.scanned });
    }
    let token = Zeroizing::new(answer.token);
    let account = if answer.account.is_empty() { attempt.account.clone() } else { answer.account };
    let steam_id = jwt_steam_id(&token).ok_or("unreadable answer")?;
    *DONE.lock().expect("login poisoned") = Some(SavedLogin { account, steam_id, token });
    *guard = None;
    Ok(Progress::SignedIn)
}

/// The login of the attempt that just signed in, once.
pub fn take_login() -> Option<SavedLogin> {
    DONE.lock().expect("login poisoned").take()
}

pub fn cancel() {
    *ATTEMPT.lock().expect("attempt poisoned") = None;
    *DONE.lock().expect("login poisoned") = None;
}

#[cfg(test)]
mod tests {
    use super::*;
    use rsa::traits::PublicKeyParts;

    fn message(build: impl FnOnce(&mut Writer)) -> Vec<u8> {
        let mut out = Vec::new();
        build(&mut Writer::new(&mut out));
        out
    }

    #[test]
    fn reads_a_qr_start() {
        let body = message(|w| {
            w.uint64_field(1, 7);
            w.string_field(2, "https://s.team/q/1/2");
            w.bytes_field(3, b"id");
            w.fixed32_field(4, 5.0f32.to_bits());
            w.int32_field(6, 1);
        });
        let s = started_by_qr(&body).unwrap();
        assert_eq!((s.client_id, s.url.as_str(), s.request_id.as_slice(), s.interval), (7, "https://s.team/q/1/2", &b"id"[..], 5.0));
    }

    #[test]
    fn a_password_start_names_what_the_player_must_confirm() {
        let body = message(|w| {
            w.uint64_field(1, 9);
            w.bytes_field(2, b"id");
            for kind in [GUARD_APP, GUARD_APP_CODE, 1] {
                w.submessage_field(4, &message(|g| {
                    g.int32_field(1, kind);
                    g.string_field(2, "hint");
                }));
            }
            w.uint64_field(5, 76561198000000001);
        });
        let s = started_by_password(&body).unwrap();
        assert_eq!(confirmations(&s.guards), ["app", "app_code"]);
        assert_eq!(s.steam_id, 76561198000000001);
    }

    #[test]
    fn a_poll_without_a_token_keeps_waiting() {
        let p = polled(&message(|w| {
            w.uint64_field(1, 11);
            w.string_field(2, "https://s.team/q/1/3");
            w.bool_field(5, true);
        }))
        .unwrap();
        assert!(p.token.is_empty() && p.scanned && p.client_id == 11 && p.url.ends_with("/3"));
        assert_eq!(polled(&[]).unwrap(), Polled::default());
        assert!(polled(&[0x0a, 0xff]).is_none());
    }

    #[test]
    fn the_password_travels_encrypted_with_steams_key() {
        let private = rsa::RsaPrivateKey::new(&mut OsRng, 1024).unwrap();
        let hex = |n: &BigUint| n.to_str_radix(16);
        let sealed = encrypt(b"secret", &hex(private.n()), &hex(private.e())).unwrap();
        assert_eq!(private.decrypt(Pkcs1v15Encrypt, &sealed).unwrap(), b"secret");
        assert!(encrypt(b"secret", "not hex", "010001").is_none());
    }
}
