<div align="center">

<p>
  <a href="LICENSE"><img src="https://img.shields.io/badge/license-GPL--v3-65a30d" alt="License: GPL-v3" /></a>
  <a href="Architecture.md"><img src="https://img.shields.io/badge/docs-Architecture-1e3a5f" alt="Architecture Docs" /></a>
</p>

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="assets/banner-dark.svg" />
  <source media="(prefers-color-scheme: light)" srcset="assets/banner-light.svg" />
  <img src="assets/banner-light.svg" alt="Highlight to Anki" width="520" />
</picture>

<h3>Wireless Kobo Highlights to AnkiDroid Flashcards</h3>

<p>
  Send your highlighted words and phrases wirelessly from a <strong>Rakuten Kobo</strong> e-reader to <strong>AnkiDroid</strong>.<br/>
  Automatically enriched with contextual translations, definitions, and example sentences via an LLM, then synced to AnkiWeb.
</p>

<p>
  <a href="https://github.com/Dinjambes/highlight-to-anki/releases/latest"><img src="https://img.shields.io/github/v/release/Dinjambes/highlight-to-anki?label=release&color=7c3aed" alt="Latest Release" /></a>
  <a href="https://github.com/Dinjambes/highlight-to-anki/releases"><img src="https://img.shields.io/github/downloads/Dinjambes/highlight-to-anki/total?label=downloads&color=0284c7" alt="Total Downloads" /></a>
  <a href="#1-install-on-your-kobo"><img src="https://img.shields.io/badge/kobo-firmware%204.x-d97706" alt="Kobo firmware 4.x" /></a>
  <a href="#2-install--configure-on-your-android-phone"><img src="https://img.shields.io/badge/android-8.0%2B-3ddc84?logo=android&logoColor=white" alt="Android 8.0+" /></a>
  <a href="https://github.com/ankidroid/Anki-Android"><img src="https://img.shields.io/badge/anki-AnkiDroid-0284c7?logo=anki&logoColor=white" alt="AnkiDroid" /></a>
  <a href="https://github.com/Dinjambes/highlight-to-anki/stargazers"><img src="https://img.shields.io/github/stars/Dinjambes/highlight-to-anki?label=stars&color=eab308" alt="GitHub Stars" /></a>
</p>

</div>

---

- **Wireless local sync:** Transfers highlights directly from your Kobo to your phone over home Wi-Fi or your phone's hotspot.
- **Context-aware flashcards:** Extracts ±5 words of surrounding EPUB context so translations match how the word was used in your book.
- **Works out of the box or BYOK:** Try it immediately in **Simple (No Key)** mode, or plug in your own **Google Gemini API key** with model selection and custom prompts.
- **Direct AnkiDroid integration:** Maps fields to any Deck and Note Type, avoids duplicates, and triggers AnkiWeb sync automatically.

---

## Installation

### Prerequisites
- A Rakuten Kobo e-reader (firmware 4.x) with [NickelMenu](https://github.com/pgaskin/NickelMenu) installed.
- An Android phone (Android 8.0+) with [AnkiDroid](https://github.com/ankidroid/Anki-Android) installed.
- Download the **3 files** from the latest GitHub Release:
  1. `kobo-sync`
  2. `anki_sync`
  3. `kobo-anki-sync-vX.Y.Z.apk`

### 1. Install on your Kobo
1. Connect your Kobo to your computer over USB.
2. Copy the two Kobo files to these exact paths (create the folders if they don't exist):
   - `kobo-sync` → `<KOBO_DRIVE>/.adds/anki-sync/kobo-sync`
   - `anki_sync` → `<KOBO_DRIVE>/.adds/nm/anki_sync`
3. Safely eject your Kobo. NickelMenu picks up the new menu entries automatically (reboot if they don't appear).

### 2. Install & configure on your Android phone
1. Transfer and install `kobo-anki-sync-vX.Y.Z.apk` on your phone (enable "Install unknown apps" if Android prompts you).
2. Open **Kobo Anki Sync** and tap **Settings (⚙)** in the top-right:
   - Tap **Grant AnkiDroid Permission** so the app can create cards.
   - Set your **Highlight language** (the language you read in) and **Target language** (your native language).
   - Pick an existing **Deck** (or tap **Create New Deck**).
   - Pick a **Note Type** (or tap **Install Default "Kobo Highlight" Note Type**) and map each field.
   - Under **Translation**, stay on **Simple (No Key)** to start right away (limited, use this to test the app), or switch to **Advanced (Key)** to enter your own Google Gemini API key.
   - *(Optional)* Tap **Send Mock Highlight Batch** to verify AnkiDroid card creation without needing your Kobo.

### 3. Sync your highlights
1. Put your Kobo and phone on the **same Wi-Fi network** (or connect your Kobo to your phone's hotspot).
2. In **Kobo Anki Sync**, open the **Receive** tab and tap the big **Receive** button.
3. On your Kobo, turn on Wi-Fi and trigger a sync from NickelMenu:
   - **Inside a book (`...` menu):** tap **Sync Book Highlights to Anki** (syncs only the current book).
   - **Home screen (NickelMenu):** tap **Sync All Highlights to Anki** (syncs across all books).
4. Open the **History** tab in the Android app to see synced (**✓**) batches, inspect words, or retry unsynced (**✗**) batches.

### Quick Tips
- **Re-syncing old highlights:** Use **Reset Book Anki Sync State** (inside a book) or **Reset All Anki Sync State** (Home screen) in NickelMenu.
- **Connection issues:** Make sure both devices are on the same network (with router AP/Client Isolation off) and **Receive** is active on your phone.
- **Duplicate detection:** Stick to a single Note Type per Anki deck for reliable duplicate skipping.

---

## Compiling from Source

### Prerequisites
- **Kobo sender:** Go `1.21+` (pure Go via `modernc.org/sqlite` — no C cross-compiler or CGO required).
- **Android app:** JDK 21 (`C:\Program Files\Java\jdk-21`) and Android SDK (`platforms;android-36`, `build-tools;36.0.0`).

### 1. Build the Kobo Binary (`linux/arm GOARM=7`)
```powershell
.\kobo-nickel\scripts\build.ps1
```
Outputs:
- `kobo-nickel\dist\kobo\kobo-sync` — static ARMv7 Linux binary for Kobo
- `kobo-nickel\dist\kobo\anki_sync` — NickelMenu config (Unix `LF` line endings)
- `kobo-nickel\dist\windows\kobo-sync.exe` and `sample-db.exe` — local Windows test tools *(pass `-Target kobo` to build only the Kobo files)*

### 2. Build the Android APK
```powershell
.\android-app\scripts\build-apk.ps1
```
Runs the JVM unit tests and outputs `android-app\dist\kobo-anki-sync-debug.apk` (install over USB with `adb install -r android-app\dist\kobo-anki-sync-debug.apk`).

To build a **signed release APK** locally (requires signing keys in `android-app/local.properties` or environment variables — see [Architecture.md](Architecture.md#releases--signing)):
```powershell
.\android-app\scripts\build-apk.ps1 -BuildType release
```

---

## Documentation & Related Projects

- **[Architecture & Technical Reference](Architecture.md)** — High-level architecture, shared network protocol (`Kobo ↔ Receiver`), EPUB context extraction matrix, repository layout, test steps, technical troubleshooting, release/signing guide, and future ideas.
- **[NickelMenu](https://github.com/pgaskin/NickelMenu)** — Custom Kobo menu launcher used to run `kobo-sync` directly from the Kobo UI.
- **[AnkiDroid](https://github.com/ankidroid/Anki-Android)** — Android Anki client used to store cards and auto-sync them to AnkiWeb.

---

## License

Copyright (C) 2026 Dinjambes — Licensed under the [GNU General Public License v3.0](LICENSE).
