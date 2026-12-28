# P0-C — Final layout and intelligent reveal

**Status:** Implemented, English-only batch rendered, frames inspected. Awaiting user video review before further phases.

## 1. Layout corrections

| Change | Detail |
|---|---|
| Clue background | Restored warm yellow/orange rounded card with border + soft shadow; **text only** (no `CLUE n`, no icons) |
| Clue position | Former palette strip (stable height; artwork never moves) |
| Color palette | Remains removed from studio video layout (`paletteH = 0`) |
| Heading | `GUESS THE ANIMAL!` / `ADIVINHE O ANIMAL!` in header; difficulty badge kept |
| Intro question | Narration-only (`suppressBubble=true`); no duplicate popup over artwork |
| Countdown | Glyph visual bounds centering (backend); preview mirrors actualBoundingBox |
| Chrome | Compacted header/clue/progress/message + tighter safe margins |

## 2. Artwork dimensions (1080×1920, 64×112)

| Metric | P0-B | P0-C |
|---|---|---|
| Board zone height | ~1272 px | **~1613 px** |
| Fitted cell size | ~11 px | **14 px** |
| Artwork W×H | ~704×1232 | **896×1568** |
| Width / frame | ~65% | **~83%** |
| Area coverage | ~41.8% | **~67.8%** |

Width stays below 90–94% because the **64∶112 aspect ratio binds on height** once chrome is minimized; stretching would distort.

Previous MP4s: `videos/_baseline-before-p0c/`.

## 3. Clue presentation

- Cheerful card; largest readable font (wrap ≤2 lines); H+V centered in card.
- Dinosaur EN/PT clue order: subtler “colorful back” first, then “millions of years” (phrase-matched to the correct WAV, not list index).
- Easy milestones moved to **28% / 48%** so strong clues arrive nearer the recognition window.
- Lion/turtle copy unchanged (audio-bound).

## 4. Countdown alignment

- Backend: `Font.createGlyphVector` → `getBounds2D` center (digits 3/2/1 share visual center).
- Frontend: `actualBoundingBox*` centering; removed crude `+s(6)` nudge for `"1"`.
- Unit test: `CountdownGlyphCenteringTest`.

## 5. Premature recognition cause

P0-B `FEATURES_EARLY` **negated** recognition in the sort key, so Easy painted face/spikes early. Combined with continuous color chunks, Dinosaur Easy became obvious by ~5s / ~29%.

## 6. Recognition importance strategy

Per-cell score **0–100** from:

- Background likelihood (component size + border)
- Feature score (edges, contrast, rarity, darkness)
- Optional semantic region blend from JSON

Difficulty windows (paint progress, heuristic): Easy 32–48%, Medium 43–60%, Hard 57–74%.

## 7. Semantic region metadata

| File | Subject |
|---|---|
| `res/recognition/dinosaur.json` | spikes, head, tail, belly, legs |
| `res/recognition/lion.json` | mane, face, ears, tail tuft, body |
| `res/recognition/turtle.json` | shell, head, flippers, belly |

Wired via manifest `recognition.analysisFile` (also supports inline `regions`). Not hardcoded in Java.

## 8. Candidate painting sequences

`PaintingOrderService` builds **5** deterministic candidates (seed variants), evaluates risk at ~10% intervals (high-importance exposure + silhouette connectivity + jumpiness), picks the lowest score. In-memory only; no per-candidate MP4s.

## 9. Estimated recognition timing

| Challenge | Before (P0-B visual) | After (P0-C visual estimate) |
|---|---|---|
| Dinosaur Easy | Face readable ~5s / 29% | Head largely held until ~8–10s; body/spikes emerge mid-paint |
| Lion Medium | Gradual | Still progressive (mane delayed vs scenery) |
| Turtle Hard | Mystery held mid-video | Mystery held; shell/head late |

*Heuristic visual estimates — not lab-measured human recognition times.*

## 10. Performance

- Recognition map cached under `PIXEL_REVEAL_DATA/cache/recognition/` (`ANALYSIS_VERSION=p0c-2`).
- Candidate evaluation adds small CPU during timeline build; batch times unchanged (~1–1.5 min/video on this machine).

## 11. Automated tests

- Focused unit tests: pass (layout, painting order, P0-A timeline, countdown glyphs).
- Full backend: **0 failures**; 3 errors only when `ffmpeg` absent from PATH (integration).
- Frontend: `npm run build` **pass**; vitest pool hit unrelated `undici` worker issue in this environment.

## 12–14. Batch execution

```bat
render_videos.cmd -jsonfile kids-favorites-levels_20261212.json -languages en-US
```

- Rendered **3** English videos; **0** pt-BR; playlist English-only.
- Videos: `videos/dinosaur/easy/dinosaur-easy-en-US.mp4`, `videos/lion/medium/lion-medium-en-US.mp4`, `videos/turtle/hard/turtle-hard-en-US.mp4`
- Playlist: `videos/kids-favorites-levels_20261212.m3u8`

## 15. Contact sheets / frames

- Contact sheets: `res/dinosaur/easy/contact-sheet.png`, `res/lion/medium/contact-sheet.png`, `res/turtle/hard/contact-sheet.png`
- Validation frames: `videos/_validation-frames-p0c/`

## 16. FFprobe

All three EN MP4s: **1080×1920**, **h264** + **aac**, **30 fps**, durations **25 / 30 / 35 s**.

## 17. Known limitations

- Local heuristics + coarse bboxes ≠ true body-part segmentation.
- 64∶112 grid caps width below 90% without distortion.
- Empty clue strip remains reserved (stable artwork).
- Clue audio still limited to recorded phrases.
- Closing Media Player Classic may be required on Windows if it locks an MP4 during overwrite.

## 18. Acceptance checklist

| Criterion | Status |
|---|---|
| Clue background restored; text only; centered | Done / visually verified |
| Palette removed; heading visible | Done / visually verified |
| Artwork maximized; stable during clues | Done / measured + frames |
| Countdown glyph centering | Done / unit + render path |
| Dinosaur Easy less immediately obvious | Improved (head held longer); still Easy |
| Semantic regions + candidates | Done |
| EN-only batch + playlist | Done |
| FFprobe OK | Done |
| User video review | **Pending** |
