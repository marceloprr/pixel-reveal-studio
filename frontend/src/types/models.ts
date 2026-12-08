export type Audience = 'MADE_FOR_KIDS' | 'GENERAL'
export type Difficulty = 'EASY' | 'MEDIUM' | 'HARD'

export interface PaletteColor {
  id: string
  number: number
  hex: string
  cellCount: number
  priority: number
}

export interface PixelCell {
  id: string
  row: number
  col: number
  colorId: string | null
  colorNumber: number
  finalColor: string
  paintable: boolean
  sequenceIndex: number
}

export interface PixelGrid {
  width: number
  height: number
  cells: PixelCell[]
  backgroundColor: string
}

export interface ColorPalette {
  colors: PaletteColor[]
}

export interface AnimationSettings {
  style: string
  sequence: string
  cellsPerSecond: number
  cellDurationMs: number
  delayBetweenCellsMs: number
  delayBetweenColorGroupsMs: number
  batchSize: number
  randomSeed: number
  randomWithinColorGroup: boolean
  adaptSpeedToDuration: boolean
}

export interface AudioSettings {
  soundType: string
  volume: number
  pitch: number
  pitchVariation: number
  volumeVariation: number
  muted: boolean
  backgroundMusicVolume: number
  throttleMs: number
  differentSoundsPerColor: boolean
}

export interface QuizClue {
  id: string
  afterColorsCompleted: number
  afterCellsPainted?: number
  atPercent?: number
  atTimestampMs?: number
  text: Record<string, string>
}

export interface QuizSettings {
  enabled: boolean
  category: string
  clues: QuizClue[]
  countdownSeconds: number
  milestonePercents: number[]
  celebration: string
  pauseDurationMs: number
  paintDuringMessage: boolean
  messagePosition: string
}

export interface LocalizedChallengeContent {
  question: string
  answer: string
  characterName: string
  clueTexts: string[]
  congratulations: string
  countdownMessage: string
}

export interface Challenge {
  id: string
  name: string
  category: string
  difficulty: Difficulty
  imageAssetId?: string
  gridWidth: number
  gridHeight: number
  maxColors: number
  grid?: PixelGrid
  palette?: ColorPalette
  animation: AnimationSettings
  audio: AudioSettings
  quiz: QuizSettings
  mysteryMode: string
  customColorOrder: number[]
  localized: Record<string, LocalizedChallengeContent>
  orderIndex: number
}

export interface LocalizedContent {
  title: string
  subtitle: string
  intro?: string
  outro?: string
  engagementMessage?: string
  description?: string
  tags: string[]
  hashtags: string[]
}

export interface VideoSettings {
  width: number
  height: number
  aspectRatio: string
  fps: number
  durationSeconds: number
  backgroundColor: string
  showGrid: boolean
  showNumbers: boolean
  uncoloredBackground: string
  numberColor: string
  gridBorderColor: string
  gridScale: number
  showProgressBar: boolean
  showPalette: boolean
  showWatermark: boolean
}

export interface EngagementSettings {
  enabled: boolean
  thumbsUp: boolean
  subscribeAnimation: boolean
  commentPrompt: boolean
  showScore: boolean
  celebration: string
  messages: Record<string, string>
}

export interface Project {
  id: string
  name: string
  schemaVersion: number
  createdAt: string
  updatedAt: string
  video: VideoSettings
  outputLanguages: string[]
  channelProfileId?: string
  languageChannelProfileIds: Record<string, string>
  challenges: Challenge[]
  audience: Audience
  engagement: EngagementSettings
  localized: Record<string, LocalizedContent>
  thumbnail: {
    revealPercent: number
    showQuestionMark: boolean
    showDifficulty: boolean
    showLogo: boolean
    backgroundColor: string
    textColor: string
    format: string
  }
  exportHistory: Array<{
    id: string
    createdAt: string
    language: string
    videoPath: string
    thumbnailPath: string
    status: string
  }>
  presetId?: string
}

export interface ChannelProfile {
  id: string
  name: string
  handle: string
  defaultLanguage: string
  primaryColor: string
  secondaryColor: string
  fontFamily: string
  audience: Audience
}

export interface VideoPreset {
  id: string
  name: string
  description: string
  durationSeconds: number
  challengeCount: number
  quizEnabled: boolean
  multiLanguage: boolean
  animationStyle: string
  sequence: string
  soundType: string
  cellsPerSecond: number
  languages: string[]
  builtin: boolean
}

export interface TimelineEvent {
  id: string
  type: string
  challengeId?: string
  timestampMs: number
  durationMs: number
  row?: number
  col?: number
  colorId?: string
  colorNumber?: number
  hexColor?: string
  soundId?: string
  text?: string
  language?: string
  layer: number
  visual?: Record<string, unknown>
  audio?: Record<string, unknown>
  animation?: Record<string, unknown>
}

export interface Timeline {
  id: string
  projectId: string
  language: string
  durationMs: number
  fps: number
  width: number
  height: number
  randomSeed: number
  events: TimelineEvent[]
}

export interface RenderJob {
  id: string
  parentId?: string
  projectId: string
  language?: string
  status: 'QUEUED' | 'RUNNING' | 'COMPLETED' | 'FAILED' | 'CANCELLED'
  stage: string
  progress: number
  message?: string
  error?: string
  outputVideoPath?: string
  outputThumbnailPath?: string
  metadataPath?: string
  childJobIds: string[]
}
