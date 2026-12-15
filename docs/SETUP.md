# Build & install

## Get the APK (no PC needed)

Every push to `main` builds the app on GitHub Actions.

1. Open the repo → **Actions** → latest **Build Fendaro AI APK** run → **Artifacts** → `fendaro-ai-debug-apk`.
2. Download and unzip it on the phone; you get `app-debug.apk` (arm64-v8a).
3. Tap it to install. Android will ask to allow installs from your browser/Files app — allow once.
4. If an older debug build is installed and Android says "App not installed", uninstall the old one first
   (debug builds from different machines are signed with different debug keys).

The debug APK is fully functional: the native llama.cpp code is always compiled with `-O3` (Release CMake
build), only the Kotlin side is a debug build.

## Build it yourself

Requirements: JDK 17, Android SDK platform 35, build-tools 35.0.0, NDK `29.0.13113456`, CMake `3.31.6`.
CMake downloads llama.cpp (pinned commit `1f07316`) from GitHub on the first build.

```bash
git clone https://github.com/ABdullahMuhammad18/fendaro-ai
cd fendaro-ai
./gradlew testDebugUnitTest      # unit + Robolectric tests
./gradlew assembleDebug          # → app/build/outputs/apk/debug/app-debug.apk
```

Windows (PowerShell): `.\gradlew.bat assembleDebug`. Android Studio: open the folder and press Run.

Offline native build: clone llama.cpp at commit `1f073164f92910765f9d4bbb1813af7b911f0d12` and pass
`-PllamaDir=/path/to/llama.cpp`.

The first native build compiles ggml for ~8 ARM CPU variants and takes 10–20 minutes; later builds are cached.

Release build (minified, signed with the debug key so it installs directly): `./gradlew assembleRelease`.

## First run on the Galaxy A56

1. Open **Fendaro AI** → onboarding (every step can be skipped; edit later in Memory → Profile).
2. Allow notifications when asked (needed for reminders).
3. **Get a model**: Settings → Models → *Qwen2.5 1.5B* (1.1 GB) is the recommended first download.
   It downloads in the background with a notification and then works offline.
4. For reliable reminders: Tasks → banner (or Settings → Reminders) → allow **Alarms & reminders** and set
   battery to **Unrestricted**. On Samsung also make sure Fendaro AI is not in *Sleeping apps*.
5. Optional: Settings → Laptop, VPS & APIs to connect Ollama on your PC/VPS (see CONNECT.md).
