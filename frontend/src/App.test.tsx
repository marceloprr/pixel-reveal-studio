import { render, screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import App from './App'
import { api } from './services/api'

vi.mock('./services/api', () => ({
  api: {
    listManifests: vi.fn(),
    listBatches: vi.fn(),
    previewManifestByPath: vi.fn(),
    previewManifestByUploadId: vi.fn(),
    previewManifestFile: vi.fn(),
    runBatch: vi.fn(),
    cancelBatch: vi.fn(),
    retryFailedBatch: vi.fn(),
    retryBatchJob: vi.fn(),
    openOutputDirectory: vi.fn(),
    getBatch: vi.fn(),
    artworkUrl: (p?: string | null) => (p ? `/api/v1/batch/artwork?path=${encodeURIComponent(p)}` : null),
    batchEventsUrl: (id: string) => `/api/v1/batch/${id}/events`,
    jobVideoUrl: (b: string, j: string) => `/api/v1/batch/${b}/jobs/${j}/video`,
  },
}))

const samplePreview = {
  valid: true,
  name: 'Kids Favorites — Dino Easy / Lion Medium / Turtle Hard',
  manifestPath: 'D:\\projects\\pixel-reveal-studio\\res\\kids-favorites-levels_20261212.json',
  schemaVersion: 1,
  manifestType: 'pixel-reveal-batch',
  characterCount: 3,
  languages: ['en-US', 'pt-BR'],
  difficulties: ['EASY', 'MEDIUM', 'HARD'],
  totalVideos: 2,
  outputDirectory: 'D:\\projects\\pixel-reveal-studio\\videos',
  soundtrackPath: 'D:\\projects\\pixel-reveal-studio\\res\\audio\\music\\pixel-reveal-theme-2.wav',
  soundtrackEnabled: true,
  soundtrackExists: true,
  audioProvider: 'local',
  audioGenerationEnabled: false,
  audioGenerationMode: 'local-only',
  elevenLabsConfigured: false,
  audioReadiness: {
    ready: true,
    apiKeyConfigured: false,
    provider: 'local',
    mode: 'local-only',
    totalAssets: 8,
    existingCount: 8,
    missingCount: 0,
    outdatedCount: 0,
    estimatedApiRequests: 0,
    estimatedCharacters: 0,
    maxRequestsLimit: 50,
    costEstimateNote: 'No ElevenLabs API calls required — all audio assets exist locally.',
    missingAssets: [],
    outdatedAssets: [],
    warnings: [],
  },
  plannedVideos: [
    {
      projectId: 'dinosaur-easy',
      projectName: 'Dinosaur Challenge — Easy',
      characterName: 'Dinosaur',
      language: 'en-US',
      difficulty: 'EASY',
      imagePath: 'Dinossauro Fofo na Selva Colorida-1.png',
      imageReadable: true,
      expectedFilename: 'dinosaur-easy-en-US.mp4',
      outputExists: false,
      durationSeconds: 25,
      audioStatus: 'READY',
      missingAudioCount: 0,
      missingAudioLabels: [],
      valid: true,
      errors: [],
      warnings: [],
    },
    {
      projectId: 'turtle-hard',
      projectName: 'Turtle Challenge — Hard',
      characterName: 'Tartaruga',
      language: 'pt-BR',
      difficulty: 'HARD',
      imagePath: 'Tartaruga Feliz na Praia Colorida-4.png',
      imageReadable: true,
      expectedFilename: 'turtle-hard-pt-BR.mp4',
      outputExists: false,
      durationSeconds: 35,
      audioStatus: 'READY',
      missingAudioCount: 0,
      missingAudioLabels: [],
      valid: true,
      errors: [],
      warnings: [],
    },
  ],
  errors: [],
  warnings: [],
}

describe('Batch Video Production Dashboard', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    vi.mocked(api.listManifests).mockResolvedValue([
      {
        filename: 'kids-favorites-levels_20261212.json',
        path: samplePreview.manifestPath,
        name: samplePreview.name,
        projectCount: 3,
        modifiedAt: '2026-12-16T22:00:00Z',
      },
    ])
    vi.mocked(api.listBatches).mockResolvedValue([])
    vi.mocked(api.previewManifestByPath).mockResolvedValue(samplePreview)
  })

  it('loads the manifest in a human-readable overview and lists all planned videos', async () => {
    render(<App />)

    expect(await screen.findByText('Pixel Reveal Studio')).toBeInTheDocument()
    expect(await screen.findByText(/Validation: Passed/i)).toBeInTheDocument()
    expect(screen.getByText('Dinosaur')).toBeInTheDocument()
    expect(screen.getByText('Tartaruga')).toBeInTheDocument()
    expect(screen.getAllByText('Pending').length).toBeGreaterThanOrEqual(2)
  })

  it('starts a batch with one primary click and shows real-time progress', async () => {
    const user = userEvent.setup()
    vi.mocked(api.runBatch).mockResolvedValue({
      started: true,
      requiresConfirmation: false,
      message: 'Batch started',
      errors: [],
      warnings: [],
      batch: {
        id: 'batch-1',
        name: samplePreview.name,
        manifestPath: samplePreview.manifestPath,
        status: 'RUNNING',
        progress: 0.45,
        createdAt: new Date().toISOString(),
        counts: { COMPLETED: 1, RUNNING: 1, QUEUED: 0, FAILED: 0, CANCELLED: 0, SKIPPED: 0, TOTAL: 2 },
        jobs: [
          {
            id: 'j1',
            projectId: 'dinosaur-easy',
            projectName: 'Dinosaur Challenge — Easy',
            characterName: 'Dinosaur',
            difficulty: 'EASY',
            language: 'en-US',
            expectedFilename: 'dinosaur-easy-en-US.mp4',
            status: 'COMPLETED',
            stage: 'DONE',
            progress: 1,
            skipped: false,
            videoPath: 'videos/dinosaur/easy/dinosaur-easy-en-US.mp4',
          },
          {
            id: 'j2',
            projectId: 'turtle-hard',
            projectName: 'Turtle Challenge — Hard',
            characterName: 'Tartaruga',
            difficulty: 'HARD',
            language: 'pt-BR',
            expectedFilename: 'turtle-hard-pt-BR.mp4',
            status: 'RUNNING',
            stage: 'RENDERING_FRAMES',
            progress: 0.65,
            skipped: false,
          },
        ],
        logs: [{ timestamp: new Date().toISOString(), level: 'INFO', message: 'Existing soundtrack reused' }],
      },
    })

    render(<App />)
    const runBtn = await screen.findByRole('button', { name: /Run Batch/i })
    await user.click(runBtn)

    await waitFor(() => expect(api.runBatch).toHaveBeenCalledTimes(1))
    expect(await screen.findByText('Batch Progress')).toBeInTheDocument()
    expect(screen.getByText('Rendering frames')).toBeInTheDocument()
    expect(screen.getByText('Existing soundtrack reused')).toBeInTheDocument()
  })

  it('requests explicit confirmation before paid ElevenLabs generation', async () => {
    const user = userEvent.setup()
    vi.mocked(api.runBatch).mockResolvedValueOnce({
      started: false,
      requiresConfirmation: true,
      message: 'Confirmation required',
      errors: [],
      warnings: [],
      audioReadiness: {
        ...samplePreview.audioReadiness,
        ready: false,
        apiKeyConfigured: true,
        provider: 'elevenlabs',
        mode: 'auto-missing',
        missingCount: 2,
        estimatedApiRequests: 2,
        estimatedCharacters: 42,
        costEstimateNote: '2 ElevenLabs request(s), ~42 characters.',
        missingAssets: [
          {
            relativePath: 'narration/en-US/turtle/reveal.wav',
            category: 'CHARACTER_NARRATION',
            status: 'MISSING',
          },
        ],
      },
    })

    render(<App />)
    const runBtn = await screen.findByRole('button', { name: /Run Batch/i })
    await user.click(runBtn)

    expect(await screen.findByText(/Confirm ElevenLabs Audio Generation/i)).toBeInTheDocument()
    expect(screen.getByText('narration/en-US/turtle/reveal.wav')).toBeInTheDocument()
  })
})
