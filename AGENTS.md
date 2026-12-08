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

## Key entry points

- `backend/src/main/java/com/pixelreveal/timeline/TimelineGenerator.java`
- `backend/src/main/java/com/pixelreveal/rendering/RenderingService.java`
- `frontend/src/pages/StudioPage.tsx`

## Verification checklist

1. Backend tests pass (`./mvnw test`)
2. Frontend builds/tests pass
3. Sample dinosaur project renders EN + PT MP4s
4. FFprobe validates codec/resolution/duration
