# P0-B — Artwork layout, clue experience, mystery preservation

**Status:** Implemented, batch-rendered, visually inspected. Awaiting user review of videos before further phases.

## 1. Root causes

| Issue | Cause |
|---|---|
| Intro question covered the board | `QUESTION_DISPLAYED` used `overBoard` + `hero` while the header already said “Guess the animal!” |
| Clues covered paint pixels | Percent clues were drawn at the top of `layout.board()` |
| Artwork undersized | Studio chrome (header/palette/message) reserved too much height; no dedicated clue strip, so board shared space with overlays |
| Mystery too early on Medium/Hard | Feature scores existed, but background vs subject separation and Hard delay weights were weak |
| Turtle clues felt repetitive | Recorded narration only has two shell-themed lines; cannot invent new audio without TTS |

## 2. Layout improvements

- `VideoSceneTheme.studioLayout` / classic `layout` now include a stable **clue** zone between palette and board.
- Compacted header/palette/progress/message; slightly tighter safe margins.
- Preview mirrors in `studioScene.ts` / `PreviewCanvas.tsx`.
- Final reveal still expands into palette+clue+board+progress (`revealBoard`).

## 3. Artwork dimensions (1080×1920, 64×112 grid)

| Metric | Previous (P0-A) | New (P0-B) |
|---|---|---|
| Studio board zone height | ~1218 px | ~1272 px |
| Fitted cell size | ~10 px | **11 px** |
| Artwork width × height | ~668 × 1168 | **704 × 1232** |
| Artwork screen coverage | ~37.6% | **~41.8%** |
| Horizontal margins (safe) | ~38 px | ~35 px |
| Clue overlaps artwork | Yes (over-board) | **No** |

Coverage = artwork area / (1080×1920). Width stays below 90–94% of frame width because the **64∶112 aspect ratio binds on height** — stretching would distort; unused side margins are intentional.

Previous MP4s preserved under `videos/_baseline-before-p0b-layout/`.

## 4. Clue positioning

- Dedicated strip above the board; artwork bounds do not move when clues appear.
- Cheerful cream/gold card, `CLUE n` / `DICA n` pill, light-bulb icon, ~260 ms enter / ~200 ms exit.
- Message fonts target ~36–46 px at 1080 width (wrap up to 2 lines).

## 5. Clue scheduling

| Difficulty | Milestones (manifest + preset default) |
|---|---|
| Easy | 15%, 35% |
| Medium | 25%, 50% |
| Hard | 35%, 60% |

Percent clues never pause paint; overlapping cards are shortened; clues trim before countdown/finale.

**Clue copy:** Dino/lion texts kept for narration phrase-map match. Turtle order unchanged (audio-bound). Fuller progressive copy needs new recordings.

## 6. Image analysis / painting priority

`PaintingOrderService.waveOrder` (8 waves):

- Feature score: edges + local contrast + rarity + darkness
- Background likelihood: connected-component size + border proximity (no assumed sky color / center subject)
- Easy: features earlier; Medium: mixed; Hard: background/noise earlier, high-recognition later — still continuous paint

## 7. Difficulty reveal (visual estimates — not human lab measured)

| Challenge | Paint progress sighted | Estimate |
|---|---|---|
| Dinosaur Easy @ ~29% / 5s | Character outline readable | Early recognition (target 25–40%) |
| Lion Medium | Mid paint still mixed scenery/body | Gradual (subjective) |
| Turtle Hard @ ~37% / 10s | Fragmented, not identifiable | Mystery held |
| Turtle Hard @ ~76% / 20s | Turtle readable | Within Hard “reasonably recognizable” 65–85% window |

## 8. Files created or modified

**Backend:** `VideoSceneTheme.java`, `FrameRenderer.java`, `TimelineGenerator.java`, `PaintingOrderService.java`, `DifficultyPreset.java`  
**Frontend:** `studioScene.ts`, `PreviewCanvas.tsx`, `videoScene.ts`  
**Manifest:** `res/kids-favorites-levels_20261212.json`  
**Tests:** `VideoSceneThemeTest.java`, `PaintingOrderServiceTest.java`, `TimelineGeneratorP0ATest.java`, `ElephantLevelsManifestTest.java`, `studioScene.test.ts`  
**Docs:** `ARCHITECTURE.md`, `REQUIREMENTS.md`, `KNOWN_LIMITATIONS.md`, `ANIMATION_TIMELINE.md`, this report

## 9. Automated tests

- Focused unit tests: **pass**
- Full backend suite: **0 failures**; 3 errors only when `ffmpeg` is absent from PATH (integration deliverable tests)
- Frontend: `studioScene.test.ts` **pass**; `npm run build` **pass**

## 10–13. Batch / outputs

```bat
render_videos.cmd -jsonfile kids-favorites-levels_20261212.json
```

- All 6 MP4s under `videos/dinosaur|lion|turtle/...` (fresh; pt-BR dino re-run after file-lock)
- Playlist: `videos/kids-favorites-levels_20261212.m3u8`
- Contact sheets: `res/dinosaur/easy/contact-sheet.png`, `res/lion/medium/contact-sheet.png`, `res/turtle/hard/contact-sheet.png`
- Validation frames: `videos/_validation-frames-p0b/`

## 14–15. FFprobe

All six: **1080×1920**, **h264** + **aac**, **30 fps**, durations **25 / 30 / 35 s** as configured.

## 16. Known limitations

- Heuristic region analysis ≠ semantic body-part detection
- Turtle clue progression limited by existing narration clips
- Artwork width capped by grid aspect ratio
- Empty clue strip is always reserved (stable layout) even when no clue is on screen

## 17. Acceptance checklist

| Criterion | Status |
|---|---|
| Intro popup removed; header + narration kept | Done / visually verified |
| Dedicated clue area; no artwork cover | Done / visually verified (Hard clue frame) |
| Cheerful clue card + animations | Done / visually verified |
| Artwork maximized with aspect preserved | Done / measured from layout |
| Easy/Medium/Hard reveal strategies differ | Done / visual estimate |
| Color-by-number intact; paint from ~450 ms | Done / tests |
| Baseline batch + playlist | Done |
| FFprobe OK | Done |
| User video review | **Pending** — do not start next phase |
