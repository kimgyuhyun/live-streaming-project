import { readFileSync } from 'node:fs'
import { createServer } from 'node:http'

let profile

function loadProfile() {
  const channels = readFileSync('/tmp/viewer-channels', 'utf8').trim().split(/\r?\n/)
  if (channels.length !== 1_000 || new Set(channels).size !== 1_000 || channels.some(id => !/^\d+$/.test(id))) {
    throw new Error('expected 1,000 distinct Oracle channel IDs')
  }

  const paths = channels.map(id => ({ name: `live/${id}`, available: true }))
  const sessions = paths.flatMap(({ name }, channel) => Array.from({ length: 10 }, (_, offset) => ({
    path: name,
    remoteAddr: `[2001:db8::${(channel * 10 + offset + 1).toString(16)}]:30000`,
  })))
  return { paths: JSON.stringify({ itemCount: paths.length, pageCount: 1, items: paths }), sessions, pagesBySize: new Map() }
}

// 요청한 크기(없으면 MediaMTX 기본값 100개)로 나눈 세션 목록. 같은 크기는 한 번만 만든다
function sessionPages({ sessions, pagesBySize }, size) {
  if (!pagesBySize.has(size)) {
    const pageCount = Math.ceil(sessions.length / size)
    pagesBySize.set(size, Array.from({ length: pageCount }, (_, page) => JSON.stringify({
      itemCount: sessions.length,
      pageCount,
      items: sessions.slice(page * size, (page + 1) * size),
    })))
  }
  return pagesBySize.get(size)
}

createServer((request, response) => {
  // 정합화는 첫 페이지만 읽는다. 준비 전에는 빈 목록으로 응답하지 않는다.
  const url = new URL(request.url, 'http://mediamtx')
  if (request.method !== 'GET' || !['/v3/paths/list', '/v3/hlssessions/list'].includes(url.pathname)) {
    response.writeHead(404).end()
    return
  }

  try {
    profile ??= loadProfile()
  } catch {
    response.writeHead(503).end()
    return
  }

  const size = Number(url.searchParams.get('itemsPerPage') ?? 100)
  const body = url.pathname === '/v3/paths/list'
    ? profile.paths
    : sessionPages(profile, size)[url.searchParams.get('page') ?? '0']
  if (typeof body !== 'string') {
    response.writeHead(400).end()
    return
  }
  response.writeHead(200, { 'Content-Type': 'application/json' }).end(body)
}).listen(9997, '0.0.0.0')
