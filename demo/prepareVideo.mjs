import { execFileSync } from 'node:child_process'

async function check(response) {
  if (response.ok) return response
  const code = await response.json().then(error => error.code, () => '')
  throw new Error(`데모 동영상 준비 실패: HTTP ${response.status} ${code}`)
}

export async function prepareVideo(cookie, categoryId, call) {
  const title = '데모 동영상'
  for (let offset = 0; ; offset += 20) {
    const response = await check(await call('GET', `/studio/videos?offset=${offset}`, { cookie }))
    const page = await response.json()
    if (page.items.some(video => video.kind === 'UPLOAD' && video.title === title && video.status !== 'FAILED')) return
    if (!page.hasMore) break
  }
  const body = execFileSync('ffmpeg', [
    '-loglevel', 'error', '-f', 'lavfi', '-i', 'testsrc2=size=640x360:rate=15',
    '-t', '5', '-c:v', 'libx264', '-pix_fmt', 'yuv420p', '-movflags', 'frag_keyframe+empty_moov',
    '-f', 'mp4', 'pipe:1',
  ])
  const response = await check(await call('POST', '/studio/videos/uploads', {
    cookie, body: { title, categoryId, sizeBytes: body.length },
  }))
  const ticket = await response.json()
  try {
    const uploaded = await fetch(ticket.uploadUrl, { method: 'PUT', headers: ticket.headers, body })
    if (!uploaded.ok) throw new Error(`데모 동영상 전송 실패: HTTP ${uploaded.status}`)
    await check(await call('POST', `/studio/videos/${ticket.videoId}/complete`, { cookie }))
  } catch (error) {
    await call('DELETE', `/studio/videos/${ticket.videoId}`, { cookie })
    throw error
  }
}
