import { useEffect, useRef } from 'react'
import type { Challenge, Project, Timeline, TimelineEvent } from '../types/models'

interface Props {
  project: Project
  challenge: Challenge
  timeline: Timeline | null
  timeMs: number
  painted: Set<string>
  activeText: TimelineEvent | null
}

export function PreviewCanvas({ project, challenge, timeline, timeMs, painted, activeText }: Props) {
  const ref = useRef<HTMLCanvasElement>(null)

  useEffect(() => {
    const canvas = ref.current
    if (!canvas || !challenge.grid) return
    const ctx = canvas.getContext('2d')
    if (!ctx) return

    const w = 360
    const h = 640
    canvas.width = w
    canvas.height = h

    const bg = project.video.backgroundColor || '#0F172A'
    const grad = ctx.createLinearGradient(0, 0, 0, h)
    grad.addColorStop(0, shade(bg, 30))
    grad.addColorStop(1, shade(bg, -30))
    ctx.fillStyle = grad
    ctx.fillRect(0, 0, w, h)

    const cell = Math.floor((Math.min(w, h) * project.video.gridScale) / Math.max(challenge.grid.width, challenge.grid.height))
    const gridW = cell * challenge.grid.width
    const gridH = cell * challenge.grid.height
    const gx = Math.floor((w - gridW) / 2)
    const gy = Math.floor(h * 0.2)

    ctx.fillStyle = 'rgba(15,23,42,0.75)'
    roundRect(ctx, gx - 10, gy - 10, gridW + 20, gridH + 20, 12)
    ctx.fill()

    ctx.font = `bold ${Math.max(8, Math.floor(cell / 2))}px Nunito`
    ctx.textAlign = 'center'
    ctx.textBaseline = 'middle'

    for (const cellData of challenge.grid.cells) {
      if (!cellData.paintable) continue
      const x = gx + cellData.col * cell
      const y = gy + cellData.row * cell
      const key = `${challenge.id}:${cellData.row}:${cellData.col}`
      const isPainted = painted.has(key)
      ctx.fillStyle = isPainted ? cellData.finalColor : project.video.uncoloredBackground
      ctx.fillRect(x, y, cell, cell)
      if (!isPainted && project.video.showNumbers) {
        ctx.fillStyle = project.video.numberColor
        ctx.fillText(String(cellData.colorNumber), x + cell / 2, y + cell / 2)
      }
      if (project.video.showGrid) {
        ctx.strokeStyle = project.video.gridBorderColor
        ctx.strokeRect(x + 0.5, y + 0.5, cell - 1, cell - 1)
      }
    }

    // palette
    if (challenge.palette && project.video.showPalette) {
      const box = 22
      const gap = 6
      const total = challenge.palette.colors.length * (box + gap) - gap
      let x0 = Math.floor((w - total) / 2)
      const y0 = h - 110
      for (const pc of challenge.palette.colors) {
        ctx.fillStyle = pc.hex
        roundRect(ctx, x0, y0, box, box, 6)
        ctx.fill()
        ctx.fillStyle = '#fff'
        ctx.font = 'bold 11px Nunito'
        ctx.fillText(String(pc.number), x0 + box / 2, y0 + box / 2)
        x0 += box + gap
      }
    }

    // progress
    const total = challenge.grid.cells.filter((c) => c.paintable).length
    const done = [...painted].filter((k) => k.startsWith(`${challenge.id}:`)).length
    const pct = total ? done / total : 0
    const barW = Math.floor(w * 0.7)
    const bx = Math.floor((w - barW) / 2)
    const by = h - 70
    ctx.fillStyle = '#1e293b'
    roundRect(ctx, bx, by, barW, 8, 4)
    ctx.fill()
    ctx.fillStyle = '#38bdf8'
    roundRect(ctx, bx, by, Math.floor(barW * pct), 8, 4)
    ctx.fill()

    if (activeText?.text) {
      ctx.font = 'bold 18px Space Grotesk'
      const text = activeText.text
      const tw = ctx.measureText(text).width
      const tx = Math.max(16, (w - tw) / 2)
      const ty = activeText.type === 'ENGAGEMENT_DISPLAYED' || activeText.type === 'OUTRO_STARTED' ? h - 140 : 56
      ctx.fillStyle = 'rgba(0,0,0,0.55)'
      roundRect(ctx, tx - 12, ty - 22, tw + 24, 36, 10)
      ctx.fill()
      ctx.fillStyle = '#7dd3fc'
      ctx.textAlign = 'left'
      ctx.fillText(text, tx, ty)
    }

    // celebration dots
    if (timeline) {
      for (const e of timeline.events) {
        if (e.type !== 'CELEBRATION_STARTED') continue
        if (timeMs < e.timestampMs || timeMs > e.timestampMs + e.durationMs) continue
        const progress = (timeMs - e.timestampMs) / Math.max(1, e.durationMs)
        let seed = e.timestampMs
        const rnd = () => {
          seed = (seed * 1664525 + 1013904223) % 4294967296
          return seed / 4294967296
        }
        for (let i = 0; i < 40; i++) {
          ctx.fillStyle = `hsla(${Math.floor(rnd() * 360)},80%,60%,0.85)`
          ctx.beginPath()
          ctx.arc(rnd() * w, h * (0.2 + progress * 0.6) + rnd() * 40 - 20, 2 + rnd() * 3, 0, Math.PI * 2)
          ctx.fill()
        }
      }
    }
  }, [project, challenge, painted, activeText, timeline, timeMs])

  return (
    <canvas
      ref={ref}
      className="mx-auto rounded-2xl border border-[var(--border)] shadow-[0_20px_60px_rgba(0,0,0,0.45)]"
      style={{ width: 270, height: 480, background: '#020617' }}
    />
  )
}

function roundRect(ctx: CanvasRenderingContext2D, x: number, y: number, w: number, h: number, r: number) {
  ctx.beginPath()
  ctx.moveTo(x + r, y)
  ctx.arcTo(x + w, y, x + w, y + h, r)
  ctx.arcTo(x + w, y + h, x, y + h, r)
  ctx.arcTo(x, y + h, x, y, r)
  ctx.arcTo(x, y, x + w, y, r)
  ctx.closePath()
}

function shade(hex: string, amount: number) {
  const n = hex.replace('#', '')
  const num = parseInt(n.length === 3 ? n.split('').map((c) => c + c).join('') : n.slice(0, 6), 16)
  let r = (num >> 16) + amount
  let g = ((num >> 8) & 0xff) + amount
  let b = (num & 0xff) + amount
  r = Math.max(0, Math.min(255, r))
  g = Math.max(0, Math.min(255, g))
  b = Math.max(0, Math.min(255, b))
  return `#${((r << 16) | (g << 8) | b).toString(16).padStart(6, '0')}`
}
