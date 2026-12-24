import { reportError } from './telemetry.js'

// 배포로 지워진 옛 조각을 부르면 새 index.html을 받는 길은 새로고침뿐이다. 1분에 한 번만 한다(무한 새로고침 방지).
// 그래프 조각은 자체 안내("다시 시도")가 있어 받는 동안은 새로고침하지 않는다(#568).
let suppressed = 0

export function withoutReload(load) {
  suppressed++
  const done = () => { suppressed-- }
  const p = load()
  Promise.resolve(p).then(done, done)
  return p
}

export const reloadSuppressed = () => suppressed > 0

// 새로고침했으면 true. 새로고침 전에 client_error를 한 건 남긴다(track은 sendBeacon/keepalive라 새로고침을 견딘다).
export function reloadOnce(kind, error, report = reportError) {
  let last = 0
  try { last = Number(sessionStorage.getItem('dk_chunk_reload')) || 0 } catch { /* 저장소 막힘 */ }
  if (Date.now() - last < 60_000) return false
  try { sessionStorage.setItem('dk_chunk_reload', String(Date.now())) } catch { return false }
  report(kind, error)
  window.location.reload()
  return true
}

// vite:preloadError 처리기. 그래프 조각을 받는 중이면 건드리지 않아 오류가 그래프 칸 경계로 간다.
export function onPreloadError(event, report) {
  if (reloadSuppressed()) return
  if (reloadOnce('chunk_reload', event.payload, report)) event.preventDefault()
}
