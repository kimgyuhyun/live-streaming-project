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

export function startUpload(_request: UploadRequest): Promise<UploadTicket> {
  throw new Error('not implemented')
}

export function putVideo(_ticket: UploadTicket, _file: File, _onProgress: (percent: number) => void): Promise<void> {
  throw new Error('not implemented')
}

export function completeUpload(_id: number): Promise<void> {
  throw new Error('not implemented')
}
