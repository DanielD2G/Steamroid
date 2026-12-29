#!/bin/bash
# Builds Black and its display library as jniLibs, from the pinned submodule or the checkout in BLACK_SOURCE.
# BLACK_FAST=1 uses the checkout's quick build, if it has one: for trying changes, not for measuring frame rates.
set -euo pipefail
root=$(CDPATH= cd -- "$(dirname -- "${BASH_SOURCE[0]}")/../.." && pwd)
out=${1:?usage: build.sh <jniLibs dir>}
[[ "$out" = /* ]] || out="$PWD/$out"
black=${BLACK_SOURCE:-"$root/external/Black"}
[[ -f "$black/Cargo.toml" ]] || { echo "Missing external/Black: run git submodule update --init external/Black" >&2; exit 1; }
[[ -f "$root/external/ZeroFG/src/zerofg.cc" ]] || { echo "Missing external/ZeroFG: run git submodule update --init external/ZeroFG" >&2; exit 1; }
export ANDROID_HOME=${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/Library/Android/sdk}}
# Black pins its own NDK; the rest of the app uses the one in tools/ci/toolchains.env.
export ANDROID_NDK_HOME=${BLACK_NDK_HOME:-$ANDROID_HOME/ndk/27.3.13750724}
export PATH="$HOME/.cargo/bin:$PATH"
case $(uname) in Darwin) host=darwin-x86_64 ;; *) host=linux-x86_64 ;; esac
bin="$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/$host/bin"
[[ -x "$bin/llvm-strip" ]] || { echo "Black needs NDK 27.3.13750724 under $ANDROID_HOME/ndk" >&2; exit 1; }

abi="$out/arm64-v8a"
mkdir -p "$abi"
if [[ "${BLACK_FAST:-0}" == 1 && -x "$black/tools/android-fast" ]]; then
    binary=$(cd "$black" && tools/android-fast)
    cp "$binary" "$abi/libblackrun.so"
else
    (cd "$black" && BLACK_TEST_DISPLAY=1 tools/android-build)
    "$bin/llvm-strip" -o "$abi/libblackrun.so" "$black/target/lab/aarch64-linux-android/release/black"
fi

source="$root/app/src/main/cpp/steamroid"
shaders=$(mktemp -d)
trap 'rm -rf "$shaders"' EXIT
for shader in "$source"/shaders/*.{vert,frag,comp}; do
    "$ANDROID_NDK_HOME/shader-tools/$host/glslc" --target-env=vulkan1.3 -O -w -DDD_HALF -mfmt=c "$shader" -o "$shaders/${shader##*/}.inc"
done
zerofg="$root/external/ZeroFG"
objects=()
for part in zerofg df/df_context rc7/rc7_context hud/hud_layer; do
    objects+=("$shaders/${part##*/}.o")
    "$bin/aarch64-linux-android31-clang++" -O2 -w -std=c++20 -fno-exceptions -fno-rtti -fPIC -fvisibility=hidden \
        -I"$zerofg/include" -I"$zerofg/src" -I"$zerofg/shaders/prebuilt/rc3" -c "$zerofg/src/$part.cc" -o "${objects[${#objects[@]}-1]}"
done
"$bin/aarch64-linux-android31-clang++" -O3 -Wall -Wextra -Werror -std=c++20 -fno-exceptions -fno-rtti -static-libstdc++ \
    -Wl,-z,max-page-size=16384 -Wl,--no-undefined -Wl,-s -Wl,--exclude-libs,ALL -fPIC -shared \
    -I"$black/android" -I"$shaders" -isystem "$zerofg/include" \
    "$source/screen.cpp" "${objects[@]}" -landroid -lnativewindow -lEGL -lGLESv3 -lvulkan -lm -llog -o "$abi/libscreen.so"
