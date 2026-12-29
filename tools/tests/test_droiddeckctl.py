import base64
import contextlib
import importlib.machinery
import importlib.util
import io
import json
import os
from pathlib import Path
import stat
import sys
import tempfile
import textwrap
import unittest
import unittest.mock

TOOLS = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(TOOLS))


def load(name):
    loader = importlib.machinery.SourceFileLoader(name.replace("-", "_"), str(TOOLS / name))
    spec = importlib.util.spec_from_loader(loader.name, loader)
    module = importlib.util.module_from_spec(spec)
    loader.exec_module(module)
    return module


ctl = load("droiddeckctl")


class CommandBudgetTest(unittest.TestCase):
    def test_admission_and_adb_use_same_budget(self):
        with unittest.mock.patch.object(ctl, "adb_path", return_value="adb"), \
                unittest.mock.patch.object(ctl, "resolve_serial", return_value="device"), \
                unittest.mock.patch.object(ctl.leases, "bounded_shell") as call, \
                contextlib.redirect_stdout(io.StringIO()):
            call.return_value.returncode = 17
            self.assertEqual(ctl.main(["--new-work-seconds", "480", "adb", "shell", "exit 17"]), 17)
            call.assert_called_once_with("adb", "device", "exit 17", 480)

    def test_bounded_state_asks_the_provider_once(self):
        with unittest.mock.patch.object(ctl, "adb_path", return_value="adb"), \
                unittest.mock.patch.object(ctl, "resolve_serial", return_value="device"), \
                unittest.mock.patch.object(ctl.leases, "bounded_shell") as call, \
                contextlib.redirect_stdout(io.StringIO()):
            call.return_value.returncode = 127
            self.assertNotEqual(ctl.main(["--new-work-seconds", "60", "state"]), 0)
            call.assert_called_once_with("adb", "device", f"content call --uri {ctl.AUTHORITY} --method state", 60,
                                         capture=True)

    def test_invalid_budget_cannot_dispatch(self):
        with unittest.mock.patch.object(ctl, "adb_path") as adb, contextlib.redirect_stdout(io.StringIO()):
            for args in (["0", "adb", "shell", "true"], ["1", "state"], ["60", "adb", "shell"],
                         ["30", "adb", "logcat"], ["300", "install", "foo.apk"]):
                self.assertNotEqual(ctl.main(["--new-work-seconds", *args]), 0)
            adb.assert_not_called()


FAKE_ADB = textwrap.dedent('''\
    #!/usr/bin/env python3
    import base64, json, os, sys
    config_path = os.environ["FAKE_ADB_CONFIG"]
    config = json.load(open(config_path))
    args = sys.argv[1:]
    if args[:1] == ["-s"]:
        args = args[2:]
    entry = {"args": args}
    if args[:1] == ["get-state"]:
        print("device"); sys.exit(0)
    if args[:3] == ["shell", "content", "call"]:
        method = args[args.index("--method") + 1]
        request = None
        if "--extra" in args:
            request = json.loads(base64.b64decode(args[args.index("--extra") + 1].split(":", 2)[2]))
        entry.update(method=method, request=request)
        answers = config["provider"].get(method, {"ok": False, "error": {"code": "UNKNOWN_COMMAND", "message": method}})
        if isinstance(answers, list):
            count = config.setdefault("counts", {}).get(method, 0)
            config["counts"][method] = count + 1
            answers = answers[min(count, len(answers) - 1)]
            json.dump(config, open(config_path, "w"))
        print("Result: Bundle[{json=" + json.dumps(answers) + "}]")
    elif args[:3] == ["shell", "dumpsys", "display"]:
        print(config.get("dumpsys_display", ""))
    elif args[:3] == ["shell", "dumpsys", "input"]:
        print(config.get("dumpsys_input", ""))
    elif args[:3] == ["shell", "uinput", "-"]:
        entry["stdin"] = sys.stdin.read()
        if config.get("uinput_numeric_only") and '"UI_SET_EVBIT"' in entry["stdin"]:
            print("Error reading in object, ignoring.")
            entry["denied"] = True
        elif "uinput_stdout" in config:
            print(config["uinput_stdout"])
        else:
            for line in entry["stdin"].splitlines():
                command = json.loads(line)
                if command["command"] == "sync":
                    print(json.dumps({"reason": "sync", "id": command["id"], "syncToken": command["syncToken"]}))
    elif args[:1] == ["shell"] and len(args) == 2 and "command -v uinput" in args[1]:
        print(config.get("uinput_probe", ""))
    elif args[:3] == ["shell", "dumpsys", "power"]:
        print("  mWakefulness=Awake")
    elif args[:3] == ["shell", "dumpsys", "SurfaceFlinger"] and "-dump" in args:
        print(config.get("timestats", ""))
    elif args[:2] == ["exec-out", "screencap"]:
        sys.stdout.buffer.write(b"\\x89PNG fake")
    elif args[:3] == ["shell", "dumpsys", "battery"]:
        temperatures = config.get("battery", [""])
        count = config.setdefault("counts", {}).get("battery", 0)
        config["counts"]["battery"] = count + 1
        json.dump(config, open(config_path, "w"))
        print(temperatures[min(count, len(temperatures) - 1)])
    elif args[:3] == ["shell", "dumpsys", "thermalservice"]:
        print(config.get("thermalservice", ""))
    elif args[:3] == ["shell", "grep", "."]:
        print(config.get("cpufreq", ""))
    elif args[:1] == ["pull"] and args[1] in config.get("files", {}):
        open(args[2], "wb").write(base64.b64decode(config["files"][args[1]]))
    elif args[:1] == ["pull"]:
        entry["denied"] = True
        print(f"adb: error: failed to stat remote object '{args[1]}': Permission denied", file=sys.stderr)
    elif args[:2] == ["shell", "rm"] and config.get("fail_cleanup"):
        entry["denied"] = True
        print("adb: error: cleanup denied", file=sys.stderr)
    with open(config["log"], "a") as log:
        log.write(json.dumps(entry) + "\\n")
    sys.exit(1 if entry.get("denied") else 0)
''')

DUMPSYS_DISPLAY = textwrap.dedent('''\
    Display Devices: size=2
      DisplayDeviceInfo{"Built-in Screen": uniqueId="local:111", 1080 x 1920}
      DisplayDeviceInfo{"Screen-2": uniqueId="local:222", 1080 x 1240}
    Logical Displays: size=2
      Display 0:
        mDisplayId=0
        mPrimaryDisplayDevice=Built-in Screen
        mBaseDisplayInfo=DisplayInfo{"Built-in Screen", displayId 0", real 1080 x 1920, x}
      Display 4:
        mDisplayId=4
        mPrimaryDisplayDevice=Screen-2
        mBaseDisplayInfo=DisplayInfo{"Screen-2", displayId 4", real 1080 x 1240, x}
''')


def timestats_record(name, frames, histogram, hz):
    bins = " ".join(f"{ms}ms={histogram.get(ms, 0)}" for ms in (8, 16, 17, 25, 33, 50))
    return (f"displayRefreshRate = {hz} fps\nrenderRate = {hz} fps\nuid = 10479\nlayerName = {name}\n"
            f"packageName = \ntotalFrames = {frames}\ndroppedFrames = 0\n"
            f"present2present histogram is as below:\n{bins}\nlatch2present histogram is as below:\n8ms={frames}\n")


TIMESTATS_SPLIT = "SurfaceFlinger TimeStats:\ntotalFrames = 2000\n" + "".join([
    timestats_record("Black#6110", 900, {16: 700, 33: 199}, 60),
    timestats_record("Black#6110", 900, {16: 850, 25: 49}, 120),
    timestats_record("StatusBar#106", 1, {}, 60),
])

TIMESTATS_SURFACEVIEW = "SurfaceFlinger TimeStats:\n" + "".join([
    timestats_record("Black#77",
                     1800, {16: 1796, 33: 3}, 120),
    timestats_record("a1b2c3 SurfaceView[com.other.app/com.other.app.Main]#12", 500, {8: 499}, 120),
])


THERMALSERVICE = textwrap.dedent('''\
    IsStatusOverride: false
    Thermal Status: 2
    Cached temperatures:
    \tTemperature{mValue=41.3, mType=3, mName=skin, mStatus=2}
''')

CPUFREQ = textwrap.dedent('''\
    /sys/devices/system/cpu/cpufreq/policy0/scaling_max_freq:3532800
    /sys/devices/system/cpu/cpufreq/policy6/scaling_max_freq:2918400
    /sys/devices/system/cpu/cpufreq/policy0/cpuinfo_max_freq:3532800
    /sys/devices/system/cpu/cpufreq/policy6/cpuinfo_max_freq:4473600
''')


def battery(tenths):
    return f"Current Battery Service state:\n  level: 80\n  temperature: {tenths}\n  technology: Li-poly"
AGENT_LOGS_DIR = "/storage/emulated/0/Android/data/com.danielg.steamroid/files/agent-logs"
EXPORTED_DIR = AGENT_LOGS_DIR + "/123e4567-e89b-12d3-a456-426614174000"
EXPORTED_ZIP = EXPORTED_DIR + "/20261223-hades.zip"
EXPORT = {"ok": True, "command": "logs", "log": "20261223-hades", "zip": EXPORTED_ZIP, "cleanupDir": EXPORTED_DIR}


def state(stage=None, running=True, shown=False):
    game = stage and {"appId": 1145350, "name": "Hades II", "stage": stage, "running": running, "shown": shown}
    return {"ok": True, "schema": 3, "build": "main @ 1", "commands": True, "game": game}


class FakeAdbTest(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.dir = Path(self.temp.name)
        self.adb = self.dir / "adb"
        guard = unittest.mock.patch("device_reservation.guard")
        guard.start()
        self.addCleanup(guard.stop)
        self.adb.write_text(FAKE_ADB)
        self.adb.chmod(self.adb.stat().st_mode | stat.S_IEXEC)
        self.config = self.dir / "config.json"
        self.log = self.dir / "log.jsonl"
        self.configure({})
        os.environ["FAKE_ADB_CONFIG"] = str(self.config)
        self.addCleanup(os.environ.pop, "FAKE_ADB_CONFIG", None)

    def configure(self, provider, **extra):
        self.config.write_text(json.dumps(dict({"provider": provider, "log": str(self.log)}, **extra)))

    def run_ctl(self, *argv):
        out = io.StringIO()
        with contextlib.redirect_stdout(out), contextlib.redirect_stderr(io.StringIO()):
            code = ctl.main(["--adb", str(self.adb), "--serial", "fake-1", *argv])
        return code, json.loads(out.getvalue())

    def calls(self, method=None):
        if not self.log.exists():
            return []
        entries = [json.loads(line) for line in self.log.read_text().splitlines()]
        return [e for e in entries if method is None or e.get("method") == method]


class DroiddeckctlTest(FakeAdbTest):
    def test_oversized_requests_are_refused_before_adb(self):
        with self.assertRaises(ctl.ControlError) as caught:
            ctl.provider_call(str(self.adb), "fake-1", "guest", request={"stdin": "x" * ctl.REQUEST_CAP})
        self.assertEqual("INVALID_REQUEST", caught.exception.code)
        self.assertFalse(self.calls())


    def test_a_malformed_package_is_refused_before_adb(self):
        with unittest.mock.patch.dict(os.environ, {"DROIDDECK_PACKAGE": "com.example;reboot"}):
            variant = load("droiddeckctl")
        out = io.StringIO()
        with contextlib.redirect_stdout(out), contextlib.redirect_stderr(io.StringIO()):
            code = variant.main(["--adb", str(self.adb), "--serial", "fake-1", "state"])
        self.assertEqual(2, code)
        self.assertEqual("INVALID_REQUEST", json.loads(out.getvalue())["error"]["code"])
        self.assertFalse(self.calls())


    LIBRARY = {"ok": True, "command": "library", "games": [
        {"id": "9227380185612091392", "name": "TimeSplitters Future Perfect", "source": "xbox", "storeId": "9N51S9QZMSB6", "folder": "/g/ts"},
        {"id": "12302733539203571712", "name": "Dead Space (2008)", "source": "ea", "storeId": "DR:105641400", "folder": "/g/ds"},
        {"id": "12302733539203571999", "name": "Dead Space 2", "source": "ea", "storeId": "DR:1", "folder": "/g/ds2"},
    ]}


    def test_the_package_is_the_apps_and_can_be_another(self):
        self.assertEqual("com.danielg.steamroid", ctl.PACKAGE)
        self.configure({"state": state()})
        with unittest.mock.patch.object(ctl, "AUTHORITY", "content://com.danielg.steamroid.dev.agent"):
            self.assertEqual(0, self.run_ctl("state")[0])
        self.assertIn("content://com.danielg.steamroid.dev.agent", self.calls("state")[0]["args"])

    def test_state_passes_through_with_the_serial(self):
        self.configure({"state": state("GAME")})
        code, out = self.run_ctl("state")
        self.assertEqual(0, code)
        self.assertEqual("GAME", out["game"]["stage"])
        self.assertEqual("fake-1", out["deviceSerial"])

    def test_launch_opens_the_game_link_and_waits_for_its_picture(self):
        self.configure({"library": self.LIBRARY, "state": [state(), state("BLACK"), state("GAME", shown=True)]})
        with unittest.mock.patch.object(ctl.time, "sleep"):
            code, out = self.run_ctl("launch", "timesplitters", "--wait", "--timeout", "30")
        self.assertEqual(0, code, out)
        self.assertEqual("TimeSplitters Future Perfect", out["game"]["name"])
        self.assertTrue(out["state"]["shown"])
        started = [e["args"] for e in self.calls() if e["args"][:3] == ["shell", "am", "start"]]
        self.assertIn("droiddeck://game/9227380185612091392", started[0])
        self.assertIn("com.danielg.steamroid/com.droiddeck.launcher.FrontEndActivity", started[0])

    def test_launch_refuses_an_ambiguous_or_missing_game(self):
        self.configure({"library": self.LIBRARY})
        code, out = self.run_ctl("launch", "dead space")
        self.assertNotEqual(0, code)
        self.assertEqual("GAME_AMBIGUOUS", out["error"]["code"])
        self.assertIn("Dead Space 2 (12302733539203571999)", out["error"]["message"])
        self.assertFalse([e for e in self.calls() if e["args"][:3] == ["shell", "am", "start"]])
        self.assertEqual(0, self.run_ctl("launch", "12302733539203571712")[0])
        self.assertEqual("GAME_NOT_FOUND", self.run_ctl("launch", "halo")[1]["error"]["code"])

    def test_waiting_says_where_the_game_is_when_it_runs_out_of_time(self):
        self.configure({"state": state("BLACK")})
        code, out = self.run_ctl("wait", "game", "--timeout", "0")
        self.assertEqual(5, code)
        self.assertIn("Hades II is at BLACK", out["error"]["message"])
        self.configure({"state": state()})
        self.assertIn("no game is open", self.run_ctl("wait", "game", "--timeout", "0")[1]["error"]["message"])

    def test_stop_waits_until_the_game_is_gone(self):
        self.configure({"stop": {"ok": True, "command": "stop", "open": True}, "state": [state("GAME", shown=True), state("GAME", running=False), state()]})
        with unittest.mock.patch.object(ctl.time, "sleep"):
            self.assertEqual(0, self.run_ctl("stop")[0])
        self.assertEqual(2, len(self.calls("state")))
        self.configure({"stop": {"ok": False, "error": {"code": "NO_GAME", "message": "No game is open"}}})
        self.assertEqual(4, self.run_ctl("stop")[0])

    def test_disabled_commands_exit_7(self):
        self.configure({"prefs": {"ok": False, "error": {"code": "AGENT_COMMANDS_DISABLED", "message": "off"}}})
        self.assertEqual(7, self.run_ctl("prefs", "get", "session")[0])

    def test_a_bug_still_answers_json(self):
        self.configure({"state": {"ok": True, "game": "not an object"}})
        code, out = self.run_ctl("wait", "game", "--timeout", "1")
        self.assertEqual(2, code)
        self.assertEqual("INTERNAL_ERROR", out["error"]["code"])

    def test_logs_save_the_zip_and_leave_nothing_on_the_device(self):
        self.configure({"logs": EXPORT}, files={EXPORTED_ZIP: base64.b64encode(b"PK log").decode()})
        code, out = self.run_ctl("logs", str(self.dir / "new" / "hades.zip"))
        self.assertEqual(0, code, out)
        self.assertEqual(b"PK log", Path(out["path"]).read_bytes())
        self.assertEqual(str((self.dir / "20261223-hades.zip").resolve()), self.run_ctl("logs", str(self.dir))[1]["path"])
        self.assertIn(["shell", "rm", "-rf", EXPORTED_DIR], [c["args"] for c in self.calls()])

    def test_logs_report_a_failed_pull_before_a_failed_cleanup(self):
        self.configure({"logs": EXPORT}, fail_cleanup=True)
        code, out = self.run_ctl("logs", str(self.dir))
        self.assertEqual((6, "LOG_PULL_FAILED"), (code, out["error"]["code"]))
        self.configure({"logs": EXPORT}, fail_cleanup=True, files={EXPORTED_ZIP: ""})
        self.assertEqual("LOG_CLEANUP_FAILED", self.run_ctl("logs", str(self.dir))[1]["error"]["code"])

    def test_logs_never_remove_a_folder_that_is_not_an_export(self):
        for zip_path, folder in ((AGENT_LOGS_DIR + "/x.zip", AGENT_LOGS_DIR), ("/sdcard/a b/x.zip", "/sdcard/a b"),
                                 (EXPORTED_DIR + "/../../x.zip", EXPORTED_DIR + "/../..")):
            self.configure({"logs": {"ok": True, "zip": zip_path, "cleanupDir": folder}})
            self.assertEqual("LOG_PULL_FAILED", self.run_ctl("logs", str(self.dir))[1]["error"]["code"])
        self.assertFalse([c for c in self.calls() if c["args"][:2] == ["shell", "rm"]])

    def test_library_passes_its_request(self):
        self.configure({"library": self.LIBRARY})
        self.assertEqual(0, self.run_ctl("library", "--source", "itch", "--query", "dead")[0])
        self.assertEqual({"query": "dead", "source": "itch"}, self.calls("library")[0]["request"])


    def test_screenshot_resolves_the_logical_display(self):
        self.configure({}, dumpsys_display=DUMPSYS_DISPLAY)
        target = self.dir / "shot.png"
        code, out = self.run_ctl("screenshot", str(target), "--display", "4")
        self.assertEqual(0, code)
        self.assertTrue(target.read_bytes().startswith(b"\x89PNG"))
        shot = [c for c in self.calls() if c["args"][:2] == ["exec-out", "screencap"]][0]
        self.assertEqual(["exec-out", "screencap", "-p", "-d", "222"], shot["args"])

    def test_screenshot_with_two_screens_takes_the_main_display(self):
        self.configure({}, dumpsys_display=DUMPSYS_DISPLAY)
        code, out = self.run_ctl("screenshot", str(self.dir / "shot.png"))
        self.assertEqual(0, code)
        shot = [c for c in self.calls() if c["args"][:2] == ["exec-out", "screencap"]][0]
        self.assertEqual(["exec-out", "screencap", "-p", "-d", "111"], shot["args"])

    def test_screenshot_with_one_screen_names_no_display(self):
        one = DUMPSYS_DISPLAY.split("  Display 4:")[0]
        self.configure({}, dumpsys_display=one)
        code, out = self.run_ctl("screenshot", str(self.dir / "shot.png"))
        self.assertEqual(0, code)
        shot = [c for c in self.calls() if c["args"][:2] == ["exec-out", "screencap"]][0]
        self.assertEqual(["exec-out", "screencap", "-p"], shot["args"])

    def test_displays(self):
        self.configure({}, dumpsys_display=DUMPSYS_DISPLAY)
        code, out = self.run_ctl("displays")
        self.assertEqual(0, code)
        self.assertEqual([0, 4], [d["display"] for d in out["displays"]])
        self.assertEqual("222", out["displays"][1]["physicalId"])
        self.assertEqual([1080, 1240], out["displays"][1]["size"])

    def test_displays_named_with_their_unique_id(self):
        text = DUMPSYS_DISPLAY.replace("mPrimaryDisplayDevice=Screen-2",
                                       "mPrimaryDisplayDevice=Screen-2(local:222)")
        self.configure({}, dumpsys_display=text)
        code, out = self.run_ctl("screenshot", str(self.dir / "shot.png"), "--display", "4")
        self.assertEqual(0, code)
        shot = [c for c in self.calls() if c["args"][:2] == ["exec-out", "screencap"]][0]
        self.assertEqual(["exec-out", "screencap", "-p", "-d", "222"], shot["args"])

    def test_unknown_display_is_an_error(self):
        self.configure({}, dumpsys_display=DUMPSYS_DISPLAY)
        code, out = self.run_ctl("screenshot", str(self.dir / "x.png"), "--display", "9")
        self.assertEqual(2, code)
        self.assertEqual("NO_SUCH_DISPLAY", out["error"]["code"])

    def test_pacing_sums_split_records_of_the_game_layer_only(self):
        summary = ctl.pacing_summary(TIMESTATS_SPLIT)
        self.assertEqual(["Black"], summary["layers"])
        self.assertEqual(1800, summary["frames"])
        self.assertEqual([60, 120], summary["refreshRates"])
        self.assertEqual({"16": 1550, "25": 49, "33": 199}, summary["presentToPresentMs"])
        self.assertEqual(16, summary["cadenceMs"])
        self.assertEqual(248, summary["offCadence"])
        self.assertEqual(13.8, summary["offCadencePercent"])

    def test_pacing_reads_a_dump_with_windows_line_ends(self):
        summary = ctl.pacing_summary(TIMESTATS_SPLIT.replace("\n", "\r\n"))
        self.assertEqual(ctl.pacing_summary(TIMESTATS_SPLIT), summary)
        self.assertEqual(1800, summary["frames"])

    def test_pacing_compares_with_target_even_when_cadence_is_regular(self):
        text = timestats_record("Black#7", 401, {25: 400}, 120)
        summary = ctl.pacing_summary(text, target_fps=60)
        self.assertEqual(0, summary["offCadence"])
        self.assertEqual(400, summary["lateIntervals"])
        self.assertEqual(0, summary["onTargetPercent"])

    def test_pacing_keeps_outliers_and_fractional_periods(self):
        stats = ctl.interval_summary({350: 1, 8: 1, 16: 50, 17: 44, 25: 4}, 60)
        self.assertEqual({"intervals": 100, "p95Ms": 17, "p99Ms": 25, "maxBucketMs": 350,
                          "earlyIntervals": 1, "lateIntervals": 5, "targetFps": 60,
                          "onTargetPercent": 94.0}, stats)
        self.assertIsNone(ctl.interval_summary({}, 60)["onTargetPercent"])
        self.assertIsNone(ctl.interval_summary({})["p99Ms"])

    def test_long_capture_never_rounds_one_miss_to_perfect_cadence(self):
        text = timestats_record("Black#7", 36001, {16: 35999, 33: 1}, 60)
        summary = ctl.pacing_summary(text, target_fps=60)
        self.assertAlmostEqual(100 / 36000, summary["offCadencePercent"])
        self.assertAlmostEqual(100 - 100 / 36000, summary["onTargetPercent"])
        self.assertEqual(100, ctl.interval_summary({16: 36000}, 60)["onTargetPercent"])
        self.assertIsNone(ctl.interval_percent(0, 0, 1))

    def test_pacing_rejects_nonpositive_target_before_capture(self):
        self.configure({})
        code, out = self.run_ctl("pacing", "--target-fps", "0")
        self.assertEqual(2, code)
        self.assertEqual("INVALID_REQUEST", out["error"]["code"])


    def test_pacing_and_wait_frames_cannot_clear_another_capture(self):
        with ctl.timestats_lock("fake-1"), unittest.mock.patch.object(ctl, "run_adb") as adb:
            with self.assertRaisesRegex(ctl.ControlError, "Cannot lock"):
                ctl.pacing("adb", "fake-1", 1)
            with self.assertRaisesRegex(ctl.ControlError, "Cannot lock"):
                ctl.wait_frames("adb", "fake-1", 1, 1, "other layer")
            adb.assert_not_called()
            with ctl.timestats_lock("fake-2"):
                pass
        with ctl.timestats_lock("fake-1"):
            pass

    def test_pacing_captures_then_turns_timestats_off(self):
        self.configure({}, timestats=TIMESTATS_SURFACEVIEW)
        with unittest.mock.patch.object(ctl.time, "sleep"):
            code, out = self.run_ctl("pacing", "--seconds", "1", "--target-fps", "60")
        self.assertEqual(0, code)
        self.assertEqual(60, out["targetFps"])
        self.assertEqual("pacing", out["command"])
        self.assertIn("fpsOnScreen", out)
        sf = [c["args"][3:] for c in self.calls() if c["args"][:3] == ["shell", "dumpsys", "SurfaceFlinger"]]
        self.assertEqual([["--timestats", "-clear", "-enable"], ["--timestats", "-dump"], ["--timestats", "-disable"]], sf)


    def test_pacing_without_a_session_on_screen_exits_4(self):
        self.configure({}, timestats="SurfaceFlinger TimeStats:\n" + timestats_record("StatusBar#1", 3, {16: 2}, 60))
        with unittest.mock.patch.object(ctl.time, "sleep"):
            code, out = self.run_ctl("pacing", "--seconds", "1")
        self.assertEqual(4, code)
        self.assertEqual("NO_FRAMES", out["error"]["code"])

    def test_pacing_counts_both_buckets_of_one_cadence_and_only_the_chosen_layers_rates(self):
        text = "SurfaceFlinger TimeStats:\n" + "".join([
            timestats_record("Black#7", 910, {16: 450, 17: 450, 33: 10}, 60),
            timestats_record("StatusBar#106", 4, {8: 3}, 90),
        ])
        summary = ctl.pacing_summary(text)
        self.assertEqual(10, summary["offCadence"])
        self.assertEqual([60], summary["refreshRates"])


    def test_pacing_with_a_layer_that_drew_no_frames_exits_4(self):
        self.configure({}, timestats="SurfaceFlinger TimeStats:\n" + timestats_record("Black#7", 0, {}, 120))
        with unittest.mock.patch.object(ctl.time, "sleep"):
            code, out = self.run_ctl("pacing", "--seconds", "1")
        self.assertEqual(4, code)
        self.assertEqual("NO_FRAMES", out["error"]["code"])


    def test_pacing_turns_timestats_off_when_the_dump_fails(self):
        calls = []

        def adb(_adb, _serial, *args, timeout=30):
            calls.append(args[3:])
            if "-dump" in args:
                raise ctl.ControlError("timed out", "ADB_FAILED")
            return ctl.subprocess.CompletedProcess(args, 0, b"", b"")

        with unittest.mock.patch.object(ctl, "run_adb", adb), unittest.mock.patch.object(ctl.time, "sleep"):
            with self.assertRaises(ctl.ControlError) as caught:
                ctl.pacing("adb", "fake-1", 1)
        self.assertEqual("PACING_FAILED", caught.exception.code)
        self.assertEqual(("--timestats", "-disable"), calls[-1])

    def test_pacing_fails_when_timestats_cannot_be_turned_off(self):
        def adb(_adb, _serial, *args, timeout=30):
            return ctl.subprocess.CompletedProcess(args, 1 if "-disable" in args else 0, b"", b"")

        with unittest.mock.patch.object(ctl, "run_adb", adb), unittest.mock.patch.object(ctl.time, "sleep"):
            with self.assertRaises(ctl.ControlError) as caught:
                ctl.pacing("adb", "fake-1", 1)
        self.assertEqual("PACING_FAILED", caught.exception.code)
        self.assertIn("timestats off", str(caught.exception))

    def test_pacing_maps_an_adb_failure_while_enabling_to_pacing_failed(self):
        def adb(*_args, **_kwargs):
            raise ctl.ControlError("adb vanished", "ADB_FAILED")

        with unittest.mock.patch.object(ctl, "run_adb", adb):
            with self.assertRaises(ctl.ControlError) as caught:
                ctl.pacing("adb", "fake-1", 1)
        self.assertEqual("PACING_FAILED", caught.exception.code)


    def test_ui_click_by_tag_or_match(self):
        self.configure({"ui": {"ok": True, "command": "ui"}})
        self.run_ctl("ui", "click", "rail-steam")
        self.run_ctl("ui", "click", "--match", "Play", "--index", "1")
        requests = [c["request"] for c in self.calls("ui")]
        self.assertEqual({"op": "click", "index": 0, "tag": "rail-steam"}, requests[0])
        self.assertEqual({"op": "click", "index": 1, "match": "Play"}, requests[1])


    def test_wake(self):
        code, out = self.run_ctl("wake")
        self.assertEqual(0, code)
        self.assertEqual("Awake", out["wakefulness"])
        self.assertIn(["shell", "input", "keyevent", "KEYCODE_WAKEUP"], [c["args"] for c in self.calls()])


    def test_thermal_reads_battery_status_and_cpu_caps(self):
        self.configure({}, battery=[battery(386)], thermalservice=THERMALSERVICE, cpufreq=CPUFREQ)
        code, out = self.run_ctl("thermal")
        self.assertEqual(0, code, out)
        self.assertEqual(38.6, out["batteryC"])
        self.assertEqual([2, "MODERATE"], [out["status"], out["statusName"]])
        self.assertEqual({"policy0": {"maxKHz": 3532800, "hardwareMaxKHz": 3532800, "capped": False},
                          "policy6": {"maxKHz": 2918400, "hardwareMaxKHz": 4473600, "capped": True}}, out["cpu"])

    def test_thermal_without_readings_answers_nulls(self):
        code, out = self.run_ctl("thermal")
        self.assertEqual(0, code, out)
        self.assertEqual([None, None, None, {}], [out["batteryC"], out["status"], out["statusName"], out["cpu"]])

    def test_wait_cool_polls_until_the_battery_is_below(self):
        self.configure({}, battery=[battery(412), battery(395), battery(379)], thermalservice=THERMALSERVICE)
        with unittest.mock.patch.object(ctl, "wait_sleep") as slept:
            code, out = self.run_ctl("wait", "cool", "--below", "38", "--timeout", "600")
        self.assertEqual(0, code, out)
        self.assertEqual(["wait", 37.9], [out["command"], out["batteryC"]])
        self.assertEqual(2, slept.call_count)

    def test_wait_cool_times_out_with_exit_5(self):
        self.configure({}, battery=[battery(412)])
        code, out = self.run_ctl("wait", "cool", "--below", "38", "--timeout", "0")
        self.assertEqual(5, code)
        self.assertIn("41.2", out["error"]["message"])

    def test_wait_cool_needs_below_and_a_battery_temperature(self):
        code, out = self.run_ctl("wait", "cool")
        self.assertEqual(["INVALID_ARGUMENTS", 2], [out["error"]["code"], code])
        code, out = self.run_ctl("wait", "cool", "--below", "38")
        self.assertEqual("THERMAL_FAILED", out["error"]["code"])


if __name__ == "__main__":
    unittest.main()
