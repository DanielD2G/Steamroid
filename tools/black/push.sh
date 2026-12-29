#!/bin/bash
# Loads a Black into an installed Steamroid without rebuilding the APK, next to the ones already there. The next game
# uses it, with no restart of the app.
#   push.sh <Black checkout> [--name NAME] [--no-select] [--release]
#                                                          builds that checkout (black and its display library)
#   push.sh <black binary>   [--name NAME] [--no-select]   loads a finished aarch64-linux-android build, with the
#                                                          bundled display library
#   push.sh --list         name, build, bytes and * for the default, separated by tabs
#   push.sh --use NAME     makes an installed version the default; "bundled" is the Black inside the APK
#   push.sh --clear        the same as --use bundled
# NAME is the checkout's folder or the binary's file name unless given. Pushing a name again replaces that version, and
# only the files that changed are sent. --no-select leaves the default as it was.
# A checkout with tools/android-fast gets that quicker, less optimised build, and its version says "fast". --release, or
# BLACK_FAST=0, makes the release build, which is the one to measure frame rates with.
# Standard output is key=value lines (name, build, sent, selected, build_seconds, push_seconds); the rest goes to
# standard error. Exit codes: 1 device or transfer, 2 usage, 3 not an ARM64 program, 4 Steamroid was never opened,
# 5 the build failed, 6 no such version.
# Needs a device reservation: ADB_SERIAL and DD_LEASE, see docs/device-reservations.md.
# The layout on the device is shared with black/BlackVersions.kt.
set -euo pipefail
export LC_ALL=C
root=$(CDPATH= cd -- "$(dirname -- "${BASH_SOURCE[0]}")/../.." && pwd)
export DROIDDECK_PACKAGE=${DROIDDECK_PACKAGE:-com.danielg.steamroid}
remote="/sdcard/Android/data/$DROIDDECK_PACKAGE/files/black"
name_rule='^[A-Za-z0-9]([A-Za-z0-9._ -]{0,38}[A-Za-z0-9])?$'

fail() { echo "push.sh: $2" >&2; exit "$1"; }
usage() { fail 2 "usage: push.sh <Black checkout | black binary> [--name NAME] [--no-select] [--release] | --list | --use NAME | --clear"; }
adb() { "$root/tools/droiddeckctl" adb "$@"; }
hash_of() { shasum -a 256 "$1" | cut -d' ' -f1; }
valid_name() { [[ "$1" =~ $name_rule ]] && [[ "$(tr '[:upper:]' '[:lower:]' <<<"$1")" != bundled ]]; }

export BLACK_FAST=${BLACK_FAST:-1}
source= name= action=push select=yes
while (($#)); do
    case $1 in
        --name) [[ $# -ge 2 ]] || usage; name=$2; shift; valid_name "$name" || fail 2 "invalid name: $name (letters, digits, spaces, . _ -; up to 40; not \"bundled\")" ;;
        --no-select) select=no ;;
        --release) BLACK_FAST=0 ;;
        --list) action=list ;;
        --use) [[ $# -ge 2 ]] || usage; action=use; name=$2; shift ;;
        --clear) action=use name=bundled ;;
        -*) usage ;;
        *) [[ -z "$source" ]] || usage; source=$1 ;;
    esac
    shift
done
[[ $action == push && -n "$source" || $action != push && -z "$source" ]] || usage

# Before versions had names there was one Black at the top of the folder; the app would make it the default.
prepare="[ -d ${remote%/black} ] || exit 4
mkdir -p $remote/versions && cd $remote || exit 1
if [ -f black ]; then
    rm -rf versions/pushed && mkdir versions/pushed || exit 1
    for f in version libscreen.so black; do [ ! -f \$f ] || mv \$f versions/pushed/ || exit 1; done
    [ -f default ] || echo pushed > default
fi"
on_device() {
    local code=0
    adb shell "$prepare
$1" || code=$?
    [[ $code != 4 ]] || fail 4 "open Steamroid once first"
    return $code
}

if [[ $action == list ]]; then
    on_device "chosen=\$(cat default 2>/dev/null)
[ -f \"versions/\$chosen/black\" ] || chosen=bundled
[ \"\$chosen\" = bundled ] && mark='*' || mark=
printf 'bundled\t\t\t%s\n' \"\$mark\"
for d in versions/*/; do
    d=\${d%/}; [ -f \"\$d/black\" ] || continue
    n=\${d#versions/}; [ \"\$n\" = \"\$chosen\" ] && mark='*' || mark=
    printf '%s\t%s\t%s\t%s\n' \"\$n\" \"\$(cat \"\$d/version\" 2>/dev/null)\" \"\$(stat -c %s \"\$d/black\")\" \"\$mark\"
done" || fail 1 "could not read the versions"
    exit
fi

choose() { printf "printf '%%s\\\\n' '%s' > default.partial && mv -f default.partial default" "$1"; }

if [[ $action == use ]]; then
    if [[ "$name" == bundled ]]; then installed=true
    elif valid_name "$name"; then installed="[ -f 'versions/$name/black' ]"
    else fail 6 "no version named $name"; fi
    code=0
    on_device "$installed || exit 6
$(choose "$name")" || code=$?
    [[ $code != 6 ]] || fail 6 "no version named $name; see push.sh --list"
    [[ $code == 0 ]] || fail 1 "could not choose $name"
    echo "name=$name"
    echo "selected=yes"
    exit
fi

work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
started=$SECONDS
if [[ -d "$source" ]]; then
    source=$(cd "$source" && pwd)
    BLACK_SOURCE="$source" "$root/tools/black/build.sh" "$work/jni" >&2 || fail 5 "$source did not build"
    binary="$work/jni/arm64-v8a/libblackrun.so"
    screen="$work/jni/arm64-v8a/libscreen.so"
    build=$(git -C "$source" rev-parse --short HEAD) || fail 5 "$source is not a git checkout"
    [[ -z "$(git -C "$source" status --porcelain --untracked-files=no)" ]] || build+="+"
    [[ $BLACK_FAST != 1 || ! -x "$source/tools/android-fast" ]] || build+=" fast"
elif [[ -f "$source" ]]; then
    binary=$source
    screen=
    build=$(hash_of "$source" | cut -c1-8)
else
    fail 2 "no such checkout or binary: $source"
fi
build_seconds=$((SECONDS - started))
[[ "$(xxd -p -l 20 "$binary" | tr -d '\n')" == 7f454c4602*b700 ]] || fail 3 "not an ARM64 ELF: $binary"
if [[ -z "$name" ]]; then
    name=$(basename "$source" | sed -E 's/[^A-Za-z0-9._ -]+/-/g; s/^[._ -]+//' | cut -c1-40 | sed -E 's/[._ -]+$//')
    valid_name "$name" || name=black
fi

started=$SECONDS
stage=".push-$$-$RANDOM"
there=$(on_device "cd 'versions/$name' 2>/dev/null || exit 0
for f in black libscreen.so; do [ ! -f \$f ] || sha256sum \$f; done") || { code=$?; [[ $code == 4 ]] && exit 4; fail 1 "could not read the device"; }
hash_there() { awk -v f="$1" '{ sub(/\r$/, ""); if ($2 == f) print $1 }' <<<"$there"; }

sent=() fill=
send() {
    if [[ "$(hash_of "$1")" == "$(hash_there "$2")" ]]; then
        fill+="cp 'versions/$name/$2' $stage/$2 && "
    else
        sent+=("$2")
    fi
}
send "$binary" black
if [[ -n "$screen" ]]; then send "$screen" libscreen.so; elif [[ -n "$(hash_there libscreen.so)" ]]; then sent+=("-libscreen.so"); fi
printf '%s\n' "$build" > "$work/version"
[[ $select == no ]] && finish=true || finish=$(choose "$name")
if ((${#sent[@]})); then
    # The version is put together beside the others and renamed into place, so a game never finds half of one.
    trap 'rm -rf "$work"; adb shell "rm -rf $remote/$stage" >&2 || true' EXIT
    on_device "find . -maxdepth 1 -name '.push-*' -mmin +60 -exec rm -rf {} +
mkdir $stage" >&2 || fail 1 "could not write to the device"
    for file in "${sent[@]}"; do
        case $file in
            black) adb push "$binary" "$remote/$stage/black" >&2 || fail 1 "the transfer failed" ;;
            libscreen.so) adb push "$screen" "$remote/$stage/libscreen.so" >&2 || fail 1 "the transfer failed" ;;
        esac
    done
    on_device "${fill}printf '%s\n' '$build' > $stage/version || exit 1
[ \"\$(sha256sum < $stage/black | cut -d' ' -f1)\" = $(hash_of "$binary") ] || exit 1
if [ -d 'versions/$name' ]; then mv 'versions/$name' $stage.old || exit 1; fi
mv $stage 'versions/$name' || { mv $stage.old 'versions/$name'; exit 1; }
rm -rf $stage.old
$finish" >&2 || fail 1 "could not store $name"
else
    on_device "printf '%s\n' '$build' > version.partial && mv -f version.partial 'versions/$name/version' && $finish" >&2 || fail 1 "could not store $name"
fi
trap 'rm -rf "$work"' EXIT
echo "name=$name"
echo "build=$build"
echo "sent=$([[ ${#sent[@]} == 0 ]] && echo none || (IFS=,; echo "${sent[*]}"))"
echo "selected=$select"
echo "build_seconds=$build_seconds"
echo "push_seconds=$((SECONDS - started))"
echo "Black $name ($build) is ready for the next game." >&2
