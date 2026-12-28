# Test results

Date: 2026-12-08

## Backend

```text
./mvnw test
```

Validated:

- Median-cut quantization + crisp cartoon downsample
- Non-paintable worksheet paper around subjects
- ENGAGEMENT_REVEAL painting order
- Deterministic timeline + short-form 25s pacing
- Procedural WAV + kids BGM bed
- Localization EN/PT-BR
- Made for Kids engagement restrictions
- FFmpeg MP4 encode + AAC mux + ffprobe
- Offline deliverable render (`DinosaurChallengeDeliverableTest`)

## Frontend

```text
npm test
npm run build
```

## Kids-quality dinosaur deliverables

| File | Resolution | FPS | Video | Audio | Duration |
|------|------------|-----|-------|-------|----------|
| samples/dinosaur-challenge/Dinosaur_Challenge-en-US.mp4 | 1080×1920 | 30 | H.264 | AAC | 25.0s |
| samples/dinosaur-challenge/Dinosaur_Challenge-pt-BR.mp4 | 1080×1920 | 30 | H.264 | AAC | 25.0s |
| samples/dinosaur-challenge/Dinosaur_Challenge-ContactSheet.png | contact sheet | — | — | — | 10 stage frames |

Preset: `kids-shorts-25s` (ENGAGEMENT_REVEAL, quiz enabled, EN+PT).

Region-based SVG coloring remains a separate milestone: `docs/REGION_BASED_COLORING_PROPOSAL.md`.
