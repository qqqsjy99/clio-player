#!/usr/bin/env bash
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
VERSION_FILE="${VERSION_FILE:-$ROOT/version.properties}"
TAG="${1:-${GITHUB_REF_NAME:-}}"

fail() {
    printf 'error: %s\n' "$*" >&2
    exit 1
}

[[ -n "$TAG" ]] || fail "usage: $0 vX.Y.Z (or set GITHUB_REF_NAME)"
[[ -f "$VERSION_FILE" ]] || fail "missing $VERSION_FILE"

version_name="$(sed -n 's/^versionName=//p' "$VERSION_FILE" | head -1)"
version_code="$(sed -n 's/^versionCode=//p' "$VERSION_FILE" | head -1)"

[[ "$version_name" =~ ^[0-9]+\.[0-9]+\.[0-9]+$ ]] ||
    fail "versionName must be MAJOR.MINOR.PATCH, got '$version_name'"
[[ "$version_code" =~ ^[1-9][0-9]*$ ]] ||
    fail "versionCode must be a positive integer, got '$version_code'"
[[ "$TAG" == "v$version_name" ]] ||
    fail "tag '$TAG' does not match versionName '$version_name'"

git -C "$ROOT" rev-parse -q --verify "refs/tags/$TAG" >/dev/null ||
    fail "tag '$TAG' does not exist in this checkout"

previous_commit="$(git -C "$ROOT" rev-parse "$TAG^{commit}^")"
previous_tag="$(
    git -C "$ROOT" tag \
        --merged "$previous_commit" \
        --list 'v[0-9]*' \
        --sort=-version:refname |
        head -1
)"

previous_version_code=""
if [[ -n "$previous_tag" ]]; then
    previous_props="$(git -C "$ROOT" show "$previous_tag:version.properties" 2>/dev/null || true)"
    if [[ -n "$previous_props" ]]; then
        previous_version_code="$(
            printf '%s\n' "$previous_props" |
                sed -n 's/^versionCode=//p' |
                head -1
        )"
    else
        previous_version_code="$(
            git -C "$ROOT" show "$previous_tag:app/build.gradle.kts" |
                sed -nE 's/.*versionCode = ([0-9]+).*/\1/p' |
                head -1
        )"
    fi

    [[ "$previous_version_code" =~ ^[1-9][0-9]*$ ]] ||
        fail "could not read versionCode from previous tag '$previous_tag'"
    (( version_code > previous_version_code )) ||
        fail "versionCode $version_code must be greater than $previous_tag's $previous_version_code"
fi

printf 'version=%s code=%s tag=%s previous_tag=%s previous_code=%s\n' \
    "$version_name" "$version_code" "$TAG" "${previous_tag:-none}" "${previous_version_code:-none}"

if [[ -n "${GITHUB_OUTPUT:-}" ]]; then
    {
        printf 'version_name=%s\n' "$version_name"
        printf 'version_code=%s\n' "$version_code"
        printf 'previous_tag=%s\n' "$previous_tag"
        printf 'previous_version_code=%s\n' "$previous_version_code"
    } >> "$GITHUB_OUTPUT"
fi
