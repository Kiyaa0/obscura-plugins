# Obscura Plugins

Modular plugin APKs and release catalog (`index.json`) for **[Obscura](https://github.com/Kiyaa0/obscura)** Android.

All plugins are:
- **Offline by default** (zero `INTERNET` permission on all 8 offline plugins; only the optional `:plugin-ai` BYOK plugin requests `INTERNET` so users can connect their own API key directly to their chosen provider),
- **Signature-verified** (`id.obscura.permission.PLUGIN_IPC`, signed with the same keystore as Obscura Core),
- **SHA-256 verified** before installation inside Obscura's Plugin Hub.

## Modules (9 Plugins)

| Module | Package | Network | Features |
| :--- | :--- | :--- | :--- |
| `:plugin-pdftools` | `id.obscura.plugin.pdftools` | Offline | Merge, Split, Compress PDF |
| `:plugin-security` | `id.obscura.plugin.security` | Offline | Protect (AES-256), Unlock, Sign, Watermark, True Raster-Burn Redact, Strip Metadata |
| `:plugin-ocr` | `id.obscura.plugin.ocr` | Offline | On-device OCR text extraction & Searchable PDF |
| `:plugin-convert` | `id.obscura.plugin.convert` | Offline | TXT, Markdown, HTML, and DOCX to PDF |
| `:plugin-annotate` | `id.obscura.plugin.annotate` | Offline | PDF highlight, text form fill, & checkmark stamps |
| `:plugin-media` | `id.obscura.plugin.media` | Offline | EXIF/GPS metadata stripper, batch compress/resize, JPG/PNG/WebP converter |
| `:plugin-barcode` | `id.obscura.plugin.barcode` | Offline | QR/Barcode scanner (images & PDF pages) & QR generator |
| `:plugin-archive` | `id.obscura.plugin.archive` | Offline | ZIP bundler & safe extractor (with Zip Slip protection) |
| `:plugin-ai` | `id.obscura.plugin.ai` | BYOK (User API Key) | Summarize, Q&A, Translate, Extract JSON/Table via user's own Gemini or OpenAI-compatible API key |

## Release Tags
Push tags (max 3 tags per `git push`, or trigger `release.yml` via `workflow_dispatch`):
- `pdftools-v*`
- `security-v*`
- `ocr-v*`
- `convert-v*`
- `annotate-v*`
- `media-v*`
- `barcode-v*`
- `archive-v*`
- `ai-v*`
