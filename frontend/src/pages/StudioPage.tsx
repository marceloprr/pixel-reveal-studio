import { useCallback, useEffect, useMemo, useState } from 'react'
import { Link, useParams } from 'react-router-dom'
import {
  Download,
  Pause,
  Play,
  RotateCcw,
  Save,
  Sparkles,
  Upload,
  Volume2,
} from 'lucide-react'
import { PreviewCanvas } from '../components/PreviewCanvas'
import { useTimelinePlayer } from '../hooks/useTimelinePlayer'
import {
  api,
  renderMetaUrl,
  renderThumbUrl,
  renderVideoUrl,
  sampleUrl,
  soundPreviewUrl,
} from '../services/api'
import type { ChannelProfile, Challenge, Project, RenderJob, Timeline } from '../types/models'

const GRID_PRESETS = [16, 24, 32, 48, 64, 96, 128]
const ANIM_STYLES = ['INSTANT', 'SMOOTH_FILL', 'POP', 'SCALE_BOUNCE', 'RIPPLE', 'GLOW', 'FADE_IN', 'PAINT_SPLASH', 'WAVE']
const SEQUENCES = [
  'COLOR_BY_COLOR',
  'RANDOM_CELL',
  'LEFT_TO_RIGHT',
  'RIGHT_TO_LEFT',
  'TOP_TO_BOTTOM',
  'BOTTOM_TO_TOP',
  'SPIRAL',
  'CENTER_OUT',
  'OUTSIDE_IN',
  'LARGEST_FIRST',
  'SMALLEST_FIRST',
]

export function StudioPage() {
  const { projectId = '' } = useParams()
  const [project, setProject] = useState<Project | null>(null)
  const [profiles, setProfiles] = useState<ChannelProfile[]>([])
  const [samples, setSamples] = useState<string[]>([])
  const [sounds, setSounds] = useState<string[]>([])
  const [challengeId, setChallengeId] = useState<string>('')
  const [language, setLanguage] = useState('en-US')
  const [timeline, setTimeline] = useState<Timeline | null>(null)
  const [rightTab, setRightTab] = useState<'image' | 'animation' | 'quiz' | 'audio' | 'language' | 'engagement' | 'export'>('image')
  const [error, setError] = useState<string | null>(null)
  const [status, setStatus] = useState<string | null>(null)
  const [renderJob, setRenderJob] = useState<RenderJob | null>(null)
  const [childJobs, setChildJobs] = useState<RenderJob[]>([])
  const [selectedColorId, setSelectedColorId] = useState<string | null>(null)
  const [saving, setSaving] = useState(false)

  const challenge = useMemo(
    () => project?.challenges.find((c) => c.id === challengeId) ?? project?.challenges[0],
    [project, challengeId],
  )

  const player = useTimelinePlayer(timeline)

  const load = useCallback(async () => {
    const [p, pf, sm, so] = await Promise.all([
      api.getProject(projectId),
      api.listProfiles(),
      api.listSamples(),
      api.listSounds(),
    ])
    setProject(p)
    setProfiles(pf)
    setSamples(sm)
    setSounds(so)
    setChallengeId(p.challenges[0]?.id ?? '')
    setLanguage(p.outputLanguages[0] ?? 'en-US')
  }, [projectId])

  useEffect(() => {
    load().catch((e) => setError(e instanceof Error ? e.message : 'Failed to load project'))
  }, [load])

  useEffect(() => {
    if (!project) return
    let cancelled = false
    api
      .timeline(project.id, language)
      .then((t) => {
        if (!cancelled) setTimeline(t)
      })
      .catch((e) => {
        if (!cancelled) setError(e instanceof Error ? e.message : 'Timeline failed')
      })
    return () => {
      cancelled = true
    }
  }, [project?.id, project?.updatedAt, language, challengeId])

  async function saveProject(next: Project) {
    setSaving(true)
    try {
      const saved = await api.updateProject(next.id, next)
      setProject(saved)
      setStatus('Saved')
    } catch (e) {
      setError(e instanceof Error ? e.message : 'Save failed')
    } finally {
      setSaving(false)
    }
  }

  function updateChallenge(mutator: (c: Challenge) => void) {
    if (!project || !challenge) return
    const next = structuredClone(project)
    const c = next.challenges.find((x) => x.id === challenge.id)
    if (!c) return
    mutator(c)
    setProject(next)
  }

  async function persistChallenge(mutator: (c: Challenge) => void) {
    if (!project || !challenge) return
    const next = structuredClone(project)
    const c = next.challenges.find((x) => x.id === challenge.id)
    if (!c) return
    mutator(c)
    await saveProject(next)
  }

  async function onUpload(file: File) {
    if (!project || !challenge) return
    try {
      const updated = await api.uploadImage(project.id, challenge.id, file)
      setProject(updated)
      setStatus('Image processed into pixel grid')
      setRightTab('animation')
    } catch (e) {
      setError(e instanceof Error ? e.message : 'Upload failed')
    }
  }

  async function useSample(name: string) {
    const res = await fetch(sampleUrl(name))
    const blob = await res.blob()
    const file = new File([blob], `${name}.png`, { type: 'image/png' })
    await onUpload(file)
  }

  async function startRender() {
    if (!project) return
    try {
      const job = await api.startRender(project.id, project.outputLanguages)
      setRenderJob(job)
      setStatus('Rendering started')
      const es = new EventSource(`/api/v1/renders/${job.id}/events`)
      es.addEventListener('progress', (ev) => {
        const data = JSON.parse((ev as MessageEvent).data) as RenderJob
        setRenderJob(data)
        if (data.childJobIds?.length) {
          Promise.all(data.childJobIds.map((id) => api.getRender(id)))
            .then(setChildJobs)
            .catch(() => undefined)
        }
        if (['COMPLETED', 'FAILED', 'CANCELLED'].includes(data.status)) {
          es.close()
          void api.listRenders().then((jobs) => {
            setChildJobs(jobs.filter((j) => j.parentId === job.id || data.childJobIds.includes(j.id)))
          })
        }
      })
    } catch (e) {
      setError(e instanceof Error ? e.message : 'Render failed to start')
    }
  }

  if (!project || !challenge) {
    return <div className="p-8 text-[var(--muted)]">Loading studio…</div>
  }

  const loc = challenge.localized[language] ?? {
    question: '',
    answer: '',
    characterName: '',
    clueTexts: [],
    congratulations: '',
    countdownMessage: '',
  }

  return (
    <div className="flex min-h-full flex-col">
      <header className="flex flex-wrap items-center justify-between gap-3 border-b border-[var(--border)] px-4 py-3">
        <div className="flex items-center gap-3">
          <Link to="/" className="brand text-sky-300">
            Pixel Reveal
          </Link>
          <input
            className="field max-w-xs"
            value={project.name}
            onChange={(e) => setProject({ ...project, name: e.target.value })}
            onBlur={() => void saveProject(project)}
          />
        </div>
        <div className="flex flex-wrap items-center gap-2">
          <select className="field w-auto" value={language} onChange={(e) => setLanguage(e.target.value)}>
            {project.outputLanguages.map((l) => (
              <option key={l} value={l}>
                {l}
              </option>
            ))}
          </select>
          <button className="btn btn-secondary" disabled={saving} onClick={() => void saveProject(project)}>
            <Save size={14} /> {saving ? 'Saving…' : 'Save'}
          </button>
          <button className="btn btn-primary" onClick={() => void startRender()}>
            <Sparkles size={14} /> Generate MP4
          </button>
        </div>
      </header>

      {(error || status) && (
        <div className="flex gap-3 px-4 py-2 text-sm">
          {error && (
            <div className="rounded-lg border border-red-900/50 bg-red-950/40 px-3 py-2 text-red-200">
              {error}{' '}
              <button className="underline" onClick={() => setError(null)}>
                dismiss
              </button>
            </div>
          )}
          {status && <div className="rounded-lg border border-emerald-900/40 bg-emerald-950/30 px-3 py-2 text-emerald-200">{status}</div>}
        </div>
      )}

      <div className="grid flex-1 gap-3 p-3 xl:grid-cols-[240px_minmax(0,1fr)_340px]">
        {/* Left */}
        <aside className="panel space-y-4 overflow-auto rounded-2xl p-4">
          <div>
            <div className="label">Channel</div>
            <select
              className="field"
              value={project.channelProfileId ?? ''}
              onChange={(e) => {
                const next = { ...project, channelProfileId: e.target.value }
                setProject(next)
                void saveProject(next)
              }}
            >
              {profiles.map((p) => (
                <option key={p.id} value={p.id}>
                  {p.name}
                </option>
              ))}
            </select>
          </div>
          <div>
            <div className="mb-2 flex items-center justify-between">
              <div className="label mb-0">Challenges</div>
              <button
                className="btn btn-secondary px-2 py-1 text-xs"
                onClick={() =>
                  void api.addChallenge(project.id).then((c) =>
                    api.getProject(project.id).then((p) => {
                      setProject(p)
                      setChallengeId((c as Challenge).id)
                    }),
                  )
                }
              >
                Add
              </button>
            </div>
            <div className="space-y-2">
              {project.challenges.map((c, index) => (
                <div
                  key={c.id}
                  className={`cursor-pointer rounded-xl border px-3 py-2 ${
                    c.id === challenge.id ? 'border-sky-500/50 bg-sky-950/30' : 'border-[var(--border)] bg-[#0b1322]'
                  }`}
                  draggable
                  onDragStart={(e) => e.dataTransfer.setData('text/plain', String(index))}
                  onDragOver={(e) => e.preventDefault()}
                  onDrop={(e) => {
                    e.preventDefault()
                    const from = Number(e.dataTransfer.getData('text/plain'))
                    const to = index
                    if (Number.isNaN(from) || from === to) return
                    const ids = project.challenges.map((x) => x.id)
                    const [moved] = ids.splice(from, 1)
                    ids.splice(to, 0, moved)
                    void api.reorderChallenges(project.id, ids).then(setProject)
                  }}
                  onClick={() => setChallengeId(c.id)}
                >
                  <div className="font-bold">{c.name}</div>
                  <div className="text-xs text-[var(--muted)]">
                    {c.difficulty} · {c.gridWidth}×{c.gridHeight}
                  </div>
                </div>
              ))}
            </div>
          </div>
          <div>
            <div className="label">Sample art</div>
            <div className="grid grid-cols-3 gap-2">
              {samples.map((s) => (
                <button
                  key={s}
                  className="overflow-hidden rounded-lg border border-[var(--border)] bg-black/30"
                  title={s}
                  onClick={() => void useSample(s)}
                >
                  <img src={sampleUrl(s)} alt={s} className="aspect-square w-full object-cover" />
                </button>
              ))}
            </div>
          </div>
        </aside>

        {/* Center */}
        <main className="panel flex flex-col rounded-2xl p-4">
          <div className="mb-3 flex flex-wrap items-center justify-between gap-2">
            <div>
              <div className="text-sm text-[var(--muted)]">Preview · {language}</div>
              <div className="font-bold">{challenge.name}</div>
            </div>
            <div className="flex gap-2">
              <button className="btn btn-secondary" onClick={player.play}>
                <Play size={14} />
              </button>
              <button className="btn btn-secondary" onClick={player.pause}>
                <Pause size={14} />
              </button>
              <button className="btn btn-secondary" onClick={player.restart}>
                <RotateCcw size={14} />
              </button>
            </div>
          </div>
          <div className="flex flex-1 items-center justify-center py-4">
            <PreviewCanvas
              project={project}
              challenge={challenge}
              timeline={timeline}
              timeMs={player.timeMs}
              painted={player.painted}
              activeText={player.activeText}
            />
          </div>
          <div className="mt-2">
            <input
              type="range"
              min={0}
              max={timeline?.durationMs ?? 0}
              value={player.timeMs}
              onChange={(e) => player.seek(Number(e.target.value))}
              className="w-full"
            />
            <div className="mt-1 flex justify-between text-xs text-[var(--muted)]">
              <span>{(player.timeMs / 1000).toFixed(1)}s</span>
              <span>{((timeline?.durationMs ?? 0) / 1000).toFixed(1)}s</span>
            </div>
          </div>
        </main>

        {/* Right */}
        <aside className="panel overflow-auto rounded-2xl p-4">
          <div className="mb-4 flex flex-wrap gap-1">
            {(
              [
                ['image', 'Image'],
                ['animation', 'Animation'],
                ['quiz', 'Quiz'],
                ['audio', 'Audio'],
                ['language', 'Language'],
                ['engagement', 'Engage'],
                ['export', 'Export'],
              ] as const
            ).map(([id, label]) => (
              <button
                key={id}
                className={`rounded-lg px-2 py-1 text-xs font-bold ${
                  rightTab === id ? 'bg-sky-500/20 text-sky-200' : 'text-[var(--muted)] hover:bg-white/5'
                }`}
                onClick={() => setRightTab(id)}
              >
                {label}
              </button>
            ))}
          </div>

          {rightTab === 'image' && (
            <div className="space-y-4">
              <label className="btn btn-secondary w-full cursor-pointer">
                <Upload size={14} /> Upload image
                <input
                  type="file"
                  accept="image/png,image/jpeg,image/webp,.png,.jpg,.jpeg,.webp"
                  className="hidden"
                  onChange={(e) => {
                    const file = e.target.files?.[0]
                    if (file) void onUpload(file)
                  }}
                />
              </label>
              <div className="grid grid-cols-2 gap-3">
                <div>
                  <label className="label">Grid</label>
                  <select
                    className="field"
                    value={challenge.gridWidth}
                    onChange={(e) => {
                      const size = Number(e.target.value)
                      void api.processGrid(project.id, challenge.id, size, size, challenge.maxColors).then(setProject)
                    }}
                  >
                    {GRID_PRESETS.map((n) => (
                      <option key={n} value={n}>
                        {n}×{n}
                      </option>
                    ))}
                  </select>
                </div>
                <div>
                  <label className="label">Colors</label>
                  <input
                    className="field"
                    type="number"
                    min={2}
                    max={32}
                    value={challenge.maxColors}
                    onChange={(e) => updateChallenge((c) => { c.maxColors = Number(e.target.value) })}
                    onBlur={() =>
                      void api
                        .processGrid(project.id, challenge.id, challenge.gridWidth, challenge.gridHeight, challenge.maxColors)
                        .then(setProject)
                    }
                  />
                </div>
              </div>
              {challenge.palette && (
                <div>
                  <div className="label">Palette — click a swatch, then a cell</div>
                  <div className="flex flex-wrap gap-2">
                    {challenge.palette.colors.map((c) => (
                      <button
                        key={c.id}
                        className={`h-10 w-10 rounded-lg border-2 ${selectedColorId === c.id ? 'border-white' : 'border-transparent'}`}
                        style={{ background: c.hex }}
                        title={`#${c.number} (${c.cellCount})`}
                        onClick={() => setSelectedColorId(c.id)}
                      />
                    ))}
                  </div>
                </div>
              )}
              {challenge.grid && (
                <div className="overflow-auto rounded-xl border border-[var(--border)] bg-[#0b1322] p-2">
                  <div
                    className="grid"
                    style={{
                      gridTemplateColumns: `repeat(${challenge.grid.width}, 14px)`,
                      width: challenge.grid.width * 14,
                    }}
                  >
                    {challenge.grid.cells.map((cell) => (
                      <button
                        key={cell.id}
                        className="h-[14px] w-[14px] border border-black/20 text-[8px]"
                        style={{
                          background: cell.paintable ? cell.finalColor : 'transparent',
                          color: '#0f172a',
                        }}
                        onClick={() => {
                          if (!selectedColorId || !cell.paintable) return
                          void api
                            .updatePixel(project.id, challenge.id, cell.row, cell.col, selectedColorId)
                            .then(setProject)
                        }}
                      >
                        {cell.paintable ? cell.colorNumber : ''}
                      </button>
                    ))}
                  </div>
                </div>
              )}
            </div>
          )}

          {rightTab === 'animation' && (
            <div className="space-y-3">
              <div>
                <label className="label">Style</label>
                <select
                  className="field"
                  value={challenge.animation.style}
                  onChange={(e) => void persistChallenge((c) => { c.animation.style = e.target.value })}
                >
                  {ANIM_STYLES.map((s) => (
                    <option key={s}>{s}</option>
                  ))}
                </select>
              </div>
              <div>
                <label className="label">Sequence</label>
                <select
                  className="field"
                  value={challenge.animation.sequence}
                  onChange={(e) => void persistChallenge((c) => { c.animation.sequence = e.target.value })}
                >
                  {SEQUENCES.map((s) => (
                    <option key={s}>{s}</option>
                  ))}
                </select>
              </div>
              <div>
                <label className="label">Cells / second</label>
                <input
                  className="field"
                  type="number"
                  step="0.5"
                  value={challenge.animation.cellsPerSecond}
                  onChange={(e) => updateChallenge((c) => { c.animation.cellsPerSecond = Number(e.target.value) })}
                  onBlur={() => void saveProject(project)}
                />
              </div>
              <div>
                <label className="label">Duration (seconds)</label>
                <input
                  className="field"
                  type="number"
                  value={project.video.durationSeconds}
                  onChange={(e) => setProject({ ...project, video: { ...project.video, durationSeconds: Number(e.target.value) } })}
                  onBlur={() => void saveProject(project)}
                />
              </div>
              <div>
                <label className="label">Mystery mode</label>
                <select
                  className="field"
                  value={challenge.mysteryMode}
                  onChange={(e) => void persistChallenge((c) => { c.mysteryMode = e.target.value })}
                >
                  <option>STANDARD</option>
                  <option>HIDDEN_SILHOUETTE</option>
                  <option>FULL_MYSTERY_GRID</option>
                  <option>PROGRESSIVE_SILHOUETTE</option>
                </select>
              </div>
              <label className="flex items-center gap-2 text-sm">
                <input
                  type="checkbox"
                  checked={project.video.showNumbers}
                  onChange={(e) => {
                    const next = { ...project, video: { ...project.video, showNumbers: e.target.checked } }
                    setProject(next)
                    void saveProject(next)
                  }}
                />
                Show numbers
              </label>
              {challenge.palette && (
                <div>
                  <div className="label">Color priority (higher paints later)</div>
                  {challenge.palette.colors.map((pc) => (
                    <div key={pc.id} className="mb-2 flex items-center gap-2">
                      <span className="h-4 w-4 rounded" style={{ background: pc.hex }} />
                      <span className="w-8 text-xs">#{pc.number}</span>
                      <input
                        className="field"
                        type="number"
                        value={pc.priority}
                        onChange={(e) =>
                          updateChallenge((c) => {
                            const color = c.palette?.colors.find((x) => x.id === pc.id)
                            if (color) color.priority = Number(e.target.value)
                          })
                        }
                        onBlur={() => void saveProject(project)}
                      />
                    </div>
                  ))}
                </div>
              )}
            </div>
          )}

          {rightTab === 'quiz' && (
            <div className="space-y-3">
              <label className="flex items-center gap-2 text-sm">
                <input
                  type="checkbox"
                  checked={challenge.quiz.enabled}
                  onChange={(e) => void persistChallenge((c) => { c.quiz.enabled = e.target.checked })}
                />
                Enable quiz mode
              </label>
              <div>
                <label className="label">Category</label>
                <input
                  className="field"
                  value={challenge.category}
                  onChange={(e) => updateChallenge((c) => { c.category = e.target.value })}
                  onBlur={() => void saveProject(project)}
                />
              </div>
              <div>
                <label className="label">Difficulty</label>
                <select
                  className="field"
                  value={challenge.difficulty}
                  onChange={(e) => void persistChallenge((c) => { c.difficulty = e.target.value as Challenge['difficulty'] })}
                >
                  <option>EASY</option>
                  <option>MEDIUM</option>
                  <option>HARD</option>
                </select>
              </div>
              <div>
                <label className="label">Question ({language})</label>
                <input
                  className="field"
                  value={loc.question}
                  onChange={(e) =>
                    updateChallenge((c) => {
                      c.localized[language] = { ...loc, question: e.target.value }
                    })
                  }
                  onBlur={() => void saveProject(project)}
                />
              </div>
              <div>
                <label className="label">Answer ({language})</label>
                <input
                  className="field"
                  value={loc.answer}
                  onChange={(e) =>
                    updateChallenge((c) => {
                      c.localized[language] = { ...loc, answer: e.target.value }
                    })
                  }
                  onBlur={() => void saveProject(project)}
                />
              </div>
              <div>
                <label className="label">Celebration</label>
                <select
                  className="field"
                  value={challenge.quiz.celebration}
                  onChange={(e) => void persistChallenge((c) => { c.quiz.celebration = e.target.value })}
                >
                  <option>CONFETTI</option>
                  <option>STARS</option>
                  <option>SPARKLES</option>
                  <option>FIREWORKS</option>
                  <option>BOUNCE</option>
                  <option>ZOOM</option>
                </select>
              </div>
              <div>
                <label className="label">Countdown seconds</label>
                <input
                  className="field"
                  type="number"
                  value={challenge.quiz.countdownSeconds}
                  onChange={(e) => updateChallenge((c) => { c.quiz.countdownSeconds = Number(e.target.value) })}
                  onBlur={() => void saveProject(project)}
                />
              </div>
            </div>
          )}

          {rightTab === 'audio' && (
            <div className="space-y-3">
              <div>
                <label className="label">Sound effect</label>
                <div className="flex gap-2">
                  <select
                    className="field"
                    value={challenge.audio.soundType}
                    onChange={(e) => void persistChallenge((c) => { c.audio.soundType = e.target.value })}
                  >
                    {sounds.map((s) => (
                      <option key={s}>{s}</option>
                    ))}
                  </select>
                  <button
                    className="btn btn-secondary"
                    onClick={() => {
                      const audio = new Audio(
                        soundPreviewUrl(challenge.audio.soundType, challenge.audio.pitch, challenge.audio.volume),
                      )
                      void audio.play()
                    }}
                  >
                    <Volume2 size={14} />
                  </button>
                </div>
              </div>
              <div>
                <label className="label">Volume</label>
                <input
                  className="field"
                  type="number"
                  min={0}
                  max={1}
                  step={0.05}
                  value={challenge.audio.volume}
                  onChange={(e) => updateChallenge((c) => { c.audio.volume = Number(e.target.value) })}
                  onBlur={() => void saveProject(project)}
                />
              </div>
              <div>
                <label className="label">Pitch variation</label>
                <input
                  className="field"
                  type="number"
                  min={0}
                  max={1}
                  step={0.01}
                  value={challenge.audio.pitchVariation}
                  onChange={(e) => updateChallenge((c) => { c.audio.pitchVariation = Number(e.target.value) })}
                  onBlur={() => void saveProject(project)}
                />
              </div>
              <label className="flex items-center gap-2 text-sm">
                <input
                  type="checkbox"
                  checked={challenge.audio.muted}
                  onChange={(e) => void persistChallenge((c) => { c.audio.muted = e.target.checked })}
                />
                Mute painting sounds
              </label>
            </div>
          )}

          {rightTab === 'language' && (
            <div className="space-y-3">
              <div>
                <label className="label">Output languages</label>
                {['en-US', 'pt-BR'].map((lang) => (
                  <label key={lang} className="mb-2 flex items-center gap-2 text-sm">
                    <input
                      type="checkbox"
                      checked={project.outputLanguages.includes(lang)}
                      onChange={(e) => {
                        const langs = e.target.checked
                          ? [...new Set([...project.outputLanguages, lang])]
                          : project.outputLanguages.filter((l) => l !== lang)
                        const next = { ...project, outputLanguages: langs.length ? langs : ['en-US'] }
                        setProject(next)
                        void saveProject(next)
                      }}
                    />
                    {lang}
                  </label>
                ))}
              </div>
              <div>
                <label className="label">Video title ({language})</label>
                <input
                  className="field"
                  value={project.localized[language]?.title ?? ''}
                  onChange={(e) => {
                    const localized = {
                      ...project.localized,
                      [language]: { ...project.localized[language], title: e.target.value, tags: project.localized[language]?.tags ?? [], hashtags: project.localized[language]?.hashtags ?? [], subtitle: project.localized[language]?.subtitle ?? '' },
                    }
                    setProject({ ...project, localized })
                  }}
                  onBlur={() => void saveProject(project)}
                />
              </div>
              <div>
                <label className="label">Channel for {language}</label>
                <select
                  className="field"
                  value={project.languageChannelProfileIds[language] ?? project.channelProfileId ?? ''}
                  onChange={(e) => {
                    const next = {
                      ...project,
                      languageChannelProfileIds: { ...project.languageChannelProfileIds, [language]: e.target.value },
                    }
                    setProject(next)
                    void saveProject(next)
                  }}
                >
                  {profiles.map((p) => (
                    <option key={p.id} value={p.id}>
                      {p.name}
                    </option>
                  ))}
                </select>
              </div>
            </div>
          )}

          {rightTab === 'engagement' && (
            <div className="space-y-3">
              <div>
                <label className="label">Audience</label>
                <select
                  className="field"
                  value={project.audience}
                  onChange={(e) => {
                    const next = { ...project, audience: e.target.value as Project['audience'] }
                    setProject(next)
                    void saveProject(next)
                  }}
                >
                  <option value="GENERAL">General Audience</option>
                  <option value="MADE_FOR_KIDS">Made for Kids</option>
                </select>
              </div>
              <label className="flex items-center gap-2 text-sm">
                <input
                  type="checkbox"
                  checked={project.engagement.enabled}
                  onChange={(e) => {
                    const next = { ...project, engagement: { ...project.engagement, enabled: e.target.checked } }
                    setProject(next)
                    void saveProject(next)
                  }}
                />
                Enable engagement messages
              </label>
              <div>
                <label className="label">Engagement message ({language})</label>
                <input
                  className="field"
                  value={project.localized[language]?.engagementMessage ?? ''}
                  onChange={(e) => {
                    const localized = {
                      ...project.localized,
                      [language]: {
                        ...project.localized[language],
                        engagementMessage: e.target.value,
                        title: project.localized[language]?.title ?? '',
                        subtitle: project.localized[language]?.subtitle ?? '',
                        tags: project.localized[language]?.tags ?? [],
                        hashtags: project.localized[language]?.hashtags ?? [],
                      },
                    }
                    setProject({ ...project, localized })
                  }}
                  onBlur={() => void saveProject(project)}
                />
              </div>
              {project.audience === 'MADE_FOR_KIDS' && (
                <p className="text-xs text-amber-200/90">
                  Made for Kids disables comment prompts and keeps celebrations positive. Answers always reveal without engagement.
                </p>
              )}
            </div>
          )}

          {rightTab === 'export' && (
            <div className="space-y-3">
              <div className="rounded-xl border border-[var(--border)] bg-[#0b1322] p-3 text-sm">
                <div>{project.video.width}×{project.video.height} · {project.video.fps}fps · H.264/AAC</div>
                <div className="text-[var(--muted)]">Languages: {project.outputLanguages.join(', ')}</div>
              </div>
              <button className="btn btn-primary w-full" onClick={() => void startRender()}>
                <Sparkles size={14} /> Render all selected languages
              </button>
              {renderJob && (
                <div className="space-y-2 rounded-xl border border-[var(--border)] p-3">
                  <div className="font-bold">
                    {renderJob.status} · {Math.round(renderJob.progress * 100)}%
                  </div>
                  <div className="text-xs text-[var(--muted)]">
                    {renderJob.stage}: {renderJob.message}
                  </div>
                  <div className="h-2 overflow-hidden rounded bg-slate-800">
                    <div className="h-full bg-sky-400" style={{ width: `${Math.round(renderJob.progress * 100)}%` }} />
                  </div>
                  {renderJob.status === 'RUNNING' && (
                    <button className="btn btn-danger w-full" onClick={() => void api.cancelRender(renderJob.id).then(setRenderJob)}>
                      Cancel
                    </button>
                  )}
                  {childJobs
                    .filter((j) => j.language)
                    .map((job) => (
                      <div key={job.id} className="rounded-lg border border-[var(--border)] p-2 text-sm">
                        <div className="font-bold">
                          {job.language} · {job.status}
                        </div>
                        {job.status === 'COMPLETED' && (
                          <div className="mt-2 flex flex-wrap gap-2">
                            <a className="btn btn-secondary" href={renderVideoUrl(job.id)}>
                              <Download size={14} /> MP4
                            </a>
                            <a className="btn btn-secondary" href={renderThumbUrl(job.id)}>
                              Thumb
                            </a>
                            <a className="btn btn-secondary" href={renderMetaUrl(job.id)}>
                              Metadata
                            </a>
                          </div>
                        )}
                        {job.error && <div className="mt-1 text-red-300">{job.error}</div>}
                      </div>
                    ))}
                </div>
              )}
            </div>
          )}
        </aside>
      </div>

      {/* Timeline bottom */}
      <div className="border-t border-[var(--border)] bg-[#0a1220]/70 px-4 py-3">
        <div className="mb-2 text-xs font-bold uppercase tracking-wide text-[var(--muted)]">Timeline</div>
        <div className="flex gap-1 overflow-x-auto pb-1">
          {(timeline?.events ?? [])
            .filter((e) =>
              ['INTRO_STARTED', 'QUESTION_DISPLAYED', 'COLOR_GROUP_STARTED', 'QUIZ_MESSAGE_DISPLAYED', 'COUNTDOWN_STARTED', 'ANSWER_DISPLAYED', 'CELEBRATION_STARTED', 'ENGAGEMENT_DISPLAYED', 'OUTRO_STARTED'].includes(
                e.type,
              ),
            )
            .map((e) => (
              <button
                key={e.id}
                className="shrink-0 rounded-lg border border-[var(--border)] bg-[#111827] px-2 py-1 text-left text-[11px]"
                onClick={() => player.seek(e.timestampMs)}
              >
                <div className="font-bold text-sky-200">{(e.timestampMs / 1000).toFixed(1)}s</div>
                <div className="max-w-[120px] truncate text-[var(--muted)]">{e.type.replaceAll('_', ' ')}</div>
              </button>
            ))}
        </div>
      </div>
    </div>
  )
}
