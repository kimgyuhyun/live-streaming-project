// 올린 이미지의 주소(#177). nginx가 볼륨의 파일을 내준다. 개발 서버(Vite)에는 이 주소가 없어 기본 그림이 보인다
export function channelImageUrl(name: string): string {
  return `/images/${name}.jpg`
}
