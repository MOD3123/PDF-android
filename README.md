# PDF-android

An offline-first PDF toolkit for Android: view, edit, convert, secure and print PDFs from a single app. Built with Kotlin and Jetpack Compose (Material 3 Expressive).

- **Package:** `io.github.mod3123.pdfandroid` (Kotlin namespace `sk.pdf.app`)
- **Min SDK:** 28 (Android 9) · **Target / compile SDK:** 37
- **License:** [Apache License 2.0](LICENSE) – see also [NOTICE.md](NOTICE.md)

## Features

### View & edit
- PDF viewer (PdfRenderer/pdfium) with form-widget overlay, recent files and file browser
- **Edit PDF** – element editor with ribbon toolbar: text boxes, fonts (large bundled font library), ink, notes, page marks, guides/snapping, text search
- **Redact** – permanent content removal
- **Annotate**, **Fill forms**, **Create form**
- DOCX viewer (docx-preview in a WebView)

### Organize
Merge · Split · Compress · Rotate · Reorder · Delete pages · Extract pages · Organize pages · Page numbers · Metadata · Blank PDF · Repair

### Convert
Images ⇄ PDF · HTML → PDF · Doc/DOCX → PDF · PDF → Word · Scan to PDF (camera) · OCR · Extract text · Text-to-speech reading

### Security
Lock / Encrypt / Unlock · Watermark · Sign PDF with saved signatures · Flatten · Sanitize ("clean before sharing") · View / edit / add / debug / remove embedded JavaScript

### Print & images
- **Print Studio** – imposition engine (booklets, n-up, etc.) with interactive preview and PDF export
- Image tools: compress, resize, convert format, strip metadata (EXIF)

### App
- Dark/light themes, Material 3 Expressive UI
- Localized into 16 languages: en, ar, de, es, fr, hi, id, ja, ko, pt-BR, ru, sk, tk, tr, uz, zh

## Build flavors

| Flavor | OCR | Document scanner | URL → PDF (network) | Notes |
|---|---|---|---|---|
| `playstore` | Google ML Kit | ML Kit Document Scanner | yes | Includes Play Review API |
| `fdroid` | Tesseract (`tesseract4android`) | – | no | Open-source dependencies only |
| `opensource` | Tesseract | – | no | No ads, no Firebase, no Play Services |

Build types: `debug` (suffix `.debug`) and `release` (R8 minification + resource shrinking, 16 KB page-aligned native libs).

## Tech stack

- Kotlin, Jetpack Compose (BOM 2026.08.00), Material 3 `1.5.0-alpha27`, Navigation Compose
- [PdfBox-Android](https://github.com/TomRoush/PdfBox-Android) for PDF manipulation
- Apache POI for DOCX/Office handling
- Room (recent files), DataStore (settings), Coroutines
- CameraX, Coil, Glide, uCrop
- Gradle Kotlin DSL, AGP 9, KSP

## Project layout

```
app/src/main/
├── (app/build.gradle.kts)    # module build script (flavors, signing, dependencies)
├── AndroidManifest.xml
├── assets/
│   ├── fonts/                # fonts for the PDF editor
│   └── docx_viewer/          # HTML/JS DOCX viewer
├── res/                      # strings (16 locales), themes, icons
└── java/sk/pdf/app/
    ├── ui/                   # MainActivity, navigation, screens, components, theme
    ├── elementeditor/        # PDF element editor (UI + content-stream engine)
    ├── domain/
    │   ├── operations/       # merge, split, compress, sign, OCR, convert, ...
    │   ├── imposition/       # Print Studio engine and exporter
    │   └── signature/        # saved signatures
    ├── data/                 # Room DB, file/history management, SAF handling
    ├── util/                 # TTS, caches, themes, language, helpers
    └── review/               # in-app review prompting
```

## Building

Requirements: JDK 17, Android SDK 37 and NDK `28.0.12433510`.

```bash
./gradlew assembleOpensourceDebug     # fully open-source debug build
./gradlew assembleFdroidRelease
./gradlew bundlePlaystoreRelease
```

Version code and name are read from `gradle.properties` (`APP_VERSION_CODE`, `APP_VERSION_NAME`).

### Release signing

- **Local:** create `keystore.properties` in the project root with `storeFile`, `storePassword`, `keyAlias`, `keyPassword`.
- **CI (`CI=true`):** set the env vars `ANDROID_KEYSTORE_FILE`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD`.
- Without a keystore the release build is produced unsigned (e.g. for F-Droid).

## Permissions

`INTERNET` (only used by network features such as URL → PDF), `CAMERA` (scanning), and legacy `READ/WRITE_EXTERNAL_STORAGE` for older devices. The app also registers as a handler for PDF, image and Word (`.doc`/`.docx`) files.

## Credits & license

This project is a modified fork of:

- [Pdf_Tools](https://github.com/Karna14314/Pdf_Tools) – Apache-2.0
- [pdfinspector-android](https://github.com/shardulvs/pdfinspector-android) – MIT

Modified files keep the original copyright headers. Third-party libraries and their licenses are listed in [NOTICE.md](NOTICE.md) and in the app's Licenses dialog.

Copyright 2026 Mano Peniaško. Licensed under the [Apache License, Version 2.0](LICENSE).
