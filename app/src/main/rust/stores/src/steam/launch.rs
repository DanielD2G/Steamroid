//! How a game's Windows build is started, out of its appinfo (`config/launch`).

use crate::steam::vdf::KVNode;
use serde_json::{json, Value};

fn text(node: &KVNode, key: &str) -> String {
    node.child(key).map(|n| n.as_string("")).unwrap_or_default()
}

/// Entries for another system, another architecture or a branch the player is not on do not count. The app only installs
/// the public branch, which some publishers name like any other.
/// 32-bit ones do only when the game has nothing else.
fn runs_here(entry: &KVNode, arch: &str) -> bool {
    let config = |key| entry.child("config").map(|c| text(c, key)).unwrap_or_default();
    let (systems, bits) = (config("oslist"), config("osarch"));
    let named = |list: &str, name: &str| list.is_empty() || list.split(',').any(|s| s.trim().eq_ignore_ascii_case(name));
    !text(entry, "executable").is_empty()
        && named(&systems, "windows")
        && named(&bits, arch)
        && named(&config("betakey"), "public")
}

/// The entries Steam would offer, its default first.
pub fn options(appinfo: &KVNode) -> Vec<Value> {
    let Some(launch) = appinfo.child("config").and_then(|c| c.child("launch")) else {
        return Vec::new();
    };
    let of = |arch: &str| launch.children.iter().filter(|e| runs_here(e, arch)).collect::<Vec<_>>();
    let mut entries = of("64");
    if entries.is_empty() {
        entries = of("32");
    }
    // Steam numbers them, and an entry of type "default" or "none" is the one behind the Play button.
    entries.sort_by_key(|e| {
        let kind = text(e, "type");
        let usual = kind.is_empty() || kind.eq_ignore_ascii_case("default") || kind.eq_ignore_ascii_case("none");
        (!usual, e.name.parse::<u32>().unwrap_or(u32::MAX))
    });
    entries
        .into_iter()
        .map(|e| {
            json!({
                "exe": text(e, "executable").replace('\\', "/").trim_start_matches("./").trim_start_matches('/'),
                "args": text(e, "arguments"),
                "description": text(e, "description"),
            })
        })
        .collect()
}

#[cfg(test)]
mod tests {
    use super::*;

    fn parse(text: &str) -> KVNode {
        crate::steam::vdf::parse_text(text.as_bytes()).unwrap()
    }

    #[test]
    fn the_play_button_comes_first_and_other_systems_are_left_out() {
        let info = parse(
            r#""appinfo" { "config" { "launch" {
                "0" { "executable" "server.exe" "type" "server" }
                "1" { "executable" "game.sh" "config" { "oslist" "linux" } }
                "2" { "executable" "Ship\\Game.exe" "arguments" "/c ../" "type" "default" "config" { "oslist" "windows" "osarch" "64" } }
                "3" { "executable" "old.exe" "config" { "osarch" "32" } }
                "4" { "executable" "beta.exe" "config" { "betakey" "next" } }
                "5" { "executable" "extra.exe" "type" "option1" "config" { "BetaKey" "public" } }
            } } }"#,
        );
        let options = options(&info);
        assert_eq!(options.len(), 3);
        assert_eq!(options[0], json!({"exe": "Ship/Game.exe", "args": "/c ../", "description": ""}));
        assert_eq!(options[1]["exe"], "server.exe");
        assert_eq!(options[2]["exe"], "extra.exe");
    }

    #[test]
    fn a_32_bit_game_still_has_its_entry() {
        let info = parse(r#""appinfo" { "config" { "launch" { "0" { "executable" "hl.exe" "config" { "osarch" "32" } } } } }"#);
        assert_eq!(options(&info)[0]["exe"], "hl.exe");
        assert!(options(&parse(r#""appinfo" { "config" { } }"#)).is_empty());
    }
}
