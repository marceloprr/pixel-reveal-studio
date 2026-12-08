# Rendering engine

1. Validate project + FFmpeg availability
2. Generate canonical timeline for language
3. Mix procedural audio WAV with throttling/normalization
4. Stream BGR24 frames from Java2D to `ffmpeg` stdin (`libx264`, `yuv420p`, `+faststart`)
5. Mux AAC audio
6. Probe output, write thumbnail + publishing metadata
7. Publish SSE progress; support cancel via process destroy + job flag

Default output: 1080×1920 @ 30fps, H.264 + AAC MP4.
