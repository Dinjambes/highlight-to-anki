# Architecture & Technical Reference

This document covers the high-level architecture, shared wire protocol, repository layout, test steps, technical troubleshooting, release/signing setup, and future roadmap for **Highlight to Anki**. For user-friendly installation and build instructions, see [README.md](README.md).

---

## High-Level Architecture

```text
[Kobo E-Reader (NickelMenu Go binary OR KOReader Lua plugin)]
       │  1. UDP Broadcast Discovery ("KOBOSYNC_DISCOVER")
       │  2. HTTP POST /highlights (raw JSON over local Wi-Fi / Hotspot)
       ▼
[Custom Android Companion App (Kotlin + Ktor + Jetpack Compose)]
       │  1. Embedded HTTP Server + UDP Responder (Foreground Service)
       │  2. Durable Reception History (Synced ✓ / Unsynced ✗ + Retry)
       │  3. LLM Translation (Cloudflare Worker OR Gemini Key)
       │  4. Language, Deck & Note Type Field Mapper UI
       │  5. AnkiDroid AddContentApi (findDuplicateNotes + addNotes + DO_SYNC)
       ▼
[AnkiDroid (Same Phone)] ──(Auto-Sync)──► [AnkiWeb Cloud / iOS / Desktop]
```

Both Kobo clients act as **"dumb" senders**—no API keys or translation logic live on the e-reader.

---

## Shared Network Protocol (`Kobo ↔ Receiver`)

### 1. Local Discovery (UDP Broadcast)
To handle changing DHCP IP addresses across home Wi-Fi and phone hotspots:
- **Client sends** a UDP broadcast packet containing `KOBOSYNC_DISCOVER` to port `45678` (both active IPv4 subnet broadcasts and `255.255.255.255`).
- **Receiver replies** directly to the sender with its HTTP base URL, e.g.:
  ```text
  http://192.168.1.42:8080
  ```

### 2. Highlight Upload (`POST /highlights`)
- **Content-Type:** `application/json`
- **Payload:**
  ```json
  {
    "device": "kobo",
    "highlights": [
      {
        "text": "madrugar",
        "annotation": "",
        "context": "El joven pastor tuvo que madrugar para llevar sus ovejas antes del calor",
        "book_title": "El Alquimista",
        "created_at": "2026-12-03T14:20:00Z"
      }
    ]
  }
  ```
  *(The `context` field is optional / omitted when empty so older or non-EPUB clients stay compatible.)*
- **Acknowledgment:** The Android app persists the batch to its durable JSON reception inbox *before* replying. The Kobo sender only updates its local `state.json` (`last_sync_timestamp`) after receiving **`HTTP 200 OK`**.

### 3. Context Extraction (±5 Words): Supported Formats & Test Status

Kobo's `Bookmark.ContextString` column is usually `NULL` (it was `NULL` on 87/87 real highlights inspected on stock firmware), while `StartContainerPath` / `EndContainerPath` store **coordinates** pointing inside the book file rather than text. `kobo-sync` resolves context in this order:
1. Reuse and trim `Bookmark.ContextString` directly **only** if it already contains prose with at least 5 words before and 5 words after the highlight (ignoring coordinate-only strings like `#point(...)`).
2. Otherwise open the book archive from `/mnt/onboard/` (or `-onboard-root`) and slice ±5 words (`-context-words`, default `5`, `-1` to disable) around the exact DOM anchor.
3. Fall back to partial prose in `Bookmark.ContextString` if available, or omit `context` (never fails the sync).

| Format | Description | Context Extraction | Test Status |
| :--- | :--- | :--- | :--- |
| **`.epub` (DRM-free / sideloaded)** | Standard EPUB read with Kobo's Adobe RMSDK engine (`#point(...)` DOM path in `StartContainerPath`) | Supported (`archive/zip` + `encoding/xml` DOM walk) | **Tested on real Kobo data** (87/87 highlights across 3 `.epub` books + unit tested) |
| **`.kepub.epub` (DRM-free / sideloaded)** | Kobo EPUB (e.g. converted via Calibre / `kepubify`, `span#kobo.x.y` IDs) | Supported (element `id` lookup + text fallback) | **Unit tested only** (not yet verified on real Kobo hardware) |
| **Kobo Store KEPUB (DRM)** | Purchased books stored under `.kobo/kepub/<UUID>` | Unsupported (encrypted archive; uses `ContextString` only if firmware populates it) | **Not tested** (gracefully omits `context`) |
| **`.epub` (Adobe ADEPT DRM)** | DRM-protected library/store EPUB (e.g. OverDrive/Libby) | Unsupported (encrypted content entries) | **Not tested** (gracefully omits `context`) |
| **`.pdf`** | Fixed-layout PDF documents | Unsupported (no XHTML DOM; syncs highlight `text` only) | **Not tested** |
| **`.mobi` / `.azw` / `.azw3`** | Legacy Kindle/Mobipocket formats | Unsupported (binary PalmDB container) | **Not tested** |
| **`.txt` / `.rtf`** | Plain or rich text documents | Unsupported | **Not tested** |
| **`.cbz` / `.cbr`** | Comic archives (images only) | Unsupported | **Not tested** |
| **Pocket / Instapaper articles** | Synced web articles on Kobo | Unsupported (unless firmware fills `ContextString`) | **Not tested** |

---

## Repository Layout

```text
highlight-to-anki/
├── README.md
├── Architecture.md
├── LICENSE                       # GNU GPLv3
├── VERSION                       # Unified SemVer baseline for local builds (e.g. 0.3.0)
├── .github/
│   └── workflows/
│       └── release.yml           # Tag-triggered CI: tests, builds & drafts GitHub Release
├── kobo-nickel/                  # Step 1: NickelMenu Go sender
│   ├── cmd/
│   │   ├── kobo-sync/            # Cross-compiled binary for Kobo (via NickelMenu)
│   │   └── sample-db/            # Generates a sample KoboReader.sqlite for PC testing
│   ├── internal/
│   │   ├── protocol/             # Shared JSON structs & network constants
│   │   ├── kobo/                 # Read-only (?mode=ro) KoboReader.sqlite reader & EPUB context extractor
│   │   ├── state/                # Atomic state.json checkpoint persistence
│   │   ├── discovery/            # UDP broadcast client & responder
│   │   └── sender/               # HTTP POST /highlights client
│   ├── nickelmenu/
│   │   └── anki_sync             # Ready-to-copy NickelMenu config (LF line endings)
│   └── scripts/
│       └── build.ps1             # Builds Kobo ARM Linux + Windows test binaries
└── android-app/                  # Step 2+: Android Companion App (Kotlin + Compose + Ktor)
    ├── app/src/main/java/com/koboanki/sync/
    │   ├── data/                 # Wire models, ReceptionHistoryStore, SettingsStore
    │   ├── network/              # Foreground Service, UDP responder, Ktor CIO HTTP server
    │   ├── anki/                 # AnkiDroid AddContentApi client, field mapper, sync processor
    │   ├── llm/                  # Simple/Advanced mode config, Android Keystore key vault, prompt builder & enricher
    │   └── ui/                   # Receive, History of reception, and Anki Setup Compose screens
    └── scripts/
        └── build-apk.ps1         # Runs unit tests & builds debug or signed release APK
# Note: cloudflare-worker/ (optional personal proxy for Simple mode) is gitignored.
```

---

## Test Steps

### 1. Kobo Go Unit Tests

```powershell
cd kobo-nickel
go test -v ./...
```

### 2. Local Kobo Sender Dry-Run & Sample Database

Generate a sample `KoboReader.sqlite` and inspect extraction without hitting the network or writing `state.json`:

```powershell
cd kobo-nickel

# Create a sample KoboReader.sqlite with 3 Spanish highlights across 2 books (+ 1 ignored bookmark)
go run ./cmd/sample-db -out sample.sqlite

# Dry-run only the currently open book (most recent DateLastRead -> "Cien años de soledad")
go run ./cmd/kobo-sync -db sample.sqlite -state state.json -current-book -dry-run -verbose

# Dry-run all books
go run ./cmd/kobo-sync -db sample.sqlite -state state.json -dry-run -verbose
```

To test **end-to-end against the Android Companion App** from your PC (no Kobo required):
1. Connect your PC and phone to the same Wi-Fi network (or your phone's hotspot).
2. Open **Kobo Anki Sync** on your phone and tap **Receive**.
3. Run incremental syncs from `kobo-nickel/`:

```powershell
# Sync only the currently open book
go run ./cmd/kobo-sync -db sample.sqlite -state state.json -current-book -verbose

# Sync all books -> sends only the remaining unsynced highlights from "El Alquimista"
go run ./cmd/kobo-sync -db sample.sqlite -state state.json -verbose

# Run again immediately -> prints "No new highlights to sync."
go run ./cmd/kobo-sync -db sample.sqlite -state state.json -verbose

# Append 1 new highlight and sync again -> only the new highlight is sent
go run ./cmd/sample-db -out sample.sqlite -append
go run ./cmd/kobo-sync -db sample.sqlite -state state.json -verbose
```

> **Useful flags:**
> - `-dry-run` — print the payload without sending or updating `state.json`.
> - `-current-book` — sync only the most recently opened book.
> - `-reset` — clear synced state (combine with `-current-book` for a single book).
> - `-onboard-root E:\` — test EPUB ±5-word context extraction read-only against a USB-mounted Kobo on Windows (e.g. `-db E:\.kobo\KoboReader.sqlite -onboard-root E:\ -dry-run`).
> - `-context-words 5` — adjust the surrounding context window (`-1` to disable).
> - `-server http://<PHONE_IP>:8080` — bypass UDP discovery and send directly to the Android app.

### 3. Android JVM Unit Tests & APK Build

```powershell
.\android-app\scripts\build-apk.ps1
```

Or run the unit test task directly from `android-app/`:

```powershell
cd android-app
.\gradlew.bat testDebugUnitTest
```

### 4. Standalone AnkiDroid Card Sync Test

Inside **Kobo Anki Sync → Settings (⚙)**, tap **Send Mock Highlight Batch** to verify translation, duplicate checks, reception history, and AnkiDroid card insertion directly on your phone without connecting a Kobo.

---

## Releases & Signing

Releases are built and drafted automatically by [.github/workflows/release.yml](.github/workflows/release.yml) whenever a SemVer Git tag (`vX.Y.Z`, e.g. `v0.3.0`) is pushed.

### Versioning
- Both `kobo-sync` and the Android APK share one unified version (`VERSION` file for local builds; the Git tag is authoritative in CI).
- Android's `versionCode` is derived automatically as `major * 10000 + minor * 100 + patch` (e.g. `0.3.0` → `300`, `1.2.4` → `10204`), so `minor` and `patch` must stay within `0..99`.
- `kobo-sync -version` prints the embedded binary version, and the Android app displays `BuildConfig.VERSION_NAME` at the bottom of **Settings (⚙)**.

### Required GitHub Actions Secrets
Configure these under **Repository Settings → Secrets and variables → Actions**:

| Secret | Required | Purpose |
| :--- | :--- | :--- |
| `ANDROID_KEYSTORE_BASE64` | Yes | Base64-encoded `.jks` / `.keystore` file used to sign release APKs |
| `ANDROID_KEYSTORE_PASSWORD` | Yes | Keystore password (also reused automatically as the key password) |
| `ANDROID_KEY_ALIAS` | Yes | Key alias inside the keystore (e.g. `kobo-anki-sync`) |
| `DEFAULT_WORKER_URL` | Recommended | Default Cloudflare Worker URL for **Simple (No Key)** mode (kept out of Git) |


---

## Technical Notes & Troubleshooting

### Kobo & NickelMenu
- **Discovery times out:** Verify both devices are on the same Wi-Fi network (with router "AP / Client Isolation" disabled) or your phone's hotspot, and confirm **Receive** is active in the Android app. You can test direct connectivity by temporarily adding `-server http://<PHONE_IP>:8080` to the command in `.adds/nm/anki_sync`.
- **Re-syncing highlights:** Use **Reset Book Anki Sync State** (inside a book) or **Reset All Anki Sync State** (Home screen), or delete `/mnt/onboard/.adds/anki-sync/state.json` over USB.
- **Line endings:** `.adds/nm/anki_sync` must keep Unix (`LF`) line endings—`.gitattributes` enforces this automatically, and both `build.ps1` and CI fail if `CR` bytes are present.
- **NickelMenu timeouts:** `cmd_output` timeouts must remain strictly `< 10000` ms (`9000` ms for sync, `5000` ms for reset).

### AnkiDroid Decks, Note Types & Duplicate Detection
- The companion app requests the runtime `com.ichi2.anki.permission.READ_WRITE_DATABASE` permission to interact with AnkiDroid's `AddContentApi`.
- An Anki deck can hold cards from multiple Note Types, **but** Anki's duplicate check (`findDuplicateNotes()`) is scoped **per Note Type (by its first field)**. For example, if `"madrugar"` is already in your deck as a `Basic` note and this app adds it as a `Kobo Highlight` note, Anki will not flag it as a duplicate. Stick to a single Note Type per deck for reliable deduplication.

---

## Future Improvements (Ideas)

- **Other LLM Providers & Local Models:** Add support for OpenAI-compatible APIs (OpenAI, Groq, OpenRouter, Mistral, local Ollama over Wi-Fi), Anthropic Claude, and offline on-device models (ML Kit GenAI / Gemini Nano on supported flagships or downloadable LiteRT/MediaPipe small LLMs).
- **Multiple Setup Profiles:** Save and switch between named presets (e.g. *Spanish → French*, *German → English*), each with its own highlight language, target language, Anki deck, Note Type, and field mapping.
- **Multiple Target Languages & Cross-Language Matching:** Support more than one target language per card and allow asking the LLM for the closest match / cognate / equivalent idiom in another language you already know.
- **Duplicate Version:** Use findDuplicateNotes(modelId, keys) from AnkiDroid API to check if a word is already in the deck before you even spend LLM tokens translating it.
- **Audio & Media:** Add audio and media support
- **Card Preview:** previewNewNote(modelId, fields) renders the HTML of a card so the user can review and edit the LLM's output in your app before saving.
- **InApp Reader/Link to popular eReader app:** Have an in-app reader or potential to link to other popular e-reader app so the highlights do not need to come from an eBook
- **Analysis of Deck:** Offer analysis service that looks through a deck for words that are not often use in every day conversation or duplicate or words with different meaning that are lacking context
