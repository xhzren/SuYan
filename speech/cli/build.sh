#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
set -euo pipefail
cd "$(dirname "$0")"
work=$(mktemp -d)
trap 'rm -rf -- "$work"' EXIT
tar -xzf tinyasr-source.tar.gz -C "$work"
patch -s -d "$work" -p1 < japanese-timing.patch
compile() {
    local flags=()
    if [[ "$target" == armv7-linux-androideabi ]]; then flags+=(-C target-feature=+neon); fi
    rustc "${flags[@]}" --edition=2024 -C opt-level=3 -C panic=abort -C codegen-units=1 \
        --remap-path-prefix="$work=tinyasr" "$@"
}
build() {
    compile --crate-name tinyasr --crate-type rlib --cfg 'feature="std"' \
        --target "$target" "$work/src/lib.rs" -o "$work/libtinyasr.rlib"
    compile --target "$target" --extern "tinyasr=$work/libtinyasr.rlib" \
        -C strip=symbols main.rs "$@"
}
if [[ ${1:-} == --host ]]; then
    target=$(rustc -vV | sed -n 's/^host: //p')
    build -o "${2:?supply absolute output path}"
    exit
fi
bin="${ANDROID_NDK_HOME:?Set ANDROID_NDK_HOME}/toolchains/llvm/prebuilt/linux-x86_64/bin"
for pair in x86:i686-linux-android armeabi-v7a:armv7-linux-androideabi arm64-v8a:aarch64-linux-android x86_64:x86_64-linux-android; do
    abi=${pair%:*}
    if [[ $# -gt 0 && " $* " != *" $abi "* ]]; then continue; fi
    target=${pair#*:}
    triple=${target/armv7-linux/armv7a-linux}
    dir="../src/main/jniLibs/$abi"
    mkdir -p "$dir"
    echo "Building $target"
    build -C linker="$bin/clang" -C link-arg="--target=${triple}26" \
        -C link-arg=-Wl,-z,max-page-size=16384 -C link-arg=-Wl,-z,relro,-z,now \
        -o "$dir/libtinyasr_srt.so"
done
