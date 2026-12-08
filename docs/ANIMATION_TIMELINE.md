# Animation timeline

Versioned event list produced by `TimelineGenerator`.

Shared rules:

- Timestamps in milliseconds from video start
- Cell coordinates are grid row/col
- Colors are `#RRGGBB`
- Randomness uses challenge `randomSeed`
- Frontend and renderer consume the same JSON event sequence

Important event types: `CELL_PAINTED`, `COLOR_GROUP_*`, `QUIZ_MESSAGE_*`, `COUNTDOWN_*`, `ANSWER_DISPLAYED`, `CELEBRATION_STARTED`, `ENGAGEMENT_DISPLAYED`.
