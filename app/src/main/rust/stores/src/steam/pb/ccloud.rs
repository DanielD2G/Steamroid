//! The messages of Steam's `Cloud` service, as far as a launcher needs them.

use crate::steam::proto_wire::{Reader, Writer};

/// Walks a message. `field` answers None for a value it cannot read and Some(false) for a field it does not know.
fn read<T: Default>(body: &[u8], mut field: impl FnMut(&mut T, i32, &mut Reader) -> Option<bool>) -> Option<T> {
    let mut reader = Reader::new(body);
    let mut message = T::default();
    while !reader.eof() {
        let Some(tag) = reader.next_tag() else {
            return reader.ok().then_some(message);
        };
        if !field(&mut message, tag.field_number, &mut reader)? && !reader.skip(tag.wire_type) {
            return None;
        }
    }
    Some(message)
}

fn write(fill: impl FnOnce(&mut Writer)) -> Vec<u8> {
    let mut out = Vec::new();
    fill(&mut Writer::new(&mut out));
    out
}

pub fn changelist_request(app: u32) -> Vec<u8> {
    // Change number 0 asks for the whole list.
    write(|w| w.uint32_field(1, app))
}

#[derive(Clone, Debug, Default, PartialEq)]
pub struct FileInfo {
    pub name: String,
    pub sha: Vec<u8>,
    pub time: u64,
    pub size: u32,
    /// 0 is kept, 1 forgotten (no longer in the cloud), 2 deleted.
    pub persist: u32,
    pub platforms: u32,
    pub prefix: u32,
    pub machine: u32,
}

#[derive(Clone, Debug, Default, PartialEq)]
pub struct Changelist {
    pub change: u64,
    pub files: Vec<FileInfo>,
    pub prefixes: Vec<String>,
    pub machines: Vec<String>,
}

impl Changelist {
    pub fn parse(body: &[u8]) -> Option<Self> {
        read(body, |m: &mut Self, field, r| {
            match field {
                1 => m.change = r.u64()?,
                2 => m.files.push(FileInfo::parse(r.bytes()?)?),
                4 => m.prefixes.push(r.string()?),
                5 => m.machines.push(r.string()?),
                _ => return Some(false),
            }
            Some(true)
        })
    }
}

impl FileInfo {
    fn parse(body: &[u8]) -> Option<Self> {
        let all = Self { platforms: u32::MAX, ..Self::default() };
        read(body, |m: &mut Option<Self>, field, r| {
            let m = m.get_or_insert_with(|| all.clone());
            match field {
                1 => m.name = r.string()?,
                2 => m.sha = r.bytes()?.to_vec(),
                3 => m.time = r.u64()?,
                4 => m.size = r.u32()?,
                5 => m.persist = r.u64()? as u32,
                6 => m.platforms = r.u64()? as u32,
                7 => m.prefix = r.u32()?,
                8 => m.machine = r.u32()?,
                _ => return Some(false),
            }
            Some(true)
        })?
    }
}

#[derive(Clone, Debug, Default, PartialEq)]
pub struct Transfer {
    pub host: String,
    pub path: String,
    pub https: bool,
    pub headers: Vec<(String, String)>,
}

impl Transfer {
    pub fn url(&self) -> String {
        format!("{}://{}{}", if self.https { "https" } else { "http" }, self.host, self.path)
    }

    fn header(&mut self, body: &[u8]) -> Option<()> {
        let pair = read(body, |m: &mut (String, String), field, r| {
            match field {
                1 => m.0 = r.string()?,
                2 => m.1 = r.string()?,
                _ => return Some(false),
            }
            Some(true)
        })?;
        self.headers.push(pair);
        Some(())
    }
}

pub fn download_request(app: u32, name: &str) -> Vec<u8> {
    write(|w| {
        w.uint32_field(1, app);
        w.string_field(2, name);
        w.uint32_field(3, 1); // realm: the global one
    })
}

#[derive(Clone, Debug, Default, PartialEq)]
pub struct Download {
    /// As it travels; smaller than `raw_size` when it is packed.
    pub size: u32,
    pub raw_size: u32,
    pub sha: Vec<u8>,
    pub time: u64,
    pub deleted: bool,
    pub from: Transfer,
    pub encrypted: bool,
}

impl Download {
    pub fn parse(body: &[u8]) -> Option<Self> {
        read(body, |m: &mut Self, field, r| {
            match field {
                2 => m.size = r.u32()?,
                3 => m.raw_size = r.u32()?,
                4 => m.sha = r.bytes()?.to_vec(),
                5 => m.time = r.u64()?,
                6 => m.deleted = r.boolean()?,
                7 => m.from.host = r.string()?,
                8 => m.from.path = r.string()?,
                9 => m.from.https = r.boolean()?,
                10 => m.from.header(r.bytes()?)?,
                11 => m.encrypted = r.boolean()?,
                _ => return Some(false),
            }
            Some(true)
        })
    }
}

pub fn begin_batch_request(app: u32, machine: &str, upload: &[&str], delete: &[&str], client: u64, build: u64) -> Vec<u8> {
    write(|w| {
        w.uint32_field(1, app);
        w.string_field(2, machine);
        upload.iter().for_each(|name| w.string_field(3, name));
        delete.iter().for_each(|name| w.string_field(4, name));
        w.uint64_field(5, client);
        w.uint64_field(6, build);
    })
}

/// The batch and the change number it leads to.
pub fn begin_batch_response(body: &[u8]) -> Option<(u64, u64)> {
    read(body, |m: &mut (u64, u64), field, r| {
        match field {
            1 => m.0 = r.u64()?,
            4 => m.1 = r.u64()?,
            _ => return Some(false),
        }
        Some(true)
    })
}

pub fn begin_upload_request(app: u32, name: &str, sha: &[u8], size: u32, time: u64, batch: u64) -> Vec<u8> {
    write(|w| {
        w.uint32_field(1, app);
        w.uint32_field(2, size);
        w.uint32_field(3, size);
        w.bytes_field(4, sha);
        w.uint64_field(5, time);
        w.string_field(6, name);
        w.uint64_field(13, batch);
    })
}

#[derive(Clone, Debug, Default, PartialEq)]
pub struct Block {
    pub to: Transfer,
    /// 1 GET, 2 HEAD, 3 POST, 4 PUT, 5 DELETE.
    pub method: u32,
    pub offset: u64,
    pub length: u32,
    /// Sent instead of the file's bytes when there is any.
    pub body: Vec<u8>,
}

#[derive(Clone, Debug, Default, PartialEq)]
pub struct Upload {
    pub encrypt: bool,
    pub blocks: Vec<Block>,
}

impl Upload {
    pub fn parse(body: &[u8]) -> Option<Self> {
        read(body, |m: &mut Self, field, r| {
            match field {
                1 => m.encrypt = r.boolean()?,
                2 => m.blocks.push(read(r.bytes()?, |b: &mut Block, field, r| {
                    match field {
                        1 => b.to.host = r.string()?,
                        2 => b.to.path = r.string()?,
                        3 => b.to.https = r.boolean()?,
                        4 => b.method = r.u32()?,
                        5 => b.to.header(r.bytes()?)?,
                        6 => b.offset = r.u64()?,
                        7 => b.length = r.u32()?,
                        8 => b.body = r.bytes()?.to_vec(),
                        _ => return Some(false),
                    }
                    Some(true)
                })?),
                _ => return Some(false),
            }
            Some(true)
        })
    }
}

pub fn commit_request(app: u32, name: &str, sha: &[u8], arrived: bool) -> Vec<u8> {
    write(|w| {
        w.bool_field_force(1, arrived);
        w.uint32_field(2, app);
        w.bytes_field(3, sha);
        w.string_field(4, name);
    })
}

pub fn committed(body: &[u8]) -> Option<bool> {
    read(body, |m: &mut bool, field, r| {
        if field != 1 {
            return Some(false);
        }
        *m = r.boolean()?;
        Some(true)
    })
}

pub fn complete_batch_request(app: u32, batch: u64, result: u32) -> Vec<u8> {
    write(|w| {
        w.uint32_field(1, app);
        w.uint64_field(2, batch);
        w.uint32_field(3, result);
    })
}

pub fn launch_request(app: u32, client: u64, machine: &str, ignore_pending: bool) -> Vec<u8> {
    write(|w| {
        w.uint32_field(1, app);
        w.uint64_field(2, client);
        w.string_field(3, machine);
        w.bool_field(4, ignore_pending);
        w.int32_field(5, OS_WINDOWS);
    })
}

/// EOSType of Windows 10, the system the game believes it runs on.
const OS_WINDOWS: i32 = 16;

/// What another device of the account left undone for the game.
#[derive(Clone, Debug, Default, PartialEq)]
pub struct Pending {
    /// 1 it is playing, 2 it is uploading, 3 it has not uploaded, 4 it is asleep with the game open.
    pub operation: u32,
    pub machine: String,
    pub client: u64,
    pub time: u32,
}

pub fn launch_response(body: &[u8]) -> Option<Vec<Pending>> {
    read(body, |all: &mut Vec<Pending>, field, r| {
        if field != 1 {
            return Some(false);
        }
        all.push(read(r.bytes()?, |m: &mut Pending, field, r| {
            match field {
                1 => m.operation = r.u32()?,
                2 => m.machine = r.string()?,
                3 => m.client = r.u64()?,
                4 => m.time = r.u32()?,
                _ => return Some(false),
            }
            Some(true)
        })?);
        Some(true)
    })
}

pub fn exit_notice(app: u32, client: u64, uploaded: bool, needed: bool) -> Vec<u8> {
    write(|w| {
        w.uint32_field(1, app);
        w.uint64_field(2, client);
        w.bool_field(3, uploaded);
        w.bool_field(4, needed);
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn reads_a_changelist_with_fields_it_does_not_know() {
        let file = write(|w| {
            w.string_field(1, "Profile1.sav");
            w.bytes_field(2, &[7; 20]);
            w.uint64_field(3, 1_797_085_287);
            w.uint32_field(4, 437_347);
            w.uint64_field(6, u32::MAX as u64);
            w.uint32_field(7, 1);
            w.uint32_field(99, 5);
        });
        let list = Changelist::parse(&write(|w| {
            w.uint64_field(1, 53);
            w.submessage_field(2, &file);
            w.string_field(4, "%WinAppDataLocal%Other");
            w.string_field(4, "%WinSavedGames%Hades II");
            w.string_field(5, "PC");
        }))
        .unwrap();
        assert_eq!((list.change, list.files.len(), list.prefixes.len()), (53, 1, 2));
        let file = &list.files[0];
        assert_eq!((file.name.as_str(), file.size, file.persist, file.platforms, file.prefix), ("Profile1.sav", 437_347, 0, u32::MAX, 1));
    }

    #[test]
    fn a_cut_message_is_refused() {
        let body = write(|w| w.string_field(4, "%WinSavedGames%Hades II"));
        assert!(Changelist::parse(&body[..body.len() - 3]).is_none());
        assert!(launch_response(&write(|w| w.bytes_field(1, &[0x12, 9, b'x']))).is_none());
    }

    #[test]
    fn reads_where_a_file_goes_and_what_another_device_left() {
        let header = write(|w| {
            w.string_field(1, "x-ms-blob-type");
            w.string_field(2, "BlockBlob");
        });
        let block = write(|w| {
            w.string_field(1, "host.example");
            w.string_field(2, "/a?b=c");
            w.bool_field(3, true);
            w.uint32_field(4, 4);
            w.submessage_field(5, &header);
            w.uint32_field(7, 10);
        });
        let upload = Upload::parse(&write(|w| w.submessage_field(2, &block))).unwrap();
        assert_eq!(upload.blocks[0].to.url(), "https://host.example/a?b=c");
        assert_eq!(upload.blocks[0].to.headers, [("x-ms-blob-type".into(), "BlockBlob".into())]);
        assert_eq!((upload.blocks[0].method, upload.blocks[0].length), (4, 10));
        let pending = write(|w| {
            w.uint32_field(1, 3);
            w.string_field(2, "PC");
        });
        let pending = launch_response(&write(|w| w.submessage_field(1, &pending))).unwrap();
        assert_eq!((pending[0].operation, pending[0].machine.as_str()), (3, "PC"));
    }
}
