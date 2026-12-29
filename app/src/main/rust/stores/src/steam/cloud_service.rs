//! Steam's side of [`crate::steam::cloud`]: the `Cloud` service of a signed-in session.

use crate::steam::cloud::{for_windows, unpack, Listing, Outgoing, Remote, Service};
use crate::steam::crypto::sha1;
use crate::steam::http;
use crate::steam::pb::ccloud::{self as pb, Block, Changelist, Pending};
use crate::steam::session::Session;
use crate::steam::vdf::KVNode;
use std::sync::atomic::{AtomicUsize, Ordering};
use std::sync::{Arc, Mutex};
use std::time::Duration;

const TRANSFER: Duration = Duration::from_secs(120);
/// A save can be dozens of small files, and each one takes two round trips.
const AT_ONCE: usize = 8;
const UNREADABLE: &str = "unreadable answer";

/// What Steam calls a device that never told it a name.
const NAMELESS: &str = "<unknown>";

pub struct CloudService {
    pub session: Arc<Session>,
    pub app: u32,
    pub build: u64,
    /// This installation, so Steam can tell its own unfinished work from another device's.
    pub client: u64,
    pub machine: String,
}

/// The whole name of a listed file: Steam sends the folders apart.
fn whole(prefix: &str, name: &str) -> String {
    let joint = if prefix.is_empty() || prefix.ends_with(['/', '%']) { "" } else { "/" };
    format!("{prefix}{joint}{name}")
}

pub fn listing(list: Changelist) -> Result<Listing, String> {
    let mut files = Vec::new();
    for file in list.files {
        if file.persist != 0 || !for_windows(file.platforms) {
            continue;
        }
        let prefix = match list.prefixes.get(file.prefix as usize) {
            Some(prefix) => prefix.as_str(),
            None if list.prefixes.is_empty() => "",
            None => return Err(UNREADABLE.into()),
        };
        files.push(Remote {
            name: whole(prefix, &file.name),
            sha: file.sha.try_into().map_err(|_| UNREADABLE)?,
            time: file.time,
            size: file.size.into(),
            machine: list.machines.get(file.machine as usize).filter(|name| *name != NAMELESS).cloned().unwrap_or_default(),
        });
    }
    Ok(Listing { change: list.change, files })
}

/// What `work` makes of each item, several at once. The first failure stops the ones that have not begun.
fn in_order<T: Sync, R: Send>(items: &[T], at_once: usize, work: impl Fn(&T) -> Result<R, String> + Sync) -> Result<Vec<R>, String> {
    let (next, done) = (AtomicUsize::new(0), Mutex::new(Vec::with_capacity(items.len())));
    let failure = Mutex::new(None);
    std::thread::scope(|scope| {
        for _ in 0..at_once.min(items.len()) {
            scope.spawn(|| loop {
                let i = next.fetch_add(1, Ordering::Relaxed);
                let Some(item) = items.get(i) else { return };
                match work(item) {
                    Ok(made) => done.lock().expect("a worker panicked").push((i, made)),
                    Err(e) => {
                        next.store(items.len(), Ordering::Relaxed);
                        failure.lock().expect("a worker panicked").get_or_insert(e);
                    }
                }
            });
        }
    });
    if let Some(e) = failure.into_inner().expect("a worker panicked") {
        return Err(e);
    }
    let mut done = done.into_inner().expect("a worker panicked");
    done.sort_unstable_by_key(|(i, _)| *i);
    Ok(done.into_iter().map(|(_, made)| made).collect())
}

impl CloudService {
    fn send(&self, block: &Block, file: &[u8]) -> Result<(), String> {
        let method = match block.method {
            3 => "POST",
            4 => "PUT",
            other => return Err(format!("upload method {other}")),
        };
        let body = if block.body.is_empty() {
            let start = usize::try_from(block.offset).map_err(|_| UNREADABLE)?;
            let end = if block.length == 0 { file.len() } else { start.saturating_add(block.length as usize) };
            file.get(start..end).ok_or(UNREADABLE)?.to_vec()
        } else {
            block.body.clone()
        };
        let answer = http::send(method, &block.to.url(), &block.to.headers, body, TRANSFER, &self.session.ca_bundle_path)?;
        if !(200..300).contains(&answer.status) {
            return Err(format!("upload: http {}", answer.status));
        }
        Ok(())
    }

    fn upload_one(&self, file: &Outgoing, batch: u64) -> Result<(), String> {
        let bytes = std::fs::read(&file.path).map_err(|e| format!("disk: {e}"))?;
        if sha1(&bytes) != file.sha {
            return Err("disk: the save changed while it was read".into());
        }
        let size = u32::try_from(bytes.len()).map_err(|_| "a save is too large for the cloud")?;
        let answer = match self.session.call(
            "Cloud.ClientBeginFileUpload#1",
            pb::begin_upload_request(self.app, &file.name, &file.sha, size, file.time, batch),
        ) {
            // The cloud has these very bytes already, from another name or an upload that was cut short.
            Err(e) if e.ends_with("DuplicateRequest") => return Ok(()),
            answer => answer?,
        };
        let upload = pb::Upload::parse(&answer).ok_or(UNREADABLE)?;
        if upload.encrypt {
            return Err("the cloud asks for an encrypted file".into());
        }
        let sent = upload.blocks.iter().try_for_each(|block| self.send(block, &bytes));
        let committed = self.session.call("Cloud.ClientCommitFileUpload#1", pb::commit_request(self.app, &file.name, &file.sha, sent.is_ok()));
        sent?;
        if !pb::committed(&committed?).ok_or(UNREADABLE)? {
            return Err("the cloud did not keep the file".into());
        }
        Ok(())
    }
}

impl Service for CloudService {
    fn appinfo(&self) -> Result<KVNode, String> {
        let info = self.session.app_info(self.app).ok_or("appinfo unavailable")?;
        Ok(crate::steam::plan::appinfo_root(&info).clone())
    }

    fn list(&self) -> Result<Listing, String> {
        let answer = self.session.call("Cloud.GetAppFileChangelist#1", pb::changelist_request(self.app))?;
        listing(Changelist::parse(&answer).ok_or(UNREADABLE)?)
    }

    fn download(&self, file: &Remote) -> Result<Vec<u8>, String> {
        let answer = self.session.call("Cloud.ClientFileDownload#1", pb::download_request(self.app, &file.name))?;
        let from = pb::Download::parse(&answer).ok_or(UNREADABLE)?;
        if from.encrypted {
            return Err("the cloud file is encrypted".into());
        }
        if file.size == 0 {
            return unpack(Vec::new(), &file.sha);
        }
        let got = http::send("GET", &from.from.url(), &from.from.headers, Vec::new(), TRANSFER, &self.session.ca_bundle_path)?;
        if got.status != 200 {
            return Err(format!("download: http {}", got.status));
        }
        unpack(got.body, &file.sha)
    }

    fn download_all(&self, files: &[&Remote]) -> Result<Vec<Vec<u8>>, String> {
        in_order(files, AT_ONCE, |file| self.download(file))
    }

    fn upload(&self, files: &[Outgoing], delete: &[String]) -> Result<u64, String> {
        let names: Vec<&str> = files.iter().map(|f| f.name.as_str()).collect();
        let delete: Vec<&str> = delete.iter().map(String::as_str).collect();
        let answer = self.session.call(
            "Cloud.BeginAppUploadBatch#1",
            pb::begin_batch_request(self.app, &self.machine, &names, &delete, self.client, self.build),
        )?;
        let (batch, change) = pb::begin_batch_response(&answer).ok_or(UNREADABLE)?;
        let sent = files.iter().try_for_each(|file| self.upload_one(file, batch));
        // 1 is OK and 2 a failure: Steam then forgets the whole batch.
        let result = if sent.is_ok() { 1 } else { 2 };
        let completed = self.session.call("Cloud.CompleteAppUploadBatchBlocking#1", pb::complete_batch_request(self.app, batch, result));
        sent?;
        completed.map(|_| change)
    }

    fn opening(&self, ignore_pending: bool) -> Result<Vec<Pending>, String> {
        let request = pb::launch_request(self.app, self.client, &self.machine, ignore_pending);
        // A notice for the player's other devices; the game opens without it as well.
        let Ok(answer) = self.session.call("Cloud.SignalAppLaunchIntent#1", request) else {
            return Ok(Vec::new());
        };
        let mut pending = pb::launch_response(&answer).unwrap_or_default();
        pending.retain(|p| p.client != self.client);
        Ok(pending)
    }

    fn closed(&self, uploaded: bool, needed: bool) {
        self.session.notify("Cloud.SignalAppExitSyncDone#1", pb::exit_notice(self.app, self.client, uploaded, needed));
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::steam::pb::ccloud::FileInfo;

    #[test]
    fn names_are_put_together_and_what_is_not_kept_is_left_out() {
        let file = |name: &str, prefix, persist, platforms| FileInfo {
            name: name.into(), sha: vec![1; 20], prefix, persist, platforms, ..Default::default()
        };
        let list = listing(Changelist {
            change: 9,
            files: vec![
                file("Profile1.sav", 0, 0, u32::MAX), FileInfo { machine: 1, ..file("save.dat", 1, 0, 1) }, file("a/b.sav", 2, 0, 0),
                file("gone.sav", 0, 2, u32::MAX), file("mac.sav", 0, 0, 2),
            ],
            prefixes: vec!["%WinSavedGames%Hades II".into(), "%GameInstall%".into(), "%WinMyDocuments%My Game/".into()],
            machines: vec!["PC".into(), "<unknown>".into()],
        })
        .unwrap();
        let names: Vec<&str> = list.files.iter().map(|f| f.name.as_str()).collect();
        assert_eq!(names, ["%WinSavedGames%Hades II/Profile1.sav", "%GameInstall%save.dat", "%WinMyDocuments%My Game/a/b.sav"]);
        assert_eq!((list.files[0].machine.as_str(), list.files[1].machine.as_str()), ("PC", ""));
    }

    #[test]
    fn several_at_once_keep_their_order_and_one_failure_is_enough() {
        let items: Vec<u32> = (0..100).collect();
        let slow = |i: &u32| {
            std::thread::sleep(Duration::from_micros(u64::from(100 - *i)));
            Ok(i * 2)
        };
        assert_eq!(in_order(&items, 8, slow).unwrap(), items.iter().map(|i| i * 2).collect::<Vec<_>>());
        assert_eq!(in_order(&items, 8, |i| if *i == 5 { Err("lost".into()) } else { Ok(*i) }), Err("lost".to_string()));
        assert_eq!(in_order(&[] as &[u32], 8, slow).unwrap(), Vec::<u32>::new());
    }

    #[test]
    fn a_listing_that_names_no_folder_is_refused_rather_than_guessed() {
        let file = FileInfo { name: "a".into(), sha: vec![1; 20], prefix: 3, ..Default::default() };
        assert!(listing(Changelist { files: vec![file.clone()], prefixes: vec!["%GameInstall%".into()], ..Default::default() }).is_err());
        assert_eq!(listing(Changelist { files: vec![file], ..Default::default() }).unwrap().files[0].name, "a");
    }
}
