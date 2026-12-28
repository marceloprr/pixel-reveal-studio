# Animation timeline

Versioned event list produced by `TimelineGenerator`.

Shared rules:

- Timestamps in milliseconds from video start
- Cell coordinates are grid row/col
- Colors are `#RRGGBB`
- Randomness uses challenge `randomSeed`
- Frontend and renderer consume the same JSON event sequence

Important event types: `CELL_PAINTED`, `COLOR_GROUP_*`, `QUIZ_MESSAGE_*`, `COUNTDOWN_*`, `ANSWER_DISPLAYED`, `CELEBRATION_STARTED`, `ENGAGEMENT_DISPLAYED`.

## Difficulty-level finale

For challenges with `finalReveal`:

| Event | Offset | Notes |
|---|---|---|
| `COUNTDOWN_STARTED` | last paint window − countdown | Overlaps the last painted cells; large growing 3→2→1 that fade out (`common/countdown.wav`). `visual.digitCountdown` |
| `COUNTDOWN_COMPLETED` | last `CELL_PAINTED` | Countdown ends with the final pixel |
| `PIXEL_ART_COMPLETED` | +~40 ms | Completion chime. `visual.hidePalette`, `hideProgressBar`, `uiHideMs` (280) |
| `FINAL_REVEAL_TRANSITION_STARTED` + `IMAGE_REVEALED` | +~80 ms (overlaps UI hide) | `MAGIC_SPARKLE` sound. `visual.transition`, `imageSource`, `enlargeArtwork`, `sparkles`; `durationMs` = transition length |
| `FINAL_REVEAL_TRANSITION_COMPLETED` + `ORIGINAL_ARTWORK_DISPLAYED` | end of transition | The original illustration stays through the outro |
| `ANSWER_DISPLAYED` | +250 ms | `answer.wav` narration |
| `CELEBRATION_STARTED` | after the answer clip | `VICTORY_FANFARE`, confetti, congratulations narration |
| `CHALLENGE_COMPLETED` | end of the hold | The hold is at least `displayDurationSeconds` |

**P0-A opening (non-blocking) + P0-B clue strip / mystery layout:**

| Beat | Typical offset | Behavior |
|---|---|---|
| Game layout | 0 ms | Header, compact palette, dedicated clue strip, maximized board |
| `QUESTION_DISPLAYED` | 0 ms | Narration only (`suppressBubble` + `paintDuringMessage`); header already shows “Guess the animal!” |
| First `CELL_PAINTED` | ~450 ms (`OPENING_PAINT_LEAD_MS`) | Must be ≤ 1,000 ms |
| Difficulty badge | ~1,000 ms | Appears fixed in the header (no fly-up) while painting continues |
| Mid-paint like CTA | just after difficulty | Voice-only “Like if you guess it right!” (`like-if-right.wav`); no on-screen box; paint continues |
| Percent clues | mid-paint | Cheerful card in the **clue strip above the artwork** (`clueArea`); paint continues; cards never overlap |
| Closing `ENGAGEMENT_DISPLAYED` | after celebration | Subscribe CTA only; fills leftover time up to the target duration (never extends past it for CTA) |

Header chrome stays on one stable play title (`GUESS THE ANIMAL!` / `ADIVINHE O ANIMAL!`) instead of rotating redundant intros. Painting speed remains fractional (`metadata.cellGapMs.<challengeId>`). Color-group idle pauses are capped (`MAX_COLOR_GROUP_IDLE_MS`) so active painting stays continuous.

Legacy timelines that still set `visual.blankBoard` on the question keep a white board until that event ends.
