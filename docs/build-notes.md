# How the APK is built, and what it needs

`.github/workflows/android.yml`, one job, `ubuntu-24.04`:

1. Check out this repository (the patch and the overlay), then upstream Falcon at the pinned commit into
   `upstream/`, then apply the offline layer: `git -C upstream apply patches/…`, and copy the overlay's
   manifest and `OfflineActivity.java` over upstream's.
2. OpenSSL 3.5.4 for `android-arm64`, API 26, static, cached between runs (the NDK ships no TLS library for
   native code; the launcher and the game both speak HTTPS).
3. Build the launcher's page: `npm ci && npm run build` in `upstream/launcher/ui`, target `chrome74` (a
   phone's web view can be years old), into `ui-dist/`.
4. Configure with the NDK's own CMake toolchain file: `arm64-v8a`, `android-26`, `c++_static`,
   `FALCON_BUILD_LAUNCHER=ON`, tests off. `-DFALCON_HOST_MAKE_BLOB` points at `tools/make_blob.cpp` compiled
   for the runner, because a tool that runs during the build has to be the build machine's.
5. Build `falcon_client` (the game, a shared library with `main` renamed and a JNI entry point) and
   `falcon_launcher` (the launcher's native half).
6. `upstream/android/build_apk.sh` puts them in an APK with the SDK's own `aapt2`, `d8`, `zipalign` and
   `apksigner` — no Gradle. Version name from `project(Falcon VERSION ...)`, version code from the run
   number, so each build installs over the last.

## The signing key

`ANDROID_KEYSTORE_BASE64` and `ANDROID_KEYSTORE_PASSWORD` are repository secrets: a PKCS12 keystore,
alias `falcon`, RSA 2048, valid 27 years. The certificate's SHA-256 fingerprint is what an update has to
match; a build signed with another key is refused by the phone until the old app is uninstalled. The key
belongs to this repository and must not be replaced.

## The first run

`OfflineActivity` downloads the client jar (42.6 MB) and Falcon's data tables (2.4 MB) from Mojang's and
Falcon's own public endpoints, unpacks `assets/` out of the jar, and starts the game. The emulator job runs
exactly that path: it presses "Download the game files", waits for the screen to say it is ready, then presses
"Play", and keeps `first-run.png`, `after-download.png`, `game.png` and the logcat.

## Delivering the build

The repository is private, so its artifacts and any release on it are visible only to its owner. The APK is
downloaded from the run's artifact and handed over as a file (or put in the owner's Drive). It is not
published anywhere.

## What has and has not been run

- Upstream's own Android job builds both arm64 and x86_64, and starts the x86_64 APK on an Android 10
  emulator to see the launcher come up; the game itself is not started there, because it needs an account
  that owns Minecraft.
- No emulator run here yet: the arm64 APK is built and signed only. `falcon-android-arm64-symbols` holds the
  unstripped libraries, which turn a crash's offsets back into functions and lines.
- On a Mali-G52 phone the GLES 3.2 path is the one that will be used: `android/native/game_jni.cpp` sets
  `FALCON_GLES=1`, so the game asks for a GLES context rather than Vulkan.
