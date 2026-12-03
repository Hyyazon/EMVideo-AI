import { ApiError } from '@/api/http'
import { getMedia } from '@/api/media'
import { MediaStatus } from '@/types/media'
import type { MediaVO } from '@/types/media'

export type MediaDeletionResult =
  | { kind: 'deleted' | 'missing' | 'deleting' | 'unverified'; message: string }
  | { kind: 'present'; media: MediaVO; message: string }

export const mediaMissingMessage = '视频已不存在或当前账号无法访问。'
export const mediaDeletingMessage = '视频已进入删除流程，后台将继续清理。'

export function canDeleteMedia(status: MediaStatus): boolean {
  return status === MediaStatus.AVAILABLE || status === MediaStatus.FAILED
}

export async function verifyMediaDeletion(id: number): Promise<MediaDeletionResult> {
  try {
    const media = await getMedia(id)
    if (media.status === MediaStatus.DELETING) {
      return { kind: 'deleting', message: mediaDeletingMessage }
    }
    return { kind: 'present', media, message: '已重新查询，视频仍可访问。请核对当前状态后再决定是否删除。' }
  } catch (error) {
    if (!(error instanceof ApiError)) {
      throw error
    }
    if (error.code === 1006 || error.status === 404) {
      return { kind: 'missing', message: mediaMissingMessage }
    }
    if (error.code === 2001) {
      return { kind: 'deleting', message: mediaDeletingMessage }
    }
    return { kind: 'unverified', message: '暂时无法确认删除结果，请重新查询视频状态。' }
  }
}
