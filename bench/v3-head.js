import { readFileSync } from 'node:fs'
const FIRST = 8 // 인기 띠 다섯과 첫 카드 셋
function inlineFirst(html) {
  const seen = new Map()
  return html.replace(/src="(\/logos\/webp\/[^"]+)"/g, (m, u) => {
    if (!seen.has(u)) { if (seen.size >= FIRST) return m; seen.set(u, 'data:image/webp;base64,' + readFileSync(new URL('../public' + decodeURIComponent(u), import.meta.url)).toString('base64')) }
    return `src="${seen.get(u)}"`
  })
}
