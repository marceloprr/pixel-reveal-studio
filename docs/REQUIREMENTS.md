# Requirements checklist

Status key: DONE / PARTIAL / PENDING

## Acceptance criteria

1. Create project — DONE
2. Select channel profile — DONE
3. Upload image — DONE
4. Numbered pixel art — DONE
5. Adjust grid dimensions — DONE
6. Adjust color palette — DONE
7. Edit individual pixels — DONE
8. Configure painting sequences — DONE
9. Delay recognizable features (color priority) — DONE
10. Synchronized sound effects — DONE
11. Quiz mode — DONE
12. Progressive clues — DONE
13. Final countdown — DONE
14. Celebrations — DONE
15. Optional engagement messages — DONE
16. Select EN + PT-BR — DONE
17. Customize per language — DONE
18. Preview localized animation — DONE
19. Generate 1080x1920 MP4 — DONE
20. Monitor rendering progress — DONE
21. Cancel rendering jobs — DONE
22. Download both languages — DONE
23. Play videos with audio — DONE (exported MP4)
24. Multiple challenges — DONE
25. Save/reopen projects — DONE
26. Localized thumbnails — DONE
27. Publishing metadata export — DONE
28. Import/export projects — DONE (ZIP)
29. Local without paid services — DONE

## Difficulty levels and original-artwork reveal

| Requirement | Status |
|---|---|
| Reveal modes `color-by-number` / `hidden-grid` / `mystery-reveal` (export + preview) | DONE |
| Difficulty presets (mode, duration, clue milestones, feature timing, badge color) with explicit overrides | DONE |
| Deterministic feature-early / balanced / feature-late painting waves | DONE |
| "LEVEL n — EASY/MEDIUM/HARD" badge, localized for pt-BR | DONE |
| `quiz.clueMilestonesPercent` with validation and precedence over color-based clues | DONE |
| One-row 6-swatch palette with active highlight, completed check and replacement | DONE |
| Bigger board with the aspect ratio preserved (`contentMarginCells`) | DONE |
| Finale: chime → UI out → sparkles → original artwork (instant/crossfade/magical) → enlarge → answer → fanfare → confetti | DONE |
| Time reserved for the finale, with duration adjustments reported instead of truncation | DONE |
| Local soundtrack (loop, fades, stereo, error on an unusable file) | DONE |
| Recorded narration from the master: SHA reuse, re-extraction, phrase verification, missing/rejected report, no TTS fallback | DONE |
| Mixing: music 20%, painting 65%, smooth ducking, limiter, AAC 48 kHz stereo 192 kbps | DONE |
| Timeline events `PIXEL_ART_COMPLETED`, `FINAL_REVEAL_TRANSITION_STARTED/COMPLETED`, `ORIGINAL_ARTWORK_DISPLAYED` (Java2D + React) | DONE |
| Batch manifest keys, inheritance, validation, preview fields, `project.json` export; legacy manifests unchanged | DONE |
| Verified pt-BR phrase map | DONE (dinosaur/lion clue 2 held back: heard "Olha", shown "Olhe") |

## P0-A — Video pacing and viewer retention

| Requirement | Status |
|---|---|
| First painting event within 1,000 ms (preferred ~450 ms lead-in) | DONE |
| Opening question / difficulty / clues / narration run concurrently with painting | DONE |
| One clear initial question; redundant rotating header intros removed | DONE |
| Early engagement (“Like if you guess…”) removed from the opening | DONE |
| Optional engagement only after answer/celebration; disabled → no engagement events | DONE |
| Active painting idle gaps capped (color-group pauses ≤ 200 ms) | DONE |
| Existing painting-order / image-processing algorithms unchanged | DONE (superseded by P0-B region-aware waves; pacing unchanged) |
| EN + PT-BR supported on the kids-favorites baseline manifest | DONE |
| Official batch output under `videos/` + auto M3U8 playlist | DONE |

## P0-B — Artwork layout, clue experience, mystery preservation

| Requirement | Status |
|---|---|
| Redundant intro question popup removed; narration + header retained | DONE |
| Dedicated clue strip above artwork (never covers paint pixels) | DONE |
| Cheerful clue card (large type, label, icon, enter/exit animation) | DONE |
| Clue milestones by difficulty (Easy 15/35, Medium 25/50, Hard 35/60) | DONE |
| Maximized studio artwork with aspect ratio preserved | DONE |
| Centralized studio layout zones (header/palette/clue/board/progress/message) | DONE |
| Region-aware engagement-reveal waves differ by Easy/Medium/Hard | DONE |
| Color-by-number / palette / progress mechanics preserved | DONE |
| Baseline batch + playlist under `videos/` | DONE (re-run after code change) |
| Contact-sheet / frame visual validation | PARTIAL (batch contact sheets + manual frame extract) |

## ElevenLabs Integration, Audio Experience & Batch Production Dashboard

| Requirement | Status |
|---|---|
| Reusable ElevenLabs Java 21 client (TTS, SFX, voice/model config, 429 Retry-After, bounded retries, timeouts, usage logging, redacted `ELEVENLABS_API_KEY`) | DONE |
| Secure `.env` loading for `ELEVENLABS_API_KEY` (gitignored; Spring Boot + batch CLI; no Node/Python SDK) | DONE |
| Auth validation + voice listing without generating paid TTS/SFX | DONE |
| Audio asset management separated from video rendering (SHA-256 cache invalidation, FFprobe validation, deduplication, approval filter, local-only zero-API reuse) | DONE |
| Existing assets under `res/audio/{music,narration,sfx}` preserved and Strudel soundtrack kept as default BGM | DONE |
| Localized common narration library (15 `en-US` + 15 `pt-BR` phrases, model-aware audio tags, deterministic variation selection) | DONE |
| Character-specific narration in manifest (`narration.clues`, complete localized `narration.reveal` sentences; reused across difficulty levels) | DONE |
| Updated dinosaur, elephant, turtle, and lion manifests with complete EN & PT-BR reveal sentences | DONE |
| Configurable final reveal sequence (final guess, optional kids-off-by-default like prompt + animated thumbs-up, let's reveal, synchronized 3-2-1 countdown digits, original reveal, full reveal sentence, celebration + confetti, congratulatory variation, outro) | DONE |
| Dynamic FFprobe-based timeline (no hardcoded narration durations, natural pauses, no overlap or speech acceleration) | DONE |
| Painting SFX variation (approved packs, deterministic non-consecutive selection, ±6% pitch, ±10% volume, throttling, silence trimming, procedural fallback) | DONE |
| Multi-bus audio mixing with smooth ducking (100 ms attack / 350 ms release; BGM 20%→7%; painting 35%→15%; AAC stereo 48 kHz 192 kbps; no clipping) | DONE |
| Cost control modes (`local-only`, `manual`, `auto-missing`), deduplication, request limits, pre-run confirmation dialog, zero API calls on repeat render | DONE |
| Simplified batch-oriented video production dashboard (replaces interactive studio editor & standalone Audio Library screen) | DONE |
| Human-readable read-only manifest overview, expanded planned video queue, artwork thumbnails, audio readiness & validation details | DONE |
| Single-action Run Batch, Cancel, Retry Failed, Open Output Folder, skip-unchanged fingerprinting, inline completed video preview | DONE |
| Real-time SSE progress (real frame counts + FFmpeg `-progress` output; 100% only after FFprobe validation), collapsible execution log, browser-refresh resilience | DONE |

## Seasonal themes (Christmas)

| Requirement | Status |
|---|---|
| `theme` manifest / project field with `default` and `christmas` | DONE |
| Extensible seasonal registry (future seasons without core render rewrites) | DONE |
| Christmas visuals (colors, snow, lights, sparkles, festive countdown/celebration) without shrinking artwork | DONE |
| Christmas procedural soundtrack + optional local asset paths; missing assets warned | DONE |
| Christmas SFX profile with ducking / limiter preserved | DONE |
| en-US + pt-BR Christmas copy via localization overlays | DONE |
| Backward-compatible batch imports; unknown legacy theme labels → DEFAULT + warning | DONE |

## Advanced options

Some advanced visual effect variants and custom ElevenLabs commercial licensing checks remain external to the local studio. See `KNOWN_LIMITATIONS.md`.
