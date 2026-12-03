import type { LocalDateTimeString } from '@/types/common'

export function formatDuration(durationMs: number | null): string {
  if (durationMs === null) {
    return '—'
  }
  const seconds = Math.floor(durationMs / 1000)
  const minutes = String(Math.floor(seconds / 60)).padStart(2, '0')
  return `${minutes}:${String(seconds % 60).padStart(2, '0')}`
}

export function formatUploadTime(value: LocalDateTimeString): string {
  return value.replace('T', ' ').slice(0, 16)
}
