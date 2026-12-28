// 3800 → "3.8천회", 9000 → "9천회", 12400 → "1.2만회", 640 → "640회"
export function formatCount(n: number): string {
  const short = (value: number, unit: string) => `${Number(value.toFixed(1))}${unit}회`
  if (n >= 10000) return short(n / 10000, '만')
  if (n >= 1000) return short(n / 1000, '천')
  return `${n}회`
}

// 6070 → "01:41:10", 1830 → "30:30"
export function formatDuration(seconds: number): string {
  const h = Math.floor(seconds / 3600)
  const m = Math.floor((seconds % 3600) / 60)
  const s = seconds % 60
  const pad = (v: number) => String(v).padStart(2, '0')
  return h > 0 ? `${pad(h)}:${pad(m)}:${pad(s)}` : `${pad(m)}:${pad(s)}`
}

// "2026-11-24" → "11.24"
export function formatDate(isoDate: string): string {
  const [, month, day] = isoDate.split('-')
  return `${month}.${day}`
}

// "2026-11-24" → "2026.11.24"
export function formatPublished(isoDate: string): string {
  return isoDate.replaceAll('-', '.')
}
