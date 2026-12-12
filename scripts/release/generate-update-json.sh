#!/usr/bin/env bash
set -euo pipefail

fail() {
    printf 'error: %s\n' "$*" >&2
    exit 1
}

usage() {
    cat <<'EOF'
Usage:
  generate-update-json.sh \
    --version-code 1010071 \
    --version-name 1.0.29 \
    --tag v1.0.29 \
    --apk dist/ClioPlayer-1.0.29-craft.apk \
    --repository qqqsjy99/clio-player \
    --output dist/update.json \
    [--notes-asset RELEASE_NOTES.md] \
    [--previous-version-code 1010070]
EOF
}

version_code=""
version_name=""
tag=""
apk=""
repository=""
output=""
notes_asset="RELEASE_NOTES.md"
previous_version_code=""

while [[ $# -gt 0 ]]; do
    case "$1" in
        --version-code) version_code="${2:-}"; shift 2 ;;
        --version-name) version_name="${2:-}"; shift 2 ;;
        --tag) tag="${2:-}"; shift 2 ;;
        --apk) apk="${2:-}"; shift 2 ;;
        --repository) repository="${2:-}"; shift 2 ;;
        --output) output="${2:-}"; shift 2 ;;
        --notes-asset) notes_asset="${2:-}"; shift 2 ;;
        --previous-version-code) previous_version_code="${2:-}"; shift 2 ;;
        --help|-h) usage; exit 0 ;;
        *) fail "unknown argument: $1" ;;
    esac
done

[[ "$version_code" =~ ^[1-9][0-9]*$ ]] ||
    fail "--version-code must be a positive integer"
[[ "$version_name" =~ ^[0-9]+\.[0-9]+\.[0-9]+$ ]] ||
    fail "--version-name must be MAJOR.MINOR.PATCH"
[[ "$tag" == "v$version_name" ]] ||
    fail "--tag must be v$version_name"
[[ "$repository" =~ ^[A-Za-z0-9][A-Za-z0-9-]*/[A-Za-z0-9_-][A-Za-z0-9_.-]*$ ]] ||
    fail "--repository must be owner/repository"
[[ -f "$apk" ]] || fail "APK not found: $apk"
[[ -n "$output" ]] || fail "--output is required"
[[ "$notes_asset" =~ ^[A-Za-z0-9][A-Za-z0-9_.+-]*$ ]] ||
    fail "--notes-asset contains unsupported characters"

apk_asset="$(basename "$apk")"
[[ "$apk_asset" =~ ^[A-Za-z0-9][A-Za-z0-9_.+-]*\.apk$ ]] ||
    fail "APK asset name must be a safe name ending in .apk"

if [[ -n "$previous_version_code" ]]; then
    [[ "$previous_version_code" =~ ^[1-9][0-9]*$ ]] ||
        fail "--previous-version-code must be a positive integer"
    (( version_code > previous_version_code )) ||
        fail "versionCode $version_code must be greater than $previous_version_code"
fi

command -v jq >/dev/null || fail "jq is required"

apk_size="$(wc -c < "$apk" | tr -d '[:space:]')"
[[ "$apk_size" =~ ^[1-9][0-9]*$ ]] || fail "failed to read APK size"

release_root="https://github.com/$repository/releases/download/$tag"
apk_url="$release_root/$apk_asset"
release_note_url="$release_root/$notes_asset"

mkdir -p "$(dirname "$output")"
tmp_output="$output.tmp.$$"
trap 'rm -f "$tmp_output"' EXIT

jq -n \
    --argjson versionCode "$version_code" \
    --arg versionName "$version_name" \
    --arg releaseNoteURL "$release_note_url" \
    --arg apkURL "$apk_url" \
    --argjson apkSize "$apk_size" \
    '{
      VersionCode: $versionCode,
      VersionName: $versionName,
      ReleaseNoteURL: $releaseNoteURL,
      APKURL: $apkURL,
      APKSize: $apkSize
    }' > "$tmp_output"

jq -e \
    --arg repository "$repository" \
    --arg tag "$tag" \
    --arg apk_asset "$apk_asset" \
    --arg notes_asset "$notes_asset" \
    --arg version_name "$version_name" \
    --argjson version_code "$version_code" \
    --argjson apk_size "$apk_size" '
      (keys | sort) == (["APKSize", "APKURL", "ReleaseNoteURL", "VersionCode", "VersionName"] | sort)
      and .VersionCode == $version_code
      and .APKSize == $apk_size
      and .VersionName == $version_name
      and .APKURL == ("https://github.com/" + $repository + "/releases/download/" + $tag + "/" + $apk_asset)
      and .ReleaseNoteURL == ("https://github.com/" + $repository + "/releases/download/" + $tag + "/" + $notes_asset)
      and (.APKURL | endswith(".apk"))
    ' "$tmp_output" >/dev/null ||
    fail "generated update.json failed schema/whitelist validation"

mv "$tmp_output" "$output"
trap - EXIT
printf 'wrote %s (version=%s code=%s apk=%s bytes)\n' \
    "$output" "$version_name" "$version_code" "$apk_size"
