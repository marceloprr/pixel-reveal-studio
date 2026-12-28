# Batch manifest (`pixel-reveal-batch` schema v1)

A batch manifest is one JSON file that describes several independent video projects. Importing it creates one studio project per entry, and rendering it produces one MP4 per project and language, plus thumbnails, publishing metadata, a contact sheet and a batch summary.

Example: [`res/pixel-reveal-batch.json`](../res/pixel-reveal-batch.json) (four animal challenges, EN + PT).

## Quick start

**Official production / regression path (no UI, no server):**

```bat
render_videos.cmd -jsonfile kids-favorites-levels_20261212.json
```

MP4s land under `<project-root>/videos/`; the matching playlist is
`videos/kids-favorites-levels_20261212.m3u8`. Use this baseline manifest across implementation phases.

Interactive studio import remains available:

1. Put the manifest and its images in the trusted resource folder (`res/` by default).
2. Dashboard → **Import Projects** → enter the manifest name (or upload the file) → **Validate Manifest**.
3. Review the preview, pick projects and languages, then **Import and Render All**.

## File rules

- **Encoding:** UTF-8, with or without a BOM. Filenames with spaces, accents and other Unicode characters work (`Leão Feliz na Savana Colorida-2.png`).
- **Location:** the manifest, its images, soundtrack files and every output folder must be inside the trusted resource directory. That directory is set by `pixelreveal.resources.root`, or the `PIXEL_REVEAL_RESOURCES` environment variable, and defaults to `../res` relative to `backend/`.
- **Relative paths:** paths resolve against the manifest's own folder (then `baseDirectory`). Uploaded manifests resolve against the trusted root.
- **Rejected paths:** `..` segments, paths that escape the trusted root, drive letters inside relative paths, and NUL bytes are all rejected.
- **Read-only inputs:** the original images and the manifest are never modified.

## Configuration layers

Values are merged from lowest to highest priority:

1. Application defaults (built into the app)
2. `defaults` (applies to every project)
3. The project entry in `projects[]`
4. `projects[].localizations.<locale>` (text only, see [Localizations](#localizations))

Objects merge key by key, so a project that sets only `video.durationSeconds` still inherits the width, height and fps from `defaults.video`. Arrays (such as `languages` or `clues`) and plain values replace the lower layer entirely. A `null` value is ignored and does not clear the inherited one.

Every setting under [Settings](#settings) can appear in `defaults` or in an individual project.

## Top level

| Key | Required | Description |
|---|---|---|
| `schemaVersion` | yes | Must be `1`. |
| `manifestType` | yes | Must be `"pixel-reveal-batch"`. |
| `name` | no | Batch name shown in the progress panel and summary. Default `"Batch"`. |
| `description` | no | Free text, not used. |
| `baseDirectory` | no | Folder that `imagePath` and `audio.soundtrack.filePath` resolve against, relative to the manifest. Default `"."`. |
| `outputRoot` | no | Folder that project `outputDirectory` values resolve against, relative to the manifest. Default `"."`. |
| `defaults` | no | Settings shared by every project. |
| `projects` | yes | Non-empty array of projects. |

## Project entry

Only a project entry can contain these keys:

| Key | Required | Description |
|---|---|---|
| `id` | yes | Unique, stable id: letters, digits, `.`, `_`, `-`, up to 80 characters. Used as the studio project id, in file names (`{projectId}`) and to detect re-imports. |
| `name` | no | Display name (`{projectName}`). Defaults to `id`. |
| `imagePath` | yes | Source image (PNG/JPEG/WebP), relative to `baseDirectory`. Subfolders are allowed. The maximum image size is set by `pixelreveal.limits.max-image-dimension`. |
| `outputDirectory` | no | Output folder under `outputRoot`. Defaults to `id`. Unsafe characters are replaced with `_`. |
| `localizations` | yes* | Per-language text, see [Localizations](#localizations). *`answer` is required for every rendered language. |

## Settings

### General

| Key | Default | Description |
|---|---|---|
| `languages` | `["en-US", "pt-BR"]` | Locales to render. One MP4 per locale. |
| `audience` | `general` | `made-for-kids` (or `kids`), or `general` (or `not-made-for-kids`). Made for Kids turns off comment requests. |
| `category` | `Guess the Animal` | Slug or text; `guess-the-animal` becomes "Guess the Animal". |
| `difficulty` | `easy` | `easy`, `medium` or `hard`. Unknown values fall back to `medium` with a warning. |
| `channelProfiles` | language default | Map of locale to channel profile id or name (for example `"pt-BR": "Pixel Reveal Brasil"`). Unknown profiles fall back to the language's default profile. |
| `theme` | `default` | Seasonal scene theme: `default`, `christmas`, `winter`, or `summer` (aliases: `classic`, `xmas`, `natal`, `inverno`, `verao`, `verão`). Unknown values fall back to `default` with a warning. See [`SEASONAL_THEMES.md`](SEASONAL_THEMES.md). |

### `imageProcessing`

| Key | Default | Description |
|---|---|---|
| `maxColors` | 16 | Total colors in the artwork, 2 to 32 (`max-colors`). |
| `grid.columns` / `grid.rows` | 48 × 48 | Pixel grid size, 8 to 128 each (`min-grid-size` / `max-grid-size`). Non-square grids are supported. |
| `preserveAspectRatio` | `true` | Always on; `false` only produces a warning. |
| `dithering` | `false` | Always off; `true` only produces a warning. |
| `contentMarginCells` | 3 (1 for difficulty-level projects) | 0 to 10: empty cells around the trimmed artwork. A smaller margin makes the board bigger. The aspect ratio is always preserved, and the grid area is recorded so the original illustration lines up exactly at the final reveal. |
| `preserveBlackOutlines` | — | **Not applied** (warning). Outline handling is built into the quantizer. |
| `colorCountAlternatives`, `higherQualityGrid` | — | Optional presets only (warning). They never create extra render jobs. |

### `video`

| Key | Default | Description |
|---|---|---|
| `width` / `height` | 1080 / 1920 | 64 to 4096. |
| `fps` | 30 | 1 to 60. |
| `aspectRatio` | from size | `9:16`, `16:9` or `1:1`. A mismatch with width and height produces a warning. |
| `durationSeconds` | 30 | 5 to 600 (`max-duration-seconds`). The final video can run a few seconds longer so the quiz stays readable. |
| `videoCodec` / `audioCodec` | `h264` / `aac` | The output is always H.264 + AAC MP4; other values produce a warning. |
| `finalRevealSeconds`, `outroSeconds` | — | **Not applied** (warning). Reveal and outro pacing are built in. |
| `showDifficultyBadge` | `true` for difficulty-level projects | Shows the "LEVEL n — EASY/MEDIUM/HARD" badge next to the header (localized: "NÍVEL n — FÁCIL/MÉDIO/DIFÍCIL"). Only used by difficulty-level projects (see below). |

### Difficulty levels (reveal modes and the original-artwork finale)

A project becomes a **difficulty-level project** when it sets `animation.revealMode` or has a `finalReveal` block. Those projects use the difficulty layout (one-row palette, bigger board, level badge) and the finale *final pixel → 100% → chime → palette and progress slide away → sparkles → pixel art turns into the original illustration → artwork grows → answer → answer narration → fanfare → confetti and congratulations*. Manifests without these keys render exactly as before.

`difficulty` then supplies defaults. Any explicit value wins:

| `difficulty` | `revealMode` | `video.durationSeconds` | `quiz.clueMilestonesPercent` | `revealBias` | Badge |
|---|---|---|---|---|---|
| `easy` | `color-by-number` (no silhouette tint; numbers only) | 25 | `[15, 40]` | `features-early` | green |
| `medium` | `hidden-grid` | 30 | `[20, 45]` | `balanced` | orange |
| `hard` | `mystery-reveal` | 35 | `[40, 70]` | `features-late` | purple |

The milestone preset is only used when `quiz.clueEveryCompletedColors` is not set. Difficulty-level projects also default to `imageProcessing.contentMarginCells: 1` and `audio.colorCompletion.enabled: true`.

### `finalReveal`

| Key | Default | Description |
|---|---|---|
| `imageSource` | `original` | `original` turns the pixel art into the source illustration (cropped to exactly the area the grid covers). `pixelated` keeps the pixel art. |
| `transition` | `magical-reveal` | `instant`, `crossfade` or `magical-reveal` (a soft circular bloom from the center with a glow ring). |
| `transitionDurationSeconds` | 1.0 | 0.2 to 4. |
| `displayDurationSeconds` | 4.0 | 1 to 15. The minimum time the original stays on screen. It stays through the answer, celebration and outro anyway. |
| `hidePalette` / `hideProgressBar` | `true` | Slide the palette up and the progress bar down after the last pixel. Falls back to `celebration.hidePalette`. |
| `enlargeArtwork` | `true` | The artwork grows into the freed space. Falls back to `celebration.enlargeArtwork`. |
| `sparkles` | `true` | Twinkles over the board around the transformation. |
| `celebrationSound` | `true` | Plays the magic sparkle (transformation) and victory fanfare (celebration). |

Time for the finale, the answer and congratulations narration, and the outro is reserved before the painting speed is chosen, so nothing is truncated. If the narration still does not fit, the video runs longer and the timeline reports `durationAdjusted {targetMs, actualMs, reason}`.

### `animation`

| Key | Default | Description |
|---|---|---|
| `style` | `pop` | `instant`, `smooth-fill`, `pop`, `scale-bounce`, `ripple`, `glow`, `fade-in`, `paint-splash`, `wave`. |
| `paintingOrder` | `color-by-color` | `color-by-color`, `random-cell`, `left-to-right`, `right-to-left`, `top-to-bottom`, `bottom-to-top`, `spiral`, `center-out`, `outside-in`, `largest-first`, `smallest-first`, `custom-color-order`, `engagement-reveal`. |
| `randomSeed` | 42 | Seed for deterministic ordering and sound variation. |
| `unpaintedCellColor` | `#F8FAFC` | `#RRGGBB` color of unpainted cells. |
| `hideNumberAfterPainting`, `hideGridAtFinalReveal` | — | Accepted; the built-in behavior already matches. |
| `revealStrategy`, `startPaintingWithinSeconds` | — | **Not applied** (warning). |
| `revealMode` | from `difficulty` | `color-by-number` (numbered cells, optional faint silhouette), `hidden-grid` (neutral tiles with grid lines, no numbers or outline), `mystery-reveal` (blank canvas: only painted pixels appear). Unknown values are errors. |
| `revealBias` | from `difficulty` | Shapes `engagement-reveal` into six waves: `features-early` (subject and recognizable features first), `balanced`, `features-late` (scenery first, face and distinctive features last). Deterministic for a given `randomSeed`. |
| `silhouetteHint` | 0 for color-by-number | 0 to 1: opacity of the final colors under unpainted color-by-number cells. Ignored (warning) for other modes. Default is 0 so the worksheet does not give the animal away. |

### `palette`

| Key | Default | Description |
|---|---|---|
| `maxVisibleSwatches` | 0 (all) | The most swatches shown at once. Completed colors leave the tray first, so a 16-color artwork can show 6 swatches at a time. |
| `highlightActiveColor`, `markCompletedColors` | — | Accepted; the built-in behavior already matches. |
| `showColorNames` | — | **Not applied** (warning). Swatches show numbers. |

### `quiz`

| Key | Default | Description |
|---|---|---|
| `enabled` | `true` | Show the quiz question and clues. |
| `clueEveryCompletedColors` | 3 | Clue *n* appears after *n* × this many colors are completed. |
| `countdownSeconds` | 1 | Countdown before the reveal (minimum 1). |
| `clueMilestonesPercent` | from `difficulty` | Clue *i* pops up when painting reaches this percentage, while painting continues. Values 1 to 99, strictly increasing, no duplicates. More milestones than clues in any language is an error; fewer produces a warning (the extra clues are not shown). Takes precedence over `clueEveryCompletedColors` and replaces the 25/50/75 guess checkpoints, so no clue is shown twice. |
| `cycleGenericMessagesWhenCluesExhausted` | — | Accepted; built-in behavior. |

### `celebration`

| Key | Default | Description |
|---|---|---|
| `confetti` / `stars` | confetti | Only one effect plays at a time. Stars play only when `confetti: false` and `stars: true`. Any `stars` value produces a warning as a reminder of this. |
| `enabled` | — | The celebration always plays; `false` produces a warning. |
| `hidePalette`, `enlargeArtwork` | — | Accepted; the built-in behavior already matches. |

### `engagement`

| Key | Default | Description |
|---|---|---|
| `enabled` | `true` | Show the engagement and outro message. |
| `allowCommentRequests` | `true` | Allow comment prompts. Always off for `made-for-kids`. |
| `requireEngagementForAnswer` | — | **Not applied** (warning). The answer is always shown. |

### `audio`

| Key | Default | Description |
|---|---|---|
| `soundtrack.enabled` | off | Background music on or off. |
| `soundtrack.filePath` | — | Local soundtrack, relative to `baseDirectory` (for example `audio/music/pixel-reveal-theme-2.wav`). Supports **16-bit PCM WAV** and **MP3** (decoded via FFmpeg). The existing Strudel WAV soundtrack remains the default. A missing or unreadable file blocks the import. |
| `soundtrack.volume` | 0.2 | 0 to 1. |
| `soundtrack.loop` | `true` | Loop the file to the video length; `false` plays it once. |
| `soundtrack.fadeInSeconds` / `fadeOutSeconds` | 0.4 / 0.6 | Fades applied to the file soundtrack. |
| `soundtrack.source` | — | Informational only. |
| `soundtrack.style`, `soundtrack.bpm` | — | **Not applied** (warning). Music is not generated from a style or tempo. |
| `painting.sound` / `sfx.painting` | `bubble-pop` | Active paint-hit pack under `audio/sfx/painting/` (`bubble-pop`, `jelly-pop`, `water-drop`, `paint-drop`, `magical-pop`, or `all`). Falls back to procedural SFX when unavailable. |
| `painting.variations` / `painting.packs` | `[painting.sound]` | List of approved painting sound families to sample from (e.g. `["bubble-pop", "jelly-pop", "water-drop", "paint-drop"]`). |
| `painting.avoidConsecutiveRepeats` | `true` | Prevents selecting the exact same painting sound file twice in a row. |
| `painting.volume` | 0.35 (0.65 legacy) | 0 to 1 base painting SFX level. |
| `painting.pitchVariation` | `true` | Enables pitch progression/variation. |
| `painting.pitchVariationPercent` | `0.06` | Subtle random pitch variation (±6% by default; accepts fraction `0.06` or percent `6`). |
| `painting.volumeVariationPercent` | `0.10` | Subtle random volume variation (±10% by default; accepts fraction `0.10` or percent `10`). |
| `painting.throttleOverlappingEvents` | `true` | Limits excessively frequent overlapping pops. |
| `painting.throttleMs` | `75` | Minimum milliseconds between consecutive painting hits. |
| `sfx.*` / `*.filePath` | — | Independent local one-shots under `audio/sfx/`: `quizClue`, `colorCompletion`, `colorSelection`, `countdown`, `celebration`, `finalReveal`, `confetti`, `transition`. |
| `colorCompletion.enabled` | `true` for difficulty-level projects | Soft chime when a color is fully painted (or when a local color-completion file is set). |
| `quiz.volume` / `celebration.volume` | 0.45 / 0.55 | 0 to 1: quiz and celebration levels. |
| `narration.enabled` | `false` | Narrate the question, clues, countdown, answer/reveal, congratulations and outro. |
| `narration.source` | `tts` | `local` uses local clips under `audio/narration/<locale>/`; `elevenlabs` uses cached local clips and plans/generates missing assets via ElevenLabs when generation is enabled; `tts` uses system TTS fallback. |
| `narration.voices` | from env/defaults | Per-locale ElevenLabs voice ID map (e.g. `{"en-US": "<voice-id>", "pt-BR": "<voice-id>"}`). Never put API keys in the manifest. |
| `narration.modelId` | `eleven_multilingual_v2` | ElevenLabs TTS model ID (use `eleven_v3` for expressive `[curious]` / `[playful]` / `[excited]` audio tags). |
| `narration.filePath` | — | Optional legacy recorded master (`audio/narration/pixel-reveal-{locale}.mp3`) for SHA-checked clip extraction. |
| `narration.projectKey` | project `id` | Shared character folder (`dinosaur`, `elephant`, `turtle`, `lion`) reused across difficulty levels. |
| `narration.libraryPath` | `audio/narration` | Library root relative to `baseDirectory`. |
| `narration.volume` | 1.0 | Narration level (100%). |
| `narration.duckMusicTo` / `duckEffectsTo` | 0.35 / 0.43 | Fractions applied during narration (e.g. 20% BGM × 0.35 = 7%; 35% painting × 0.43 = 15%). |
| `generation.provider` | `local` | `local` or `elevenlabs`. |
| `generation.enabled` | `false` | Enables ElevenLabs asset planning/generation (requires `ELEVENLABS_API_KEY` env var). |
| `generation.mode` | `local-only` | `local-only` (never calls API), `manual` (explicit user trigger only), or `auto-missing` (generates missing/outdated assets before batch render after user confirmation). |
| `generation.generateMissingOnly` | `true` | Reuses valid existing assets; generates only missing or hash-outdated files. |
| `generation.cacheLocalAssets` | `true` | Persists generated WAVs and SHA-256 hashes in `res/audio/asset-registry.json`. |
| `generation.narrationModel` / `generation.sfxModel` | `eleven_multilingual_v2` / `eleven_text_to_sound_v2` | Model IDs for TTS and Sound Effects generation. |
| `generation.voices` | `{}` | Per-locale ElevenLabs voice IDs (`en-US`, `pt-BR`). |
| `generation.maxRequests` | `50` | Safety cap on ElevenLabs API calls per batch run. |
| `generation.commonNarrationVariations` | `{}` | Optional map of common cues to variation counts/phrases. |
| `mixing.*` | recommended defaults | `narrationVolume` (1.0), `musicVolume` (0.20), `musicDuringNarrationVolume` (0.07), `paintingVolume` (0.35), `paintingDuringNarrationVolume` (0.15), `quizVolume` (0.45), `celebrationVolume` (0.55), `duckAttackMs` (100), `duckReleaseMs` (350). |
| `preventClipping` | `true` | Always on (peak normalization + soft limiter). |

### Configurable `finalReveal` sequence keys

In addition to `imageSource`, `transition`, `transitionDurationSeconds`, `displayDurationSeconds`, `hidePalette`, `hideProgressBar`, `enlargeArtwork`, `sparkles`, and `celebrationSound`, `finalReveal` supports:

| Key | Default | Description |
|---|---|---|
| `askFinalGuess` | `false` (`true` when opted in) | Prompts `"What's your final guess?"` / `"Qual é o seu palpite final?"` before reveal. |
| `likePromptEnabled` | `false` | Optional `"Like this video if you got it right!"` / `"Deixe seu like se você acertou!"` with synchronized animated thumbs-up. Disabled by default for young children. |
| `letsRevealEnabled` | `false` (`true` when opted in) | Plays `"Let's reveal it!"` / `"Vamos revelar!"` before countdown. |
| `countdownAfterPaint` | `false` | When `true`, every cell finishes painting before the countdown starts. Default keeps painting going through 3-2-1 so the last cell and the countdown finish together. |
| `separateCountdownClips` | `true` | Uses individual `countdown-3.wav`, `countdown-2.wav`, `countdown-1.wav` clips when available and synchronizes visual digits `3`, `2`, `1` to their exact FFprobe durations. |
| `naturalPauseMs` | `220` | Natural pause between spoken beats in the dynamic timeline. |
| `celebrationDurationSeconds` / `outroDurationSeconds` | dynamic | Minimum celebration and outro durations (expanded automatically if narration is longer). |

### `export`

| Key | Default | Description |
|---|---|---|
| `filenamePattern` | `{projectId}-challenge-{locale}` | Tokens: `{projectId}`, `{projectName}`, `{locale}`. Must contain `{locale}` when rendering more than one language. |
| `thumbnail` | `true` | Write `<base>-thumbnail.png` per language. |
| `publishingMetadata` | `true` | Write `publishing-<locale>.json` and `.txt` per language. |
| `contactSheet` | `false` | Write one `contact-sheet.png` per project. |
| `overwriteExisting` | `false` | Default existing-file policy: `false` skips existing videos, `true` overwrites them. The import dialog can override this (Skip, Overwrite or Version). |
| `video` | `true` | The video is always rendered; `false` produces a warning. |

## Localizations

`projects[].localizations` has one object per locale. Only these text keys apply per language. Any other key produces a warning and is ignored.

| Key | Required | Used for |
|---|---|---|
| `answer` | yes | Final reveal answer and a publishing tag. |
| `question` | no | Quiz question (a built-in question is used if missing). |
| `clues` | no | Array of clues; clue *i* is paired across languages by position. |
| `congratulations` | no | Celebration text. |
| `outroMessage` | no | Outro and engagement message. |
| `title` | no | Video title in the publishing metadata. |
| `narration.clues` | no | Spoken clue lines separated from displayed text (supports expressive tags such as `[curious]` / `[playful]` when using `eleven_v3`). |
| `narration.reveal` | no | Complete localized reveal sentence spoken after the original artwork appears (e.g. `"[excited] It's a turtle!"`, `"[excited] É uma tartaruga!"`). Never automatically prefixes articles. |
| `narration.question` / `congratulations` / `outro` | no | Optional spoken overrides separated from on-screen text. |

### Narration phrase verification

`audio/narration/<locale>/phrase-map.json` maps each clip to the sentence it contains (`file`, `text`, `startSec`/`endSec` in the master, `source`), together with the master's `masterSha256`. If there is no phrase map, the transcripts in `extraction-report.json` are used. A clip plays only when its phrase has the same words as the text on screen (case, punctuation and curly apostrophes are ignored). Otherwise the event stays silent and the reason is listed in the timeline's `narration.rejected` and as an import warning. Edit `phrase-map.json` to correct a boundary or a transcript; manual boundaries are used for re-extraction while they belong to the same master.

Both `en-US` and `pt-BR` ship a verified phrase map. In pt-BR, `dinosaur/clue-02` and `lion/clue-02` are recorded as "Olha …" while the screen shows "Olhe …", so they stay silent until the phrase text is confirmed by listening.

## Output layout

### Official CLI batch (`render_videos.cmd`)

MP4s go to the centralized video root (default `<project-root>/videos/`), preserving each project's
`outputDirectory` relative path. Non-video artifacts stay under the trusted resource tree
(`outputRoot/outputDirectory`, usually under `res/`).

```text
videos/
├── kids-favorites-levels_20261212.m3u8   # auto playlist matching the manifest stem
├── dinosaur/easy/
│   └── dinosaur-easy-en-US.mp4
├── lion/medium/
│   └── lion-medium-en-US.mp4
└── turtle/hard/
    └── turtle-hard-en-US.mp4

res/dinosaur/easy/
├── dinosaur-easy-en-US-thumbnail.png
├── publishing-en-US.json / .txt
├── processed-artwork.png
├── contact-sheet.png
└── project.json
```

Override the video root with `-output <dir>` when needed. The playlist is regenerated on every run
and lists only successful (or valid reused) MP4s from that batch, in manifest order.

**Baseline regression manifest:** `kids-favorites-levels_20261212.json`

```bat
render_videos.cmd -jsonfile kids-favorites-levels_20261212.json
```

### Artifact directory (per project)

Inside `outputRoot/outputDirectory` (trusted `res/` tree):

```text
dinosaur/easy/
├── dinosaur-easy-en-US-thumbnail.png
├── publishing-en-US.json / .txt
├── processed-artwork.png
├── contact-sheet.png
└── project.json            (fully resolved project configuration)
```

`batch-render-summary.json` is written next to the manifest when the batch finishes.

Videos are encoded in a temporary folder, validated with FFprobe (resolution, H.264, AAC, duration), and only then moved to their final name. A partial MP4 never appears under its final name.

## Validation

- **Blocking errors** (the project or manifest cannot be imported or rendered):
  - wrong `schemaVersion` or `manifestType`
  - missing `projects`, a missing or duplicate `id`, or an invalid `id`
  - a missing or unreadable image or soundtrack file
  - a path outside the trusted directory
  - grid, color, duration, size or fps outside the limits
  - a missing `answer`
  - a `filenamePattern` without `{locale}` when rendering several languages
  - an unknown `animation.revealMode`/`revealBias`, `finalReveal.transition`/`imageSource`, or an out-of-range `finalReveal` duration or `silhouetteHint`
  - invalid `quiz.clueMilestonesPercent` (outside 1 to 99, not strictly increasing, or more milestones than clues)
  - a missing or unreadable narration master (`audio.narration.filePath`), or `filePath` without `{locale}` for several languages
- **Warnings** (the import still works): unsupported or unknown properties, values that were clamped or fell back to a default, and unknown channel profiles.

## Re-importing

Projects are matched by `id`. The import dialog's duplicate policy decides what happens to an existing project:

- **Skip** keeps the existing project.
- **Update** replaces its settings and reprocesses the image.
- **Duplicate** creates a new copy.

Completed videos are not rendered again when a batch is resumed.

## Minimal example

```json
{
  "schemaVersion": 1,
  "manifestType": "pixel-reveal-batch",
  "name": "My Batch",
  "defaults": {
    "languages": ["en-US", "pt-BR"],
    "audience": "made-for-kids",
    "imageProcessing": { "maxColors": 16, "grid": { "columns": 64, "rows": 112 } },
    "video": { "durationSeconds": 30 },
    "palette": { "maxVisibleSwatches": 6 },
    "audio": { "soundtrack": { "enabled": true, "volume": 0.2 } },
    "export": { "contactSheet": true }
  },
  "projects": [
    {
      "id": "cat",
      "name": "Cat Challenge",
      "imagePath": "images/Gato Feliz.png",
      "video": { "durationSeconds": 36 },
      "localizations": {
        "en-US": { "answer": "Cat", "question": "Can you guess the animal?", "clues": ["It says meow!"] },
        "pt-BR": { "answer": "Gato", "question": "Você consegue adivinhar o animal?", "clues": ["Ele faz miau!"] }
      }
    }
  ]
}
```

This example uses the built-in music because it has no `filePath`. To use your own track, add `"filePath": "audio/music/my-theme.wav"` under `audio.soundtrack`.

## ElevenLabs & Expressive Audio Example

Set `ELEVENLABS_API_KEY` in the environment (never in the JSON manifest). Existing assets under `res/audio/` are reused automatically with zero API calls.

```json
{
  "schemaVersion": 1,
  "manifestType": "pixel-reveal-batch",
  "name": "Kids Animal Quiz (ElevenLabs)",
  "defaults": {
    "languages": ["en-US", "pt-BR"],
    "audience": "made-for-kids",
    "finalReveal": {
      "imageSource": "original",
      "transition": "magical-reveal",
      "askFinalGuess": true,
      "likePromptEnabled": false,
      "letsRevealEnabled": true,
      "separateCountdownClips": true,
      "naturalPauseMs": 220
    },
    "audio": {
      "soundtrack": {
        "enabled": true,
        "filePath": "audio/music/pixel-reveal-theme-2.wav",
        "volume": 0.20,
        "loop": true
      },
      "generation": {
        "provider": "elevenlabs",
        "enabled": true,
        "mode": "auto-missing",
        "generateMissingOnly": true,
        "cacheLocalAssets": true,
        "narrationModel": "eleven_v3",
        "sfxModel": "eleven_text_to_sound_v2",
        "maxRequests": 30,
        "voices": {
          "en-US": "<your-english-voice-id>",
          "pt-BR": "<your-portuguese-voice-id>"
        }
      },
      "painting": {
        "variations": ["bubble-pop", "jelly-pop", "water-drop", "paint-drop"],
        "avoidConsecutiveRepeats": true,
        "volume": 0.35,
        "pitchVariationPercent": 0.06,
        "volumeVariationPercent": 0.10,
        "throttleMs": 75
      },
      "mixing": {
        "narrationVolume": 1.0,
        "musicVolume": 0.20,
        "musicDuringNarrationVolume": 0.07,
        "paintingVolume": 0.35,
        "paintingDuringNarrationVolume": 0.15,
        "quizVolume": 0.45,
        "celebrationVolume": 0.55,
        "duckAttackMs": 100,
        "duckReleaseMs": 350
      },
      "narration": {
        "enabled": true,
        "source": "elevenlabs"
      }
    }
  },
  "projects": [
    {
      "id": "turtle-hard",
      "name": "Turtle Challenge — Hard",
      "imagePath": "Tartaruga Feliz na Praia Colorida-4.png",
      "difficulty": "hard",
      "audio": { "narration": { "projectKey": "turtle" } },
      "localizations": {
        "en-US": {
          "answer": "Turtle",
          "question": "Can you guess the mystery animal?",
          "clues": ["It carries its home on its back!", "It has a hard shell!"],
          "narration": {
            "clues": [
              "[curious] It carries its home on its back!",
              "[playful] It has a hard shell!"
            ],
            "reveal": "[excited] It's a turtle!"
          }
        },
        "pt-BR": {
          "answer": "Tartaruga",
          "question": "Você consegue adivinhar o animal misterioso?",
          "clues": ["Carrega a casa nas costas!", "Tem um casco duro!"],
          "narration": {
            "clues": [
              "[curious] Carrega a casa nas costas!",
              "[playful] Tem um casco duro!"
            ],
            "reveal": "[excited] É uma tartaruga!"
          }
        }
      }
    }
  ]
}
```
