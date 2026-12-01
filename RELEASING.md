# Releasing Clio Player

The Craft build takes the repository used by the About page, the issue link and the in-app updater:

```bash
./gradlew :app:assembleCraft -PclioGithubRepository=qqqsjy99/clio-player
```

Without the property those entries are hidden, and the updater never queries another project's releases.

## Steps

1. Update `versionCode` and `versionName` in `app/build.gradle.kts`, then build and run `:app:testDebugUnitTest`.
2. Verify the APK: package name, version, ABI and signature (`aapt dump badging`, `apksigner verify --print-certs`).
3. Create the GitHub Release with tag `vX.Y.Z`, upload the APK and `RELEASE_NOTES.md`, then publish.
4. Upload `update.json` to the same published release, using the real APK byte size and direct asset URLs from this repository.

```json
{
  "VersionCode": 1010054,
  "VersionName": "1.0.12",
  "ReleaseNoteURL": "https://github.com/qqqsjy99/clio-player/releases/download/v1.0.12/RELEASE_NOTES.md",
  "APKURL": "https://github.com/qqqsjy99/clio-player/releases/download/v1.0.12/ClioPlayer-1.0.12-craft.apk",
  "APKSize": 0
}
```

`APKSize` must be the exact size in bytes. The updater only accepts `update.json` from the latest published release of the configured repository, and the APK / notes links must be direct assets of that same repository; otherwise the update is rejected.

## Signing

Release builds use the debug keystore when no `releaseStoreFile` / `releaseStorePassword` / `releaseKeyAlias` / `releaseKeyPassword` (Gradle properties, environment or `local.properties`) are configured. This keeps upgrade compatibility with locally installed Craft builds. For a public production channel, configure a private release keystore through CI secrets or local properties — never commit it.

## Publishing checklist

- Source and assets contain no signing keys, `local.properties`, credentials, account data or private source scripts.
- `NOTICE.md`, `LICENSE` and upstream attributions ship with the source.
- The APK and `update.json` belong to the same release and repository.
