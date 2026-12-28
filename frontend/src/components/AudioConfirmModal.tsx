import { AlertTriangle, Sparkles, X } from 'lucide-react'
import type { AudioReadinessReport } from '../types/models'

interface Props {
  report: AudioReadinessReport
  busy: boolean
  onConfirm: () => void
  onCancel: () => void
}

export function AudioConfirmModal({ report, busy, onConfirm, onCancel }: Props) {
  const assets = [...report.missingAssets, ...report.outdatedAssets]
  return (
    <div
      className="fixed inset-0 z-50 flex items-center justify-center bg-slate-950/80 p-4 backdrop-blur-sm"
      role="dialog"
      aria-modal="true"
      aria-label="Confirm ElevenLabs Audio Generation"
    >
      <div className="panel w-full max-w-lg rounded-2xl p-5 shadow-2xl">
        <div className="flex items-start justify-between gap-3">
          <div className="flex items-center gap-2.5">
            <div className="flex h-9 w-9 items-center justify-center rounded-xl bg-amber-500/15 text-amber-300">
              <AlertTriangle className="h-5 w-5" />
            </div>
            <div>
              <h3 className="text-base font-bold text-slate-100">Confirm ElevenLabs Audio Generation</h3>
              <p className="text-xs text-slate-400">
                Missing or outdated audio assets will be generated before rendering starts.
              </p>
            </div>
          </div>
          <button type="button" className="btn btn-secondary px-2 py-1" onClick={onCancel} disabled={busy}>
            <X className="h-4 w-4" />
          </button>
        </div>

        <div className="mt-4 grid grid-cols-3 gap-2 text-center">
          <div className="rounded-xl border border-slate-800 bg-slate-900/70 p-2.5">
            <div className="text-xs text-slate-400">API Requests</div>
            <div className="text-lg font-bold text-sky-300">{report.estimatedApiRequests}</div>
          </div>
          <div className="rounded-xl border border-slate-800 bg-slate-900/70 p-2.5">
            <div className="text-xs text-slate-400">Characters</div>
            <div className="text-lg font-bold text-emerald-300">{report.estimatedCharacters}</div>
          </div>
          <div className="rounded-xl border border-slate-800 bg-slate-900/70 p-2.5">
            <div className="text-xs text-slate-400">Reused Local</div>
            <div className="text-lg font-bold text-slate-200">{report.existingCount}</div>
          </div>
        </div>

        {report.costEstimateNote && (
          <p className="mt-3 rounded-lg border border-slate-800 bg-slate-900/60 px-3 py-2 text-xs text-slate-300">
            {report.costEstimateNote}
          </p>
        )}

        {!report.apiKeyConfigured && (
          <p className="mt-3 rounded-lg border border-rose-500/40 bg-rose-950/50 px-3 py-2 text-xs text-rose-200">
            <code>ELEVENLABS_API_KEY</code> is not configured on the backend. Set the environment variable
            before generating paid audio assets, or run with existing local audio only.
          </p>
        )}

        {assets.length > 0 && (
          <div className="mt-3 max-h-40 overflow-y-auto rounded-lg border border-slate-800 bg-slate-950/70 p-2.5">
            <div className="mb-1.5 text-[11px] font-bold uppercase tracking-wider text-slate-400">
              Assets to generate ({assets.length})
            </div>
            <ul className="space-y-1 text-xs text-slate-300">
              {assets.slice(0, 20).map((a) => (
                <li key={a.relativePath} className="flex items-center justify-between gap-2">
                  <span className="truncate font-mono text-[11px]">{a.relativePath}</span>
                  <span className="shrink-0 rounded bg-amber-500/15 px-1.5 py-0.5 text-[10px] font-semibold text-amber-300">
                    {a.status}
                  </span>
                </li>
              ))}
              {assets.length > 20 && (
                <li className="text-slate-500">… and {assets.length - 20} more</li>
              )}
            </ul>
          </div>
        )}

        <div className="mt-5 flex justify-end gap-2">
          <button type="button" className="btn btn-secondary text-sm" onClick={onCancel} disabled={busy}>
            Cancel
          </button>
          <button
            type="button"
            className="btn btn-primary text-sm"
            onClick={onConfirm}
            disabled={busy || !report.apiKeyConfigured}
          >
            <Sparkles className="h-4 w-4" />
            {busy ? 'Generating…' : 'Confirm & Run Batch'}
          </button>
        </div>
      </div>
    </div>
  )
}
