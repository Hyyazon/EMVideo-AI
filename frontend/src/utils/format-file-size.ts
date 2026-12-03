export function formatFileSize(bytes: number): string {
  const kibibyte = 1024
  const mebibyte = kibibyte * kibibyte
  if (bytes >= mebibyte) {
    return `${(bytes / mebibyte).toFixed(1)} MiB`
  }
  if (bytes >= kibibyte) {
    return `${(bytes / kibibyte).toFixed(1)} KiB`
  }
  return `${bytes} B`
}
