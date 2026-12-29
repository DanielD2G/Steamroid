#!/usr/bin/env python3
"""Opens a game in Black on the reserved device, with no taps, and reports what happened.

  play.sh ghost                                   opens it
  play.sh hades --black ~/Black --seconds 30      builds that checkout, loads it, plays 30 s, reports FPS and closes
  play.sh ghost --black ~/Black --strict --json   stops at the first thing Black does not support, answers in JSON
  play.sh ghost --patches fewer-threads           with that patch of Steamroid; without --patches there is none, so
                                                  that what is measured is Black alone. See patches.py list
  play.sh --stop                                  closes the open game normally
  play.sh --log                                   prints the log of the open or last game

Needs a device reservation: ADB_SERIAL and DD_LEASE, see docs/device-reservations.md.
Exit codes: 0 the game showed a picture (and did not fail while followed), 1 it did not or it failed, 2 usage,
3 Black did not build or load.
"""
import argparse
import base64
import json
import os
from pathlib import Path
import re
import secrets
import shlex
import subprocess
import sys
import time

ROOT = Path(__file__).resolve().parents[2]
CTL = ROOT / "tools/droiddeckctl"
PUSH = ROOT / "tools/black/push.sh"
GAMES = {"ghost": "2215430", "castlevania": "4231820", "hades": "1145350", "cyberpunk": "1091500"}
ENV = re.compile(r"(BLACK_[A-Z0-9_]+)=(.*)", re.S)
STRICT = {"BLACK_SURVEY": "0", "BLACK_STEAM_GAPS": "0"}
NOTABLE = r"stopped:|panic|^Error:|CANNOT LINK|survey skipped|Steam gap"
NOTABLE_LINES = 60


class Failure(Exception):
    def __init__(self, message, code=1):
        super().__init__(message)
        self.code = code


def say(text):
    print(text, file=sys.stderr, flush=True)


class Device:
    def __init__(self):
        self.package = os.environ.setdefault("DROIDDECK_PACKAGE", "com.danielg.steamroid")
        if not re.fullmatch(r"[A-Za-z][\w.]*", self.package):
            raise Failure("DROIDDECK_PACKAGE is not a package name", 2)
        self.uri = "content://%s.play" % self.package

    def command(self, script):
        return [str(CTL), "adb", "shell", script]

    def shell(self, script):
        return subprocess.run(self.command(script), stdin=subprocess.DEVNULL, capture_output=True, text=True, errors="replace")

    def request(self, **fields):
        """The shell command that hands the app a request. Base64, so nothing in it reaches the device's shell."""
        body = base64.b64encode(json.dumps(fields).encode()).decode()
        # An unlocked device that is asleep would not show the game.
        return "input keyevent KEYCODE_WAKEUP & am start -n %s/com.droiddeck.launcher.quick.QuickLaunchActivity --es id %s --es request %s 2>&1" % (
            self.package, fields["id"], shlex.quote(body))

    def call(self, method, arg="", before=""):
        script = "content call --uri %s --method %s" % (self.uri, method)
        if arg:
            script += " --arg " + shlex.quote(arg)
        result = self.shell(before + ("; " if before else "") + script)
        output = result.stdout + result.stderr
        start = result.stdout.find("json={")
        if start < 0:
            if "Could not find provider" in output or "does not exist" in output:
                raise Failure("this Steamroid has no quick launch: install a newer build")
            raise Failure("the device did not answer: " + (output.strip()[-400:] or "no output"))
        return json.JSONDecoder().raw_decode(result.stdout[start + 5:])[0]

    def read(self, path):
        return "content read --uri %s/%s" % (self.uri, path)

    def notable(self, run):
        result = self.shell("%s 2>/dev/null | grep -aE %s | tail -n %d" % (self.read("log/" + run), shlex.quote(NOTABLE), NOTABLE_LINES))
        return result.stdout.splitlines() if result.returncode == 0 else []


def load_black(path, release=False):
    """Builds and loads a Black through push.sh. Returns its version name, when push.sh gives one, and the seconds of each step."""
    started = time.monotonic()
    result = subprocess.run([str(PUSH), str(path), "--no-select"], stdin=subprocess.DEVNULL, stdout=subprocess.PIPE, text=True, errors="replace",
                            env={**os.environ, "BLACK_FAST": "0" if release else "1"})
    if result.returncode:
        sys.stderr.write(result.stdout)
        raise Failure("Black did not build or load (push.sh ended with %d)" % result.returncode, 3)
    told = dict(line.split("=", 1) for line in result.stdout.splitlines() if re.match(r"[a-z_]+=", line))
    if "build_seconds" in told:
        steps = {"build": float(told["build_seconds"]), "push": float(told.get("push_seconds", 0))}
    else:
        steps = {"build_and_push": round(time.monotonic() - started, 1)}
    return told.get("name"), told.get("sent"), steps


def find_game(device, text):
    if text.lower() in GAMES:
        return GAMES[text.lower()]
    if text.isascii() and text.isdigit():
        if not re.fullmatch(r"[1-9]\d{0,9}", text) or int(text) > 0xffffffff:
            raise Failure("not a Steam app id: " + text, 2)
        return text
    installed = device.call("games")["games"]
    found = {app: name for app, name in installed.items() if text.casefold() in name.casefold()}
    exact = [app for app, name in found.items() if name.casefold() == text.casefold()]
    if len(exact) == 1 or len(found) == 1:
        return (exact or list(found))[0]
    listed = "\n".join("  %s  %s" % item for item in sorted((found or installed).items(), key=lambda item: item[1]))
    raise Failure("%s matches %s:\n%s" % (text, "several games" if found else "no installed game; these are installed", listed), 2)


def parse(argv):
    parser = argparse.ArgumentParser(prog="play.sh", description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("game", nargs="?", help="%s, an app id, or part of an installed game's name" % ", ".join(GAMES))
    parser.add_argument("--black", metavar="NAME|PATH", help="a Black checkout (built first), a finished binary, or an installed version")
    parser.add_argument("--release", action="store_true", help="build the checkout as it ships, to measure frame rates; the default is its quick build")
    parser.add_argument("--env", metavar="BLACK_X=V", action="append", default=[], help="for this launch only")
    parser.add_argument("--args", metavar="TEXT", help="added to the game's arguments for this launch")
    parser.add_argument("--patches", metavar="ID,ID|all", help="Steamroid's patches for this launch; none unless asked, whatever the app has on")
    parser.add_argument("--strict", action="store_true", help="stop at the first thing Black does not support")
    parser.add_argument("--seconds", type=int, metavar="N", help="close the game after N seconds of play and report the frame rate")
    parser.add_argument("--log", action="store_true", help="follow Black's log until the game ends; without a game, print the last log")
    parser.add_argument("--shot", metavar="FILE", type=Path, help="save a capture of the first picture that is not black")
    parser.add_argument("--json", action="store_true", help="answer with one JSON object on standard output")
    parser.add_argument("--time", action="store_true", help="show the time of each step")
    parser.add_argument("--stop", action="store_true", help="close the open game normally")
    # argparse takes a value that starts with a dash only when it is joined to its option.
    joined = []
    for item in argv:
        if joined and joined[-1] == "--args":
            joined[-1] += "=" + item
        else:
            joined.append(item)
    args = parser.parse_args(joined)
    args.variables = dict(STRICT) if args.strict else {}
    for item in args.env:
        match = ENV.fullmatch(item)
        if not match:
            parser.error("--env takes BLACK_NAME=value: " + item)
        args.variables[match[1]] = match[2]
    if args.seconds is not None and args.seconds < 1:
        parser.error("--seconds must be positive")
    if not args.game and not args.stop and not args.log:
        parser.error("which game?")
    if args.patches is not None and not args.game:
        parser.error("--patches goes with a game")
    if args.game and args.stop:
        parser.error("--stop closes whatever is open and takes no game")
    return args


def play(device, args, begun):
    steps = {}
    run = secrets.token_hex(8)
    fields = {"id": run, "env": args.variables}
    if args.args:
        fields["args"] = args.args
    path = Path(args.black).expanduser() if args.black else None
    pushes = path is not None and (path.exists() or "/" in args.black)
    if pushes and not path.exists():
        raise Failure("no such Black: %s" % path, 2)
    fields["app"] = find_game(device, args.game)
    if args.patches:
        import patches
        try:
            chosen = patches.choose(patches.load(), args.patches, fields["app"])
        except ValueError as error:
            raise Failure(str(error), 2)
        fields["patches"] = [patches.label(patch) for patch in chosen]
        fields["env"] = {**{name: value for patch in chosen for name, value in patch["env"].items()}, **args.variables}
        texts = [patch["args"] for patch in chosen] + [args.args or ""]
        if any(texts):
            fields["args"] = " ".join(text for text in texts if text)
    if pushes:
        # The game that is open keeps running until the launch.
        name, sent, took = load_black(path, args.release)
        steps.update(took)
        if name:
            fields["black"] = name
        say("Black is loaded" + (" (unchanged)" if sent == "none" else ""))
    elif args.black:
        fields["black"] = args.black

    launched = time.monotonic()
    follower = None
    if args.log:
        # Asks again until the request is known, so it can start before the launch below.
        follower = subprocess.Popen(device.command(device.read("follow/" + run)), stdin=subprocess.DEVNULL,
                                    stdout=sys.stderr if args.json else None)
    try:
        result = device.call("frame", run, before=device.request(**fields))
        total = time.monotonic()
        if "frame_ms" in result:
            steps["first_frame"] = round((result["frame_ms"] - result["start_ms"]) / 1000, 2)
            steps["launch"] = round(total - launched - steps["first_frame"], 2)
            steps["total"] = round(total - begun, 2)
            say("%s: first frame %.1f s after the command" % (result.get("name", args.game), steps["total"]))
            if args.shot:
                # The loading screen stays over a black first frame; an app without this method takes the capture at once.
                shown = device.call("picture", run)
                if "picture_ms" in shown:
                    steps["picture"] = round((shown["picture_ms"] - result["start_ms"]) / 1000, 2)
                shot = subprocess.run([str(CTL), "screenshot", str(args.shot)], stdin=subprocess.DEVNULL, capture_output=True, text=True)
                if shot.returncode:
                    result["shot_error"] = (shot.stdout + shot.stderr).strip()[-300:]
                    say("no capture: " + result["shot_error"])
                else:
                    result["shot"] = str(args.shot)
            if args.seconds or args.log:
                result.update(device.call("end", run + ("/%d" % args.seconds if args.seconds else "")))
        if follower:
            try:
                follower.wait(10)
            except subprocess.TimeoutExpired:
                pass
    finally:
        if follower and follower.poll() is None:
            follower.terminate()
    result["steps"] = steps
    result["notable"] = device.notable(run) if "log" in result else []
    return result


def describe(result, args):
    if not args.log:
        for line in result["notable"]:
            print(line)
    if args.time:
        print("  ".join("%s %.1f s" % (name, seconds) for name, seconds in result["steps"].items()))
    if "fps" in result and (args.seconds or args.log):
        print("%.1f FPS over %.1f s (%d frames)" % (result["fps"], result["seconds"], result["frames"]))
    if "patches" in result and (args.patches or args.seconds):
        print("patches: " + (", ".join(result["patches"]) or "none"))
    ended = result.get("exit")
    if ended and ended.get("requested"):
        print("closed")
    elif ended:
        code = ended.get("code")
        print("the game stopped by itself: exit %s %s" % ("unknown" if code is None else code, ended.get("reason", "")))
    if result.get("error"):
        print("error: " + result["error"])


def main(argv):
    begun = time.monotonic()
    args = parse(argv)
    try:
        device = Device()
        if args.stop:
            result = device.call("stop")
        elif not args.game:
            return subprocess.call(device.command(device.read("log")), stdin=subprocess.DEVNULL)
        else:
            result = play(device, args, begun)
            if not args.json:
                describe(result, args)
        if args.json:
            print(json.dumps(result, ensure_ascii=False))
        elif args.stop:
            print(result.get("error") or ("closed " + result["name"] if result.get("open") else "no game is open"))
        return 0 if result.get("ok") else 1
    except Failure as error:
        if args.json:
            print(json.dumps({"ok": False, "error": str(error)}, ensure_ascii=False))
        else:
            say("play.sh: %s" % error)
        return error.code
    except KeyboardInterrupt:
        say("play.sh: stopped following; the game stays open")
        return 130


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
