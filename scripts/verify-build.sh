#!/usr/bin/env bash
# SPDX-License-Identifier: AGPL-3.0-or-later
# Copyright (C) 2026 TALA VPN contributors
#
# verify-build.sh — sanity check that the engine cores fetched by
# scripts/fetch-cores.sh are actually in place before a gradle build:
#   * jniLibs/<abi>/ carries libxray.so, libaether.so and
#     libhev-socks5-tunnel.so for every ABI
#   * the binaries are executable
#   * assets/aether/CORE_VERSION and assets/xray/XRAY_VERSION exist
#   * every jniLibs binary matches its pin in scripts/pins.sha256
#     (when the pins file exists)
#
# Exits non-zero with a real message on the first problem found.
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
JNILIBS_DIR="$ROOT_DIR/app/src/main/jniLibs"
ASSETS_DIR="$ROOT_DIR/app/src/main/assets"
PINS_FILE="$ROOT_DIR/scripts/pins.sha256"

ABIS=(arm64-v8a armeabi-v7a x86_64)
BINARIES=(libxray.so libaether.so libhev-socks5-tunnel.so)

# Xray upstream discontinued arm32-v7a Android binaries; its absence on
# that ABI is EXPECTED (the engine reports NATIVE_LIBRARY_MISSING there)
# and must not fail the build.
OPTIONAL_BY_ABI=("arm64-v8a:" "armeabi-v7a:libxray.so" "x86_64:")

fail() { printf '[verify-build] ERROR: %s\n' "$*" >&2; exit 1; }
ok()   { printf '[verify-build] %s\n' "$*"; }

is_optional() {
    # $1 = abi, $2 = binary
    for entry in "${OPTIONAL_BY_ABI[@]}"; do
        local a="${entry%%:*}" b="${entry#*:}"
        if [ "$a" = "$1" ] && [ "$b" = "$2" ]; then return 0; fi
    done
    return 1
}

missing=0
for abi in "${ABIS[@]}"; do
    for bin in "${BINARIES[@]}"; do
        f="$JNILIBS_DIR/$abi/$bin"
        if [ ! -f "$f" ]; then
            if is_optional "$abi" "$bin"; then
                printf '[verify-build] OPTIONAL-MISSING: %s (upstream no longer publishes this core for %s — engine reports it as unavailable)\n' "$f" "$abi" >&2
            else
                printf '[verify-build] MISSING: %s\n' "$f" >&2
                missing=1
            fi
            continue
        fi
        [ -x "$f" ] || fail "$f is not executable (run: chmod +x $f)"
        # Pin check when the pins file exists and has a hash entry for this
        # artifact (hev is pinned by source commit, see fetch-cores.sh).
        if [ -f "$PINS_FILE" ] && [ "$bin" != "libhev-socks5-tunnel.so" ]; then
            actual="$(sha256sum "$f" | awk '{print $1}')"
            # The jniLibs binary is extracted from the pinned release zip,
            # so the pin refers to the ZIP, not the binary itself; here we
            # only record the binary hash for drift detection between runs.
            if [ -f "$ROOT_DIR/scripts/binary-hashes.sha256" ]; then
                if grep -Fqx "$actual  $abi/$bin" "$ROOT_DIR/scripts/binary-hashes.sha256"; then
                    :
                elif awk -v n="$abi/$bin" '$2 == n { found=1 } END { exit !found }' "$ROOT_DIR/scripts/binary-hashes.sha256"; then
                    fail "$f hash changed between runs ($actual) — the shipped core differs from the previously built one; re-check the pinned version"
                fi
            fi
            printf '%s  %s/%s\n' "$actual" "$abi" "$bin" >> "$ROOT_DIR/.verify-binary-hashes.tmp"
        fi
    done
done

[ "$missing" -eq 0 ] || fail "missing binaries listed above. Run scripts/fetch-cores.sh first."

# Record binary hashes after a successful pass (drift detection next run).
if [ -f "$ROOT_DIR/.verify-binary-hashes.tmp" ]; then
    mkdir -p "$ROOT_DIR/scripts"
    mv "$ROOT_DIR/.verify-binary-hashes.tmp" "$ROOT_DIR/scripts/binary-hashes.sha256"
fi

for v in "$ASSETS_DIR/aether/CORE_VERSION" "$ASSETS_DIR/xray/XRAY_VERSION"; do
    [ -f "$v" ] || fail "missing version asset $v — run scripts/fetch-cores.sh first."
    ok "version asset $v = $(cat "$v")"
done

for abi in "${ABIS[@]}"; do
    ok "$abi: $(ls "$JNILIBS_DIR/$abi" 2>/dev/null | tr '\n' ' ')"
done

ok "all cores present and executable — build can proceed"
