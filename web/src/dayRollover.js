import { useEffect } from 'react'
import { seoulDate } from './seoulDate.js'

// 열어 둔 탭이 자정을 넘기면 어제 받은 목록이 끝난 할인을 계속 보인다(만료는 API가 요청 때만 거른다, #547).
// 탭이 다시 보일 때 서울 날짜가 마지막으로 받은 날과 다르면 load를 한 번 부르고, 성공했을 때만 apply한다.
// 실패하면 지금 화면과 loadedDay를 그대로 둬 다음에 보일 때 다시 시도한다. 진행 중에는 다시 부르지 않는다.
// sinceMs: 목록을 받은 시각(SSR이 그린 시각). 없으면 지금.
export function createDayRollover({ load, apply, sinceMs, today = seoulDate }) {
  let loadedDay = seoulDate(sinceMs > 0 ? new Date(sinceMs) : undefined)
  let busy = false
  return {
    // 목록을 성공해 받은 날을 적는다(다시 시도 경로도 여기로).
    mark: (day = today()) => { loadedDay = day },
    async onVisible() {
      const day = today()
      if (busy || day === loadedDay) return
      busy = true
      try {
        apply(await load())
        loadedDay = day
      } catch { /* 받기 실패: 지금 목록을 둔다 */ } finally {
        busy = false
      }
    },
  }
}

export function useDayRollover(rollover) {
  useEffect(() => {
    const onChange = () => { if (document.visibilityState === 'visible') rollover.onVisible() }
    document.addEventListener('visibilitychange', onChange)
    return () => document.removeEventListener('visibilitychange', onChange)
  }, [rollover])
}
