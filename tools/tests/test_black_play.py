import base64
import json
import os
from pathlib import Path
import shutil
import subprocess
import tempfile
import unittest

ROOT = Path(__file__).resolve().parents[2]

# Stands in for droiddeckctl: records each command and answers the way the app's provider does.
FAKE_CTL = r'''#!/usr/bin/env python3
import json, os, re, sys
fake = os.environ["FAKE"]
with open(fake + "/calls", "a") as f:
    f.write(json.dumps(sys.argv[1:]) + "\n")
if sys.argv[1] == "screenshot":
    open(sys.argv[2], "w").write("png")
    sys.exit()
script = sys.argv[3]
if "content read" in script:
    print("live line" if "/follow/" in script else "compat survey skipped X: y")
elif "content call" in script:
    if os.path.exists(fake + "/broken"):
        print(open(fake + "/broken").read())
        sys.exit(1)
    method = re.search(r"--method (\w+)", script)[1]
    print("Starting: Intent { }\nResult: Bundle[{json=" + json.dumps(json.load(open(fake + "/answers"))[method]) + "}]")
'''
FAKE_PUSH = r'''#!/bin/bash
echo "[\"push\", \"$1\", \"$2\"]" >> "$FAKE/calls"
[[ ! -f "$1/broken" ]] || exit 5
cat "$FAKE/push"
'''
FRAME = {"ok": True, "app": "2215430", "name": "Ghost", "log": "x.log", "start_ms": 1000, "frame_ms": 3500, "warm": True}


class PlayTest(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.dir = Path(temp.name)
        self.play = self.dir / "tools/black/play.sh"
        self.play.parent.mkdir(parents=True)
        for name in ("play.sh", "play.py", "patches.py"):
            shutil.copy(ROOT / "tools/black" / name, self.play.parent / name)
        for path, text in ((self.dir / "tools/droiddeckctl", FAKE_CTL), (self.play.parent / "push.sh", FAKE_PUSH)):
            path.write_text(text)
            path.chmod(0o755)
        (self.dir / "push").write_text("name=n2-cpu\nsent=none\nbuild_seconds=12\npush_seconds=1\n")
        self.answers = {"frame": FRAME, "stop": {"ok": True, "open": True, "name": "Ghost"},
                        "games": {"ok": True, "games": {"10": "Hollow Knight", "20": "Hollow Knight: Silksong", "30": "Celeste"}}}

    def run_play(self, *args, code=0):
        (self.dir / "answers").write_text(json.dumps(self.answers))
        (self.dir / "calls").write_text("")
        env = {k: v for k, v in os.environ.items() if k != "DROIDDECK_PACKAGE"}
        self.result = subprocess.run([str(self.play), *map(str, args)], text=True, capture_output=True, timeout=30,
                                     env={**env, "FAKE": str(self.dir)})
        self.assertEqual(code, self.result.returncode, self.result.stdout + self.result.stderr)
        self.calls = [json.loads(line) for line in (self.dir / "calls").read_text().splitlines()]
        self.scripts = [call[2] for call in self.calls if call[0] == "adb"]
        return self.result.stdout

    def requests(self):
        found = [s.split("--es request ")[1].split()[0] for s in self.scripts if "--es request " in s]
        return [json.loads(base64.b64decode(text)) for text in found]

    def test_a_name_opens_the_game_and_tells_the_time(self):
        out = self.run_play("ghost", "--time")
        [request] = self.requests()
        self.assertEqual("2215430", request["app"])
        self.assertIn("com.danielg.steamroid/com.droiddeck.launcher.quick.QuickLaunchActivity", self.scripts[0])
        self.assertIn("--method frame --arg " + request["id"], self.scripts[0])
        self.assertIn("first frame", self.result.stderr)
        self.assertIn("first_frame 2.5 s", out)
        self.assertIn("survey skipped", out)
        self.assertFalse([s for s in self.scripts if "force-stop" in s])

    def test_names_and_ids(self):
        for text, app in (("hades", "1145350"), ("Castlevania", "4231820"), ("77", "77"), ("celes", "30"), ("hollow knight", "10")):
            self.run_play(text)
            self.assertEqual(app, self.requests()[0]["app"])
        self.run_play("hollow", code=2)
        self.assertIn("several games", self.result.stderr)
        for text in ("0", "99999999999", "nothing;reboot"):
            self.run_play(text, code=2)
            self.assertEqual([], self.requests())

    def test_launch_options_reach_the_app_encoded(self):
        hostile = "a'; reboot; \"$(id)\" `id`"
        self.run_play("ghost", "--env", "BLACK_X=" + hostile, "--args", "-w " + hostile, "--strict", "--env", "BLACK_SURVEY=1")
        [request] = self.requests()
        self.assertEqual({"BLACK_X": hostile, "BLACK_SURVEY": "1", "BLACK_STEAM_GAPS": "0"}, request["env"])
        self.assertEqual("-w " + hostile, request["args"])
        self.assertFalse([s for s in self.scripts if "reboot" in s])

    def patch(self, name, **fields):
        folder = self.dir / "app/src/main/assets/patches"
        folder.mkdir(parents=True, exist_ok=True)
        (folder / (name + ".json")).write_text(json.dumps({
            "id": name, "version": 3, "name": {"en": name}, "about": {"en": ""}, "changes_image": False, "games": [],
            "env": {"BLACK_A": "1"}, "args": "", "results": [], **fields}))

    def test_a_launch_has_only_the_patches_it_asks_for(self):
        self.patch("one")
        self.patch("two", env={"BLACK_B": "2"}, args="-fast")
        self.run_play("ghost")
        self.assertNotIn("patches", self.requests()[0])
        self.run_play("ghost", "--patches", "two,one", "--env", "BLACK_A=9", "--args", "-w")
        request = self.requests()[0]
        self.assertEqual(request["patches"], ["two@3", "one@3"])
        self.assertEqual(request["env"], {"BLACK_A": "9", "BLACK_B": "2"})
        self.assertEqual(request["args"], "-fast -w")

    def test_all_leaves_out_what_fails_in_the_game_or_is_for_another(self):
        self.patch("one", results=[{"app": "2215430", "build": "5", "patch": 3, "result": "broken"}])
        self.patch("two", env={"BLACK_B": "2"})
        self.patch("three", games=["10"])
        self.run_play("ghost", "--patches", "all")
        self.assertEqual(self.requests()[0]["patches"], ["two@3"])

    def test_patches_that_clash_or_do_not_exist_launch_nothing(self):
        self.patch("one")
        self.patch("two")
        for text in ("one,two", "nope", ","):
            self.run_play("ghost", "--patches", text, code=2)
            self.assertEqual(self.requests(), [])

    def test_wrong_usage_touches_nothing(self):
        for args in ((), ("ghost", "--env", "PATH=/x"), ("ghost", "--env", "BLACK_X"), ("ghost", "--seconds", "0"),
                     ("ghost", "--stop"), ("ghost", "--black", "/no/such")):
            self.run_play(*args, code=2)
            self.assertEqual([], self.calls)

    def test_a_checkout_is_loaded_before_the_launch(self):
        checkout = self.dir / "Black"
        checkout.mkdir()
        answer = json.loads(self.run_play("ghost", "--black", checkout, "--json"))
        self.assertIn(["push", str(checkout), "--no-select"], self.calls)
        [launch] = self.requests()
        self.assertEqual(("2215430", "n2-cpu"), (launch["app"], launch["black"]))
        self.assertEqual((12, 1, 2.5), tuple(answer["steps"][k] for k in ("build", "push", "first_frame")))
        self.assertGreater(answer["steps"]["total"], 0)

    def test_a_checkout_uses_the_quick_build_unless_release_is_asked(self):
        checkout = self.dir / "Black"
        checkout.mkdir()
        push = self.play.parent / "push.sh"
        push.write_text(FAKE_PUSH.replace("#!/bin/bash\n", '#!/bin/bash\nprintf %s "$BLACK_FAST" > "$FAKE/fast"\n', 1))
        for options, fast in (((), "1"), (("--release",), "0")):
            self.run_play("ghost", "--black", checkout, *options)
            self.assertEqual(fast, (self.dir / "fast").read_text())

    def test_a_push_that_names_nothing_leaves_the_pushed_black_to_the_app(self):
        (self.dir / "push").write_text("Loaded: x\n")
        (self.dir / "tool").write_text("x")
        self.run_play("ghost", "--black", self.dir / "tool")
        self.assertNotIn("black", self.requests()[-1])

    def test_a_black_that_does_not_build_launches_nothing(self):
        checkout = self.dir / "Black"
        checkout.mkdir()
        (checkout / "broken").touch()
        answer = json.loads(self.run_play("ghost", "--black", checkout, "--json", code=3))
        self.assertIn("did not build", answer["error"])
        self.assertEqual([], self.requests())

    def test_an_installed_version_is_asked_for_by_name(self):
        self.run_play("ghost", "--black", "n2-cpu")
        self.assertEqual("n2-cpu", self.requests()[0]["black"])
        self.assertFalse([c for c in self.calls if c[0] == "push"])

    def test_seconds_close_the_game_and_report_the_rate(self):
        self.answers["picture"] = {**FRAME, "picture_ms": 5000}
        self.answers["end"] = {**FRAME, "frames": 300, "seconds": 10.0, "fps": 30.0, "exit": {"code": -15, "reason": "", "requested": True}}
        out = self.run_play("ghost", "--seconds", "10", "--shot", self.dir / "a.png")
        self.assertIn("30.0 FPS over 10.0 s", out)
        self.assertIn("closed", out)
        self.assertTrue((self.dir / "a.png").is_file())
        self.assertTrue([s for s in self.scripts if "--method end" in s and "/10" in s])

    def test_a_capture_waits_for_the_picture_when_the_app_can_tell(self):
        for answer, picture in (({**FRAME, "picture_ms": 5000}, 4.0), ({"ok": False, "error": "unknown method: picture"}, None)):
            self.answers["picture"] = answer
            result = json.loads(self.run_play("ghost", "--json", "--shot", self.dir / "a.png"))
            self.assertEqual((picture, True), (result["steps"].get("picture"), result["ok"]))
            told = [i for i, call in enumerate(self.calls) if "--method picture" in str(call)]
            self.assertLess(told[0], self.calls.index(["screenshot", str(self.dir / "a.png")]))

    def test_a_game_that_stops_fails_with_its_reason(self):
        self.answers["frame"] = {"ok": False, "error": "the game stopped before its first frame", "log": "x.log", "start_ms": 5,
                                 "exit": {"code": 1, "reason": "stopped: missing call", "requested": False}}
        out = self.run_play("ghost", code=1)
        self.assertIn("exit 1 stopped: missing call", out)
        answer = json.loads(self.run_play("ghost", "--json", code=1))
        self.assertEqual(["compat survey skipped X: y"], answer["notable"])

    def test_the_log_is_followed_and_kept_out_of_the_json(self):
        self.answers["end"] = {**FRAME, "exit": {"code": 0, "reason": "", "requested": False}}
        self.assertIn("live line", self.run_play("ghost", "--log"))
        json.loads(self.run_play("ghost", "--log", "--json"))
        self.assertIn("live line", self.result.stderr)

    def test_stop_and_the_last_log_need_no_game(self):
        self.assertIn("closed Ghost", self.run_play("--stop"))
        self.assertIn("survey skipped", self.run_play("--log"))

    def test_a_device_that_does_not_answer_is_an_error(self):
        for text, told in (("Error: Could not find provider: x.play", "install a newer build"),
                           ('{"ok": false, "error": "no lease"}', "no lease")):
            (self.dir / "broken").write_text(text)
            self.run_play("ghost", code=1)
            self.assertIn(told, self.result.stderr)


if __name__ == "__main__":
    unittest.main()
