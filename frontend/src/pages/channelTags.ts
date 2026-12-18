export function isValidChannelTag(tag: string): boolean {
  return tag.length >= 1 && tag.length <= 15 && !/[^가-힣A-Za-z0-9]/.test(tag)
}
