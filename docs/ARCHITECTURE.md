# Architecture

Modular monolith.

## Backend modules

- `project` — CRUD, challenges, import/export
- `image` — ImageIO + TwelveMonkeys, median-cut quantization, sample art
- `timeline` — canonical deterministic event timeline
- `audio` — procedural PCM/WAV + mix/normalize/throttle
- `rendering` — Java2D frames streamed to FFmpeg, AAC mux, SSE jobs
- `localization` — en-US / pt-BR message bundles
- `channel` / `preset` / `thumbnail` / `publishing` / `engagement`
- `storage` — filesystem layout under `PIXEL_REVEAL_DATA`

## Frontend

- Dashboard for projects/presets/profiles
- Studio with left assets, center preview canvas, right settings, bottom timeline
- Preview consumes backend timeline for parity with renders

## Data flow

1. Upload/process image → pixel grid + palette persisted in project JSON
2. TimelineGenerator builds events for a language
3. Browser plays events on canvas + Web Audio previews
4. RenderingService streams frames + mixed audio through FFmpeg to MP4
