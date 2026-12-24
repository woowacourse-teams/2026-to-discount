// 할인 기록 탭의 받는 중, 실패, 기록 부족 자리. 차트와 같은 높이(.v2-hist__chart)를 차지해 상태가 바뀌어도 아래가 안 움직인다.
// 판정은 문구가 아니라 data-state(loading, error, empty)로 한다. 문구는 후보다: 프리뷰 승인 뒤 확정한다(#547, COPY-STYLE 3절).
export const NOTICE_TEXT = { loading: '불러오는 중', error: '기록 못 불러옴', empty: '할인 기록 없음', retry: '다시 시도' }

export default function HistoryNotice({ state, onRetry }) {
  return (
    <div className="v2-hist__chart v2-hist__notice" data-state={state} role={state === 'error' ? 'alert' : 'status'}>
      <p>{NOTICE_TEXT[state]}</p>
      {state === 'error' && <button type="button" className="v2-hist__retry" onClick={onRetry}>{NOTICE_TEXT.retry}</button>}
    </div>
  )
}
