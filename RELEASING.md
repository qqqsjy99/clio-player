# Releasing Clio Player

Version values live only in `version.properties`. `versionName` is the semantic
version without the `Clio` / `-craft` branding suffix. Every release increments
both the semantic patch version and the monotonic `versionCode`:

```bash
./gradlew bumpVersion
# Optional: -PbumpPart=major or -PbumpPart=minor
```

Craft builds require the production repository. Omitting it is a hard build
error because feedback and update entries would otherwise disappear silently:

```bash
./gradlew :app:assembleCraft \
  -PclioOptimizeCraft=true \
  -PclioCraftDebuggable=false \
  -PclioGithubRepository=qqqsjy99/clio-player \
  --max-workers=2
```

`assembleCraft` with `-PclioCraftDebuggable=false` fails when no release
keystore is configured, so a debug-signed package cannot be produced by
accident. Local debug-signed test builds must opt in explicitly with
`-PclioAllowDebugSigning=true`; the release workflow never passes it.

`-PclioUpdateFeedUrl=https://.../update.json` is a build-time-only override for
staging update tests. Production builds use
`https://github.com/qqqsjy99/clio-player/releases/latest/download/update.json`.

## Update manifest

The app reads exactly these keys:

```json
{
  "VersionCode": 1010071,
  "VersionName": "1.0.29",
  "ReleaseNoteURL": "https://github.com/qqqsjy99/clio-player/releases/download/v1.0.29/RELEASE_NOTES.md",
  "APKURL": "https://github.com/qqqsjy99/clio-player/releases/download/v1.0.29/ClioPlayer-1.0.29-craft.apk",
  "APKSize": 0
}
```

`VersionCode` must be greater than the installed app's version code. `APKSize`
must be the APK's exact byte count. `ReleaseNoteURL` and `APKURL` must be direct
HTTPS assets under
`https://github.com/qqqsjy99/clio-player/releases/download/<tag>/`.

Generate the manifest from the real APK:

```bash
./scripts/release/generate-update-json.sh \
  --version-code 1010071 \
  --version-name 1.0.29 \
  --tag v1.0.29 \
  --previous-version-code 1010070 \
  --repository qqqsjy99/clio-player \
  --apk dist/ClioPlayer-1.0.29-craft.apk \
  --output dist/update.json
```

The script rejects a non-increasing version code, wrong tag/repository, unsafe
asset names, mismatched byte size, or a URL outside the production whitelist.

## Automated release

`.github/workflows/release.yml` runs for `v*` tags. It verifies that the tag
matches `version.properties` and that the version code is greater than the
previous release, runs unit tests, builds the release APK, signs it with the
configured release keystore, generates `update.json`, creates a draft release,
uploads the APK / `RELEASE_NOTES.md` / `update.json`, then publishes it.

When the signing secrets are absent the workflow emits a warning, builds a
debug-signed APK for inspection with `-PclioAllowDebugSigning=true`, and skips
the upload and publish steps instead of failing the run.

Configure these GitHub Actions secrets before pushing a release tag:

- `SIGNING_KEY_BASE64`
- `KEYSTORE_PASSWORD`
- `KEY_ALIAS`
- `KEY_PASSWORD`

The workflow requires `RELEASE_NOTES_X.Y.Z.md` in the tagged commit and publishes
it as the `RELEASE_NOTES.md` asset.

## Manual fallback

1. Run `./gradlew bumpVersion`, add `RELEASE_NOTES_X.Y.Z.md`, run
   `:app:testDebugUnitTest`, and build with the command above.
2. Copy the APK to `dist/ClioPlayer-X.Y.Z-craft.apk` and the notes to
   `dist/RELEASE_NOTES.md`.
3. Run `scripts/release/generate-update-json.sh` as shown above.
4. Create the local annotated tag, verify it with
   `scripts/release/check-version.sh vX.Y.Z`, then push the tag.
5. Create a draft GitHub Release, upload all three files, verify the APK package,
   version and signature, then publish. Never attach a test manifest to a public
   release; use `-PclioUpdateFeedUrl` for staging tests instead.

## Signing

`assembleCraft` with `-PclioCraftDebuggable=false` fails when no
`releaseStoreFile` / `releaseStorePassword` / `releaseKeyAlias` /
`releaseKeyPassword` (Gradle properties, environment or `local.properties`) are
configured. Pass `-PclioAllowDebugSigning=true` only for an intentional
debug-signed build; CI never passes it when the signing secrets exist. For a
public production channel, configure a private release keystore through CI
secrets or local properties — never commit it.

## Publishing checklist

- Source and assets contain no signing keys, `local.properties`, credentials, account data or private source scripts.
- `NOTICE.md`, `LICENSE` and upstream attributions ship with the source.
- The APK and `update.json` belong to the same release and repository.
