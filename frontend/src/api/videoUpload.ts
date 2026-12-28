import { api } from './client.ts'

export interface UploadRequest {
  title: string
  categoryId?: number
  tags?: string[]
  sizeBytes: number
  replacePrevious?: boolean
}

export interface UploadTicket {
  videoId: number
  uploadUrl: string
  headers: Record<string, string>
  expiresAt: string
}

export function startUpload(request: UploadRequest): Promise<UploadTicket> {
  return api('/studio/videos/uploads', { method: 'POST', body: JSON.stringify(request) })
}

const transfers = new WeakMap<UploadTicket, XMLHttpRequest>()

export function putVideo(ticket: UploadTicket, file: File, onProgress: (percent: number) => void): Promise<void> {
  const xhr = new XMLHttpRequest()
  return new Promise<void>((resolve, reject) => {
    xhr.open('PUT', ticket.uploadUrl)
    for (const [name, value] of Object.entries(ticket.headers)) xhr.setRequestHeader(name, value)
    xhr.upload.onprogress = event => {
      if (event.lengthComputable) onProgress(Math.floor(event.loaded / event.total * 100))
    }
    xhr.onload = () => {
      if (xhr.status >= 200 && xhr.status < 300) resolve()
      else reject(new Error('업로드 실패'))
    }
    xhr.onerror = xhr.onabort = () => reject(new Error('업로드 중단'))
    transfers.set(ticket, xhr)
    xhr.send(file)
  }).finally(() => transfers.delete(ticket))
}

export function cancelUpload(ticket: UploadTicket): Promise<void> {
  transfers.get(ticket)?.abort()
  return api(`/studio/videos/${ticket.videoId}`, { method: 'DELETE', keepalive: true })
}

export function completeUpload(id: number): Promise<void> {
  return api(`/studio/videos/${id}/complete`, { method: 'POST' })
}
