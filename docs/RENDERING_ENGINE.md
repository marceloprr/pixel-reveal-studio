# Rendering engine

1. Validate project + FFmpeg availability
2. Generate canonical timeline for language
3. Mix audio (procedural effects, local soundtrack, recorded narration) into a 48 kHz stereo WAV
4. Stream BGR24 frames from Java2D to `ffmpeg` stdin (`libx264`, `yuv420p`, `+faststart`)
5. Mux AAC audio (48 kHz, stereo, 192 kbps)
6. Probe output (codec, resolution, frame rate, audio stream, duration), write thumbnail + publishing metadata + contact sheet
7. Publish SSE progress; support cancel via process destroy + job flag

Default output: 1080×1920 @ 30fps, H.264 + AAC MP4.

## Difficulty-level scene (`FrameRenderer.renderStudioFrame`)

Used when a challenge has `revealMode` or `finalReveal`; other challenges keep the classic scene.

- Layout (`VideoSceneTheme.studioLayout`): header with the level badge, a one-row palette of up to 6 swatches (painting order; a finished color keeps its check for 700 ms, then the next color takes its slot), a large board, the progress bar and the message area
- Board per mode: numbered cells with an optional faint silhouette (`COLOR_BY_NUMBER`), neutral tiles with grid lines (`HIDDEN_GRID`), or a blank canvas (`MYSTERY_REVEAL`). The freshly painted pixel pops; grid scaffolding fades after `PIXEL_ART_COMPLETED`.
- Finale: palette and progress slide out → `FINAL_REVEAL_TRANSITION_STARTED` draws the original artwork (`OriginalArtworkService`, aligned through the stored `ArtworkPlacement`) as instant, crossfade, or a magical radial bloom with a glow ring, plus sparkles → the board grows into the freed space → answer, celebration and outro stay on the original artwork.
- The contact sheet for these projects has 12 stages: initial, 10/25/50/75/100%, first clue, transformation, original, answer, celebration and outro.

The React preview (`PreviewCanvas` + `studioScene.ts`) reads the same events and draws the same zones at 360×640. The original artwork comes from `GET /api/v1/projects/{id}/challenges/{challengeId}/original`, and the soundtrack from `GET /api/v1/projects/{id}/soundtrack`.
