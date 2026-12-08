# Testing

## Backend

```bash
cd backend
./mvnw test
```

Includes unit tests for quantization, painting order, localization, engagement kids rules, procedural audio, and an FFmpeg integration test that writes a real MP4.

## Frontend

```bash
cd frontend
npm test
```

## Manual e2e

1. Start backend + frontend
2. Open Dinosaur Challenge
3. Render EN + PT-BR
4. Validate with `ffprobe`
