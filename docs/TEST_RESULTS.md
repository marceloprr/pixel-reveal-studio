# Test results

Date: 2026-12-08

## Backend

```text
./mvnw test
Tests run: 8 (unit + FfmpegRenderIntegrationTest), Failures: 0, Errors: 0
```

Validated:

- Median-cut quantization
- Deterministic painting order
- Image → numbered grid
- Procedural WAV generation
- Localization EN/PT-BR
- Made for Kids engagement restrictions
- FFmpeg MP4 encode + AAC mux + ffprobe

## Frontend

```text
npm test
Test Files 1 passed
```

```text
npm run build
Production build succeeded
```

## Sample dinosaur render

| File | Resolution | FPS | Video | Audio | Duration |
|------|------------|-----|-------|-------|----------|
| dinosaur-challenge-en-US.mp4 | 1080×1920 | 30 | H.264 | AAC | ~38s |
| dinosaur-challenge-pt-BR.mp4 | 1080×1920 | 30 | H.264 | AAC | ~38s |

Thumbnails and publishing metadata JSON also generated under `samples/dinosaur-challenge/`.

Duration exceeds the nominal 30s target because intro/clue pauses/outro are included; painting speed still adapts to the configured budget.
