// 후원 측정(#81) 준비: 부하 회원 2,000명과 재현 회원 3명을 공개 가입 API로 만든다. 한 번만 돌린다(다시 돌려도 된다 — 이미 있으면 409).
//   $P --profile perf run --rm -e PERF_PASSWORD k6 run --include-system-env-vars /perf/donation-prepare.js   (PERF_PASSWORD는 .env에서)
import { NGINX, MEMBERS, PASSWORD, memberEmail, memberNickname, memberIp, reproEmail, params, inBatches } from './donation-common.js'

export const options = { setupTimeout: '10m', iterations: 1, vus: 1 }

const signUp = (email, nickname, ip) => ({
  method: 'POST',
  url: `${NGINX}/api/members`,
  body: JSON.stringify({ email, password: PASSWORD, nickname }),
  params: params({ ip }),
})

export default function () {
  const requests = []
  for (let i = 0; i < MEMBERS; i++) requests.push(signUp(memberEmail(i), memberNickname(i), memberIp(i)))
  for (let n = 1; n <= 3; n++) requests.push(signUp(reproEmail(n), `repro${n}`, memberIp(MEMBERS + n)))
  const responses = inBatches(requests, 20, [201, 409], '가입')
  console.log(`가입 ${responses.filter((r) => r.status === 201).length}명, 이미 있음 ${responses.filter((r) => r.status === 409).length}명`)
}
