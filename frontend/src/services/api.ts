import type { ChannelProfile, Project, RenderJob, Timeline, VideoPreset } from '../types/models'

async function request<T>(url: string, init?: RequestInit): Promise<T> {
  const res = await fetch(url, {
    ...init,
    headers: {
      ...(init?.body instanceof FormData ? {} : { 'Content-Type': 'application/json' }),
      ...init?.headers,
    },
  })
  if (!res.ok) {
    let detail = res.statusText
    try {
      const problem = await res.json()
      detail = problem.detail || problem.message || detail
    } catch {
      /* ignore */
    }
    throw new Error(detail)
  }
  if (res.status === 204) return undefined as T
  return res.json() as Promise<T>
}

export const api = {
  listProjects: () => request<Project[]>('/api/v1/projects'),
  getProject: (id: string) => request<Project>(`/api/v1/projects/${id}`),
  createProject: (body: Record<string, unknown>) =>
    request<Project>('/api/v1/projects', { method: 'POST', body: JSON.stringify(body) }),
  updateProject: (id: string, project: Project) =>
    request<Project>(`/api/v1/projects/${id}`, { method: 'PUT', body: JSON.stringify(project) }),
  duplicateProject: (id: string) =>
    request<Project>(`/api/v1/projects/${id}/duplicate`, { method: 'POST', body: '{}' }),
  deleteProject: (id: string) =>
    request<void>(`/api/v1/projects/${id}?confirm=true`, { method: 'DELETE' }),
  renameProject: (id: string, name: string) =>
    request<Project>(`/api/v1/projects/${id}/rename`, { method: 'POST', body: JSON.stringify({ name }) }),
  uploadImage: async (projectId: string, challengeId: string, file: File) => {
    const form = new FormData()
    form.append('file', file)
    return request<Project>(`/api/v1/projects/${projectId}/challenges/${challengeId}/image`, {
      method: 'POST',
      body: form,
    })
  },
  processGrid: (projectId: string, challengeId: string, width: number, height: number, maxColors: number) =>
    request<Project>(`/api/v1/projects/${projectId}/challenges/${challengeId}/process`, {
      method: 'POST',
      body: JSON.stringify({ width, height, maxColors }),
    }),
  updatePixel: (projectId: string, challengeId: string, row: number, col: number, colorId: string) =>
    request<Project>(`/api/v1/projects/${projectId}/challenges/${challengeId}/pixels`, {
      method: 'PUT',
      body: JSON.stringify({ row, col, colorId }),
    }),
  addChallenge: (projectId: string, name?: string) =>
    request(`/api/v1/projects/${projectId}/challenges`, { method: 'POST', body: JSON.stringify({ name }) }),
  removeChallenge: (projectId: string, challengeId: string) =>
    request<void>(`/api/v1/projects/${projectId}/challenges/${challengeId}`, { method: 'DELETE' }),
  duplicateChallenge: (projectId: string, challengeId: string) =>
    request(`/api/v1/projects/${projectId}/challenges/${challengeId}/duplicate`, { method: 'POST', body: '{}' }),
  reorderChallenges: (projectId: string, challengeIds: string[]) =>
    request<Project>(`/api/v1/projects/${projectId}/challenges/order`, {
      method: 'PUT',
      body: JSON.stringify(challengeIds),
    }),
  timeline: (projectId: string, language: string) =>
    request<Timeline>(`/api/v1/projects/${projectId}/timeline?language=${encodeURIComponent(language)}`),
  listProfiles: () => request<ChannelProfile[]>('/api/v1/profiles'),
  listPresets: () => request<VideoPreset[]>('/api/v1/presets'),
  listLanguages: () => request<string[]>('/api/v1/languages'),
  languageDefaults: () => request<Record<string, Record<string, string>>>('/api/v1/languages/defaults'),
  listSounds: () => request<string[]>('/api/v1/audio/sounds'),
  listSamples: () => request<string[]>('/api/v1/samples'),
  startRender: (projectId: string, languages: string[]) =>
    request<RenderJob>('/api/v1/renders', {
      method: 'POST',
      body: JSON.stringify({ projectId, languages }),
    }),
  getRender: (id: string) => request<RenderJob>(`/api/v1/renders/${id}`),
  cancelRender: (id: string) => request<RenderJob>(`/api/v1/renders/${id}/cancel`, { method: 'POST', body: '{}' }),
  listRenders: () => request<RenderJob[]>('/api/v1/renders'),
}

export function soundPreviewUrl(type: string, pitch = 1, volume = 0.7) {
  return `/api/v1/audio/sounds/${type}/preview?pitch=${pitch}&volume=${volume}`
}

export function sampleUrl(name: string) {
  return `/api/v1/samples/${name}`
}

export function renderVideoUrl(jobId: string) {
  return `/api/v1/renders/${jobId}/video`
}

export function renderThumbUrl(jobId: string) {
  return `/api/v1/renders/${jobId}/thumbnail`
}

export function renderMetaUrl(jobId: string) {
  return `/api/v1/renders/${jobId}/metadata`
}
