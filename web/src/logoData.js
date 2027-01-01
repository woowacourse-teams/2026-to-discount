// 브랜드 로고 묶음(virtual:logo-data)을 한 번 받아 모든 로고가 나눠 쓴다(ADR-005).
//
// 묶음은 압축해도 1MB라 앱 번들에 넣지 않는다. main.jsx가 앱을 띄우면서 따로 받기 시작한다.
// 첫 화면에 보이는 몇 장은 서버가 HTML에 미리 넣는다(firstLogos.js).
// 묶음을 못 받으면 예전처럼 로고마다 파일을 받는다.
import { withoutReload } from './chunkReload.js'
import { importRetry } from './lazyRetry.js'
import { brandLogoSrc, logoFileName } from './logoSrc.js'

// src가 없는 img는 alt 글자를 그린다. 묶음을 기다리는 동안 이름이 비치지 않게 투명한 1px을 둔다.
export const BLANK = 'data:image/gif;base64,R0lGODlhAQABAAAAACH5BAEKAAEALAAAAAABAAEAAAICTAEAOw=='

let state = { ready: false, data: {} }
const listeners = new Set()
let markReady
const ready = new Promise((done) => { markReady = done })

export const getLogoData = () => state
export function subscribeLogoData(listener) {
  listeners.add(listener)
  return () => listeners.delete(listener)
}

export async function startLogoData(load) {
  // 로고 때문에 화면을 새로고침하지 않는다(vite:preloadError 처리기, chunkReload.js).
  const data = await withoutReload(() => importRetry(load)).then((m) => m.default, () => ({}))
  state = { ready: true, data }
  for (const listener of listeners) listener()
  markReady()
}

// 지금 그릴 주소. 로고가 없는 브랜드는 null이다.
export function inlineLogoSrc(name, { ready: done, data } = state) {
  const file = brandLogoSrc(name)
  if (!file) return null
  return done ? data[logoFileName(name)] ?? file : BLANK
}

// 배너 색을 뽑을 때처럼 진짜 그림이 있어야 하는 자리에서 쓴다.
export const whenLogoSrc = (name) => ready.then(() => inlineLogoSrc(name))
