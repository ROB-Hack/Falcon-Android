# Falcon for Android (unofficial arm64 build)

An installable Android APK of **Falcon**, the from-scratch C++20 reimplementation of the Minecraft: Java
Edition client, built for arm64 phones from the upstream source.

- Upstream: <https://github.com/itarqos5/Falcon>
- Built from upstream commit `e9303b45d1e81d009797245c45040ea67eac2370` (2026-12-31)
- Falcon version: 1.5.2

Falcon is not mine. All of the client, and **all of the Android support it already carries**, is upstream's
work, written by Falcon's authors. This repository adds nothing to their code.

## What is upstream and what is this repository

| | |
|---|---|
| **Upstream** (`itarqos5/Falcon`) | The whole client, and its Android layer: `android/` (the manifest, the two Java activities, the JNI entry points, `build_apk.sh`), `src/platform/android/glfw_android.cpp` (the EGL/GLES window and the touch and key input), the `ANDROID` branches in `CMakeLists.txt`, and the launcher's page in `launcher/ui`. |
| **This repository** | Only the CI: `.github/workflows/android.yml` builds that pinned upstream commit on a GitHub runner with the NDK, packages the APK, and signs it with this repository's own key so a new build installs over the previous one. `docs/build-notes.md` records what the build needs. |

There is no patch and no changed source file here. The APK is upstream's Android build, compiled.

## The APK

Built by the "Android APK (arm64)" workflow and kept in that run's `falcon-android-arm64` artifact. This
repository is private and stays private: the build is for its owner's own use, handed over as a file, not
published.

- `arm64-v8a`, Android 8.0 (API 26) and later, OpenGL ES 3.2 required.
- Two libraries in one app: the launcher (`LauncherActivity`, a web view showing the launcher page) and the
  game in its own process (`GameActivity`, GLES 3.2 through EGL, Vulkan where the phone offers it).
- First run needs a Microsoft account that **owns Minecraft: Java Edition**: the launcher signs in, checks
  ownership, downloads the game's assets and Falcon's data tables, and only then starts the client, which
  checks the same thing again. Falcon ships no Mojang assets or code.

## The offline build (what this fork changes)

Upstream's Android app is a licensed client: it signs in to Microsoft, checks that the account owns Minecraft:
Java Edition, downloads the game's assets, and the client checks again. This fork starts without any account:

- **`patches/0001-offline-build-without-ownership-check.patch`** — one hunk in `CMakeLists.txt`: the
  `FALCON_REQUIRE_OWNERSHIP=1` define on `falcon_client` is now conditional, and the build passes
  `-DFALCON_OFFLINE_BUILD=ON`. `src/main.cpp` is untouched: without that define it simply does not run the
  check, which is the same "development build" path upstream documents.
- **`overlay/android/AndroidManifest.xml`** — `OfflineActivity` is the app's entry point (upstream's
  `LauncherActivity` stays in the APK but is no longer the launcher), and the app asks for
  `MANAGE_EXTERNAL_STORAGE` so it can read a folder the player picks from shared storage.
- **`overlay/android/java/xyz/literaluu/falcon/OfflineActivity.java`** — a small screen: "Choose Minecraft
  folder" (a plain folder browser, because the native side needs a real path and a SAF document tree is not
  one), a check of the eight files the title screen needs, then "Play". On the first Play it downloads
  Falcon's own data tables (`falcon-data-26.3.zip`, about 2.4 MB, from upstream's release) into the app's
  storage, and starts `GameActivity` with `--assets <picked folder> --data <tables> --username Player
  --uuid <random>`. No token, no sign-in.
- The workflow applies both before configuring; nothing else in upstream's tree is changed.

What it still needs: the game's own files on the phone, in a folder the app can read (the folder holding
`assets/`, or `assets/` itself). The APK ships none of them and never will: Falcon reads a copy of the game
the player has, exactly as upstream intends. Singleplayer only for now; multiplayer is untouched upstream
code and still expects an account.

## Licence

Falcon is **source available, not open source**: the [Falcon License](LICENSE-Falcon.md) (PolyForm Shield
1.0.0 with additional terms, copied verbatim from upstream). It grants reading the source and building or
changing it for your own private use, and nothing else without written permission from Falcon's
maintainers: publishing a modified version or a build of your own, and porting it to another platform, both
need their agreement.

So this is a private repository holding a private-use build of unmodified upstream source, and the APK is
delivered to its owner as a file. Publishing that build is exactly what the licence reserves, and nothing
here is published. Upstream asks for such permission by issue on their repository, or from Literal on
Discord; no such request has been made.

Credits stay with them: Falcon is by its authors at <https://github.com/itarqos5/Falcon>. Not affiliated with
Mojang or Microsoft; Minecraft is their trademark.
