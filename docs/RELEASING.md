# Releasing

The release workflow stamps versions, so the only manual steps are the tag and,
the first time, the keystore secrets.

## One-time setup

1. Create a keystore:

   ```bash
   keytool -genkeypair -v -keystore jaenal-release.jks -alias jaenal \
     -keyalg RSA -keysize 4096 -validity 10000
   ```

2. Base64 it and store it as a repository secret:

   ```bash
   base64 -w0 jaenal-release.jks    # -> secret JAENAL_KEYSTORE_BASE64
   ```

3. Add the other three secrets: `JAENAL_KEYSTORE_PASSWORD`, `JAENAL_KEY_ALIAS`,
   `JAENAL_KEY_PASSWORD`.

4. Keep a copy of the keystore outside the repo. Losing it means losing the
   ability to update the app on Play, because Play ties updates to the signing
   key.

Without these secrets the workflow still builds, but the artifact is unsigned
and cannot be installed over a signed build.

## Cutting a release

1. Move the `Unreleased` section of `CHANGELOG.md` into a new version heading.
2. Open a PR with that change plus any doc updates and let CI go green.
3. Tag the merge commit and push the tag:

   ```bash
   git tag -a v0.3.0 -m "jae-nal 0.3.0"
   git push origin v0.3.0
   ```

4. The `Release` workflow builds `assembleRelease` and `bundleRelease`, attaches
   the APK and AAB to the GitHub release, and derives the version automatically:

   | Value | Source |
   | --- | --- |
   | `versionName` | the tag without the leading `v` (`v0.3.0` becomes `0.3.0`) |
   | `versionCode` | `git rev-list --count HEAD`, so it always increases |

   A manual `workflow_dispatch` run uses `0.0.0-<short sha>` instead, which is
   fine for a smoke test but must not reach Play.

## Local release build

```bash
cd rust && ./build-android.sh
cd ../android
gradle :app:assembleRelease -PversionCode=57 -PversionName=0.3.0
```

The APK lands in `android/app/build/outputs/apk/release/`. Verify the manifest:

```bash
$ANDROID_SDK_ROOT/build-tools/*/aapt2 dump badging \
  app/build/outputs/apk/release/app-release.apk | head -3
```

## Pre-release checklist

| Check | Why |
| --- | --- |
| CI green on the tagged commit | the tag is what ships |
| `cargo test` and `:app:testDebugUnitTest` pass | parser and snapshot regressions are silent otherwise |
| Manual device pass from `CONTRIBUTING.md` | gestures, IME and PTY have no automated coverage |
| Install over the previous build | catches a signing key mismatch before Play does |
| `versionCode` higher than the live build | Play rejects equal or lower codes |
| Privacy policy still accurate (`docs/PRIVACY.md`) | required by Play; it now lists the foreground service and notification permissions |

## Rollback

Play cannot un-publish, so the escape hatch is a new `versionCode`: revert the
offending commit, bump nothing by hand (the commit count moves on its own), tag
again and ship the fix.
