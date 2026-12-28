import {
  AlertCircle,
  AlertTriangle,
  CheckCircle2,
  ChevronDown,
  ChevronUp,
  FileJson,
  FolderOpen,
  Music,
  Play,
  RefreshCw,
  RotateCcw,
  Sparkles,
  Square,
  Upload,
  Volume2,
} from 'lucide-react'
import { useCallback, useEffect, useMemo, useRef, useState } from 'react'
import { AudioConfirmModal } from '../components/AudioConfirmModal'
import { VideoPreviewModal } from '../components/VideoPreviewModal'
import { api } from '../services/api'
import type {
  AudioReadinessReport,
  BatchChildJob,
  BatchJobState,
  BatchLogEntry,
  BatchPreview,
  ManifestSummary,
  PlannedVideo,
} from '../types/models'

const STAGE_LABELS: Record<string, string> = {
  VALIDATING: 'Preparing assets',
  PREPARING_ASSETS: 'Preparing assets',
  GENERATING_AUDIO: 'Generating audio',
  GENERATING_TIMELINE: 'Building timeline',
  PREPARING_AUDIO: 'Mixing audio',
  MIXING_AUDIO: 'Mixing audio',
  RENDERING_FRAMES: 'Rendering frames',
  ENCODING_VIDEO: 'Encoding video',
  COMBINING_AV: 'Encoding video',
  VALIDATING_OUTPUT: 'Validating output',
  PREPARING_DOWNLOADS: 'Validating output',
  DONE: 'Completed',
}

function formatLanguage(locale: string): string {
  if (locale === 'en-US') return 'English'
  if (locale === 'pt-BR') return 'Portuguese'
  return locale
}

function formatDifficulty(level?: string | null): string {
  if (!level) return 'Medium'
  const lower = level.toLowerCase()
  return lower.charAt(0).toUpperCase() + lower.slice(1)
}

function formatClock(totalSeconds: number): string {
  const s = Math.max(0, Math.floor(totalSeconds))
  const h = Math.floor(s / 3600)
  const m = Math.floor((s % 3600) / 60)
  const sec = s % 60
  if (h > 0) return `${String(h).padStart(2, '0')}:${String(m).padStart(2, '0')}:${String(sec).padStart(2, '0')}`
  return `${String(m).padStart(2, '0')}:${String(sec).padStart(2, '0')}`
}

function formatTimeOfDay(iso: string): string {
  try {
    const d = new Date(iso)
    return d.toLocaleTimeString([], { hour12: false, hour: '2-digit', minute: '2-digit', second: '2-digit' })
  } catch {
    return ''
  }
}

function baseFilename(fullPath?: string | null): string {
  if (!fullPath) return ''
  const parts = fullPath.split(/[/\\]/)
  return parts[parts.length - 1] || fullPath
}

function humanStatusForJob(job?: BatchChildJob): {
  label: string
  tone: 'neutral' | 'active' | 'success' | 'skipped' | 'danger' | 'warn'
} {
  if (!job) return { label: 'Pending', tone: 'neutral' }
  if (job.status === 'COMPLETED') {
    return job.skipped
      ? { label: 'Skipped', tone: 'skipped' }
      : { label: 'Completed', tone: 'success' }
  }
  if (job.status === 'FAILED') return { label: 'Failed', tone: 'danger' }
  if (job.status === 'CANCELLED') return { label: 'Cancelled', tone: 'warn' }
  if (job.status === 'QUEUED') return { label: 'Pending', tone: 'neutral' }
  const stageLabel = (job.stage && STAGE_LABELS[job.stage]) || 'Preparing assets'
  return { label: stageLabel, tone: 'active' }
}

function displayPercent(job?: BatchChildJob): number {
  if (!job) return 0
  if (job.status === 'COMPLETED') return 100
  if (job.status === 'QUEUED') return 0
  // Never report 100% until COMPLETED & validated
  return Math.min(99, Math.max(0, Math.round((job.progress || 0) * 100)))
}

function jobDurationSeconds(job?: BatchChildJob, nowMs?: number): number | null {
  if (!job?.startedAt) return null
  const start = new Date(job.startedAt).getTime()
  const end = job.completedAt ? new Date(job.completedAt).getTime() : (nowMs ?? Date.now())
  if (!Number.isFinite(start) || !Number.isFinite(end)) return null
  return Math.max(0, Math.round((end - start) / 1000))
}

interface QueueRow {
  key: string
  jobId?: string
  projectId: string
  characterName: string
  language: string
  difficulty: string
  imagePath?: string | null
  expectedFilename: string
  audioStatus: string
  missingAudioCount: number
  job?: BatchChildJob
  previewErrors: string[]
}

export function DashboardPage() {
  const [manifests, setManifests] = useState<ManifestSummary[]>([])
  const [selectedPath, setSelectedPath] = useState<string>('')
  const [preview, setPreview] = useState<BatchPreview | null>(null)
  const [loadingManifest, setLoadingManifest] = useState(false)
  const [batch, setBatch] = useState<BatchJobState | null>(null)
  const [skipUnchanged, setSkipUnchanged] = useState(true)
  const [generateMissingAudio, setGenerateMissingAudio] = useState(false)
  const [busyAction, setBusyAction] = useState(false)
  const [bannerError, setBannerError] = useState<string | null>(null)
  const [bannerInfo, setBannerInfo] = useState<string | null>(null)
  const [confirmAudio, setConfirmAudio] = useState<AudioReadinessReport | null>(null)
  const [previewVideo, setPreviewVideo] = useState<{ title: string; subtitle: string; url: string } | null>(null)
  const [logExpanded, setLogExpanded] = useState(false)
  const [issuesExpanded, setIssuesExpanded] = useState(false)
  const [clientLogs, setClientLogs] = useState<BatchLogEntry[]>([])
  const [nowMs, setNowMs] = useState(() => Date.now())

  const fileInputRef = useRef<HTMLInputElement | null>(null)
  const sseRef = useRef<EventSource | null>(null)

  const appendClientLog = useCallback((level: 'INFO' | 'WARN' | 'ERROR', message: string) => {
    setClientLogs((prev) => [...prev.slice(-100), { timestamp: new Date().toISOString(), level, message }])
  }, [])

  const loadManifestByPath = useCallback(
    async (manifestPath: string) => {
      setLoadingManifest(true)
      setBannerError(null)
      setBannerInfo(null)
      try {
        const p = await api.previewManifestByPath(manifestPath)
        setPreview(p)
        setSelectedPath(p.manifestPath || manifestPath)
        setGenerateMissingAudio(p.audioGenerationEnabled && p.audioGenerationMode === 'auto-missing')
        appendClientLog(
          p.valid ? 'INFO' : 'WARN',
          `Manifest loaded: ${baseFilename(p.manifestPath || manifestPath)} (${p.totalVideos} videos, validation ${p.valid ? 'passed' : 'failed'})`,
        )
      } catch (e) {
        const msg = e instanceof Error ? e.message : String(e)
        setBannerError(msg)
        appendClientLog('ERROR', `Failed to load manifest: ${msg}`)
      } finally {
        setLoadingManifest(false)
      }
    },
    [appendClientLog],
  )

  const handleReload = useCallback(async () => {
    if (!preview) return
    if (preview.manifestPath) {
      await loadManifestByPath(preview.manifestPath)
    } else if (preview.uploadId) {
      setLoadingManifest(true)
      setBannerError(null)
      try {
        const p = await api.previewManifestByUploadId(preview.uploadId)
        setPreview(p)
        appendClientLog('INFO', `Manifest reloaded: ${p.name}`)
      } catch (e) {
        setBannerError(e instanceof Error ? e.message : String(e))
      } finally {
        setLoadingManifest(false)
      }
    }
  }, [preview, loadManifestByPath, appendClientLog])

  const handleFileUpload = useCallback(
    async (file: File) => {
      setLoadingManifest(true)
      setBannerError(null)
      setBannerInfo(null)
      try {
        const p = await api.previewManifestFile(file)
        setPreview(p)
        setSelectedPath('')
        setGenerateMissingAudio(p.audioGenerationEnabled && p.audioGenerationMode === 'auto-missing')
        appendClientLog(
          p.valid ? 'INFO' : 'WARN',
          `Manifest uploaded: ${file.name} (${p.totalVideos} videos, validation ${p.valid ? 'passed' : 'failed'})`,
        )
      } catch (e) {
        const msg = e instanceof Error ? e.message : String(e)
        setBannerError(msg)
        appendClientLog('ERROR', `Failed to load JSON file: ${msg}`)
      } finally {
        setLoadingManifest(false)
      }
    },
    [appendClientLog],
  )

  // Initial load: restore active/latest backend batch + available manifests from res/
  useEffect(() => {
    let cancelled = false
    ;(async () => {
      try {
        const [manifestList, existingBatches] = await Promise.all([
          api.listManifests().catch(() => [] as ManifestSummary[]),
          api.listBatches().catch(() => [] as BatchJobState[]),
        ])
        if (cancelled) return
        setManifests(manifestList)

        const active = existingBatches.find((b) => b.status === 'RUNNING' || b.status === 'QUEUED')
        const latest = active ?? existingBatches[0] ?? null
        if (latest) {
          setBatch(latest)
        }

        const initialManifestPath =
          latest?.manifestPath ||
          manifestList.find((m) => m.filename === 'kids-favorites-levels_20261212.json')?.path ||
          manifestList[0]?.path ||
          ''

        if (initialManifestPath) {
          await loadManifestByPath(initialManifestPath)
        }
      } catch (e) {
        if (!cancelled) {
          setBannerError(e instanceof Error ? e.message : String(e))
        }
      }
    })()
    return () => {
      cancelled = true
    }
  }, [loadManifestByPath])

  // Real-time SSE progress subscription for active batch (survives browser refresh)
  const batchId = batch?.id
  const batchStatus = batch?.status
  const isBatchActive = batchStatus === 'RUNNING' || batchStatus === 'QUEUED'

  useEffect(() => {
    if (!batchId || !isBatchActive) {
      if (sseRef.current) {
        sseRef.current.close()
        sseRef.current = null
      }
      return
    }
    if (typeof EventSource === 'undefined') return

    const es = new EventSource(api.batchEventsUrl(batchId))
    sseRef.current = es

    const onProgress = (ev: MessageEvent) => {
      try {
        const data = JSON.parse(ev.data) as BatchJobState
        setBatch((prev) => ({
          ...(prev ?? data),
          ...data,
          jobs: data.jobs ?? prev?.jobs ?? [],
          logs: data.logs ?? prev?.logs ?? [],
        }))
      } catch {
        // ignore malformed chunk
      }
    }

    es.addEventListener('progress', onProgress as EventListener)
    es.onerror = () => {
      // EventSource automatically retries; also refresh state snapshot once
      api.getBatch(batchId).then(setBatch).catch(() => {})
    }

    return () => {
      es.removeEventListener('progress', onProgress as EventListener)
      es.close()
      if (sseRef.current === es) sseRef.current = null
    }
  }, [batchId, isBatchActive])

  // Tick elapsed/remaining clock once per second only while a batch is running
  useEffect(() => {
    if (!isBatchActive) return
    const timer = window.setInterval(() => setNowMs(Date.now()), 1000)
    return () => window.clearInterval(timer)
  }, [isBatchActive])

  const executeRunBatch = async (confirmPaidAudio: boolean) => {
    if (!preview) return
    setBusyAction(true)
    setBannerError(null)
    setBannerInfo(null)
    try {
      const res = await api.runBatch({
        manifestPath: preview.manifestPath || undefined,
        uploadId: !preview.manifestPath ? preview.uploadId || undefined : undefined,
        skipUnchanged,
        generateMissingAudio,
        confirmPaidAudio,
      })
      if (res.requiresConfirmation && res.audioReadiness) {
        setConfirmAudio(res.audioReadiness)
        return
      }
      setConfirmAudio(null)
      if (!res.started) {
        setBannerError(res.errors.length > 0 ? res.errors.join('; ') : res.message)
        return
      }
      if (res.batch) {
        setBatch(res.batch)
      }
      if (res.audioGeneration && res.audioGeneration.generated > 0) {
        setBannerInfo(
          `Generated ${res.audioGeneration.generated} ElevenLabs audio asset(s), reused ${res.audioGeneration.reused}.`,
        )
      }
    } catch (e) {
      setBannerError(e instanceof Error ? e.message : String(e))
    } finally {
      setBusyAction(false)
    }
  }

  const handleCancelBatch = async () => {
    if (!batch) return
    setBusyAction(true)
    setBannerError(null)
    try {
      const updated = await api.cancelBatch(batch.id)
      setBatch(updated)
    } catch (e) {
      setBannerError(e instanceof Error ? e.message : String(e))
    } finally {
      setBusyAction(false)
    }
  }

  const handleRetryFailed = async () => {
    if (!batch) return
    setBusyAction(true)
    setBannerError(null)
    try {
      const updated = await api.retryFailedBatch(batch.id)
      setBatch(updated)
    } catch (e) {
      setBannerError(e instanceof Error ? e.message : String(e))
    } finally {
      setBusyAction(false)
    }
  }

  const handleRetrySingle = async (jobId: string) => {
    if (!batch) return
    setBusyAction(true)
    setBannerError(null)
    try {
      const updated = await api.retryBatchJob(batch.id, jobId)
      setBatch(updated)
    } catch (e) {
      setBannerError(e instanceof Error ? e.message : String(e))
    } finally {
      setBusyAction(false)
    }
  }

  const handleOpenOutput = async () => {
    if (!batch) return
    setBannerError(null)
    try {
      const res = await api.openOutputDirectory(batch.id)
      setBannerInfo(`${res.message}: ${res.path}`)
    } catch (e) {
      setBannerError(e instanceof Error ? e.message : String(e))
    }
  }

  // Merge planned manifest videos with live/latest batch job state when they correspond to the same manifest
  const batchMatchesPreview = useMemo(() => {
    if (!batch || !preview) return false
    if (batch.manifestPath && preview.manifestPath) {
      return batch.manifestPath.toLowerCase() === preview.manifestPath.toLowerCase()
    }
    return batch.name === preview.name
  }, [batch, preview])

  const queueRows: QueueRow[] = useMemo(() => {
    const activeBatch = batchMatchesPreview ? batch : !preview ? batch : null
    if (preview && preview.plannedVideos.length > 0) {
      const jobsByKey = new Map<string, BatchChildJob>()
      if (activeBatch) {
        for (const j of activeBatch.jobs) {
          jobsByKey.set(`${j.projectId}|${j.language}`, j)
        }
      }
      return preview.plannedVideos.map((pv: PlannedVideo) => {
        const key = `${pv.projectId}|${pv.language}`
        const job = jobsByKey.get(key)
        return {
          key,
          jobId: job?.id,
          projectId: pv.projectId,
          characterName: pv.characterName || pv.projectName,
          language: pv.language,
          difficulty: pv.difficulty,
          imagePath: pv.imagePath,
          expectedFilename: pv.expectedFilename,
          audioStatus: job?.audioStatus || pv.audioStatus || 'READY',
          missingAudioCount: job?.missingAudioCount ?? pv.missingAudioCount ?? 0,
          job,
          previewErrors: pv.errors || [],
        }
      })
    }
    if (activeBatch) {
      return activeBatch.jobs.map((j) => ({
        key: `${j.projectId}|${j.language}`,
        jobId: j.id,
        projectId: j.projectId,
        characterName: j.characterName || j.projectName || j.projectId,
        language: j.language,
        difficulty: j.difficulty || 'MEDIUM',
        imagePath: j.imagePath,
        expectedFilename: j.expectedFilename || `${j.filenameBase || j.projectId}.mp4`,
        audioStatus: j.audioStatus || 'READY',
        missingAudioCount: j.missingAudioCount ?? 0,
        job: j,
        previewErrors: [],
      }))
    }
    return []
  }, [preview, batch, batchMatchesPreview])

  // Real-time overall progress calculations
  const progressStats = useMemo(() => {
    if (!batch) return null
    const total = batch.jobs.length
    const completed = batch.jobs.filter((j) => j.status === 'COMPLETED').length
    const skipped = batch.jobs.filter((j) => j.status === 'COMPLETED' && j.skipped).length
    const failed = batch.jobs.filter((j) => j.status === 'FAILED').length
    const cancelled = batch.jobs.filter((j) => j.status === 'CANCELLED').length
    const remaining = Math.max(0, total - completed - failed - cancelled)
    const runningJob = batch.jobs.find((j) => j.status === 'RUNNING')
    const rawPct = Math.round((batch.progress || 0) * 100)
    const pct = batch.status === 'COMPLETED' ? 100 : Math.min(99, Math.max(0, rawPct))

    const startMs = new Date(batch.createdAt).getTime()
    const endMs = batch.completedAt ? new Date(batch.completedAt).getTime() : nowMs
    const elapsedSec = Number.isFinite(startMs) ? Math.max(0, Math.floor((endMs - startMs) / 1000)) : 0

    let remainingSec: number | null = null
    if (isBatchActive && batch.progress > 0.03 && elapsedSec >= 3) {
      const estTotal = elapsedSec / batch.progress
      remainingSec = Math.max(0, Math.round(estTotal - elapsedSec))
    }

    const currentStage = runningJob ? humanStatusForJob(runningJob).label : batch.status
    const currentVideoPct = runningJob ? displayPercent(runningJob) : null
    const currentVideoName = runningJob
      ? runningJob.expectedFilename || `${runningJob.projectId}-${runningJob.language}.mp4`
      : null

    return {
      total,
      completed,
      skipped,
      failed,
      cancelled,
      remaining,
      pct,
      elapsedSec,
      remainingSec,
      currentStage,
      currentVideoPct,
      currentVideoName,
    }
  }, [batch, isBatchActive, nowMs])

  const combinedLogs: BatchLogEntry[] = useMemo(() => {
    const serverLogs = batch?.logs ?? []
    const merged = [...clientLogs, ...serverLogs]
    return merged.slice(-200)
  }, [clientLogs, batch?.logs])

  const hasRetryableFailures =
    !!batch &&
    !isBatchActive &&
    batch.jobs.some((j) => j.status === 'FAILED' || j.status === 'CANCELLED')

  const missingAudioTotal =
    (preview?.audioReadiness?.missingCount ?? 0) + (preview?.audioReadiness?.outdatedCount ?? 0)

  const missingImagesCount = preview
    ? preview.plannedVideos.filter((v) => !v.imageReadable).length
    : 0

  const totalValidationErrors =
    (preview?.errors.length ?? 0) +
    (preview?.plannedVideos.reduce((acc, v) => acc + v.errors.length, 0) ?? 0)

  const totalValidationWarnings =
    (preview?.warnings.length ?? 0) +
    (preview?.audioReadiness?.warnings.length ?? 0)

  return (
    <div className="min-h-screen px-4 py-5 sm:px-6 lg:px-8">
      <div className="mx-auto flex max-w-6xl flex-col gap-4">
        {/* Top bar: App title + Manifest selector / Load JSON / Reload */}
        <header className="panel rounded-2xl px-5 py-4">
          <div className="flex flex-col gap-3 md:flex-row md:items-center md:justify-between">
            <div className="flex items-center gap-3">
              <div className="flex h-10 w-10 items-center justify-center rounded-xl bg-gradient-to-br from-sky-400 to-emerald-400 text-slate-950 shadow-lg shadow-sky-500/20">
                <FileJson className="h-5 w-5" />
              </div>
              <div>
                <h1 className="text-lg font-bold tracking-tight text-white">Pixel Reveal Studio</h1>
                <p className="text-xs text-slate-400">Batch Video Production Dashboard</p>
              </div>
            </div>

            <div className="flex flex-wrap items-center gap-2">
              <select
                aria-label="Select batch manifest"
                className="field max-w-xs text-sm"
                value={selectedPath}
                disabled={loadingManifest}
                onChange={(e) => {
                  const val = e.target.value
                  if (val) void loadManifestByPath(val)
                }}
              >
                {manifests.length === 0 && <option value="">No manifests in res/</option>}
                {!selectedPath && preview && <option value="">Uploaded: {preview.name}</option>}
                {manifests.map((m) => (
                  <option key={m.path} value={m.path}>
                    {m.filename}
                  </option>
                ))}
              </select>

              <input
                ref={fileInputRef}
                type="file"
                accept=".json,application/json"
                className="hidden"
                onChange={(e) => {
                  const f = e.target.files?.[0]
                  if (f) void handleFileUpload(f)
                  e.target.value = ''
                }}
              />

              <button
                type="button"
                className="btn btn-secondary text-sm"
                disabled={loadingManifest}
                onClick={() => fileInputRef.current?.click()}
              >
                <Upload className="h-4 w-4" />
                Load JSON
              </button>

              <button
                type="button"
                className="btn btn-secondary text-sm"
                disabled={loadingManifest || !preview}
                onClick={() => void handleReload()}
              >
                <RefreshCw className={`h-4 w-4 ${loadingManifest ? 'animate-spin' : ''}`} />
                Reload
              </button>
            </div>
          </div>
        </header>

        {/* Global error / info banners */}
        {bannerError && (
          <div className="flex items-center gap-2.5 rounded-xl border border-rose-500/40 bg-rose-950/60 px-4 py-3 text-sm text-rose-200">
            <AlertCircle className="h-4 w-4 shrink-0 text-rose-400" />
            <span className="flex-1">{bannerError}</span>
          </div>
        )}
        {bannerInfo && (
          <div className="flex items-center gap-2.5 rounded-xl border border-sky-500/30 bg-sky-950/50 px-4 py-2.5 text-xs text-sky-200">
            <CheckCircle2 className="h-4 w-4 shrink-0 text-sky-400" />
            <span className="flex-1">{bannerInfo}</span>
          </div>
        )}

        {/* Batch Overview & Primary Execution Controls */}
        {preview && (
          <section className="panel rounded-2xl p-5">
            <div className="flex flex-col gap-3 border-b border-slate-800/80 pb-4 sm:flex-row sm:items-start sm:justify-between">
              <div className="min-w-0">
                <div className="flex flex-wrap items-center gap-2">
                  <h2 className="text-base font-bold text-white">{preview.name}</h2>
                  {preview.valid ? (
                    <span className="inline-flex items-center gap-1 rounded-full bg-emerald-500/15 px-2.5 py-0.5 text-xs font-semibold text-emerald-300">
                      <CheckCircle2 className="h-3.5 w-3.5" /> Validation: Passed
                    </span>
                  ) : (
                    <span className="inline-flex items-center gap-1 rounded-full bg-rose-500/15 px-2.5 py-0.5 text-xs font-semibold text-rose-300">
                      <AlertCircle className="h-3.5 w-3.5" /> Validation: Failed ({totalValidationErrors})
                    </span>
                  )}
                </div>
                <p className="mt-1 truncate font-mono text-xs text-slate-400">
                  {preview.manifestPath || 'Uploaded JSON manifest (read-only)'}
                </p>
              </div>

              <div className="flex flex-wrap items-center gap-2 text-xs text-slate-300">
                <span className="rounded-lg border border-slate-800 bg-slate-900/70 px-2.5 py-1">
                  Output: <span className="font-mono text-slate-200">{preview.outputDirectory || 'videos/'}</span>
                </span>
              </div>
            </div>

            {/* Summary KPIs */}
            <div className="mt-4 grid grid-cols-2 gap-3 sm:grid-cols-4">
              <div className="rounded-xl border border-slate-800/90 bg-slate-900/50 px-3.5 py-2.5">
                <div className="text-[11px] font-bold uppercase tracking-wider text-slate-400">Characters</div>
                <div className="mt-0.5 text-xl font-bold text-white">{preview.characterCount}</div>
              </div>
              <div className="rounded-xl border border-slate-800/90 bg-slate-900/50 px-3.5 py-2.5">
                <div className="text-[11px] font-bold uppercase tracking-wider text-slate-400">Languages</div>
                <div className="mt-0.5 text-sm font-bold text-white">
                  {preview.languages.length}
                  <span className="ml-1.5 font-normal text-slate-400">
                    ({preview.languages.map(formatLanguage).join(', ')})
                  </span>
                </div>
              </div>
              <div className="rounded-xl border border-slate-800/90 bg-slate-900/50 px-3.5 py-2.5">
                <div className="text-[11px] font-bold uppercase tracking-wider text-slate-400">Difficulty Levels</div>
                <div className="mt-0.5 text-sm font-bold text-white">
                  {preview.difficulties.length}
                  <span className="ml-1.5 font-normal text-slate-400">
                    ({preview.difficulties.map(formatDifficulty).join(', ')})
                  </span>
                </div>
              </div>
              <div className="rounded-xl border border-slate-800/90 bg-slate-900/50 px-3.5 py-2.5">
                <div className="text-[11px] font-bold uppercase tracking-wider text-slate-400">Planned Videos</div>
                <div className="mt-0.5 text-xl font-bold text-sky-300">{preview.totalVideos}</div>
              </div>
            </div>

            {/* Assets, Soundtrack & Audio Readiness row */}
            <div className="mt-3 flex flex-wrap items-center gap-x-5 gap-y-2 rounded-xl border border-slate-800/80 bg-slate-950/40 px-3.5 py-2.5 text-xs">
              <div className="flex items-center gap-1.5">
                <span className="text-slate-400">Assets:</span>
                <span className={missingImagesCount === 0 ? 'font-semibold text-emerald-300' : 'font-semibold text-rose-300'}>
                  {missingImagesCount === 0 ? 'Ready' : `${missingImagesCount} missing image(s)`}
                </span>
              </div>

              <div className="flex items-center gap-1.5">
                <Music className="h-3.5 w-3.5 text-sky-400" />
                <span className="text-slate-400">Music:</span>
                <span className={preview.soundtrackExists ? 'font-semibold text-slate-200' : 'font-semibold text-amber-300'}>
                  {preview.soundtrackEnabled
                    ? baseFilename(preview.soundtrackPath) || 'Configured'
                    : 'Disabled'}
                </span>
              </div>

              <div className="flex items-center gap-1.5">
                <Volume2 className="h-3.5 w-3.5 text-emerald-400" />
                <span className="text-slate-400">Narration:</span>
                <span className={missingAudioTotal === 0 ? 'font-semibold text-emerald-300' : 'font-semibold text-amber-300'}>
                  {missingAudioTotal === 0
                    ? `All ready (${preview.audioReadiness?.existingCount ?? 0} reused)`
                    : `${missingAudioTotal} missing/outdated (${preview.audioReadiness?.existingCount ?? 0} reused)`}
                </span>
              </div>

              <div className="flex items-center gap-1.5">
                <Sparkles className="h-3.5 w-3.5 text-violet-400" />
                <span className="text-slate-400">Audio Mode:</span>
                <span className="font-semibold text-slate-200">
                  {preview.audioProvider} / {preview.audioGenerationMode}
                </span>
                {preview.audioReadiness && preview.audioReadiness.estimatedApiRequests > 0 && (
                  <span className="rounded bg-amber-500/15 px-1.5 py-0.5 text-[11px] font-semibold text-amber-300">
                    {preview.audioReadiness.estimatedApiRequests} ElevenLabs req (~{preview.audioReadiness.estimatedCharacters} chars)
                  </span>
                )}
              </div>

              {(totalValidationErrors > 0 || totalValidationWarnings > 0 || missingAudioTotal > 0) && (
                <button
                  type="button"
                  className="ml-auto inline-flex items-center gap-1 text-xs font-semibold text-amber-300 hover:underline"
                  onClick={() => setIssuesExpanded((v) => !v)}
                >
                  <AlertTriangle className="h-3.5 w-3.5" />
                  Details ({totalValidationErrors} err, {totalValidationWarnings} warn)
                  {issuesExpanded ? <ChevronUp className="h-3.5 w-3.5" /> : <ChevronDown className="h-3.5 w-3.5" />}
                </button>
              )}
            </div>

            {issuesExpanded && (
              <div className="mt-2.5 space-y-2 rounded-xl border border-slate-800 bg-slate-950/70 p-3 text-xs">
                {preview.errors.map((e, i) => (
                  <div key={`err-${i}`} className="text-rose-300">• Error: {e}</div>
                ))}
                {preview.warnings.map((w, i) => (
                  <div key={`warn-${i}`} className="text-amber-300">• Warning: {w}</div>
                ))}
                {preview.audioReadiness?.warnings.map((w, i) => (
                  <div key={`awarn-${i}`} className="text-amber-200">• Audio: {w}</div>
                ))}
                {preview.audioReadiness?.missingAssets.map((a) => (
                  <div key={a.relativePath} className="font-mono text-[11px] text-slate-300">
                    • Missing audio: {a.relativePath}
                  </div>
                ))}
              </div>
            )}

            {/* Primary Execution Controls */}
            <div className="mt-4 flex flex-wrap items-center gap-2.5">
              <button
                type="button"
                className="btn btn-primary text-sm"
                disabled={!preview.valid || isBatchActive || busyAction}
                onClick={() => void executeRunBatch(false)}
              >
                <Play className="h-4 w-4 fill-current" />
                Run Batch
              </button>

              <button
                type="button"
                className="btn btn-danger text-sm"
                disabled={!isBatchActive || busyAction}
                onClick={() => void handleCancelBatch()}
              >
                <Square className="h-4 w-4 fill-current" />
                Cancel
              </button>

              <button
                type="button"
                className="btn btn-secondary text-sm"
                disabled={!hasRetryableFailures || busyAction}
                onClick={() => void handleRetryFailed()}
              >
                <RotateCcw className="h-4 w-4" />
                Retry Failed
              </button>

              {batch && (
                <button
                  type="button"
                  className="btn btn-secondary text-sm"
                  onClick={() => void handleOpenOutput()}
                >
                  <FolderOpen className="h-4 w-4" />
                  Open Output Folder
                </button>
              )}

              <div className="ml-auto flex flex-wrap items-center gap-4 text-xs text-slate-300">
                <label className="inline-flex cursor-pointer items-center gap-2">
                  <input
                    type="checkbox"
                    checked={skipUnchanged}
                    disabled={isBatchActive}
                    onChange={(e) => setSkipUnchanged(e.target.checked)}
                    className="h-3.5 w-3.5 accent-sky-400"
                  />
                  Skip unchanged videos
                </label>

                {missingAudioTotal > 0 && (
                  <label className="inline-flex cursor-pointer items-center gap-2">
                    <input
                      type="checkbox"
                      checked={generateMissingAudio}
                      disabled={isBatchActive}
                      onChange={(e) => setGenerateMissingAudio(e.target.checked)}
                      className="h-3.5 w-3.5 accent-emerald-400"
                    />
                    Generate missing audio (ElevenLabs)
                  </label>
                )}
              </div>
            </div>
          </section>
        )}

        {/* Real-Time Batch Progress */}
        {batch && progressStats && (
          <section className="panel rounded-2xl p-5">
            <div className="flex flex-wrap items-center justify-between gap-2">
              <div>
                <h2 className="text-sm font-bold uppercase tracking-wider text-slate-300">Batch Progress</h2>
                {progressStats.currentVideoName && (
                  <p className="mt-0.5 text-xs text-slate-400">
                    Current: <span className="font-mono text-slate-200">{progressStats.currentVideoName}</span> —{' '}
                    <span className="text-sky-300">
                      {progressStats.currentStage} ({progressStats.currentVideoPct}%)
                    </span>
                  </p>
                )}
              </div>
              <span className="text-xl font-bold text-white">{progressStats.pct}%</span>
            </div>

            <div className="mt-3 h-3 w-full overflow-hidden rounded-full bg-slate-800/90">
              <div
                className={`h-full rounded-full transition-all duration-300 ${
                  batch.status === 'FAILED'
                    ? 'bg-rose-500'
                    : batch.status === 'CANCELLED'
                      ? 'bg-amber-500'
                      : batch.status === 'COMPLETED'
                        ? 'bg-emerald-400'
                        : 'bg-gradient-to-r from-sky-400 to-emerald-400'
                }`}
                style={{ width: `${progressStats.pct}%` }}
              />
            </div>

            <div className="mt-3 flex flex-wrap items-center gap-x-5 gap-y-1.5 text-xs text-slate-300">
              <span>
                Completed: <strong className="text-emerald-300">{progressStats.completed}/{progressStats.total}</strong>
              </span>
              <span>
                Remaining: <strong className="text-white">{progressStats.remaining}</strong>
              </span>
              <span>
                Skipped: <strong className="text-sky-300">{progressStats.skipped}</strong>
              </span>
              <span>
                Failed: <strong className={progressStats.failed > 0 ? 'text-rose-400' : 'text-slate-400'}>{progressStats.failed}</strong>
              </span>
              <span className="sm:ml-auto">
                Elapsed: <strong className="font-mono text-white">{formatClock(progressStats.elapsedSec)}</strong>
              </span>
              <span>
                Remaining:{' '}
                <strong className="font-mono text-slate-200">
                  {progressStats.remainingSec != null ? `~${formatClock(progressStats.remainingSec)}` : '--'}
                </strong>
              </span>
            </div>
          </section>
        )}

        {/* Video Production Queue */}
        <section className="panel overflow-hidden rounded-2xl">
          <div className="flex items-center justify-between border-b border-slate-800/90 px-5 py-3.5">
            <h2 className="text-sm font-bold uppercase tracking-wider text-slate-300">
              Video Production Queue ({queueRows.length})
            </h2>
            {!preview && (
              <span className="text-xs text-slate-400">Load a batch JSON manifest to inspect planned videos.</span>
            )}
          </div>

          {queueRows.length === 0 ? (
            <div className="px-5 py-10 text-center text-sm text-slate-400">
              Select a manifest from <code>res/</code> or click <strong>Load JSON</strong> to view planned videos.
            </div>
          ) : (
            <div className="overflow-x-auto">
              <table className="w-full border-collapse text-left text-sm">
                <thead>
                  <tr className="border-b border-slate-800/80 bg-slate-900/50 text-[11px] font-bold uppercase tracking-wider text-slate-400">
                    <th className="px-4 py-2.5">Character</th>
                    <th className="px-3 py-2.5">Language</th>
                    <th className="px-3 py-2.5">Level</th>
                    <th className="hidden px-3 py-2.5 lg:table-cell">Output File</th>
                    <th className="px-3 py-2.5">Audio</th>
                    <th className="px-3 py-2.5">Status</th>
                    <th className="px-3 py-2.5">Progress</th>
                    <th className="hidden px-3 py-2.5 sm:table-cell">Duration</th>
                    <th className="px-4 py-2.5 text-right">Action</th>
                  </tr>
                </thead>
                <tbody className="divide-y divide-slate-800/70">
                  {queueRows.map((row) => {
                    const status = humanStatusForJob(row.job)
                    const pct = displayPercent(row.job)
                    const durSec = jobDurationSeconds(row.job, nowMs)
                    const thumbUrl = api.artworkUrl(row.imagePath)
                    const canPreview = !!batch && !!row.jobId && row.job?.status === 'COMPLETED' && !!row.job?.videoPath
                    const canRetry =
                      !!batch &&
                      !!row.jobId &&
                      !isBatchActive &&
                      (row.job?.status === 'FAILED' || row.job?.status === 'CANCELLED')

                    const badgeClass =
                      status.tone === 'success'
                        ? 'bg-emerald-500/15 text-emerald-300'
                        : status.tone === 'skipped'
                          ? 'bg-sky-500/15 text-sky-300'
                          : status.tone === 'active'
                            ? 'bg-cyan-500/15 text-cyan-300'
                            : status.tone === 'danger'
                              ? 'bg-rose-500/15 text-rose-300'
                              : status.tone === 'warn'
                                ? 'bg-amber-500/15 text-amber-300'
                                : 'bg-slate-800 text-slate-300'

                    return (
                      <tr key={row.key} className="hover:bg-slate-900/40">
                        <td className="px-4 py-2.5">
                          <div className="flex items-center gap-2.5">
                            {thumbUrl ? (
                              <img
                                src={thumbUrl}
                                alt={row.characterName}
                                className="h-9 w-9 shrink-0 rounded-lg border border-slate-800 bg-slate-900 object-cover"
                              />
                            ) : (
                              <div className="flex h-9 w-9 shrink-0 items-center justify-center rounded-lg border border-slate-800 bg-slate-900 text-xs text-slate-500">
                                ?
                              </div>
                            )}
                            <div className="min-w-0">
                              <div className="truncate font-semibold text-slate-100">{row.characterName}</div>
                              <div className="truncate font-mono text-[11px] text-slate-500 lg:hidden">
                                {row.expectedFilename}
                              </div>
                              {(row.job?.error || row.previewErrors.length > 0) && (
                                <div className="mt-0.5 max-w-xs truncate text-xs text-rose-300" title={row.job?.error || row.previewErrors.join('; ')}>
                                  {row.job?.error || row.previewErrors[0]}
                                </div>
                              )}
                            </div>
                          </div>
                        </td>
                        <td className="whitespace-nowrap px-3 py-2.5 text-slate-300">{formatLanguage(row.language)}</td>
                        <td className="whitespace-nowrap px-3 py-2.5 text-slate-300">{formatDifficulty(row.difficulty)}</td>
                        <td className="hidden max-w-[200px] truncate px-3 py-2.5 font-mono text-xs text-slate-400 lg:table-cell" title={row.expectedFilename}>
                          {row.expectedFilename}
                        </td>
                        <td className="whitespace-nowrap px-3 py-2.5">
                          {row.audioStatus === 'READY' ? (
                            <span className="rounded-md bg-emerald-500/10 px-2 py-0.5 text-xs font-semibold text-emerald-300">
                              Ready
                            </span>
                          ) : row.audioStatus === 'NEEDS_GENERATION' ? (
                            <span className="rounded-md bg-amber-500/15 px-2 py-0.5 text-xs font-semibold text-amber-300">
                              Gen ({row.missingAudioCount})
                            </span>
                          ) : (
                            <span className="rounded-md bg-slate-800 px-2 py-0.5 text-xs font-semibold text-amber-200">
                              Missing ({row.missingAudioCount})
                            </span>
                          )}
                        </td>
                        <td className="whitespace-nowrap px-3 py-2.5">
                          <span className={`inline-flex rounded-full px-2.5 py-0.5 text-xs font-semibold ${badgeClass}`}>
                            {status.label}
                          </span>
                        </td>
                        <td className="whitespace-nowrap px-3 py-2.5">
                          <div className="flex items-center gap-2">
                            <div className="h-1.5 w-16 overflow-hidden rounded-full bg-slate-800">
                              <div
                                className={`h-full rounded-full ${
                                  status.tone === 'danger'
                                    ? 'bg-rose-500'
                                    : status.tone === 'success' || status.tone === 'skipped'
                                      ? 'bg-emerald-400'
                                      : 'bg-sky-400'
                                }`}
                                style={{ width: `${pct}%` }}
                              />
                            </div>
                            <span className="w-9 text-right font-mono text-xs text-slate-300">{pct}%</span>
                          </div>
                        </td>
                        <td className="hidden whitespace-nowrap px-3 py-2.5 font-mono text-xs text-slate-400 sm:table-cell">
                          {durSec != null ? formatClock(durSec) : '—'}
                        </td>
                        <td className="whitespace-nowrap px-4 py-2.5 text-right">
                          {canPreview && batch && row.jobId && (
                            <button
                              type="button"
                              className="btn btn-secondary px-2.5 py-1 text-xs"
                              title={`Preview ${row.expectedFilename}`}
                              aria-label={`Preview ${row.characterName} ${formatLanguage(row.language)}`}
                              onClick={() =>
                                setPreviewVideo({
                                  title: `${row.characterName} — ${formatLanguage(row.language)} (${formatDifficulty(row.difficulty)})`,
                                  subtitle: row.expectedFilename,
                                  url: api.jobVideoUrl(batch.id, row.jobId!),
                                })
                              }
                            >
                              <Play className="h-3.5 w-3.5 fill-current text-emerald-300" />
                            </button>
                          )}
                          {canRetry && row.jobId && (
                            <button
                              type="button"
                              className="btn btn-secondary ml-1 px-2.5 py-1 text-xs"
                              disabled={busyAction}
                              onClick={() => void handleRetrySingle(row.jobId!)}
                            >
                              <RotateCcw className="h-3.5 w-3.5" />
                              Retry
                            </button>
                          )}
                        </td>
                      </tr>
                    )
                  })}
                </tbody>
              </table>
            </div>
          )}
        </section>

        {/* Collapsible Execution Log */}
        <section className="panel rounded-2xl">
          <button
            type="button"
            className="flex w-full items-center justify-between px-5 py-3 text-left"
            onClick={() => setLogExpanded((v) => !v)}
          >
            <span className="text-sm font-bold uppercase tracking-wider text-slate-300">
              Execution Log ({combinedLogs.length})
            </span>
            <span className="inline-flex items-center gap-1 text-xs font-semibold text-sky-300">
              {logExpanded ? 'Collapse' : 'Expand'}
              {logExpanded ? <ChevronUp className="h-4 w-4" /> : <ChevronDown className="h-4 w-4" />}
            </span>
          </button>

          <div
            className={`border-t border-slate-800/80 bg-slate-950/50 px-5 py-3 font-mono text-xs ${
              logExpanded ? 'max-h-72 overflow-y-auto' : 'max-h-24 overflow-hidden'
            }`}
          >
            {combinedLogs.length === 0 ? (
              <div className="text-slate-500">No execution events yet.</div>
            ) : (
              <ul className="space-y-1">
                {(logExpanded ? combinedLogs : combinedLogs.slice(-3)).map((entry, idx) => (
                  <li key={`${entry.timestamp}-${idx}`} className="flex gap-3">
                    <span className="shrink-0 text-slate-500">{formatTimeOfDay(entry.timestamp)}</span>
                    <span
                      className={
                        entry.level === 'ERROR'
                          ? 'text-rose-300'
                          : entry.level === 'WARN'
                            ? 'text-amber-300'
                            : 'text-slate-300'
                      }
                    >
                      {entry.message}
                    </span>
                  </li>
                ))}
              </ul>
            )}
          </div>
        </section>
      </div>

      {/* Paid ElevenLabs Generation Confirmation Modal */}
      {confirmAudio && (
        <AudioConfirmModal
          report={confirmAudio}
          busy={busyAction}
          onCancel={() => setConfirmAudio(null)}
          onConfirm={() => void executeRunBatch(true)}
        />
      )}

      {/* Completed Video Preview Modal */}
      {previewVideo && (
        <VideoPreviewModal
          title={previewVideo.title}
          subtitle={previewVideo.subtitle}
          videoUrl={previewVideo.url}
          onClose={() => setPreviewVideo(null)}
        />
      )}
    </div>
  )
}
