export function isValidChannelLink(url: string): boolean {
  return url.length <= 300 && /^https?:\/\/(?=[^/?#])[!-~]+$/.test(url)
}
