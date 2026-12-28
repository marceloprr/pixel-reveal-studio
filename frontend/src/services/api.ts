import type {
  AudioGenerationResult,
  BatchJobState,
  BatchPreview,
  ManifestSummary,
  RunBatchRequest,
  RunBatchResult,
} from '../types/models'

const API = '/api/v1'

async function request<T>(path: string, init?: RequestInit): Promise<T> {
  const res = await fetch(`${API}${path}`, {
    ...init,
    headers: {
      ...(init?.body && !(init.body instanceof FormData) ? { 'Content-Type': 'application/json' } : {}),
      ...(init?.headers ?? {}),
    },
  })
  if (!res.ok) {
    let message = `HTTP ${res.status}`
    try {
      const data = await res.json()
      message = data.message || data.error || message
    } catch {
      // keep status text
    }
    throw new Error(message)
  }
  const text = await res.text()
  return (text ? JSON.parse(text) : undefined) as T
}

export const api = {
  listManifests: () => request<ManifestSummary[]>('/batch/manifests'),

  previewManifestByPath: (manifestPath: string) =>
    request<BatchPreview>('/batch/preview', {
      method: 'POST',
      body: JSON.stringify({ manifestPath }),
    }),

  previewManifestByUploadId: (uploadId: string) =>
    request<BatchPreview>('/batch/preview', {
      method: 'POST',
      body: JSON.stringify({ uploadId }),
    }),

  previewManifestFile: (file: File) => {
    const fd = new FormData()
    fd.append('file', file)
    return request<BatchPreview>('/batch/preview', { method: 'POST', body: fd })
  },

  runBatch: (body: RunBatchRequest) =>
    request<RunBatchResult>('/batch/run', {
      method: 'POST',
      body: JSON.stringify(body),
    }),

  generateMissingAudio: (body: { manifestPath?: string | null; uploadId?: string | null; confirmPaidAudio: boolean }) =>
    request<AudioGenerationResult>('/batch/generate-audio', {
      method: 'POST',
      body: JSON.stringify(body),
    }),

  listBatches: () => request<BatchJobState[]>('/batch'),

  getBatch: (batchId: string) => request<BatchJobState>(`/batch/${encodeURIComponent(batchId)}`),

  cancelBatch: (batchId: string) =>
    request<BatchJobState>(`/batch/${encodeURIComponent(batchId)}/cancel`, { method: 'POST' }),

  retryFailedBatch: (batchId: string) =>
    request<BatchJobState>(`/batch/${encodeURIComponent(batchId)}/retry-failed`, { method: 'POST' }),

  retryBatchJob: (batchId: string, jobId: string) =>
    request<BatchJobState>(
      `/batch/${encodeURIComponent(batchId)}/jobs/${encodeURIComponent(jobId)}/retry`,
      { method: 'POST' },
    ),

  openOutputDirectory: (batchId: string) =>
    request<{ opened: boolean; path: string; message: string }>(
      `/batch/${encodeURIComponent(batchId)}/open-output`,
      { method: 'POST' },
    ),

  artworkUrl: (relativePath?: string | null) =>
    relativePath ? `${API}/batch/artwork?path=${encodeURIComponent(relativePath)}` : null,

  batchEventsUrl: (batchId: string) => `${API}/batch/${encodeURIComponent(batchId)}/events`,

  jobVideoUrl: (batchId: string, jobId: string) =>
    `${API}/batch/${encodeURIComponent(batchId)}/jobs/${encodeURIComponent(jobId)}/video`,
}
