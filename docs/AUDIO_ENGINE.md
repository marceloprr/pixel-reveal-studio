# Audio engine

Procedural PCM generation via Java (`ProceduralSoundGenerator`, 48 kHz).

- Sound types: bubble pop, clicks, drops, plucks, chimes, celebration, `MAGIC_SPARKLE` (transformation) and `VICTORY_FANFARE` (celebration)
- Throttling avoids unpleasant overlap at high paint rates
- Browser preview fetches the same `/audio/sounds/{type}/preview` WAV assets

## Mixer (`AudioMixService`)

- 48 kHz stereo buses: music (stereo), effects (stereo; painting pops get a small constant-power pan of ±0.3) and voice (centered)
- **Soundtrack:** a local 16-bit PCM WAV (`WavPcm.readStereo`, resampled), looped with a 60 ms crossfade at the seam, with fade-in and fade-out. A configured file that cannot be read throws, so the render fails instead of silently swapping the music.
- **Levels:** music at `backgroundMusicVolume` (0.2 in the elephant manifest), painting at `audio.volume` (0.65), clue chime at `quizSoundVolume`, fanfare at `celebrationVolume`
- **Ducking:** while a narration clip plays, music drops to `narrationDuckLevel` (default 0.35) and effects to `narrationEffectsDuckLevel` (default 0.55), with smooth attack and release ramps
- **Limiter:** a linked stereo limiter on the final mix (no clipping). The elephant videos measure about −17.7 LUFS integrated with peaks at about −3.6 dBFS.
- **Output:** a stereo WAV, muxed by FFmpeg as AAC 48 kHz stereo at 192 kbps

## Recorded narration

- Library: `res/audio/narration/<locale>/common/*.wav` plus `<projectKey>/{clue-NN,answer}.wav`, cut from the master `pixel-reveal-<locale>.mp3` (never modified)
- `NarrationAssetService` checks the master's SHA-256 against `extraction-report.json`. It reuses the clips while they match, re-cuts missing clips from the recorded boundaries, and re-extracts a changed master (manual `phrase-map.json` boundaries when they belong to that master, otherwise silence detection).
- `NarrationPhraseMap` / `NarrationLibrary.mismatch`: a clip is attached to an event only when its verified phrase has the same words as the displayed text. Missing and rejected clips are listed in the timeline metadata (`narration.missing`, `narration.rejected`).
- Text-to-speech is never used as a substitute for a missing or rejected local clip.
