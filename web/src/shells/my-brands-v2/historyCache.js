import { fetchHistory } from '../../api.js'

// 받은 이력은 이 브라우저 탭 안에서 브랜드별로 들고 있다. 카드를 누르는 순간 미리 받아 두면 탭을 열 때 바로 그린다.
// 실패(null)는 들고 있지 않아 다음에 다시 받는다.
// 이 파일은 recharts와 React를 부르지 않는다. 홈 카드(V2Card)가 이 파일만 부르게 해 그래프 조각이 첫 화면에 안 딸려 오게 한다(#543).
const historyCache = new Map()
export function prefetchHistory(brand, range = '1m') {
  const api = range === '2w' ? '1m' : range
  const key = `${brand}|${api}`
  if (!historyCache.has(key)) {
    historyCache.set(key, fetchHistory(brand, api).then((d) => { if (d == null) historyCache.delete(key); return d }))
  }
  return historyCache.get(key)
}
