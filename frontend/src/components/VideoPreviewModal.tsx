import { X } from 'lucide-react'
import { useEffect } from 'react'

interface Props {
  title: string
  subtitle?: string
  videoUrl: string
  onClose: () => void
}

export function VideoPreviewModal({ title, subtitle, videoUrl, onClose }: Props) {
  useEffect(() => {
    const onKey = (e: KeyboardEvent) => {
      if (e.key === 'Escape') onClose()
    }
    window.addEventListener('keydown', onKey)
    return () => window.removeEventListener('keydown', onKey)
  }, [onClose])

  return (
    <div
      className="fixed inset-0 z-50 flex items-center justify-center bg-slate-950/80 p-4 backdrop-blur-sm"
      role="dialog"
      aria-modal="true"
      aria-label={`Preview ${title}`}
      onClick={onClose}
    >
      <div
        className="panel flex max-h-[92vh] w-full max-w-md flex-col overflow-hidden rounded-2xl shadow-2xl"
        onClick={(e) => e.stopPropagation()}
      >
        <div className="flex items-center justify-between border-b border-slate-800 px-4 py-3">
          <div className="min-w-0">
            <h3 className="truncate text-sm font-bold text-slate-100">{title}</h3>
            {subtitle && <p className="truncate text-xs text-slate-400">{subtitle}</p>}
          </div>
          <button
            type="button"
            className="btn btn-secondary px-2 py-1.5"
            onClick={onClose}
            aria-label="Close preview"
          >
            <X className="h-4 w-4" />
          </button>
        </div>

        <div className="flex flex-1 items-center justify-center bg-black p-2">
          <video
            src={videoUrl}
            controls
            autoPlay
            playsInline
            className="max-h-[76vh] w-auto rounded-lg"
          />
        </div>
      </div>
    </div>
  )
}
