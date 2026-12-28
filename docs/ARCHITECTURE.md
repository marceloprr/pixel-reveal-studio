# Architecture

Modular monolith built with Java 21, Spring Boot 3.5.x, Java2D, FFmpeg/FFprobe, and React + TypeScript + Vite + Tailwind.

## Backend modules

- `elevenlabs` — Reusable ElevenLabs REST API client (`ElevenLabsClient`, `ElevenLabsProperties`, `ElevenLabsException`) built on Java 21 `HttpClient` (zero external HTTP dependencies):
  - Text-to-Speech (`POST /v1/text-to-speech/{voice_id}`) and Text-to-Sound-Effects (`POST /v1/sound-generation`)
  - Per-locale voice selection and configurable model IDs (`eleven_multilingual_v2`, `eleven_v3`, `eleven_text_to_sound_v2`)
  - Model-aware expressive audio tag handling (`NarrationTextUtil`: preserves `[curious]` / `[playful]` / `[excited]` on `eleven_v3`, strips on models that do not support audio tags)
  - HTTP 429 `Retry-After` handling, bounded exponential backoff retries for 429/5xx/network errors, configurable timeouts, structured usage logging, and strict API key redaction (`ELEVENLABS_API_KEY` only — never exposed to frontend, logs, or batch JSON)
  - Local `.env` loading via `DotenvLoader` + `DotenvEnvironmentPostProcessor` (repo root or `backend/`; process env always wins; `.env` is gitignored). Spring Boot and `BatchRenderCli` both pick up the key without Node/Python SDKs
  - Auth/voice probe: `ElevenLabsAuthCheck` (subscription + `/v1/voices` only — no paid TTS/SFX). Dashboard-safe status: `GET /api/v1/audio/elevenlabs/status`
- `audio` — Asset lifecycle management, multi-layer mixing, and procedural fallback:
  - `AudioAssetManager` separates audio generation from video rendering: SHA-256 settings hashing (text/prompt, voice ID, model ID, voice settings, SFX parameters) to reuse valid assets and detect outdated ones, FFprobe validation before atomic publish, silence trimming via FFmpeg, in-flight request deduplication, archive-on-regenerate, approval/rejection registry (`res/audio/asset-registry.json`), and generation history (`res/audio/generation-history.json`)
  - `ManifestAudioPlanner` inspects a resolved batch manifest, deduplicates common and character-specific assets across difficulty levels, estimates ElevenLabs API requests and character counts without hardcoding pricing, and executes missing-asset generation only when enabled and confirmed
  - `LocalSfxLibrary` provides multi-pack approved painting SFX sampling with deterministic seeds and consecutive-repeat avoidance
  - `AudioMixService` mixes independent stereo buses (background music, painting SFX, quiz/UI/reveal/celebration SFX, narration voice) with configurable smooth raised-cosine ducking (default 100 ms attack / 350 ms release; BGM 20% → 7% during narration; painting 35% → 15% during narration), ±6% pitch and ±10% volume variation on painting hits, configurable event throttling, peak normalization/limiter, and procedural SFX fallback
  - `AudioController` exposes optional asset inspection, preview, approval, and explicit generation APIs under `/api/v1/audio` (never calling ElevenLabs automatically on load)
- `narration` — Localized common & character-specific narration catalog (`NarrationCatalog` with 15 `en-US` and 15 `pt-BR` common phrases, numbered variations, individual countdown digits `countdown-3`/`2`/`1`, and full-sentence character `reveal.wav`), FFprobe-backed exact duration lookup (`NarrationLibrary`), phrase-map verification (`NarrationPhraseMap`), and master extraction (`NarrationAssetService`, `NarrationExtractor`)
- `timeline` — Canonical deterministic event timeline (`PaintingOrderService`, `TimelineGenerator`):
  - Dynamic FFprobe-driven narration timing with configurable natural pauses (`naturalPauseMs`) to prevent narration overlap or truncated words without unnaturally accelerating speech
  - Configurable final reveal sequence: final guess prompt → optional like prompt (disabled by default for kids, synchronized animated thumbs-up when enabled) → `"Let's reveal it!"` → synchronized 3-2-1 countdown (aligning visual digits to exact spoken clip timestamps) → original artwork reveal → complete localized reveal sentence → celebration fanfare & confetti → deterministic congratulatory variation → outro
  - Preserves P0-A/P0-B/P0-C pacing, difficulty waves, clue strip layout, and recognition-aware ordering
- `theme` — Pluggable seasonal scene themes (`SeasonalTheme` / `SeasonalThemes`): `default` and `christmas` supply color tokens, background/overlay painters, countdown & celebration accents, and optional local soundtrack/SFX hints without changing studio layout geometry
- `rendering` — Java2D `FrameRenderer` streaming frames to FFmpeg (`FfmpegService`), real FFmpeg `-progress pipe:1` encoding progress, AAC stereo 48 kHz 192 kbps audio export, FFprobe output validation before reporting 100%, and config/asset fingerprinting for skip-unchanged batch execution
- `batch` — Single-source-of-truth JSON manifest validation, preview, and background execution (`BatchConfigResolver`, `BatchImportService`, `BatchRenderService`, `BatchController`, `BatchRenderCli`):
  - Persisted `BatchJobState` (with enriched per-video metadata and capped execution log) runs independently of the browser and restores automatically on refresh
  - Real-time SSE progress streaming (`/api/v1/batch/{batchId}/events`), duplicate-batch execution prevention, single/bulk retry of failed videos without re-rendering completed ones, video preview streaming with Range support, and local output folder launch
- `project`, `image`, `localization`, `channel`, `preset`, `thumbnail`, `publishing`, `engagement`, `storage` — Preserved core capabilities

## Frontend

Simplified, single-screen **Batch Video Production Dashboard** (`frontend/src/pages/DashboardPage.tsx`):

- Manifest selector (discovers `res/*.json` batch manifests), `[Load JSON]` file picker, and `[Reload]`
- Read-only human-readable Batch Overview (characters, languages, levels, total videos, output folder, soundtrack status, narration/audio readiness, ElevenLabs request estimate, validation errors & warnings)
- Primary execution controls: `[Run Batch]`, `[Cancel]`, `[Retry Failed]`, `[Open Output Folder]`, skip-unchanged toggle, and paid ElevenLabs generation confirmation modal (`AudioConfirmModal`)
- Real-time Batch Progress card (overall %, current video %, completed/remaining/skipped/failed counts, elapsed & estimated remaining time, current stage) via SSE
- Expanded Video Production Queue showing all planned videos before and during execution with artwork thumbnails, audio readiness, 12 processing statuses, real-time progress bars, duration, error messages, single-video retry, and inline completed video preview modal (`VideoPreviewModal`)
- Collapsible Execution Log with timestamped high-signal events (never exposing API keys)

## Data flow

1. Load & validate batch JSON manifest (`POST /api/v1/batch/preview`) → inspect characters, planned videos, local asset status, and ElevenLabs readiness (zero API calls)
2. Click **Run Batch** (`POST /api/v1/batch/run`) → confirm if paid ElevenLabs audio generation is needed → generate only missing/outdated assets (deduplicated & FFprobe-validated) → reuse existing local assets & Strudel soundtrack
3. Backend imports projects and runs sequential/queued renders independently of the frontend
4. `TimelineGenerator` computes dynamic FFprobe-timed events → `AudioMixService` mixes buses with smooth ducking → `FrameRenderer` + `FfmpegService` encode H.264 + AAC 48 kHz stereo 192 kbps MP4 → FFprobe validates output → atomic publish
5. Dashboard receives live SSE updates (`/api/v1/batch/{batchId}/events`), restores state seamlessly across browser refreshes, and previews completed MP4s inline
