#!/usr/bin/env bash
# SPDX-License-Identifier: AGPL-3.0-or-later
# Copyright (C) 2026 TALA VPN contributors
#
# fetch-cores.sh — downloads the pinned engine cores into
# app/src/main/jniLibs/<abi>/ and records their SHA-256 pins.
#
# What it fetches (all from official/pinned upstream sources):
#   1. Xray-core official Android binaries (XTLS/Xray-core, MPL-2.0)
#      -> libxray.so
#   2. Aether engine executable (patterniha/Aether releases, AGPL-3.0)
#      -> libaether.so
#   3. hev-socks5-tunnel (github.com/heiher/hev-socks5-tunnel, MIT),
#      built with the Android NDK -> libhev-socks5-tunnel.so
#   4. assets/aether/CORE_VERSION + assets/xray/XRAY_VERSION
#
# Pinning / integrity contract:
#   * First-ever fetch (scripts/pins.sha256 absent) records
#     "<sha256>  <artifact-name>" for every downloaded binary.
#   * Later runs VERIFY against pins.sha256 and FAIL loudly on any
#     mismatch (possible tampering or corrupted download).
#   * If a pin for the requested artifact is missing on a later run,
#     the script fails and asks you to update pins deliberately by
#     re-running with TALA_UPDATE_PINS=1.
#
# Environment (read from the environment ONLY, never hardcoded):
#   XRAY_VERSION       e.g. v25.1.30 (default: latest stable via GitHub API)
#   AETHER_VERSION     tag of a patterniha/Aether release (default: latest)
#   AETHER_ASSET_TEMPLATE  asset name template, e.g. "Aether-android-<abi>.zip"
#   HEV_COMMIT         pinned hev-socks5-tunnel commit
#                      (default: latest main; the resolved commit is
#                      recorded in scripts/hev-commit.txt)
#   GITHUB_TOKEN       optional, used only for GitHub API rate limits
#   ANDROID_NDK_HOME   required for the hev build
#   TALA_UPDATE_PINS   set to 1 to deliberately record new pins
#
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
JNILIBS_DIR="$ROOT_DIR/app/src/main/jniLibs"
ASSETS_DIR="$ROOT_DIR/app/src/main/assets"
PINS_FILE="$ROOT_DIR/scripts/pins.sha256"
CACHE_DIR="$ROOT_DIR/.cache/cores"
HEV_COMMIT_FILE="$ROOT_DIR/scripts/hev-commit.txt"

ABIS=(arm64-v8a armeabi-v7a x86_64)

log()  { printf '[fetch-cores] %s\n' "$*"; }
fail() { printf '[fetch-cores] ERROR: %s\n' "$*" >&2; exit 1; }

# ---------------------------------------------------------------- tooling
command -v curl >/dev/null 2>&1 || fail "curl is required (apt install curl)"
command -v unzip >/dev/null 2>&1 || fail "unzip is required (apt install unzip)"
command -v sha256sum >/dev/null 2>&1 || fail "sha256sum is required"
command -v tar >/dev/null 2>&1 || fail "tar is required"

github_api() {
    # Real error on failure; GITHUB_TOKEN only ever read from the environment.
    local url="$1"
    local auth=()
    if [ -n "${GITHUB_TOKEN:-}" ]; then
        auth=(-H "Authorization: Bearer $GITHUB_TOKEN")
    fi
    curl -fsSL -H "Accept: application/vnd.github+json" "${auth[@]}" "$url" \
        || fail "GitHub API request failed: $url (set GITHUB_TOKEN if rate-limited)"
}

latest_release_tag() {
    # $1 = owner/repo
    local repo="$1"
    github_api "https://api.github.com/repos/$repo/releases/latest" \
        | grep -o '"tag_name": *"[^"]*"' | head -n1 \
        | cut -d'"' -f4 \
        || fail "could not resolve the latest release tag for $repo"
}

download() {
    # $1 = url, $2 = destination file
    local url="$1" dest="$2"
    log "downloading $url"
    curl -fSL --retry 3 --retry-delay 2 -o "$dest" "$url" \
        || fail "download failed: $url"
}

# ------------------------------------------------------------ pin control

ensure_pins_file() {
    if [ ! -f "$PINS_FILE" ]; then
        printf '# TALA VPN core binary pins: "<sha256>  <artifact-name>"\n' > "$PINS_FILE"
        log "created $PINS_FILE (first fetch: pins will be recorded)"
        FIRST_FETCH=1
    else
        FIRST_FETCH=0
    fi
}

verify_or_record() {
    # $1 = artifact name, $2 = file to hash
    local name="$1" file="$2"
    local hash
    hash="$(sha256sum "$file" | awk '{print $1}')"
    if grep -Fqx "$hash  $name" "$PINS_FILE"; then
        log "pin verified: $name"
        return 0
    fi
    if awk -v n="$name" '$2 == n { found=1 } END { exit !found }' "$PINS_FILE"; then
        fail "SHA-256 MISMATCH for $name — the downloaded binary does not match the pin in $PINS_FILE. This can mean a tampered or corrupted download. Do NOT overwrite the pin blindly; investigate first."
    fi
    if [ "$FIRST_FETCH" -eq 1 ] || [ "${TALA_UPDATE_PINS:-0}" = "1" ]; then
        printf '%s  %s\n' "$hash" "$name" >> "$PINS_FILE"
        log "pin recorded: $name ($hash)"
    else
        fail "no pin for $name in $PINS_FILE. Re-run with TALA_UPDATE_PINS=1 to record the new pin DELIBERATELY (after verifying the artifact came from the official release)."
    fi
}

# ------------------------------------------------------------- xray fetch

fetch_xray() {
    local version="${XRAY_VERSION:-$(latest_release_tag "XTLS/Xray-core")}"
    case "$version" in
        v*) ;;
        *) version="v$version" ;;
    esac
    log "Xray-core version: $version"
    mkdir -p "$CACHE_DIR"

    for abi in "${ABIS[@]}"; do
        # Upstream asset naming: arm64-v8a -> arm64-v8a, x86_64 -> amd64,
        # armeabi-v7a -> arm32-v7a (discontinued upstream; warn and skip
        # when the official release no longer carries it).
        local asset
        case "$abi" in
            arm64-v8a)    asset="Xray-android-arm64-v8a.zip" ;;
            x86_64)       asset="Xray-android-amd64.zip" ;;
            armeabi-v7a)  asset="Xray-android-arm32-v7a.zip" ;;
            *)            asset="Xray-android-$abi.zip" ;;
        esac
        local zip_path="$CACHE_DIR/$asset"
        local url="https://github.com/XTLS/Xray-core/releases/download/$version/$asset"
        if ! curl -fsSL --retry 2 --retry-delay 2 -o "$zip_path" "$url"; then
            log "WARNING: $asset is not published by the official $version release — skipping libxray.so for $abi (the engine reports NATIVE_LIBRARY_MISSING on this ABI)"
            rm -f "$zip_path"
            continue
        fi
        verify_or_record "$asset" "$zip_path"

        local out_dir="$JNILIBS_DIR/$abi"
        mkdir -p "$out_dir"
        rm -rf "$CACHE_DIR/xray-extract-$abi"
        mkdir -p "$CACHE_DIR/xray-extract-$abi"
        unzip -q -o "$zip_path" -d "$CACHE_DIR/xray-extract-$abi"

        # The official zips ship the executable as "xray" (plus geo assets).
        local binary
        binary="$(find "$CACHE_DIR/xray-extract-$abi" -maxdepth 2 -type f -name 'xray' | head -n1)"
        [ -n "$binary" ] || fail "the Xray zip for $abi did not contain the 'xray' executable — did the release layout change? Inspect $zip_path"
        install -m 0755 "$binary" "$out_dir/libxray.so"
        log "installed $out_dir/libxray.so"
    done

    mkdir -p "$ASSETS_DIR/xray"
    printf '%s\n' "$version" > "$ASSETS_DIR/xray/XRAY_VERSION"
    log "wrote $ASSETS_DIR/xray/XRAY_VERSION ($version)"
}

# ----------------------------------------------------------- aether fetch

fetch_aether() {
    local repo="patterniha/Aether"
    local version="${AETHER_VERSION:-$(latest_release_tag "$repo")}"
    log "Aether version: $version"
    local template="${AETHER_ASSET_TEMPLATE:-aether-android-<abi>.tar.gz}"
    case "$template" in
        *"<abi>"*) ;;
        *) fail "AETHER_ASSET_TEMPLATE must contain the <abi> placeholder (got: $template)" ;;
    esac

    for abi in "${ABIS[@]}"; do
        # Upstream ABI naming in release assets:
        #   arm64-v8a -> arm64, armeabi-v7a -> armv7, x86_64 -> x86_64
        local upstream_abi="$abi"
        case "$abi" in
            arm64-v8a)   upstream_abi="arm64" ;;
            armeabi-v7a) upstream_abi="armv7" ;;
        esac
        local asset="${template//<abi>/$upstream_abi}"
        asset="${asset//<version>/$version}"
        local asset_path="$CACHE_DIR/$asset"
        local url="https://github.com/$repo/releases/download/$version/$asset"
        download "$url" "$asset_path"
        verify_or_record "$asset" "$asset_path"

        local out_dir="$JNILIBS_DIR/$abi"
        mkdir -p "$out_dir"
        rm -rf "$CACHE_DIR/aether-extract-$abi"
        mkdir -p "$CACHE_DIR/aether-extract-$abi"

        case "$asset" in
            *.zip) unzip -q -o "$asset_path" -d "$CACHE_DIR/aether-extract-$abi" ;;
            *.tar.gz|*.tgz) tar -xzf "$asset_path" -C "$CACHE_DIR/aether-extract-$abi" ;;
            *) fail "unsupported Aether asset format: $asset (zip or .tar.gz)" ;;
        esac

        # The asset carries the core executable; upstream names it "aether"
        # or "libaether.so" depending on the packaging.
        local binary
        binary="$(find "$CACHE_DIR/aether-extract-$abi" -maxdepth 3 -type f \( -name 'aether' -o -name 'libaether.so' \) | head -n1)"
        if [ -z "$binary" ]; then
            fail "no 'aether'/'libaether.so' executable found inside $asset. If the release names its asset differently, set AETHER_ASSET_TEMPLATE (e.g. 'aether-<version>-android-<abi>.tar.gz') and inspect $asset_path"
        fi
        install -m 0755 "$binary" "$out_dir/libaether.so"
        log "installed $out_dir/libaether.so"
    done

    mkdir -p "$ASSETS_DIR/aether"
    printf '%s\n' "$version" > "$ASSETS_DIR/aether/CORE_VERSION"
    log "wrote $ASSETS_DIR/aether/CORE_VERSION ($version)"
}

# -------------------------------------------------------------- hev fetch

fetch_hev() {
    command -v git >/dev/null 2>&1 || fail "git is required for hev-socks5-tunnel"

    # Prebuilt path: when TALA_HEV_PREBUILT=1 (or no NDK is available),
    # fetch the OFFICIAL android binaries from the heiher/hev-socks5-tunnel
    # release instead of building from source. Same integrity contract:
    # every binary is hashed and pinned.
    if [ "${TALA_HEV_PREBUILT:-0}" = "1" ] || [ -z "${ANDROID_NDK_HOME:-}" ]; then
        local repo="heiher/hev-socks5-tunnel"
        local version="${HEV_VERSION:-$(latest_release_tag "$repo")}"
        log "hev-socks5-tunnel (official prebuilt): $version"
        for abi in "${ABIS[@]}"; do
            local asset="hev-socks5-tunnel-android-$abi"
            local asset_path="$CACHE_DIR/$asset"
            local url="https://github.com/$repo/releases/download/$version/$asset"
            download "$url" "$asset_path"
            verify_or_record "$asset" "$asset_path"
            local out_dir="$JNILIBS_DIR/$abi"
            mkdir -p "$out_dir"
            install -m 0755 "$asset_path" "$out_dir/libhev-socks5-tunnel.so"
            log "installed $out_dir/libhev-socks5-tunnel.so"
        done
        if ! grep -Fqx "# hev-socks5-tunnel $version (official release binaries)" "$PINS_FILE"; then
            printf '# hev-socks5-tunnel %s (official release binaries)\n' "$version" >> "$PINS_FILE"
        fi
        printf '%s\n' "$version" > "$HEV_COMMIT_FILE"
        log "hev-socks5-tunnel prebuilt version: $version (recorded)"
        return 0
    fi

    # Resolve the NDK: ANDROID_NDK_HOME first, then the standard SDK layout.
    if [ -z "${ANDROID_NDK_HOME:-}" ]; then
        if [ -x "${ANDROID_HOME:-/nonexistent}/ndk-build" ]; then
            export ANDROID_NDK_HOME="${ANDROID_HOME}/ndk-build"
        elif [ -n "${ANDROID_HOME:-}" ] && compgen -G "$ANDROID_HOME/ndk/*/ndk-build" >/dev/null; then
            export ANDROID_NDK_HOME="$(compgen -G "$ANDROID_HOME/ndk/*/ndk-build" | head -n1 | xargs dirname)"
        fi
    fi
    [ -n "${ANDROID_NDK_HOME:-}" ] || fail "ANDROID_NDK_HOME is required to build hev-socks5-tunnel (or set ANDROID_HOME with an installed NDK)"
    [ -x "$ANDROID_NDK_HOME/ndk-build" ] || fail "$ANDROID_NDK_HOME/ndk-build not found — is ANDROID_NDK_HOME set correctly?"
    command -v make >/dev/null 2>&1 || fail "make is required for the hev build"

    local src="$CACHE_DIR/hev-socks5-tunnel"
    if [ -n "${HEV_COMMIT:-}" ]; then
        rm -rf "$src"
        git clone --quiet https://github.com/heiher/hev-socks5-tunnel "$src" \
            || fail "git clone of hev-socks5-tunnel failed"
        git -C "$src" checkout --quiet "$HEV_COMMIT" \
            || fail "HEV_COMMIT=$HEV_COMMIT does not exist in hev-socks5-tunnel"
        log "hev-socks5-tunnel pinned to $HEV_COMMIT"
    else
        if [ ! -d "$src/.git" ]; then
            rm -rf "$src"
            git clone --quiet https://github.com/heiher/hev-socks5-tunnel "$src" \
                || fail "git clone of hev-socks5-tunnel failed"
        fi
        git -C "$src" fetch --quiet origin main \
            || fail "git fetch of hev-socks5-tunnel main failed"
        git -C "$src" checkout --quiet origin/main
        local resolved
        resolved="$(git -C "$src" rev-parse HEAD)"
        printf '%s\n' "$resolved" > "$HEV_COMMIT_FILE"
        log "hev-socks5-tunnel: unpinned (latest main); resolved commit $resolved recorded in $HEV_COMMIT_FILE — pin HEV_COMMIT for reproducible builds"
    fi

    local resolved
    resolved="$(git -C "$src" rev-parse HEAD)"
    # The hev source pin IS the commit hash; it is recorded as a comment
    # in pins.sha256 (the file's hash lines are reserved for binaries)
    # and in scripts/hev-commit.txt for the CI log.
    if ! grep -Fqx "# hev-socks5-tunnel $resolved" "$PINS_FILE"; then
        printf '# hev-socks5-tunnel %s\n' "$resolved" >> "$PINS_FILE"
    fi
    printf '%s\n' "$resolved" > "$HEV_COMMIT_FILE"
    log "hev-socks5-tunnel source commit: $resolved (recorded)"

    ( cd "$src" && "$ANDROID_NDK_HOME/ndk-build" -j"$(nproc)" ) \
        || fail "ndk-build failed for hev-socks5-tunnel"

    for abi in "${ABIS[@]}"; do
        local built="$src/libs/$abi/libhev-socks5-tunnel.so"
        [ -f "$built" ] || fail "ndk-build did not produce $built (produced: $(ls "$src/libs" 2>/dev/null | tr '\n' ' '))"
        local out_dir="$JNILIBS_DIR/$abi"
        mkdir -p "$out_dir"
        install -m 0755 "$built" "$out_dir/libhev-socks5-tunnel.so"
        log "installed $out_dir/libhev-socks5-tunnel.so"
    done
}

# ------------------------------------------------------------------- main

mkdir -p "$CACHE_DIR"
ensure_pins_file
fetch_xray
fetch_aether
fetch_hev

log "done. Verify with scripts/verify-build.sh"
