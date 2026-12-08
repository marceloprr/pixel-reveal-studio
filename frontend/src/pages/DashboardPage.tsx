import { useEffect, useState } from 'react'
import { Link, useNavigate } from 'react-router-dom'
import { Clapperboard, Copy, FolderOpen, Plus, Trash2 } from 'lucide-react'
import { api } from '../services/api'
import type { ChannelProfile, Project, VideoPreset } from '../types/models'

export function DashboardPage() {
  const navigate = useNavigate()
  const [projects, setProjects] = useState<Project[]>([])
  const [presets, setPresets] = useState<VideoPreset[]>([])
  const [profiles, setProfiles] = useState<ChannelProfile[]>([])
  const [name, setName] = useState('Dinosaur Challenge')
  const [presetId, setPresetId] = useState('multi-language-shorts')
  const [profileId, setProfileId] = useState('pixel-reveal-en')
  const [error, setError] = useState<string | null>(null)
  const [loading, setLoading] = useState(true)

  async function refresh() {
    setLoading(true)
    try {
      const [p, pr, pf] = await Promise.all([api.listProjects(), api.listPresets(), api.listProfiles()])
      setProjects(p)
      setPresets(pr)
      setProfiles(pf)
      if (pf[0] && !pf.find((x) => x.id === profileId)) setProfileId(pf[0].id)
    } catch (e) {
      setError(e instanceof Error ? e.message : 'Failed to load')
    } finally {
      setLoading(false)
    }
  }

  useEffect(() => {
    void refresh()
  }, [])

  async function createProject() {
    try {
      const project = await api.createProject({
        name,
        presetId,
        channelProfileId: profileId,
        languages: presets.find((p) => p.id === presetId)?.languages ?? ['en-US', 'pt-BR'],
      })
      navigate(`/studio/${project.id}`)
    } catch (e) {
      setError(e instanceof Error ? e.message : 'Create failed')
    }
  }

  return (
    <div className="min-h-full px-4 py-8 md:px-8">
      <header className="mx-auto mb-10 flex max-w-6xl flex-col gap-4 md:flex-row md:items-end md:justify-between">
        <div>
          <p className="brand text-sm uppercase tracking-[0.25em] text-sky-300/80">Pixel Reveal Studio</p>
          <h1 className="mt-2 text-4xl font-bold md:text-5xl">Color-by-number video studio</h1>
          <p className="mt-3 max-w-2xl text-[var(--muted)]">
            Turn images into satisfying quiz reveals with synchronized ASMR sounds, then export real MP4s for Shorts,
            Reels, and TikTok in English and Brazilian Portuguese.
          </p>
        </div>
        <div className="panel rounded-2xl px-4 py-3 text-sm text-[var(--muted)]">
          Local-first · No paid APIs · FFmpeg rendering
        </div>
      </header>

      {error && (
        <div className="mx-auto mb-6 max-w-6xl rounded-xl border border-red-900/60 bg-red-950/50 px-4 py-3 text-red-200">
          {error}
        </div>
      )}

      <div className="mx-auto grid max-w-6xl gap-6 lg:grid-cols-[1.1fr_0.9fr]">
        <section className="panel rounded-3xl p-6">
          <div className="mb-5 flex items-center gap-2">
            <Plus className="text-sky-300" size={18} />
            <h2 className="text-xl font-bold">Create project</h2>
          </div>
          <div className="grid gap-4">
            <div>
              <label className="label">Project name</label>
              <input className="field" value={name} onChange={(e) => setName(e.target.value)} />
            </div>
            <div>
              <label className="label">Preset</label>
              <select className="field" value={presetId} onChange={(e) => setPresetId(e.target.value)}>
                {presets.map((p) => (
                  <option key={p.id} value={p.id}>
                    {p.name} · {p.durationSeconds}s
                  </option>
                ))}
              </select>
            </div>
            <div>
              <label className="label">Channel profile</label>
              <select className="field" value={profileId} onChange={(e) => setProfileId(e.target.value)}>
                {profiles.map((p) => (
                  <option key={p.id} value={p.id}>
                    {p.name} ({p.defaultLanguage})
                  </option>
                ))}
              </select>
            </div>
            <button className="btn btn-primary mt-2" onClick={() => void createProject()}>
              <Clapperboard size={16} /> Open studio
            </button>
          </div>

          <div className="mt-8">
            <h3 className="mb-3 text-sm font-bold uppercase tracking-wide text-[var(--muted)]">Built-in presets</h3>
            <div className="grid gap-3 sm:grid-cols-2">
              {presets.map((p) => (
                <button
                  key={p.id}
                  className="rounded-2xl border border-[var(--border)] bg-[#0b1322] p-4 text-left hover:border-sky-500/40"
                  onClick={() => setPresetId(p.id)}
                >
                  <div className="font-bold">{p.name}</div>
                  <div className="mt-1 text-sm text-[var(--muted)]">{p.description}</div>
                </button>
              ))}
            </div>
          </div>
        </section>

        <section className="panel rounded-3xl p-6">
          <div className="mb-5 flex items-center justify-between">
            <div className="flex items-center gap-2">
              <FolderOpen className="text-emerald-300" size={18} />
              <h2 className="text-xl font-bold">Recent projects</h2>
            </div>
            <button className="btn btn-secondary" onClick={() => void refresh()}>
              Refresh
            </button>
          </div>
          {loading ? (
            <p className="text-[var(--muted)]">Loading projects…</p>
          ) : projects.length === 0 ? (
            <p className="text-[var(--muted)]">No projects yet. Create one to start painting.</p>
          ) : (
            <div className="space-y-3">
              {projects.map((project) => (
                <div
                  key={project.id}
                  className="flex flex-col gap-3 rounded-2xl border border-[var(--border)] bg-[#0b1322] p-4 sm:flex-row sm:items-center sm:justify-between"
                >
                  <div>
                    <Link to={`/studio/${project.id}`} className="text-lg font-bold hover:text-sky-300">
                      {project.name}
                    </Link>
                    <div className="mt-1 text-sm text-[var(--muted)]">
                      {project.challenges.length} challenge(s) · {project.outputLanguages.join(', ')} ·{' '}
                      {project.video.durationSeconds}s
                    </div>
                  </div>
                  <div className="flex gap-2">
                    <button
                      className="btn btn-secondary"
                      title="Duplicate"
                      onClick={() => void api.duplicateProject(project.id).then(refresh)}
                    >
                      <Copy size={14} />
                    </button>
                    <button
                      className="btn btn-danger"
                      title="Delete"
                      onClick={() => {
                        if (confirm(`Delete “${project.name}”?`)) {
                          void api.deleteProject(project.id).then(refresh)
                        }
                      }}
                    >
                      <Trash2 size={14} />
                    </button>
                  </div>
                </div>
              ))}
            </div>
          )}

          <div className="mt-8 rounded-2xl border border-dashed border-[var(--border)] p-4 text-sm text-[var(--muted)]">
            Reminder: you are responsible for having rights to any images, audio, or characters you import and publish.
            Sample assets are original procedural artwork.
          </div>
        </section>
      </div>
    </div>
  )
}
