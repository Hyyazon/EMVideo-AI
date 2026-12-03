import type { AxiosProgressEvent } from 'axios'
import type { PageResult } from '@/types/common'
import type { MediaPageQuery, MediaPlayVO, MediaVO } from '@/types/media'
import { authenticatedClient, requestData, requestVoid } from './http'

export function uploadMedia(
  file: File,
  onUploadProgress?: (event: AxiosProgressEvent) => void,
): Promise<MediaVO> {
  const data = new FormData()
  data.append('file', file)
  return requestData<MediaVO>(authenticatedClient, {
    method: 'POST',
    url: '/media',
    data,
    timeout: 300_000,
    onUploadProgress,
  })
}

export function getMediaPage(params: MediaPageQuery): Promise<PageResult<MediaVO>> {
  return requestData<PageResult<MediaVO>>(authenticatedClient, { method: 'GET', url: '/media', params })
}

export function getMedia(id: number): Promise<MediaVO> {
  return requestData<MediaVO>(authenticatedClient, { method: 'GET', url: `/media/${id}` })
}

export function getMediaPlayUrl(id: number): Promise<MediaPlayVO> {
  return requestData<MediaPlayVO>(authenticatedClient, { method: 'GET', url: `/media/${id}/play-url` })
}

export function deleteMedia(id: number): Promise<void> {
  return requestVoid(authenticatedClient, { method: 'DELETE', url: `/media/${id}` })
}
