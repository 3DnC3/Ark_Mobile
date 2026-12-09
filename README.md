# Ark Mobile™

> **🚨 Looking for Help!**
> Developers • Writers • Designers • Subject-matter experts
>
> We need help building Ark Mobile — an offline-first knowledge base + on-device AI for when the internet goes dark.
>
> Ways to contribute right now:
> - Mobile development (Kotlin / Android / iOS)
> - Knowledge pack writing & fact-checking
> - UI/UX design & icon work
> - Testing & feedback
>
> Open an Issue · Fork & PR · Star the repo to follow progress

Ark Mobile is an offline-first Android app for preparedness and reference when networks are down: an on-device AI assistant (Ark Chat), a searchable local library of downloadable reference packs and your own documents, offline maps, a Meshtastic mesh-radio communicator, and a household preparedness inventory ("Locker") — all stored locally on hardware you own, with no accounts, telemetry, or cloud AI. The internet is only needed to download content packs, maps, and AI models; everything else works fully offline.

> **Project Status:** Early Prototype / MVP — the Android app is functional and in active daily development; content packs, the Tools section, and the Ark PC / Ark Server editions are still being built out.

## The Ark Ecosystem

Ark Mobile is the handheld client in the broader **Ark** suite, built to keep critical reference information accessible when networks go down:

| Edition       | Target Platform                  | Purpose                                      | Status          |
|---------------|----------------------------------|----------------------------------------------|-----------------|
| **Ark Mobile**| Android (iOS TBD)                | Pocket-sized offline knowledge & on-device AI| **Active (MVP)**|
| **Ark PC**    | Desktop (Windows / Linux / macOS)| Full-scale local reference library           | Planned         |
| **Ark Server**| Self-Hosted / Local Network      | Shared multi-device offline hub              | Planned         |

---

## Features

### 🏠 Home Dashboard

A tile-based home screen (with live battery and field-mode status) launches every section below. The display can be dimmed and shifted with the built-in **Red Filter** (adjustable brightness levels, remembered separately for filter on/off) for low-light use.

### 💬 Ark Chat (on-device AI)

- Fully on-device LLM via LiteRT-LM (CPU backend) — streaming responses with markdown bold rendering, no cloud calls
- Three downloadable Qwen3 tiers to pick from (download, switch, or delete models in-app):

  | Tier | Model | Size | RAM guidance |
  |------|-------|------|--------------|
  | Level 1 — Fast & Compact | Qwen3-0.6B | 585 MB | 3+ GB |
  | Level 2 — Balanced | Qwen3-1.7B (int4) | 932 MB | 4–8 GB |
  | Level 3 — High Precision | Qwen3-4B (mixed int4) | 2.12 GB | 8+ GB |

- Ask questions about a downloaded ZIM pack: Ark Chat can attach an excerpt from the pack to your prompt for grounded answers
- Long conversations are handled gracefully — when the model's context fills up it resets transparently instead of stalling
- **Identify mode**: photo questions answered from your offline library text without the LLM (see Identify below)

### 📷 Identify

- Capture a photo (system camera) and get an on-device identification: ML Kit image labeling matched against your downloaded library text to explain what the object most likely is
- Works fully offline; no model download required

### 🗺️ Maps (offline)

- MapLibre-based viewer with downloadable **Protomaps (PMTiles)** regional maps (foreground download service with progress), and support for local `.pmtiles` / `.mbtiles` files
- Toggleable map layers: streets, trails, railroad, waterways, buildings, names
- Custom compass with live heading, GPS locate, and GPS pin drop
- **Memory pins**: tap anywhere to save, edit (notes, accuracy), and revisit pins — stored in a local database
- **Measure tool**: two-tap distance measurement in metric or imperial
- Overlays from GPX, KML, and GeoJSON files

### 📡 Comms (Meshtastic mesh radio)

- Scan for and connect to Meshtastic radios over Bluetooth LE (Meshtastic SDK + Kable), kept alive by a foreground connection service
- Channel conversations and direct messages to individual nodes, with a node list showing long/short names
- Set your own node's name from inside the app
- Messages persist in a local store on the device

### 🔐 Locker (preparedness inventory)

A household readiness tracker (Jetpack Compose + Room):

- Categories and items (seeded starter list) with on-hand quantities, units, and weights; add custom items/categories
- Household profile — adults, children, infants, pets, devices, and stored-water days — drives every target calculation
- Plan presets (72 hours, 30 days, 3 / 6 / 12 months, or custom days) and per-item target rules (per person / pet / infant / device / household, per day or per period, fixed amounts, plan-day minimums, manual target locks)
- Live **readiness score** per category and overall, plus stored-vs-treatable **water coverage**
- Scenario filters (Bugout / Bug-in) and grouping by category, scenario, or location
- Auto-generated **shopping list** from shortfalls — checking an item off adds its shortfall to on-hand
- **Expiring tab** with a daily background check and notifications for items expiring within 7 days
- Rich item details: target rule and factors, scenario, location, expiration date, notes, photo, barcode, weight, exclude/hide flags, and basis attribution (official / rule-of-thumb / custom)
- Named saved plans (save, apply, delete) and reset-to-defaults for preloaded items (custom items are kept)
- **Password-encrypted backup** export/import (AES-GCM with PBKDF2, via the system document picker)

### 📚 My Library & Download Center

- Browse and download ZIM reference packs from the Kiwix OPDS catalog (hosted on archive.org) by search, category, and language — with foreground download progress and SHA-256 verification
- Import your own documents (PDF, DOCX, TXT, Markdown, ZIM) through the system file picker:
  - automatic content sniffing and categorization into library folders
  - duplicate detection by content hash (optional in settings)
  - optional "ask where to file" and "open on success" behaviors
  - crash-safe filing: journaled moves with a native no-replace rename, fsync, and recovery of interrupted imports
- Everything is indexed locally in SQLite: text is extracted (custom streaming PDF parser + PDFBox, DOCX, TXT/MD), with extraction status tracked per document
- Filter and sort the library, multi-select delete, and open documents in built-in readers:
  - **PDF reader** with zoom, page jump, and cached rendering
  - **Text reader** for extracted/long documents
  - **ZIM reader** (native libzim) with in-pack search and back/history navigation

### 🗂️ Storage Browser

- Browse app storage and shared device volumes (uses the all-files-access permission)
- Filter by file kind, multiple sort orders, and text search
- Multi-select copy, move, rename, delete, and new-folder creation — operations that would break library catalog entries are blocked with an explanation

### 🔇 Privacy Radios

- Master switch plus per-radio switches for airplane mode, Wi-Fi, Bluetooth, NFC, location, and mobile data, reflecting each radio's real state (only radios your hardware has are shown)
- Android doesn't let apps silently toggle most radios, so the master "go dark" flow walks the system screens one at a time and verifies the result; airplane mode can be written directly when the system-settings permission is granted

### 🧰 Tools

Reserved section — currently a placeholder screen.

### ⚙️ Settings

Display/brightness, import defaults, library and storage list defaults, AI model status, storage browser and library shortcuts, and an About screen with version and third-party license notices.

---

## Requirements

- **Android:** 8.0+ (API 26); the app is compiled and targeted at API 37
- **AI RAM guidance:** 3+ GB for the 0.6B model, 4–8 GB for 1.7B, 8+ GB for 4B (see Ark Chat above)
- **Storage:** varies — AI model (0.6–2.2 GB) plus whichever content packs, maps, and documents you download
- **Network:** only for downloading packs, maps, and models; everything else is offline
- **Permissions (only when you use the feature):** all-files storage for library/shared-storage access, camera for Identify, location + Bluetooth for Maps GPS and Comms, notifications for Locker expiry reminders

## Building from Source

Android Studio is the supported toolchain (its bundled JBR provides the JDK):

```bash
./gradlew :app:assembleDebug   # debug APK
./gradlew :app:installDebug    # build + install on a connected device/emulator
./gradlew :app:testDebugUnitTest
```

Native code (the libzim JNI wrapper and a no-replace rename helper) builds via CMake; prebuilt libzim libraries per ABI are vendored under `app/src/main/cpp/third_party/libzim`.

## Repository Layout

| Path | Contents |
|------|----------|
| `app/src/main/java/com/example/arkmobile/` | App code (Activities are XML Views; Locker is Jetpack Compose) |
| `…/arkmobile/library/` | Download center, document index, library readers, ZIM support |
| `…/arkmobile/importing/` + `document/` | Import pipeline, classification, text extraction (PDF/DOCX/TXT) |
| `…/arkmobile/locker/` | Readiness inventory: Room data layer, target engine, Compose UI, expiry worker |
| `…/arkmobile/map/` | MapLibre viewer, Protomaps/MBTiles, pins, overlays, measure |
| `…/arkmobile/comms/` | Meshtastic BLE radio, conversations, connection service |
| `…/arkmobile/storage/` | Storage browser and catalog-safe file operations |
| `app/src/main/cpp/` | JNI wrapper for libzim and native rename helper |
| `app/schemas/` | Room schema history for the Locker database |
| `app/src/test/` | JVM unit tests (import pipeline, document index, target engine, catalogs) |

**Stack:** Kotlin · Hilt DI · Room + framework SQLite · WorkManager · LiteRT-LM (CPU) · ML Kit · MapLibre · Meshtastic SDK + Kable · PDFBox-Android · libzim (JNI) · Timber

## Roadmap

- [ ] Tools section content
- [ ] Community knowledge-pack contribution pipeline
- [ ] Ark PC and Ark Server editions
- [ ] iOS evaluation

---

## Contributing

Contributions from developers, writers, medical/survival experts, and designers are welcome:

- **App & AI Development** — Mobile UI, local search indexing, on-device model optimization
- **Knowledge Packs** — Writing, fact-checking, and formatting clean offline guides
- **Design & Testing** — UX flows, icons, branding, and device testing

Fork the repository, create a feature branch, and open a Pull Request. For larger changes, open an Issue first to discuss.

Contributing does not transfer or grant any rights in the Ark name, logos, or branding. Contributed branding assets (icons, logos, graphics) are accepted on the understanding that the project owner may use them as part of the Ark brand.

---

## License

Ark Mobile is licensed under the Apache License 2.0 — you may use, modify, and redistribute it, including commercially, provided the license and copyright notices are retained. It is provided "as is", without warranty of any kind.

Some bundled third-party components keep their own licenses (for example, libzim under GPL-2.0-or-later and the Meshtastic SDK under GPL-3.0-or-later); see the in-app About screen and `app/src/main/cpp/third_party/libzim/NOTICE`.

## Trademarks & Branding

"Ark", "Ark Mobile", "Ark PC", "Ark Server", the Ark logos, icons, and related visual identity (together, the "Ark Marks") are trademarks of the project owner. The software license above covers the source code only; **it does not grant any right to use the Ark Marks.**

- **Forks and derivatives:** You are free to fork and redistribute the code under its license, but you must **rename your version** and remove the Ark Marks (name, logos, icons, app icon, store listing text) before distributing it.
- **Don't imply affiliation:** Don't use the Ark Marks in a way that suggests your project, product, or service is official, endorsed by, or affiliated with this project.
- **Permitted uses:** Accurate, descriptive references (e.g., "compatible with Ark Mobile" or "based on the Ark Mobile source code") and unmodified use of the name when discussing or reviewing the project are fine.
- **App stores & domains:** Don't publish apps, packages, repositories, accounts, or domains using the Ark Marks or confusingly similar names.
- **Knowledge packs:** Community-made packs may say they are "for Ark Mobile," but may not be presented as official Ark packs without written permission.

For permission requests or to report misuse, contact ark_repo@proton.me.

---

## Contact

- **Issues & Proposals:** GitHub Issues
- **Email:** ark_repo@proton.me
- **Community Chat:** Discord coming soon

---

*Stay prepared. Stay informed. Even when the lights go out.*

---
Ark™ and Ark Mobile™ are trademarks of the project owner. All other names are property of their respective owners.
