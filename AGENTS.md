# Agent notes — Pixel Reveal Studio

## Goals

Deliver a working local studio that exports real MP4 quiz/coloring videos in `en-US` and `pt-BR`.

## Stack

- Backend: Java 21, Spring Boot 3.5.x, Java2D, FFmpeg via ProcessBuilder, filesystem storage
- Frontend: React + TypeScript + Vite + Tailwind
- No database, no auth, no paid APIs

## Conventions

- API under `/api/v1`
- Canonical timeline generated on the backend; frontend plays the same event list
- Never shell-concatenate untrusted input into FFmpeg commands
- Prefer incremental vertical slices over incomplete UI stubs
- **Do not start local servers** (backend on `3847`, frontend/Vite on `5174`). The user runs them in their own CMD windows. Only start/stop/restart if explicitly asked.

## Local run (user-owned)

```bat
REM CMD 1 — backend
cd /d backend
mvnw.cmd spring-boot:run

REM CMD 2 — frontend
cd /d frontend
npm run dev
```

## Key entry points

- `backend/src/main/java/com/pixelreveal/timeline/TimelineGenerator.java`
- `backend/src/main/java/com/pixelreveal/rendering/RenderingService.java`
- `backend/src/main/java/com/pixelreveal/batch/BatchImportService.java` (manifest validate/import) and `BatchRenderService.java` (queued batch MP4 renders, `/api/v1/batch`; manifests live in `res/`)
- `frontend/src/pages/DashboardPage.tsx`

## Official batch production / regression workflow

The command-line batch renderer is the official path for video production and regression validation.
Do not use the frontend UI to create projects or render reference videos for validation.

**Baseline manifest (P0-A and later phases):** `res/kids-favorites-levels_20261212.json` (EN + PT-BR)

```bat
REM from repo root (or backend/)
render_videos.cmd -jsonfile kids-favorites-levels_20261212.json
```

- **Default MP4 root:** `<project-root>/videos/` (created automatically; resolved from the repo root, not cwd)
- **Playlist:** `<project-root>/videos/kids-favorites-levels_20261212.m3u8` (auto-written/updated each run)
- **Artifacts** (project.json, thumbnails, publishing metadata, contact sheets) stay under `res/<outputDirectory>/`
- Optional `-output <dir>` overrides the video root; `-no-overwrite` skips existing MP4s (default is overwrite)
- Non-zero exit if any required video fails or playlist generation fails
- **P0-A pacing:** painting starts ~450 ms in; question/difficulty/clues overlay without pausing paint; mid-paint like is voice-only after the level badge; countdown uses growing fade-out digits
- **P0-B layout/mystery:** dedicated clue strip above artwork (no over-board cards); intro question is narration-only (`suppressBubble`); region-aware engagement-reveal waves by difficulty; see `docs/P0B_LAYOUT_CLUE_MYSTERY_REPORT.md`
- **P0-C layout/reveal:** restored yellow clue card (text only); compact chrome for larger artwork; recognition importance + optional `res/recognition/*.json` regions; 3–5 candidate paint sequences; EN-only validation via `-languages en-US`; see `docs/P0C_LAYOUT_INTELLIGENT_REVEAL_REPORT.md`

Future implementation phases must keep using this baseline manifest unless the user explicitly requests another. Do not start the next phase until the user reviews generated videos.

## Seasonal themes

- Manifest / project key: `theme` (`default` | `christmas` | `winter` | `summer`). Omitted → classic look. Winter keeps the classic layout and uses `WINTER MYSTERY!` / `MISTÉRIO DE INVERNO!`. Summer keeps the classic layout and uses `SUMMER CHALLENGE!` / `DESAFIO DE VERÃO!`.
- Christmas sample: `render_videos.cmd -jsonfile christmas-mystery-sample_20261217.json`
- Details: `docs/SEASONAL_THEMES.md`

Elephant easy/medium/hard (EN) shortcut: `backend\render-elephant-levels.cmd` (same CLI under the hood).

## Verification checklist

1. Backend tests pass (`./mvnw test`)
2. Frontend builds/tests pass
3. Baseline batch: `render_videos.cmd -jsonfile kids-favorites-levels_20261212.json`
4. FFprobe validates codec/resolution/duration; playlist entries resolve to real MP4s
