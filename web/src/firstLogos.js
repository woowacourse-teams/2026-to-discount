// 서버가 그린 홈 HTML에서 앞의 로고 몇 장만 글자(data URI)로 바꾼다(ADR-005).
//
// 360px 첫 화면에 보이는 로고는 인기 띠 다섯 장과 첫 카드 두세 장이다. 이 몫은 JS와 로고 묶음을 기다리지 않는다.
// 나머지는 주소를 지운다. 그대로 두면 브라우저가 묶음을 받기 전에 파일을 하나씩 부른다.
import { BLANK } from './logoData.js'

export const FIRST_LOGOS = 8

export function inlineFirstLogos(html, data, limit = FIRST_LOGOS) {
  const used = new Set()
  return html.replace(/src="\/logos\/webp\/([^"]+)\.[0-9a-f]{8}\.webp"/g, (_all, encoded) => {
    const name = decodeURIComponent(encoded)
    if (!used.has(name) && used.size < limit) used.add(name)
    return `src="${used.has(name) ? data[name] ?? BLANK : BLANK}"`
  })
}
