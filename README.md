# Puzzles

An Android front end for [Simon Tatham's Portable Puzzle
Collection](https://www.chiark.greenend.org.uk/~sgtatham/puzzles/) — the
collection of 40-odd small logic puzzles (Solo, Mines, Net, Loopy, and so
on) that Simon Tatham has maintained since 2004. All credit for the puzzles
themselves, their generation algorithms and their rules belongs to him and
the collection's other contributors; see [NOTICE](NOTICE) for the full
attribution and licence text.

## What this is

This repository is a **front end only**. It contains no puzzle logic —
no generation, no move validation, no undo/redo, no serialisation. All of
that lives in the upstream C code, compiled to WebAssembly and executed
on-device. This app's job is to give that engine a window, forward input
events to it, and paint what it asks us to paint.

The puzzles' compiled form is `puzzles-midend.wasm`, a release of
[puzzles-wasm](https://github.com/aylett/puzzles-wasm). At build time the `:engine` module
translates it into JVM bytecode with [Endive](https://endive.run/).

[AGENTS.md](AGENTS.md) explains why it is built this way, and the details
that matter to anyone changing the code: the threading model, how drawing
works, and how values cross the WASM boundary.

## Building the app

Requirements:

- Java 21 (Temurin), managed via [mise](https://mise.jdx.dev/) — see
  `mise.toml`.
- An Android SDK with platform 37.1 installed.

```sh
./gradlew :app:assembleDebug
```

`./gradlew build` runs the full check, including Spotless formatting
checks and tests.

## Testing

| Command | Runs |
| --- | --- |
| `./gradlew :app:testDebugUnitTest` | JVM unit tests for the app (JUnit 5, MockK, `kotlinx-coroutines-test`) in `app/src/test` |
| `./gradlew :engine:connectedDebugAndroidTest` | Tests that need the real engine under ART, in `engine/src/androidTest`; needs a device or emulator |
| `./gradlew -PsignWithDebugKey :smoke:connectedReleaseAndroidTest` | Smoke tests that open each kind of screen in the minified release build, in `smoke`; needs a device or emulator. Clears the data of any development build installed there; it cannot replace a published release |

CI runs all of them, the last two on an emulator, and a pull request cannot merge unless they pass.

## Releases

`.github/workflows/release.yml` runs every night at 03:17 UTC. If anything that goes into the app has
changed on `main` since the last release, it builds a signed APK and publishes it as a
[GitHub release](https://github.com/aylett/puzzles-android/releases). For an extra release, run it
from the [Actions page](https://github.com/aylett/puzzles-android/actions/workflows/release.yml), or
with `gh workflow run release.yml`; it makes the same check first.

Releases are numbered by UTC date, `YYYY.MMDD.N`, where `N` counts that day's releases from 1. The
month has no leading zero, so 5 January 2027 is `2027.105.1`, which keeps it valid Semantic
Versioning. The same digits, with the zeros, make the `versionCode` (`YYYYMMDDNN`). Anything built by
hand has the version `development` and `versionCode` 1.

Each release carries a [Packslip](https://packslip.dev/) manifest, `packslip.sigstore.json`, signed by
the workflow itself, so there is no key to look after. It lets an installer such as
[Packslip Store](https://github.com/andrewaylett/packslip-store) find the APK, given only
`github.com/aylett/puzzles-android`, and check that it came from here. To check one by hand:

```sh
packslip verify packslip.sigstore.json --artifact puzzles.apk
```

### Setting up the signing key

The key lives in a GitHub environment called `release`, which only `main` may deploy to and only the
job that signs the APK uses, so the rest of the build cannot read it. Until the environment has both
of these secrets, the workflow warns and releases nothing:

| Secret | Value |
| --- | --- |
| `RELEASE_KEYSTORE_BASE64` | A PKCS#12 keystore holding one key, base64-encoded |
| `RELEASE_KEYSTORE_PASSWORD` | Its password |

To create the environment, before the workflow first runs (GitHub otherwise creates it itself, open
to every branch):

```sh
gh api -X PUT 'repos/{owner}/{repo}/environments/release' \
  -F 'deployment_branch_policy[protected_branches]=false' \
  -F 'deployment_branch_policy[custom_branch_policies]=true'
gh api -X POST 'repos/{owner}/{repo}/environments/release/deployment-branch-policies' -f name=main
```

Then the key:

```sh
keytool -genkeypair -keystore puzzles-release.p12 -storetype PKCS12 -alias puzzles \
  -keyalg RSA -keysize 4096 -validity 36500 -dname "CN=Puzzles"
base64 < puzzles-release.p12 | gh secret set --env release RELEASE_KEYSTORE_BASE64
gh secret set --env release RELEASE_KEYSTORE_PASSWORD
```

Back up the keystore and its password. Android only accepts an update signed with the same key as
the installed app, so losing it means every user must uninstall, and lose their games, to update.
For the same reason, a release cannot be installed over a debug build.

## Conventions

- Kotlin throughout, `ktlint_official` style, 2-space indent, 100-column lines, no wildcard imports.
- Java 17 bytecode, toolchain pinned to Temurin 21 via `mise.toml`.
- Jetpack Compose with Material 3.
- `minSdk = 26`, `targetSdk` 37, `compileSdk` 37.1.
- Apache 2.0; licence headers are enforced by Spotless.

## The WASM module

`puzzles-midend.wasm` comes from the
[puzzles-wasm releases](https://github.com/aylett/puzzles-wasm/releases); the version and
SHA-256 in use are in `gradle/libs.versions.toml`, and Renovate updates them. To try a local build
of that repository instead:

```sh
./gradlew :app:assembleDebug -PpuzzlesWasmFile=/path/to/puzzles-midend.wasm
```

Its [wasm-midend.md](https://github.com/aylett/puzzles-wasm/blob/main/wasm-midend.md)
describes what the module exports, and [AGENTS.md](AGENTS.md) how this repository consumes it.

## Licence

This app's own code is licensed under the Apache License, Version 2.0 —
see [LICENSE](LICENSE). It ships a compiled build of the MIT-licensed
Portable Puzzle Collection; see [NOTICE](NOTICE) for that licence's full
text and attribution.
