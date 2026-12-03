import { PlatformBadge } from './logos.jsx'
import { PLATFORMS } from './platforms.js'

// 할인 기록을 앱별로 본다. value가 null이면 전체. 앱은 글자 대신 로고로 보인다(2026-11-19 사용자).
// showAll=false면 '전체' 버튼 없이 앱 칩만(내 브랜드 v2, 2026-12-03 사용자). has에 없는 앱은 기록이 없어 흐리게(data-empty) 보인다.
export default function HistoryPlatformChips({ value, onChange, className, chipClassName, showAll = true, has }) {
  return (
    <div className={className} role="group" aria-label="앱">
      {showAll && <button type="button" className={chipClassName} aria-pressed={value === null} onClick={() => onChange(null)}>전체</button>}
      {PLATFORMS.map(({ key }) => (
        <span key={key} data-k={key} data-empty={has && !has.has(key) ? '' : undefined} style={{ display: 'contents' }}>
          <PlatformBadge platformKey={key} active={value === key || (!showAll && value === null && has?.has(key))} onClick={() => onChange(key)} />
        </span>
      ))}
    </div>
  )
}
