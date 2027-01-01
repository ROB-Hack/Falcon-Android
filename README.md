# Falcon for Android (unofficial arm64 build)

An installable Android APK of **Falcon**, the from-scratch C++20 reimplementation of the Minecraft: Java
Edition client, built for arm64 phones from the upstream source.

- Upstream: <https://github.com/itarqos5/Falcon>
- Built from upstream commit `e48d869fb7fcda53186168314d84de04cc4d42f6` (2027-01-01)
- Falcon version: 1.5.2
- Licence: GNU GPL version 3, with upstream's attribution term (`LICENSE-Falcon.md`, `LICENSE-GPL-3.0.md`)

Falcon is not mine. All of the client, and **all of the Android support it already carries**, is upstream's
work, written by Falcon's authors. This repository adds nothing to their code.

## What is upstream and what is this repository

| | |
|---|---|
| **Upstream** (`itarqos5/Falcon`) | The whole client, and its Android layer: `android/` (the manifest, the two Java activities, the JNI entry points, `build_apk.sh`), `src/platform/android/glfw_android.cpp` (the EGL/GLES window and the touch and key input), the `ANDROID` branches in `CMakeLists.txt`, and the launcher's page in `launcher/ui`. |
| **This repository** | Only the CI: `.github/workflows/android.yml` builds that pinned upstream commit on a GitHub runner with the NDK, packages the APK, and signs it with this repository's own key so a new build installs over the previous one. `docs/build-notes.md` records what the build needs. |

The patches this repository carries are listed in `patches/` and applied to the pinned upstream commit at build time: the
offline start (no account), the phone defaults for LODs, the LOD gate's own explanation on the debug screen, a folder
button that opens a folder on Android, the desktop-OpenGL-through-Zink test build, a Graphics API row that offers Vulkan
and says why a driver refuses it, and the debug screen's targeted-block line. Each one is small and each one is ours; none
of them changes what Falcon is. Shader packs on Vulkan are upstream's own work (`src/vulkan/vk_compile.cpp`, since
commit 3edb7fe); this repository does not carry a compiler of its own.

## The APK

Built by the "Android APK (arm64)" workflow and kept in that run's `falcon-android-arm64` artifact. This
repository builds it for its owner and his friends. The APK is handed over as a file; it is not published here.

- `arm64-v8a`, Android 8.0 (API 26) and later, OpenGL ES 3.2 required.
- Two libraries in one app: the launcher (`LauncherActivity`, a web view showing the launcher page) and the
  game in its own process (`GameActivity`, GLES 3.2 through EGL, Vulkan where the phone offers it).
- First run needs a Microsoft account that **owns Minecraft: Java Edition**: the launcher signs in, checks
  ownership, downloads the game's assets and Falcon's data tables, and only then starts the client, which
  checks the same thing again. Falcon ships no Mojang assets or code.

## The offline build (what this fork changes)

Upstream's Android app is a licensed client: it signs in to Microsoft, checks that the account owns Minecraft:
Java Edition, downloads the game's assets, and the client checks again. This fork starts with **no account at
all**, the way Starling and PojavLauncher do it: it fetches the vanilla client files from Mojang's public
download endpoints itself, unpacks the assets out of the client jar, and starts the client offline with a local
name.

- **`patches/0001-offline-build-without-ownership-check.patch`** — one hunk in `CMakeLists.txt`: the
  `FALCON_REQUIRE_OWNERSHIP=1` define on `falcon_client` is now behind `if(NOT FALCON_OFFLINE_BUILD)`, and the
  build passes `-DFALCON_OFFLINE_BUILD=ON`. `src/main.cpp` is untouched: without that define it never runs the
  ownership check, which is upstream's own "development build" path.
- **`overlay/android/AndroidManifest.xml`** — `OfflineActivity` is the app's entry point (upstream's
  `LauncherActivity` stays in the APK, just not the launcher), plus `MANAGE_EXTERNAL_STORAGE` for the folder
  picker.
- **`overlay/android/java/xyz/literaluu/falcon/OfflineActivity.java`** — the first-run screen and the download.

### What it downloads, from where

| | |
|---|---|
| `https://piston-meta.mojang.com/mc/game/version_manifest_v2.json` | Mojang's version manifest; the app takes the entry whose `id` is `26.4`, the version Falcon's client is made for (`launcher/src/app.hpp`). |
| the `url` of that entry | The version JSON. Its `downloads.client` gives the client jar's address, SHA-1 and size. |
| `https://piston-data.mojang.com/v1/objects/<sha1>/client.jar` | The vanilla client jar, **42.6 MB**. Checked against the SHA-1 in the version JSON. |
| — | The game's assets are **unpacked out of that jar**: 11,995 entries under `assets/` (textures, language files, fonts, splashes) come to **about 6.3 MB** on disk. No asset-index download is needed for the title screen or a world. |
| `https://github.com/itarqos5/Falcon/releases/download/v1.2.0/falcon-data-26.3.zip` | Falcon's own data tables, **2.4 MB** (registries, worldgen); no Mojang content in it. The singleplayer world cannot read without it. |

Sounds and music are not downloaded: they live in Mojang's asset objects (about 485 MB) and the game runs
without them, silently. Adding them later means walking the asset index's `objects` and fetching
`https://resources.download.minecraft.net/<first two characters of the hash>/<hash>`.

Where it is stored: `/data/data/xyz.literaluu.falcon/files/game/` (`client-26.4.jar`, `assets/minecraft/…`),
`files/data/` for the tables, and the game's own folder under `files/.local/share/Falcon` (logs, worlds).
Nothing is written outside the app's storage.

Resuming on a weak connection: each file goes to `<name>.part` and is continued with an HTTP `Range` request
from its current length, five attempts with a growing pause, and only renamed into place once the SHA-1
matches. A half-downloaded jar therefore survives a dropped connection, a closed app or a dead battery. The
screen says how many MB of how many it has.

The folder picker stays as the second button ("Or choose a folder you already have"), for a copy of the game
that is already on the phone — and it takes whatever level he picks, from a launcher's root down to its assets
folder:

- **A launcher's install** (`nuxlauncher/`, `.minecraft/`): `versions/<version>/<version>.jar` is found and the
  `assets/` folder is unpacked out of the client jar into the app's storage. The version Falcon is made for
  (`26.4`) is preferred; any other version's jar is used if that is all there is.
- **A launcher's asset store** (`assets/objects/` + `assets/indexes/`, the hashed object store every launcher
  keeps): the newest index is read, and each object is copied to a real assets tree by the name the index gives
  it (`minecraft/textures/…`). Sounds are skipped, as in the download above.
- **An already-unpacked tree** (`assets/minecraft/…`): used as it is.

The search walks up to four folders above whatever he picked, so picking `.../assets` or a version folder also
works, and the screen says which files were found or which one is missing.

The game is started with `--assets <folder> --data <tables> --username Player --uuid <random>`: no token, no
sign-in. Singleplayer only for now; multiplayer is untouched upstream code and still expects an account.

**Licence note.** Falcon itself ships no Mojang files, and this fork does not either: it downloads them from
Mojang's own servers at run time, as the official launcher does. What may be done with those files is
Minecraft's end-user licence, not Falcon's, and it is between the person running this build and Mojang.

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
