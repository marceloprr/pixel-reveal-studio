# Audio engine

Procedural PCM generation via Java (`ProceduralSoundGenerator`).

- Sound types: bubble pop, clicks, drops, plucks, chimes, celebration
- Mix service overlays timeline sound events onto a mono 44.1kHz buffer
- Throttling avoids unpleasant overlap at high paint rates
- Peak normalization prevents clipping
- Browser preview fetches the same `/audio/sounds/{type}/preview` WAV assets
