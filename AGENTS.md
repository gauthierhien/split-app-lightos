# Split for LightOS

This repo is a clone of [lightphone/light-sdk](https://github.com/lightphone/light-sdk) (remote `upstream`, SDK 0.4.7). The tool lives only in `tool/` (`com.gauthierhien.split`, label "Split"); everything else is the SDK and stays untouched so `git pull upstream main` keeps working. Always pass `-R gauthierhien/split-app-lightos` to `gh` (plain `gh` resolves to upstream). Commits use code@hien.design (repo-local git config). The Release and Release Preview workflows are deleted (they need Light's secrets); keep them deleted on upstream merges.

`README.md` (with `screenshots/`) presents the tool and is ours: keep our version on upstream merges.

Naming: "split" for everything internal (folder, repo, package, data folder, relay), "Split" for everything the user sees.

Spec: `spec.md` (French). Linear project: "Split App LightOS" (P-GAU-34), stories GAU-655..660. Origin: the unreleased iOS draft `gauthierhien/split-app`. Sharing is copied from `~/Projects/shoppinglist-app-lightos` (`tool/.../share/`, the Sharing screens and `relay/`): copy, rename, keep the behaviour; only the merge (`logic/Sync.kt`) is new.

Conventions inherited from Countdowns, Trails, Babylog, Subscriptions, To-do and Shopping List: command line only (no Android Studio), emulator AVD `LP3`, phone install with `tool/scripts/upload_tool.py` and the git-excluded `device/` keys, LightOS components first, bar labels in CAPS, no long-press, no swipe actions, no animation, scroll wheel left to the system, plain JVM tests with `kotlin.test`, UI in US English only. Never use the em-dash character.

The repo stays private until submission; making it public, tagging and every publishing step need Gauthier's OK. Gauthier merges the PRs. Deploying the relay needs Gauthier's Cloudflare account (`npx wrangler login` done by Gauthier himself); never type credentials. Never publish a capture that shows a live share code.

## Build and test

```bash
export JAVA_HOME=$(/usr/libexec/java_home -v 17) ANDROID_HOME=$HOME/Library/Android/sdk
./gradlew :tool:testDebugUnitTest :tool:assembleDebug
$ANDROID_HOME/emulator/emulator -avd LP3 -no-audio -no-snapshot-save &
$ANDROID_HOME/platform-tools/adb install -r tool/build/outputs/apk/debug/tool-debug.apk
$ANDROID_HOME/platform-tools/adb shell monkey -p com.gauthierhien.split -c android.intent.category.LAUNCHER 1
```

## Gotchas (from Shopping List)

- `editText` hands text entry to the LightOS keyboard app and only gets the text back on submit. Use the SDK's embedded LP3 keyboard (`LightEmbeddedLp3Keyboard`) where live input matters.
- The SDK build check rejects `LocalContext`, even in a comment.
- `LightQrCodeScanner` can't get the camera on the emulator: QR scan is LP3-only. Pair two emulators by copying `files/datastore/DEFAULT_DATASTORE.preferences_pb` with `run-as`.
