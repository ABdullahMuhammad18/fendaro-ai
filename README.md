# Fendaro AI

A local-first personal AI assistant for Android, built for the Samsung Galaxy A56 (12 GB RAM).
Chats run **on the phone** with GGUF models through llama.cpp, work offline, remember only what you
allow, and can optionally use your laptop, VPS or an API for heavier work. Every answer shows where it
was generated: **On-device · Local computer · VPS · External API**.

Kotlin · Jetpack Compose · Material 3 · Room · DataStore · WorkManager · AlarmManager · llama.cpp (JNI)

| Docs | |
|---|---|
| [docs/SETUP.md](docs/SETUP.md) | Build instructions, debug APK, installation |
| [docs/MODELS.md](docs/MODELS.md) | Model setup, recommended models, adding new models |
| [docs/CONNECT.md](docs/CONNECT.md) | Connecting a laptop or VPS (Ollama, llama.cpp server, Tailscale, code companion) |
| [docs/PRIVACY.md](docs/PRIVACY.md) | Memory system and privacy — what is stored where |
| [docs/TESTING.md](docs/TESTING.md) | Test suites and results, including scheduled-task tests, and a manual test checklist |

## Features

**Chat (ChatGPT-style)** — conversation drawer with search, rename, pin, archive, delete; streaming answers;
Markdown with tables and syntax-highlighted code blocks (copy / download / run / save to workspace);
regenerate; edit & resend; stop; image and document attachments; push-to-talk voice input; read-aloud
(TTS, speed control, English/Urdu); share and export chats (PDF, DOCX, Markdown, TXT); drafts saved per chat;
model selector; online/offline indicator; current mode indicator; "share to Fendaro" from other apps.

**8 response modes** — Direct (the exact prompt from the spec), Normal, Detailed, Teacher, Coding, Business,
Study, Custom (your own editable system prompt). Each mode can use its own model role.

**On-device models** — llama.cpp pinned to commit `1f07316` and compiled for every ARMv8/ARMv9 CPU variant;
the best kernels for the A56's Cortex-A720/A520 are picked at runtime. KV-cache prefix reuse means follow-up
messages don't re-read the whole chat. Model download (resumable, with progress), import from file, add any
GGUF by URL, delete, storage display, roles (fast / general / coding / reasoning / vision / custom),
temperature, context length, max output, threads, auto-unload when idle or when Android needs memory.
Thinking models (Qwen3, DeepSeek-R1) show their reasoning in a collapsible block.

**Laptop / VPS / API** — Ollama and any OpenAI-compatible server (llama.cpp server, LM Studio, vLLM,
OpenRouter, OpenAI…) with streaming, model listing, connection test, vision models for images, encrypted API keys.

**Personal memory** — first-run onboarding (7 skippable steps, editable later), age calculated from the birthday,
encrypted Room storage, Memory tab to view / edit / delete / export / import / wipe, memory on/off,
sensitive-information confirmation, private chats, and on-device natural commands:
"Remember that…", "Forget…", "What do you remember about me?", "Do not remember this conversation",
"Update my age", "Stop using my habits for reminders", "Turn off memory".

**Tasks & reminders** — one-time, daily, weekly, monthly, yearly and custom intervals; start/end dates;
time zones (default Asia/Karachi); heads-up notifications; persistent notifications; alarm/notification/silent
sounds; vibration toggle; quiet hours; Done / Snooze actions; deep links into the task or result chat;
history (notified, done, snoozed, missed, skipped, completed, failed); edit, duplicate, skip next, delete,
run now; reboot / update / time-zone-change recovery; missed-task detection; exact-alarm and battery
optimisation guidance. Natural language: "Remind me to study every day at 7:30 PM", "Remind me about my
birthday one week before", "Ask me five maths questions every evening", "Prepare my weekly study plan every
Sunday"… Scheduled **AI tasks** run a prompt on schedule and notify you with the result; tasks that would
use an online model must be explicitly allowed and are labelled "Internet".

**Files** — PDF (text layer, or on-device OCR for scans), DOCX, TXT, CSV, Markdown, XLSX, images/screenshots
(OCR). Text is extracted and full-text indexed locally. Search across documents, summarise, key points,
Q&A chat, translate, rewrite, compare two documents, export to PDF / DOCX / TXT / Markdown.

**Presentations** — from a topic or an uploaded document: title, audience, language, tone, slide count,
4 templates (education, business, report, proposal) and 4 designs. Generates titles, bullets, speaker notes
and visual suggestions; live slide preview; edit, reorder, add, delete; exports **real .pptx** (validated with
python-pptx and LibreOffice) and PDF slides. Urdu/Arabic decks are laid out right-to-left.

**Charts & data** — paste data or import CSV/XLSX; column type detection; missing / invalid value report;
clean (empty rows, duplicates) without inventing values; bar, line, pie, scatter (with trend line and
correlation), area and comparison charts; grouping with sum/average/count; a calculated, factual explanation
plus optional AI explanation; export PNG, PDF, CSV, XLSX.

**Coding** — Coding mode with a dedicated model role; code blocks with copy/download/run/save; code
workspace with editor, autosave and downloads; **isolated execution**: JavaScript in Android's
JavaScriptSandbox (separate process, no network/files, heap and time limits) and Python/JS/Bash through the
optional Fendaro Companion on your laptop/VPS in a network-less Docker container; one tap sends errors back
to the model ("Fix with AI"). Code never runs without you tapping Run.

**Privacy & settings** — no account, no analytics, no hidden network calls; Google cloud backup disabled;
encrypted, password-protectable local backup/restore; delete chats / memory / tasks / everything; permission
status; an in-app explanation of what is stored where.

## Architecture

```
app/src/main/
├── cpp/                      fendaro_llama.cpp (JNI bridge) + CMake that fetches pinned llama.cpp
└── java/online/fendaro/ai/
    ├── FendaroApp.kt         AppContainer (manual DI) and startup
    ├── llm/                  provider abstraction, router, modes, model manager/downloads
    │   ├── local/            LlamaEngine (load/unload/stream) + LocalLlamaProvider
    │   └── remote/           Ollama + OpenAI-compatible streaming providers
    ├── chat/                 ChatEngine (prompt building, streaming, persistence), chat cards
    ├── domain/               Recurrence maths, ScheduleParser, MemoryCommandParser (pure Kotlin)
    ├── data/                 Room entities/DAOs, DataStore settings + encrypted profile, repositories
    ├── tasks/                TaskScheduler (AlarmManager), receivers, AI task worker, notifications
    ├── files/                text extraction, OCR, chunking + FTS search, DOCX/XLSX/PDF writers
    ├── create/               deck model, PPTX writer, slide renderer
    ├── charts/               DataTable validation, chart builder/explainer, renderer
    ├── code/                 JS sandbox runner, companion client
    ├── voice/                speech input, text-to-speech
    ├── backup/               encrypted backup/restore
    └── ui/                   Compose screens (chat, tasks, files, create, memory, settings, onboarding)
companion/fendaro_companion.py   optional code runner for laptop/VPS (stdlib only)
```

## Known limitations

- **Phone performance**: expect roughly 10–20 tokens/s for 0.5–1.5B models and 4–8 tokens/s for 3–4B models
  on the A56's CPU (no GPU/NPU offload in this build — CPU kernels are the most reliable on Exynos/Mali).
  Small models are much weaker than ChatGPT; use your laptop/VPS for hard tasks.
- **Images**: on-device the app reads text from images with OCR; real image understanding (diagrams,
  photos) needs a vision model on your laptop/VPS (e.g. `qwen2.5vl` or `llava` in Ollama).
  ML Kit OCR supports Latin script only — Urdu text in images isn't recognised.
- **Urdu voice**: speech input and read-aloud in Urdu depend on the Google voice packages installed on the phone.
- **Code execution**: only JavaScript runs on the phone; Python and shell need the companion with Docker.
- **Encryption**: memory, profile and secrets are field-encrypted; chats and documents are in app-private
  storage but not separately encrypted (so they stay searchable).
- **Scheduled AI tasks** that run on-device must load the model in the background; on battery-optimised
  Samsung settings Android may delay them. Allow "Unrestricted" battery for best reliability.
- PPTX slides use designed shapes and text (no images are generated); "Suggested visual" boxes tell you what to add.
- Recurring tasks in the past that were missed while the phone was off are recorded as missed (AI tasks
  missed less than 6 hours ago are run late instead).
