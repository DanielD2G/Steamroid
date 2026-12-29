//! JNI surface of the Steam store: `com.droiddeck.launcher.stores.steam.SteamNative`
//! (see `JNI.md`). Every answer is a JSON object with `"ok"`; failures carry `"error"`.

use crate::steam::cloud_service::CloudService;
use crate::steam::install::{self, Events, StartRequest};
use crate::steam::register::{self, LibraryRoot};
use crate::steam::session;
use crate::steam::signin::{self, SavedLogin};
use crate::steam::{auth, cloud, launch, plan};
use jni::objects::{GlobalRef, JByteArray, JClass, JObject, JString, JValue};
use jni::sys::{jboolean, jbyteArray, jint, jlong, jstring, JNI_FALSE, JNI_TRUE};
use jni::{JNIEnv, JavaVM};
use serde_json::{json, Value};
use std::collections::HashSet;
use std::panic::{catch_unwind, AssertUnwindSafe};
use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::{Arc, Mutex};
use std::thread;
use std::time::Duration;
use zeroize::Zeroizing;

static RUNNING: Mutex<Option<HashSet<u32>>> = Mutex::new(None);

fn jstring_to_string(env: &mut JNIEnv, value: &JString) -> String {
    if value.is_null() {
        return String::new();
    }
    env.get_string(value)
        .map(|s| s.to_string_lossy().into_owned())
        .unwrap_or_default()
}

fn answer(env: &mut JNIEnv, value: Value) -> jstring {
    env.new_string(value.to_string())
        .map(|s| s.into_raw())
        .unwrap_or(std::ptr::null_mut())
}

fn error(message: impl Into<String>) -> Value {
    json!({"ok": false, "error": message.into()})
}

/// Runs `f`, turning a panic into an `internal_error` answer.
fn guarded(f: impl FnOnce() -> Value) -> Value {
    catch_unwind(AssertUnwindSafe(f)).unwrap_or_else(|_| error("internal_error"))
}

fn parse_string_array(text: &str) -> Vec<PathBuf> {
    serde_json::from_str::<Value>(text)
        .ok()
        .and_then(|v| v.as_array().cloned())
        .unwrap_or_default()
        .iter()
        .filter_map(|v| v.as_str())
        .filter(|s| !s.is_empty())
        .map(PathBuf::from)
        .collect()
}

pub fn parse_library_roots(text: &str) -> Vec<LibraryRoot> {
    serde_json::from_str::<Value>(text)
        .ok()
        .and_then(|v| v.as_array().cloned())
        .unwrap_or_default()
        .iter()
        .filter_map(|v| {
            let host = v.get("host")?.as_str()?;
            let guest = v.get("guest")?.as_str()?;
            (!host.is_empty()).then(|| LibraryRoot {
                host: PathBuf::from(host),
                guest: guest.to_string(),
            })
        })
        .collect()
}

/// All libraries, with the game library first when the list misses it.
fn libraries_with(game: &LibraryRoot, mut libraries: Vec<LibraryRoot>) -> Vec<LibraryRoot> {
    if !libraries.iter().any(|l| l.host == game.host) {
        libraries.insert(0, game.clone());
    }
    libraries
}

fn lines(env: &mut JNIEnv, login: Option<SavedLogin>) -> jbyteArray {
    login
        .and_then(|login| env.byte_array_from_slice(&login.to_lines()).ok())
        .map(|bytes| bytes.into_raw())
        .unwrap_or(std::ptr::null_mut())
}

fn bytes(env: &mut JNIEnv, value: &JByteArray) -> Zeroizing<Vec<u8>> {
    Zeroizing::new(env.convert_byte_array(value).unwrap_or_default())
}

/// The sign-in a Linux Steam client left in one of the roots; null when there is none to take over.
#[no_mangle]
pub extern "system" fn Java_com_droiddeck_launcher_stores_steam_SteamNative_nativeSavedLogin(
    mut env: JNIEnv,
    _class: JClass,
    steam_roots_json: JString,
    registry_vdf_path: JString,
) -> jbyteArray {
    let roots = parse_string_array(&jstring_to_string(&mut env, &steam_roots_json));
    let registry = jstring_to_string(&mut env, &registry_vdf_path);
    let registry = (!registry.is_empty()).then(|| Path::new(&registry));
    let found = catch_unwind(AssertUnwindSafe(|| signin::load_saved_login(&roots, registry)));
    let login = match found {
        Ok(Ok(login)) => Some(login),
        Ok(Err(err)) => {
            crate::steam::log(&format!("saved login: {}", err.code()));
            None
        }
        Err(_) => None,
    };
    lines(&mut env, login)
}

#[no_mangle]
pub extern "system" fn Java_com_droiddeck_launcher_stores_steam_SteamNative_nativeSignIn(
    mut env: JNIEnv,
    _class: JClass,
    login: JByteArray,
    ca_bundle_path: JString,
) -> jstring {
    let login = SavedLogin::from_lines(&bytes(&mut env, &login));
    let ca = jstring_to_string(&mut env, &ca_bundle_path);
    let value = guarded(|| {
        let Some(login) = login else {
            return error("no_saved_login");
        };
        match session::sign_in(&login, &ca) {
            Ok(live) => {
                json!({"ok": true, "account": live.account, "steamId": live.steam_id.to_string()})
            }
            Err(err) => error(err),
        }
    });
    answer(&mut env, value)
}

fn attempt(result: Result<Value, String>) -> Value {
    match result {
        Ok(mut value) => {
            value["ok"] = Value::Bool(true);
            value
        }
        Err(err) => {
            crate::steam::log(&format!("sign-in: {err}"));
            error(err)
        }
    }
}

#[no_mangle]
pub extern "system" fn Java_com_droiddeck_launcher_stores_steam_SteamNative_nativeAuthQr(
    mut env: JNIEnv,
    _class: JClass,
    device: JString,
    ca_bundle_path: JString,
) -> jstring {
    let device = jstring_to_string(&mut env, &device);
    let ca = jstring_to_string(&mut env, &ca_bundle_path);
    let value = guarded(|| attempt(auth::begin_qr(&device, &ca)));
    answer(&mut env, value)
}

#[no_mangle]
pub extern "system" fn Java_com_droiddeck_launcher_stores_steam_SteamNative_nativeAuthPassword(
    mut env: JNIEnv,
    _class: JClass,
    account: JString,
    password: JByteArray,
    device: JString,
    ca_bundle_path: JString,
) -> jstring {
    let account = jstring_to_string(&mut env, &account);
    let password = bytes(&mut env, &password);
    let device = jstring_to_string(&mut env, &device);
    let ca = jstring_to_string(&mut env, &ca_bundle_path);
    let value = guarded(|| attempt(auth::begin_password(&account, password, &device, &ca)));
    answer(&mut env, value)
}

#[no_mangle]
pub extern "system" fn Java_com_droiddeck_launcher_stores_steam_SteamNative_nativeAuthCode(
    mut env: JNIEnv,
    _class: JClass,
    code: JString,
    kind: JString,
) -> jstring {
    let code = jstring_to_string(&mut env, &code);
    let kind = jstring_to_string(&mut env, &kind);
    let value = guarded(|| attempt(auth::send_code(&code, &kind).map(|()| json!({}))));
    answer(&mut env, value)
}

#[no_mangle]
pub extern "system" fn Java_com_droiddeck_launcher_stores_steam_SteamNative_nativeAuthPoll(
    mut env: JNIEnv,
    _class: JClass,
) -> jstring {
    let value = guarded(|| {
        attempt(auth::poll().map(|progress| match progress {
            auth::Progress::SignedIn => json!({"done": true}),
            auth::Progress::Waiting { url, scanned } => json!({"done": false, "url": url, "scanned": scanned}),
        }))
    });
    answer(&mut env, value)
}

#[no_mangle]
pub extern "system" fn Java_com_droiddeck_launcher_stores_steam_SteamNative_nativeAuthLogin(
    mut env: JNIEnv,
    _class: JClass,
) -> jbyteArray {
    let login = catch_unwind(auth::take_login).ok().flatten();
    lines(&mut env, login)
}

#[no_mangle]
pub extern "system" fn Java_com_droiddeck_launcher_stores_steam_SteamNative_nativeAuthCancel(
    _env: JNIEnv,
    _class: JClass,
) {
    let _ = catch_unwind(auth::cancel);
}

/// How the game's Windows build is started.
#[no_mangle]
pub extern "system" fn Java_com_droiddeck_launcher_stores_steam_SteamNative_nativeLaunchOptions(
    mut env: JNIEnv,
    _class: JClass,
    app_id: jint,
) -> jstring {
    let value = guarded(|| {
        let Some(live) = session::current() else {
            return error("not_signed_in");
        };
        match live.app_info(app_id as u32) {
            Some(info) => json!({"ok": true, "options": launch::options(plan::appinfo_root(&info))}),
            None => error("appinfo unavailable"),
        }
    });
    answer(&mut env, value)
}

/// The newest public build of each app, to tell which installed games have an update.
#[no_mangle]
pub extern "system" fn Java_com_droiddeck_launcher_stores_steam_SteamNative_nativeBuilds(
    mut env: JNIEnv,
    _class: JClass,
    app_ids_json: JString,
) -> jstring {
    let text = jstring_to_string(&mut env, &app_ids_json);
    let value = guarded(|| {
        let Some(live) = session::current() else {
            return error("not_signed_in");
        };
        let apps: Vec<u32> = serde_json::from_str(&text).unwrap_or_default();
        match live.app_infos(&apps) {
            Some(infos) => {
                let builds: serde_json::Map<String, Value> =
                    infos.iter().map(|(app, info)| (app.to_string(), json!(plan::public_build_id(info).to_string()))).collect();
                json!({"ok": true, "builds": builds})
            }
            None => error("appinfo unavailable"),
        }
    });
    answer(&mut env, value)
}

/// Brings a game's saves and Steam's cloud together, before the game opens or once it closed.
#[no_mangle]
pub extern "system" fn Java_com_droiddeck_launcher_stores_steam_SteamNative_nativeCloud(
    mut env: JNIEnv,
    _class: JClass,
    app_id: jint,
    request_json: JString,
) -> jstring {
    let text = jstring_to_string(&mut env, &request_json);
    let value = guarded(|| {
        let Some(live) = session::current() else {
            return error("not_signed_in");
        };
        let Some((request, machine, client)) = cloud_request(&text, live.steam_id) else {
            return error("bad_request");
        };
        let service = CloudService { app: app_id as u32, build: request.build.parse().unwrap_or(0), client, machine, session: live };
        cloud::sync(&service, &request).unwrap_or_else(error)
    });
    answer(&mut env, value)
}

fn cloud_request(text: &str, steam_id: u64) -> Option<(cloud::Request, String, u64)> {
    let asked = serde_json::from_str::<Value>(text).ok()?;
    let text = |key: &str| asked[key].as_str().map(str::to_string);
    if text("steamId")?.parse::<u64>().ok()? != steam_id {
        return None;
    }
    let request = cloud::Request {
        phase: match asked["phase"].as_str()? {
            "opening" => cloud::Phase::Opening,
            "closed" => cloud::Phase::Closed,
            _ => return None,
        },
        choice: match asked["choice"].as_str()? {
            "ask" => cloud::Choice::Ask,
            "local" => cloud::Choice::Local,
            "cloud" => cloud::Choice::Cloud,
            _ => return None,
        },
        ignore_pending: asked["ignorePending"].as_bool()?,
        build: text("build")?,
        account: steam_id as u32,
        steam_id,
        roots: asked["roots"].as_object()?.iter().filter_map(|(name, path)| Some((name.clone(), PathBuf::from(path.as_str()?)))).collect(),
        state: text("state")?.into(),
        backups: text("backups")?.into(),
    };
    Some((request, text("machine")?, text("client")?.parse().ok()?))
}

/// Whether the connection is still logged on: Steam may have closed it since the sign-in.
#[no_mangle]
pub extern "system" fn Java_com_droiddeck_launcher_stores_steam_SteamNative_nativeSignedIn(
    _env: JNIEnv,
    _class: JClass,
) -> jboolean {
    let live = catch_unwind(|| session::current().is_some()).unwrap_or(false);
    if live { JNI_TRUE } else { JNI_FALSE }
}

/// The friends, the account's status and its wallet; waits up to `wait_ms` for news since a version.
#[no_mangle]
pub extern "system" fn Java_com_droiddeck_launcher_stores_steam_SteamNative_nativePeople(
    mut env: JNIEnv,
    _class: JClass,
    since: jlong,
    wait_ms: jint,
) -> jstring {
    let value = guarded(|| match session::current() {
        Some(live) => live.people(since.max(0) as u64, Duration::from_millis(wait_ms.max(0) as u64)),
        None => error("not_signed_in"),
    });
    answer(&mut env, value)
}

#[no_mangle]
pub extern "system" fn Java_com_droiddeck_launcher_stores_steam_SteamNative_nativeShowAs(
    _env: JNIEnv,
    _class: JClass,
    state: jint,
) -> jboolean {
    let sent = catch_unwind(|| session::current().is_some_and(|live| live.show_as(state.max(0) as u32))).unwrap_or(false);
    if sent { JNI_TRUE } else { JNI_FALSE }
}

#[no_mangle]
pub extern "system" fn Java_com_droiddeck_launcher_stores_steam_SteamNative_nativePlayed(
    mut env: JNIEnv,
    _class: JClass,
    recent: jint,
) -> jstring {
    let value = guarded(|| match session::current() {
        Some(live) => live.played(recent.max(0) as usize).unwrap_or_else(error),
        None => error("not_signed_in"),
    });
    answer(&mut env, value)
}

/// The session token of Steam's pages. The answer is a secret: it is only for the cookies of those pages.
#[no_mangle]
pub extern "system" fn Java_com_droiddeck_launcher_stores_steam_SteamNative_nativeWebToken(
    mut env: JNIEnv,
    _class: JClass,
    login: JByteArray,
) -> jstring {
    let login = SavedLogin::from_lines(&bytes(&mut env, &login));
    let value = guarded(|| match (session::current(), login) {
        (Some(live), Some(login)) => match live.web_token(&login.token) {
            Ok(token) => json!({"ok": true, "token": token}),
            Err(err) => error(err),
        },
        _ => error("not_signed_in"),
    });
    answer(&mut env, value)
}

#[no_mangle]
pub extern "system" fn Java_com_droiddeck_launcher_stores_steam_SteamNative_nativeSignOut(
    _env: JNIEnv,
    _class: JClass,
) {
    let _ = catch_unwind(session::sign_out);
}

#[no_mangle]
pub extern "system" fn Java_com_droiddeck_launcher_stores_steam_SteamNative_nativeLibrary(
    mut env: JNIEnv,
    _class: JClass,
) -> jstring {
    let value = guarded(|| {
        let Some(live) = session::current() else {
            return error("not_signed_in");
        };
        match live.games() {
            Ok(games) => crate::steam::library::games_json(&games),
            Err(err) => error(err),
        }
    });
    answer(&mut env, value)
}

#[no_mangle]
pub extern "system" fn Java_com_droiddeck_launcher_stores_steam_SteamNative_nativePlan(
    mut env: JNIEnv,
    _class: JClass,
    app_id: jint,
    language: JString,
) -> jstring {
    let language = jstring_to_string(&mut env, &language);
    let value = guarded(|| {
        let Some(live) = session::current() else {
            return error("not_signed_in");
        };
        if app_id <= 0 {
            return error("bad app id");
        }
        match install::build_plan(&live, app_id as u32, &language, false) {
            Ok(plan) => plan.to_json(),
            Err(err) => error(err),
        }
    });
    answer(&mut env, value)
}

/// The plan of an export (another OS's build or another branch), with the app's branches so the caller can pick one.
#[no_mangle]
pub extern "system" fn Java_com_droiddeck_launcher_stores_steam_SteamNative_nativePlanFor(
    mut env: JNIEnv,
    _class: JClass,
    app_id: jint,
    language: JString,
    os: JString,
    branch: JString,
) -> jstring {
    let language = jstring_to_string(&mut env, &language);
    let os = jstring_to_string(&mut env, &os);
    let branch = jstring_to_string(&mut env, &branch);
    let value = guarded(|| {
        let Some(live) = session::current() else {
            return error("not_signed_in");
        };
        if app_id <= 0 {
            return error("bad app id");
        }
        let branches = live
            .app_info(app_id as u32)
            .map(|info| crate::steam::plan::branches_for(crate::steam::plan::appinfo_root(&info), Some(if os.is_empty() { "windows" } else { os.as_str() })))
            .unwrap_or_default();
        let mut value = match install::build_plan_for(&live, app_id as u32, &language, &os, &branch, false) {
            Ok(plan) => plan.to_json(),
            Err(err) => error(err),
        };
        value["branches"] = Value::Array(branches);
        value["os"] = Value::String(os.clone());
        value["branch"] = Value::String(if branch.is_empty() { "public".into() } else { branch.clone() });
        value
    });
    answer(&mut env, value)
}

/// Downloads an owned app's depots for `os` and `branch` into `target_dir` (see `export.rs`).
#[no_mangle]
#[allow(clippy::too_many_arguments)]
pub extern "system" fn Java_com_droiddeck_launcher_stores_steam_SteamNative_nativeExport(
    mut env: JNIEnv,
    _class: JClass,
    app_id: jint,
    language: JString,
    os: JString,
    branch: JString,
    target_dir: JString,
    journal_dir: JString,
    ca_bundle_path: JString,
    max_workers: jint,
    process_workers: jint,
    listener: JObject,
) -> jlong {
    if listener.is_null() || app_id <= 0 {
        crate::steam::log("nativeExport: null listener or bad app id");
        return 0;
    }
    let Ok(vm) = env.get_java_vm() else {
        return 0;
    };
    let Ok(listener) = env.new_global_ref(&listener) else {
        return 0;
    };
    let request = crate::steam::export::ExportRequest {
        app_id: app_id as u32,
        language: jstring_to_string(&mut env, &language),
        os: jstring_to_string(&mut env, &os),
        branch: jstring_to_string(&mut env, &branch),
        target_dir: PathBuf::from(jstring_to_string(&mut env, &target_dir)),
        journal_dir: PathBuf::from(jstring_to_string(&mut env, &journal_dir)),
        ca_bundle_path: jstring_to_string(&mut env, &ca_bundle_path),
        max_workers: max_workers.max(0) as usize,
        process_workers: process_workers.max(0) as usize,
    };
    if request.target_dir.as_os_str().is_empty() || request.journal_dir.as_os_str().is_empty() {
        crate::steam::log("nativeExport: empty path argument");
        return 0;
    }
    let cancel = Arc::new(AtomicBool::new(false));
    let handle = SteamRunHandle { cancel: Arc::clone(&cancel) };
    let spawned = thread::Builder::new()
        .name("steam-export".to_string())
        .spawn(move || {
            crate::priority::background();
            let events = JniEvents { vm, listener };
            let result = if !claim(request.app_id) {
                error("already_running")
            } else {
                let result = guarded(|| match session::current() {
                    Some(live) => crate::steam::export::run(&live, &request, &cancel, &events),
                    None => error("not_signed_in"),
                });
                release_claim(request.app_id);
                result
            };
            crate::steam::log(&format!("export app={} result={result}", request.app_id));
            events.complete(&result);
        });
    if spawned.is_err() {
        return 0;
    }
    Box::into_raw(Box::new(handle)) as jlong
}

pub struct SteamRunHandle {
    pub cancel: Arc<AtomicBool>,
}

struct JniEvents {
    vm: JavaVM,
    listener: GlobalRef,
}

impl JniEvents {
    fn with_env(&self, f: impl FnOnce(&mut JNIEnv)) {
        let Ok(mut env) = self.vm.attach_current_thread_as_daemon() else {
            return;
        };
        f(&mut env);
        if env.exception_check().unwrap_or(false) {
            let _ = env.exception_clear();
        }
    }

    fn complete(&self, result: &Value) {
        let ok = result.get("ok").and_then(Value::as_bool).unwrap_or(false);
        let text = result.to_string();
        self.with_env(|env| {
            let Ok(text) = env.new_string(&text) else {
                return;
            };
            let text = JObject::from(text);
            let _ = env.call_method(
                self.listener.as_obj(),
                "onComplete",
                "(ZLjava/lang/String;)V",
                &[
                    JValue::Bool(if ok { JNI_TRUE } else { JNI_FALSE }),
                    JValue::Object(&text),
                ],
            );
            let _ = env.delete_local_ref(text);
        });
    }
}

impl Events for JniEvents {
    fn progress(&self, done: u64, total: u64, phase: &str) {
        self.with_env(|env| {
            let Ok(phase) = env.new_string(phase) else {
                return;
            };
            let phase = JObject::from(phase);
            let _ = env.call_method(
                self.listener.as_obj(),
                "onProgress",
                "(JJLjava/lang/String;)V",
                &[
                    JValue::Long(done as jlong),
                    JValue::Long(total as jlong),
                    JValue::Object(&phase),
                ],
            );
            let _ = env.delete_local_ref(phase);
        });
    }
}

fn claim(app_id: u32) -> bool {
    let mut guard = RUNNING.lock().expect("running poisoned");
    guard.get_or_insert_with(HashSet::new).insert(app_id)
}

fn release_claim(app_id: u32) {
    if let Some(set) = RUNNING.lock().expect("running poisoned").as_mut() {
        set.remove(&app_id);
    }
}

#[no_mangle]
#[allow(clippy::too_many_arguments)]
pub extern "system" fn Java_com_droiddeck_launcher_stores_steam_SteamNative_nativeStart(
    mut env: JNIEnv,
    _class: JClass,
    app_id: jint,
    language: JString,
    steam_root: JString,
    game_library_host: JString,
    game_library_guest: JString,
    library_roots_json: JString,
    journal_dir: JString,
    ca_bundle_path: JString,
    max_workers: jint,
    process_workers: jint,
    listener: JObject,
) -> jlong {
    if listener.is_null() || app_id <= 0 {
        crate::steam::log("nativeStart: null listener or bad app id");
        return 0;
    }
    let Ok(vm) = env.get_java_vm() else {
        return 0;
    };
    let Ok(listener) = env.new_global_ref(&listener) else {
        return 0;
    };
    let game_library = LibraryRoot {
        host: PathBuf::from(jstring_to_string(&mut env, &game_library_host)),
        guest: jstring_to_string(&mut env, &game_library_guest),
    };
    let libraries = parse_library_roots(&jstring_to_string(&mut env, &library_roots_json));
    let request = StartRequest {
        app_id: app_id as u32,
        language: jstring_to_string(&mut env, &language),
        steam_root: PathBuf::from(jstring_to_string(&mut env, &steam_root)),
        libraries: libraries_with(&game_library, libraries),
        game_library,
        journal_dir: PathBuf::from(jstring_to_string(&mut env, &journal_dir)),
        ca_bundle_path: jstring_to_string(&mut env, &ca_bundle_path),
        max_workers: max_workers.max(0) as usize,
        process_workers: process_workers.max(0) as usize,
    };
    if request.steam_root.as_os_str().is_empty()
        || request.game_library.host.as_os_str().is_empty()
        || request.game_library.guest.is_empty()
        || request.journal_dir.as_os_str().is_empty()
    {
        crate::steam::log("nativeStart: empty path argument");
        return 0;
    }
    let cancel = Arc::new(AtomicBool::new(false));
    let handle = SteamRunHandle {
        cancel: Arc::clone(&cancel),
    };
    let spawned = thread::Builder::new()
        .name("steam-dl".to_string())
        .spawn(move || {
            crate::priority::background();
            let events = JniEvents { vm, listener };
            let result = if !claim(request.app_id) {
                error("already_running")
            } else {
                let result = guarded(|| match session::current() {
                    Some(live) => install::run(&live, &request, &cancel, &events),
                    None => error("not_signed_in"),
                });
                release_claim(request.app_id);
                result
            };
            crate::steam::log(&format!("run app={} result={result}", request.app_id));
            events.complete(&result);
        });
    if spawned.is_err() {
        crate::steam::log("nativeStart: worker thread spawn failed");
        return 0;
    }
    Box::into_raw(Box::new(handle)) as jlong
}

#[no_mangle]
pub extern "system" fn Java_com_droiddeck_launcher_stores_steam_SteamNative_nativeCancel(
    _env: JNIEnv,
    _class: JClass,
    handle: jlong,
) {
    let ptr = handle as *const SteamRunHandle;
    if let Some(run) = unsafe { ptr.as_ref() } {
        run.cancel.store(true, Ordering::Relaxed);
    }
}

#[no_mangle]
pub extern "system" fn Java_com_droiddeck_launcher_stores_steam_SteamNative_nativeRelease(
    _env: JNIEnv,
    _class: JClass,
    handle: jlong,
) {
    let ptr = handle as *mut SteamRunHandle;
    if !ptr.is_null() {
        unsafe { drop(Box::from_raw(ptr)) };
    }
}

/// The file list of a shared depot for uninstall: the client's `depotcache` copy of the manifest
/// (it stores decrypted file names), else the manifest from the CDN through the live session.
fn shared_depot_files(
    steam_root: &Path,
    from_app: u32,
    depot_id: u32,
    manifest_id: u64,
) -> Option<Vec<String>> {
    let cached = steam_root
        .join("depotcache")
        .join(format!("{depot_id}_{manifest_id}.manifest"));
    if let Some(mut manifest) = std::fs::read(&cached)
        .ok()
        .and_then(|raw| crate::steam::content_manifest::ContentManifest::parse(&raw))
    {
        if !manifest.metadata.filenames_encrypted && manifest.decrypt_filenames(&[]) {
            return Some(register::manifest_file_list(&manifest));
        }
    }
    let live = session::current()?;
    let servers = live.cdn_servers()?;
    let ca = live.ca_bundle_path.clone();
    let prepared = crate::steam::depot_downloader::prepare_depot(
        &live,
        &servers,
        None,
        &ca,
        from_app,
        depot_id,
        manifest_id,
        &AtomicBool::new(false),
    )
    .ok()?;
    Some(register::manifest_file_list(&prepared.manifest))
}

#[no_mangle]
pub extern "system" fn Java_com_droiddeck_launcher_stores_steam_SteamNative_nativeUninstall(
    mut env: JNIEnv,
    _class: JClass,
    app_id: jint,
    steam_root: JString,
    game_library_host: JString,
    game_library_guest: JString,
    library_roots_json: JString,
) -> jstring {
    let steam_root = PathBuf::from(jstring_to_string(&mut env, &steam_root));
    let game_library = LibraryRoot {
        host: PathBuf::from(jstring_to_string(&mut env, &game_library_host)),
        guest: jstring_to_string(&mut env, &game_library_guest),
    };
    let libraries = libraries_with(
        &game_library,
        parse_library_roots(&jstring_to_string(&mut env, &library_roots_json)),
    );
    let value = guarded(|| {
        if app_id <= 0 || steam_root.as_os_str().is_empty() {
            return error("bad arguments");
        }
        let root = steam_root.clone();
        let files = move |from_app: u32, depot: u32, manifest: u64| {
            shared_depot_files(&root, from_app, depot, manifest)
        };
        match register::uninstall(
            app_id as u32,
            &steam_root,
            &game_library,
            &libraries,
            &files,
        ) {
            Ok(report) => json!({
                "ok": true,
                "removedShared": report.removed_shared,
                "keptShared": report.kept_shared,
            }),
            Err(err) => error(err),
        }
    });
    answer(&mut env, value)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn parses_library_roots_and_keeps_the_game_library() {
        let libs = parse_library_roots(
            r#"[{"host":"/data/Steam","guest":"/root/.local/share/Steam"},{"host":"","guest":"x"},{"guest":"y"}]"#,
        );
        assert_eq!(libs.len(), 1);
        let game = LibraryRoot {
            host: "/sd/steam".into(),
            guest: "/mnt/droiddeck-sd".into(),
        };
        let all = libraries_with(&game, libs);
        assert_eq!(all[0], game);
        assert_eq!(all.len(), 2);
        assert_eq!(
            parse_string_array(r#"["/a", "", 3, "/b"]"#),
            vec![PathBuf::from("/a"), PathBuf::from("/b")]
        );
        assert!(parse_library_roots("not json").is_empty());
    }
}
