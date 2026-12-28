export interface ManifestSummary {
  filename: string
  path: string
  name: string
  projectCount: number
  modifiedAt: string
}

export interface PlannedAudioAsset {
  relativePath: string
  category: string
  locale?: string | null
  cue?: string | null
  characterKey?: string | null
  textOrPrompt?: string | null
  voiceId?: string | null
  modelId?: string | null
  status: 'REUSE' | 'MISSING' | 'OUTDATED'
}

export interface AudioReadinessReport {
  ready: boolean
  apiKeyConfigured: boolean
  provider: string
  mode: string
  totalAssets: number
  existingCount: number
  missingCount: number
  outdatedCount: number
  estimatedApiRequests: number
  estimatedCharacters: number
  maxRequestsLimit: number
  costEstimateNote: string
  missingAssets: PlannedAudioAsset[]
  outdatedAssets: PlannedAudioAsset[]
  warnings: string[]
}

export interface AudioGenerationResult {
  reused: number
  generated: number
  skipped: number
  failed: number
  totalApiRequests: number
  totalCharacters: number
  generatedPaths: string[]
  errors: string[]
}

export interface PlannedVideo {
  projectId: string
  projectName: string
  characterName: string
  language: string
  difficulty: string
  imagePath?: string | null
  imageReadable: boolean
  expectedFilename: string
  videoOutputDirectory?: string | null
  outputExists: boolean
  durationSeconds?: number | null
  audioStatus: 'READY' | 'MISSING_LOCAL' | 'NEEDS_GENERATION' | string
  missingAudioCount: number
  missingAudioLabels: string[]
  valid: boolean
  errors: string[]
  warnings: string[]
}

export interface BatchPreview {
  valid: boolean
  name: string
  manifestPath?: string | null
  uploadId?: string | null
  schemaVersion: number
  manifestType: string
  trustedRoot?: string | null
  characterCount: number
  languages: string[]
  difficulties: string[]
  totalVideos: number
  outputDirectory?: string | null
  soundtrackPath?: string | null
  soundtrackEnabled: boolean
  soundtrackExists: boolean
  audioProvider: string
  audioGenerationEnabled: boolean
  audioGenerationMode: string
  elevenLabsConfigured: boolean
  audioReadiness?: AudioReadinessReport | null
  plannedVideos: PlannedVideo[]
  errors: string[]
  warnings: string[]
}

export type BatchStatus = 'QUEUED' | 'RUNNING' | 'COMPLETED' | 'FAILED' | 'CANCELLED'
export type ChildStatus = 'QUEUED' | 'RUNNING' | 'COMPLETED' | 'FAILED' | 'CANCELLED'

export interface BatchLogEntry {
  timestamp: string
  level: 'INFO' | 'WARN' | 'ERROR' | string
  message: string
}

export interface BatchChildJob {
  id: string
  projectId: string
  projectName: string
  characterName?: string | null
  difficulty?: string | null
  imagePath?: string | null
  expectedFilename?: string | null
  audioStatus?: string | null
  missingAudioCount?: number
  language: string
  status: ChildStatus
  progress: number
  stage?: string | null
  message?: string | null
  error?: string | null
  skipped: boolean
  attempts?: number
  outputDirectory?: string | null
  videoOutputDirectory?: string | null
  filenameBase?: string | null
  videoPath?: string | null
  thumbnailPath?: string | null
  startedAt?: string | null
  completedAt?: string | null
}

export interface BatchJobState {
  id: string
  name: string
  manifestPath?: string | null
  videoOutputRoot?: string | null
  audioGenerationSummary?: string | null
  status: BatchStatus
  progress: number
  createdAt: string
  updatedAt?: string
  completedAt?: string | null
  warnings?: string[]
  counts: Record<string, number>
  jobs: BatchChildJob[]
  logs?: BatchLogEntry[]
}

export interface RunBatchRequest {
  manifestPath?: string | null
  uploadId?: string | null
  skipUnchanged: boolean
  generateMissingAudio: boolean
  confirmPaidAudio: boolean
  videoOutputRoot?: string
}

export interface RunBatchResult {
  started: boolean
  requiresConfirmation: boolean
  message: string
  audioReadiness?: AudioReadinessReport | null
  audioGeneration?: AudioGenerationResult | null
  batch?: BatchJobState | null
  errors: string[]
  warnings: string[]
}
