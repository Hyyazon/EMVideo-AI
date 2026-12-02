import type { LocalDateTimeString } from './common'

export enum MediaStatus {
  UPLOADING = 0,
  AVAILABLE = 1,
  FAILED = 2,
  DELETING = 3,
}

export interface MediaPageQuery {
  pageNum?: number
  pageSize?: number
}

export interface MediaVO {
  id: number
  mediaName: string
  fileSize: number
  contentType: string
  durationMs: number | null
  status: MediaStatus
  createTime: LocalDateTimeString
}

export interface MediaPlayVO {
  url: string
  expirySeconds: number
}
