# Obscura Plugins

Modular plugin APKs and release catalog (`index.json`) for **[Obscura](https://github.com/Kiyaa0/obscura-releases)** Android.

All plugins are:
- **Offline by default** (zero `INTERNET` permission on all **10 offline plugins**; only the optional `:plugin-ai` BYOK plugin requests `INTERNET` so users can connect their own API key directly to their chosen provider),
- **Signature-verified** (`id.obscura.permission.PLUGIN_IPC`, signed with the same keystore as Obscura Core),
- **SHA-256 verified** before activation inside Obscura's Plugin Hub,
- **Auto-refreshed** when opening the Plugin tab (no background polling when closed).

> **Compatibility:** Requires **Obscura Core `v1.0.1` or newer** ([download latest signed APK](https://github.com/Kiyaa0/obscura-releases/releases/latest)). All 10 dynamic plugins use `contractVersion = 2` and run inside `PluginHostActivity` via `DexClassLoader` without extra Android install dialogs; `:plugin-ocr` is distributed as a standalone APK due to its ML Kit model size.

## Modules (11 Plugins)

| Module | Package | Delivery | Network | Size | Features |
| :--- | :--- | :--- | :--- | :--- | :--- |
| `:plugin-pdftools` | `id.obscura.plugin.pdftools` | Dynamic | Offline | ~1.9 MB | Merge, Split, Organize, Compress, Crop, Page Numbers, & Light Repair PDF |
| `:plugin-security` | `id.obscura.plugin.security` | Dynamic | Offline | ~1.9 MB | Protect (AES-256), Unlock, Saved Signature, Watermark, True Raster-Burn Redact, Strip Metadata |
| `:plugin-ocr` | `id.obscura.plugin.ocr` | Standalone APK | Offline | ~44.1 MB | On-device OCR text extraction & Searchable PDF |
| `:plugin-convert` | `id.obscura.plugin.convert` | Dynamic | Offline | ~91 KB | TXT, Markdown, HTML, and DOCX to PDF |
| `:plugin-annotate` | `id.obscura.plugin.annotate` | Dynamic | Offline | ~1.9 MB | PDF highlight, text form fill, & checkmark stamps |
| `:plugin-media` | `id.obscura.plugin.media` | Dynamic | Offline | ~92 KB | EXIF/GPS metadata stripper, batch compress/resize, JPG/PNG/WebP converter, & Video → GIF |
| `:plugin-barcode` | `id.obscura.plugin.barcode` | Dynamic | Offline | ~187 KB | QR/Barcode scanner (images & PDF pages) & QR generator (incl. Wi-Fi QR) |
| `:plugin-archive` | `id.obscura.plugin.archive` | Dynamic | Offline | ~87 KB | ZIP bundler & safe extractor (with Zip Slip protection) |
| `:plugin-ai` | `id.obscura.plugin.ai` | Dynamic | BYOK (User API Key) | ~1.9 MB | Summarize, Q&A, Translate, Extract JSON/Table via user's own Gemini or OpenAI-compatible API key |
| `:plugin-whiteboard` | `id.obscura.plugin.whiteboard` | Dynamic | Offline | ~90 KB | Photo whiteboard enhancement, glare cleanup, & high-contrast export |
| `:plugin-inspector` | `id.obscura.plugin.inspector` | Dynamic | Offline | ~89 KB | Deep PDF/image metadata, structure, & security inspector |

## Release Tags

Push tags (max 3 tags per `git push`, or trigger `release.yml` / `release-all.yml` via `workflow_dispatch`):
- `pdftools-v*`
- `security-v*`
- `ocr-v*`
- `convert-v*`
- `annotate-v*`
- `media-v*`
- `barcode-v*`
- `archive-v*`
- `ai-v*`
- `whiteboard-v*`
- `inspector-v*`

## Official Links

- **Obscura App Releases:** https://github.com/Kiyaa0/obscura-releases
- **Latest Core Release (`v1.0.1`):** https://github.com/Kiyaa0/obscura-releases/releases/tag/v1.0.1
- **Plugin Catalog (`index.json`):** https://raw.githubusercontent.com/Kiyaa0/obscura-plugins/main/index.json
- **License:** GNU GPL v3.0
