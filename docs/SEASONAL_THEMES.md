# Seasonal themes

Pixel Reveal Studio supports reusable seasonal video themes without changing the approved layout or core render loop.

## Built-in themes

| Wire name | Appearance | Soundtrack |
|---|---|---|
| `default` | Classic sky / leaf playground (existing animal videos) | Existing kids bed / configured `audio.soundtrack.filePath` |
| `christmas` | Red / green / gold / white accents, soft snow, fairy lights, holly frame corners, festive countdown & celebration | Prefer `audio/music/christmas-cheer.wav`; otherwise built-in procedural Christmas bed (~110 BPM) |
| `winter` | Classic layout with winter mystery header copy (`WINTER MYSTERY!` / `MISTÉRIO DE INVERNO!`) | Configured `audio.soundtrack.filePath` / existing kids bed (not Christmas music) |
| `summer` | Classic layout with summer challenge header copy (`SUMMER CHALLENGE!` / `DESAFIO DE VERÃO!`) | Configured `audio.soundtrack.filePath` / existing kids bed (not Christmas music) |

Unknown values (for example legacy `jungle-adventure`) fall back to `default` with a soft warning. Existing projects that omit `theme` keep the classic look.

## Manifest configuration

Set once on `defaults` (or per project) — no per-video theme edits are required for a Christmas batch:

```json
{
  "defaults": {
    "theme": "christmas",
    "audio": {
      "soundtrack": {
        "enabled": true,
        "volume": 0.2,
        "loop": true,
        "fadeInSeconds": 0.3,
        "fadeOutSeconds": 0.5,
        "source": "local"
      }
    }
  }
}
```

- `theme` is a first-class schema leaf (schema v1, backward compatible).
- Christmas replaces an inherited non-Christmas soundtrack with the seasonal bed so batch defaults stay simple.
- Optional local assets (preferred when present):

| Role | Path |
|---|---|
| Soundtrack | `audio/music/christmas-cheer.wav` |
| Quiz clue | `audio/sfx/christmas/quiz-clue.wav` |
| Color completion | `audio/sfx/christmas/color-completion.wav` |
| Countdown | `audio/sfx/christmas/countdown.wav` |
| Celebration | `audio/sfx/christmas/celebration.wav` |
| Final reveal | `audio/sfx/christmas/final-reveal.wav` |
| Confetti | `audio/sfx/christmas/confetti.wav` |

Missing optional assets are reported as warnings and the mixer uses original procedural Christmas cues. Painting prefers the `magical-pop` pack when available. Narration ducking and peak limiting are unchanged.

## Localization

Christmas overrides (en-US / pt-BR) apply when on-screen copy falls back to built-ins:

- Winter header / question: `WINTER MYSTERY!` / `MISTÉRIO DE INVERNO!` and `Can you guess this winter mystery?` / `Você consegue adivinhar este mistério de inverno?`
- Summer header / question: `SUMMER CHALLENGE!` / `DESAFIO DE VERÃO!` and `Can you guess this summer challenge?` / `Você consegue adivinhar este desafio de verão?`
- Christmas: Can you guess this Christmas mystery? / Você consegue adivinhar este mistério de Natal?
- Here's your next clue! / Lá vai mais uma pista!
- Christmas magic is almost here! / A magia do Natal está chegando!
- Great job! / Muito bem!
- Merry Christmas! / Feliz Natal!

Explicit `localizations.*.question` / `congratulations` / `outroMessage` still win.

## Architecture

- `com.pixelreveal.theme.SeasonalTheme` — pluggable look + audio hints
- `SeasonalThemes` registry — add future seasons without branching FrameRenderer
- `Project.sceneTheme` — persisted on imported projects
- `FrameRenderer` / `AudioMixService` / `LocalizationService` / `TimelineGenerator` resolve through the registry

## Sample batch

```bat
render_videos.cmd -jsonfile christmas-mystery-sample_20261217.json
```

Outputs under `videos/`; artifacts under `res/christmas/`.
