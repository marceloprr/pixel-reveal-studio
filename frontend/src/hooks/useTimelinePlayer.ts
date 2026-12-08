import { useEffect, useMemo, useRef, useState } from 'react'
import type { Timeline, TimelineEvent } from '../types/models'
import { soundPreviewUrl } from '../services/api'

export function useTimelinePlayer(timeline: Timeline | null) {
  const [playing, setPlaying] = useState(false)
  const [timeMs, setTimeMs] = useState(0)
  const lastTs = useRef<number | null>(null)
  const playedSounds = useRef(new Set<string>())
  const audioCtx = useRef<AudioContext | null>(null)

  useEffect(() => {
    setTimeMs(0)
    setPlaying(false)
    playedSounds.current.clear()
  }, [timeline?.id])

  useEffect(() => {
    if (!playing || !timeline) return
    let raf = 0
    const loop = (ts: number) => {
      if (lastTs.current == null) lastTs.current = ts
      const delta = ts - lastTs.current
      lastTs.current = ts
      setTimeMs((prev) => {
        const next = prev + delta
        if (next >= timeline.durationMs) {
          setPlaying(false)
          return timeline.durationMs
        }
        return next
      })
      raf = requestAnimationFrame(loop)
    }
    raf = requestAnimationFrame(loop)
    return () => {
      cancelAnimationFrame(raf)
      lastTs.current = null
    }
  }, [playing, timeline])

  useEffect(() => {
    if (!timeline || !playing) return
    const events = timeline.events.filter(
      (e) =>
        (e.type === 'SOUND_PLAYED' || e.type === 'CELL_PAINTED' || e.type === 'CELEBRATION_STARTED') &&
        e.soundId &&
        e.timestampMs <= timeMs &&
        e.timestampMs > timeMs - 50,
    )
    for (const event of events) {
      const key = `${event.id}:${Math.floor(event.timestampMs / 40)}`
      if (playedSounds.current.has(key)) continue
      playedSounds.current.add(key)
      void playSound(event)
    }
  }, [timeMs, timeline, playing])

  async function playSound(event: TimelineEvent) {
    if (!event.soundId) return
    try {
      if (!audioCtx.current) audioCtx.current = new AudioContext()
      const pitch = Number(event.audio?.pitch ?? 1)
      const volume = Number(event.audio?.volume ?? 0.7)
      const res = await fetch(soundPreviewUrl(event.soundId, pitch, volume))
      const buf = await res.arrayBuffer()
      const audioBuf = await audioCtx.current.decodeAudioData(buf.slice(0))
      const src = audioCtx.current.createBufferSource()
      const gain = audioCtx.current.createGain()
      src.buffer = audioBuf
      gain.gain.value = volume
      src.connect(gain)
      gain.connect(audioCtx.current.destination)
      src.start()
    } catch {
      /* ignore preview audio errors */
    }
  }

  const painted = useMemo(() => {
    const set = new Set<string>()
    if (!timeline) return set
    for (const e of timeline.events) {
      if (e.timestampMs > timeMs) break
      if (e.type === 'CELL_PAINTED' && e.row != null && e.col != null) {
        set.add(`${e.challengeId}:${e.row}:${e.col}`)
      }
    }
    return set
  }, [timeline, timeMs])

  const activeText = useMemo(() => {
    if (!timeline) return null
    let current: TimelineEvent | null = null
    for (const e of timeline.events) {
      if (e.timestampMs > timeMs) break
      if (!e.text) continue
      if (
        [
          'QUESTION_DISPLAYED',
          'QUIZ_MESSAGE_DISPLAYED',
          'COUNTDOWN_STARTED',
          'ANSWER_DISPLAYED',
          'CELEBRATION_STARTED',
          'ENGAGEMENT_DISPLAYED',
          'INTRO_STARTED',
          'OUTRO_STARTED',
        ].includes(e.type)
      ) {
        if (e.durationMs === 0 || timeMs <= e.timestampMs + e.durationMs) current = e
      }
    }
    return current
  }, [timeline, timeMs])

  return {
    playing,
    timeMs,
    painted,
    activeText,
    play: () => setPlaying(true),
    pause: () => setPlaying(false),
    restart: () => {
      setTimeMs(0)
      playedSounds.current.clear()
      setPlaying(true)
    },
    seek: (ms: number) => {
      setTimeMs(Math.max(0, Math.min(timeline?.durationMs ?? 0, ms)))
      playedSounds.current.clear()
    },
  }
}
