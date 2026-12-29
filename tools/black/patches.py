#!/usr/bin/env python3
"""Steamroid's patches: general changes for games, each with the games and versions it was tried in.

  patches.py list [game]                                          what is known, for a game's app id when given
  patches.py record PATCH APP works|broken --build N [options]    writes down one try

A patch is app/src/main/assets/patches/ID.json, and the app reads the same files (black/Patch in Patches.kt). Raise its
"version" when what it does changes: the results of older versions stop counting. Try one with
play.sh GAME --patches ID, whose --json report has the game's build and the Black that ran.
"""
import argparse
import datetime
import json
from pathlib import Path
import re
import sys

FOLDER = Path(__file__).resolve().parents[2] / "app/src/main/assets/patches"
LIKELY_GAMES = 3
FIELDS = {"id", "version", "name", "about", "changes_image", "games", "env", "args", "results"}


def load(folder=FOLDER):
    """All patches by id. Raises ValueError for one the app would not take."""
    patches = {}
    for path in sorted(folder.glob("*.json")):
        patch = json.loads(path.read_text(encoding="utf-8"))
        if set(patch) != FIELDS:
            raise ValueError("%s: missing or unknown fields: %s" % (path.name, ", ".join(sorted(FIELDS ^ set(patch)))))
        if patch["id"] != path.stem or not re.fullmatch(r"[a-z0-9][a-z0-9-]{0,39}", patch["id"]):
            raise ValueError("%s: its id must be its file name, in lower case" % path.name)
        if not patch["env"] and not patch["args"]:
            raise ValueError("%s does nothing" % path.name)
        patches[patch["id"]] = patch
    return patches


def label(patch):
    return "%s@%d" % (patch["id"], patch["version"])


def fits(patch, app):
    return not patch["games"] or app in patch["games"]


def state(patch, app, build=""):
    """The same answer as Patch.state in Patches.kt."""
    valid = [r for r in patch["results"] if r["patch"] == patch["version"]]
    own = [r for r in valid if r["app"] == app]
    exact = [r for r in own if build and r["build"] == build]
    if exact:
        return exact[-1]["result"]
    if own:
        return "worked in another build" if own[-1]["result"] == "works" else "broken"
    others = {r["app"]: r["result"] for r in valid}
    return "likely" if len(others) >= LIKELY_GAMES and set(others.values()) == {"works"} else "untested"


def choose(patches, text, app):
    """The patches a launch asked for by name, or every one that fits and is not known to fail, for "all"."""
    if text == "all":
        chosen = [p for p in patches.values() if fits(p, app) and state(p, app) != "broken"]
    else:
        names = [name.strip() for name in text.split(",") if name.strip()]
        unknown = [name for name in names if name not in patches]
        if unknown or not names:
            raise ValueError("no patch named %s; there are: %s" % (", ".join(unknown) or "nothing", ", ".join(patches)))
        chosen = [patches[name] for name in dict.fromkeys(names)]
        for patch in chosen:
            if not fits(patch, app):
                raise ValueError("%s is not for app %s" % (patch["id"], app))
    owner = {}
    for patch in chosen:
        for name in patch["env"]:
            if name in owner:
                raise ValueError("%s and %s both set %s: choose one" % (owner[name], patch["id"], name))
            owner[name] = patch["id"]
    return chosen


def record(folder, args):
    patches = load(folder)
    if args.patch not in patches:
        raise ValueError("no patch named " + args.patch)
    patch = patches[args.patch]
    result = {"app": args.app, "game": args.game, "build": args.build, "patch": patch["version"], "result": args.result,
              "date": datetime.date.today().isoformat(), "black": args.black, "fps": args.fps, "note": args.note}
    patch["results"].append({name: value for name, value in result.items() if value is not None})
    path = folder / (args.patch + ".json")
    path.write_text(json.dumps(patch, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    return patch


def main(argv, folder=FOLDER):
    parser = argparse.ArgumentParser(prog="patches.py", description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    verbs = parser.add_subparsers(dest="verb", required=True)
    show = verbs.add_parser("list")
    show.add_argument("app", nargs="?")
    write = verbs.add_parser("record")
    write.add_argument("patch")
    write.add_argument("app")
    write.add_argument("result", choices=("works", "broken"))
    write.add_argument("--build", required=True, help="the game's Steam build, game_build in play.sh's report")
    write.add_argument("--game", help="its name")
    write.add_argument("--black", help="the Black that ran")
    write.add_argument("--fps", nargs=2, type=int, metavar=("WITHOUT", "WITH"), help="frames per second of the same scene, which the app shows")
    write.add_argument("--note", help="what was measured, with and without the patch")
    args = parser.parse_args(argv)
    if args.app is not None and not re.fullmatch(r"[1-9]\d{0,9}", args.app):
        parser.error("not a Steam app id: " + args.app)
    try:
        if args.verb == "record":
            if not re.fullmatch(r"\d+", args.build):
                raise ValueError("not a Steam build: " + args.build)
            patch = record(folder, args)
            print("%s: %s in build %s of %s" % (label(patch), args.result, args.build, args.app))
            return 0
        for patch in load(folder).values():
            if args.app and not fits(patch, args.app):
                continue
            kind = "changes the image" if patch["changes_image"] else "same image"
            print("%s  %s  (%s)" % (label(patch), patch["name"]["en"], kind) + ("  " + state(patch, args.app) if args.app else ""))
            for r in patch["results"]:
                old = "" if r["patch"] == patch["version"] else " with version %d" % r["patch"]
                print("    %s build %s: %s%s  %s" % (r.get("game", r["app"]), r["build"] or "?", r["result"], old, r.get("note", "")))
        return 0
    except (ValueError, OSError) as error:
        print("patches.py: %s" % error, file=sys.stderr)
        return 1


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
