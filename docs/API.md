# API overview (`/api/v1`)

## Projects

- `POST /projects` — create
- `GET /projects` — list
- `GET /projects/{id}` — details
- `PUT /projects/{id}` — update
- `POST /projects/{id}/duplicate`
- `DELETE /projects/{id}?confirm=true`
- `POST /projects/{id}/challenges/{challengeId}/image` — multipart upload
- `POST /projects/{id}/challenges/{challengeId}/process`
- `PUT /projects/{id}/challenges/{challengeId}/pixels`
- `GET /projects/{id}/timeline?language=`
- `GET /projects/{id}/export` — ZIP
- `POST /projects/import` — ZIP

- `GET /projects/{id}/challenges/{challengeId}/original` — original artwork cropped to the grid content box (PNG), used by the final-reveal preview
- `GET /projects/{id}/soundtrack` — the local soundtrack WAV configured for the project (only files inside the trusted resource root)

## Profiles / presets / languages / audio / samples

- `/profiles`, `/presets`, `/languages`, `/audio/sounds`, `/samples`

## Rendering

- `POST /renders` `{ projectId, languages }`
- `GET /renders/{id}`
- `GET /renders/{id}/events` — SSE
- `POST /renders/{id}/cancel`
- `POST /renders/{id}/retry`
- `GET /renders/{id}/video|thumbnail|metadata`
