# Known limitations

- Docker is provided but may be unavailable in some agent environments
- Uploaded background music / narration files are supported at the storage/API architecture level; deep mixer UI is minimal in MVP
- Some animation style names share the same core paint timing with style metadata for future richer interpolation
- Browser preview approximates celebration particles; final MP4 uses server-side drawing
- No cloud storage, auth, payments, or YouTube upload (by design)
- Playwright e2e scaffold may require browsers installed separately
- Pixel grids remain blocky versus traditional region/SVG color-by-number art (see `REGION_BASED_COLORING_PROPOSAL.md`)
- At 48×48, tiny facial details can still merge during quantization even with engagement priorities
- Short-form quiz uses two punchy checkpoints (25%/75%) so the 25s preset stays on duration
- Offline deliverable renders use procedural SFX/BGM; Windows SAPI narration appears when the live backend has TTS available

## Difficulty levels / original-artwork finale

- **Recorded narration is verified per sentence.** `en-US` and `pt-BR` both ship a verified `phrase-map.json`. In pt-BR, `dinosaur/clue-02` and `lion/clue-02` are heard as "Olha …" while the screen shows "Olhe …", so those two clues stay silent (reported in `narration.rejected`) until someone listens and corrects the phrase text. Clips whose recording differs from the on-screen text (for example "3, 2, 1!" under "Last chance!") are also rejected. It never falls back to TTS.
- **Classic (non-difficulty) layouts lose three recorded cues.** The classic countdown shows "Last chance!" while `common/countdown.wav` says "3, 2, 1!", and the generic checkpoint texts differ from "Keep guessing!" and "We're almost there!". Those clips are now rejected instead of being played over different text. Difficulty-level projects show "3, 2, 1!" and use milestone clues, so all 7 of their cues play.
- **The soundtrack must be a 16-bit PCM WAV.** `pixel-reveal-theme.mp3` cannot be used directly; `pixel-reveal-theme.wav` is used. An unusable configured soundtrack fails the render instead of silently switching to the built-in music.
- **The original artwork is cropped to the grid's content box.** If the source image has large transparent or flat borders, the reveal shows the same crop the pixel art used, not the full canvas.
- **Silhouette hint covers every unpainted cell.** On Easy the faint hint includes the scenery, not just the subject.
- **Browser preview vs export.** The preview mirrors the export scene (same layout zones, reveal modes, badge, palette window, finale timing and transitions) but draws at 360×640 with canvas fonts, so glyph shapes and particle details differ slightly. Preview music needs the backend endpoint `/projects/{id}/soundtrack`.
- **Frontend unit tests in this environment.** jsdom 31 / undici 8 do not load on Node 20.20, so `npm test` cannot start its jsdom suites here. The pure studio-scene tests run with `npx vitest run src/components/studioScene.test.ts --environment node`. Use Node 22+ for the full suite.
- **P0-B/C region analysis is heuristic plus optional boxes.** Connected-component size, edges, contrast, rarity and darkness approximate background vs distinctive detail. Optional `res/recognition/*.json` regions bias named features (mane, spikes, shell) without ML segmentation and can still mis-rank unusual art. Difficulty biases keep painting visually active (no static background then character dump).
- **Clue text progression is constrained by recorded narration.** On-screen clue strings must match `phrase-map.json` or the clip is rejected (no TTS fallback). Clue→clip matching is phrase-based so order can change; new progressive lines still need new recordings.
- **Artwork width is aspect-ratio limited.** For 64×112 grids on 1080×1920, height usually binds cell size before the 90–94% width target; unused horizontal board margins are intentional (no stretch/crop). P0-C compact chrome reaches ~83% width / cell 14.
- **P0-A pacing is preserved under P0-B/C.** Opening paint lead (~450 ms), non-blocking clues/narration, and capped color-group idle remain.
- **Windows file locks.** Overwriting an MP4 open in a media player (e.g. MPC-HC) fails with `AccessDeniedException` until the player releases the file.
- **Closing subscribe CTA narration** may still be rejected when the on-screen CTA text does not match `common/outro.wav` / phrase-map subscribe wording; the overlay still appears.
- **Not implemented (future):** per-level custom badge colors or text in the manifest, choosing which stages appear on the contact sheet, and region-based (non-grid) reveal shapes for the mystery mode.
