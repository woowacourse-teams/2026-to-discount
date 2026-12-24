import { useEffect, useLayoutEffect, useRef, useState } from 'react'
import { createPortal } from 'react-dom'
import { PMF_OPTIONS, PMF_QUESTION, followUpFor } from './pmfSurvey.js'

let openDialogs = 0
let originalScroll

function Dialog({ children, label, onClose, busy = false, className = '', inactive = false }) {
  const ref = useRef(null)
  const contentRef = useRef(null)
  const latest = useRef(onClose)
  latest.current = onClose
  useEffect(() => {
    const style = document.body.style
    if (openDialogs++ === 0) {
      originalScroll = { overflow: style.overflow, paddingRight: style.paddingRight }
      const bar = window.innerWidth - document.documentElement.clientWidth
      style.overflow = 'hidden'
      if (bar > 0) style.paddingRight = `${bar}px`
      document.body.classList.add('has-pmf-modal')
    }
    return () => {
      if (--openDialogs === 0) {
        document.body.classList.remove('has-pmf-modal')
        style.overflow = originalScroll.overflow
        style.paddingRight = originalScroll.paddingRight
      }
    }
  }, [])
  useEffect(() => {
    if (inactive) return
    const previous = document.activeElement
    ref.current?.focus()
    return () => { if (previous?.isConnected) previous.focus() }
  }, [inactive])
  useLayoutEffect(() => {
    const node = ref.current
    const content = contentRef.current
    function resize() {
      const style = getComputedStyle(node)
      const frame = parseFloat(style.paddingTop) + parseFloat(style.paddingBottom)
        + parseFloat(style.borderTopWidth) + parseFloat(style.borderBottomWidth)
      node.style.height = `${content.offsetHeight + frame}px`
    }
    resize()
    const observer = new ResizeObserver(resize)
    observer.observe(content)
    return () => observer.disconnect()
  }, [])
  useLayoutEffect(() => {
    const node = ref.current
    function fit() {
      const viewport = window.visualViewport
      const height = viewport?.height || window.innerHeight
      const width = viewport?.width || window.innerWidth
      // 가장 긴 문항 기준 배율을 공유해 문항 전환 때 가로폭이 변하지 않게 한다.
      const form = node.querySelector('.pmf-form')
      let fitHeight = node.offsetHeight
      if (form) {
        const optionCount = form.querySelectorAll('.pmf-option').length
        const missingRows = Number(form.dataset.maxOptions) - optionCount
        const otherSpace = form.classList.contains('pmf-form--other') ? 0 : 88
        const style = getComputedStyle(node)
        const frame = parseFloat(style.paddingTop) + parseFloat(style.paddingBottom)
          + parseFloat(style.borderTopWidth) + parseFloat(style.borderBottomWidth)
        fitHeight = contentRef.current.offsetHeight + frame + missingRows * 50 + otherSpace
      }
      const scale = Math.min(1, Math.max(1, height - 76) / fitHeight, Math.max(1, width - 32) / node.offsetWidth)
      node.style.setProperty('--pmf-scale', String(scale))
    }
    fit()
    const observer = new ResizeObserver(fit)
    observer.observe(node)
    window.addEventListener('resize', fit)
    window.visualViewport?.addEventListener('resize', fit)
    return () => { observer.disconnect(); window.removeEventListener('resize', fit); window.visualViewport?.removeEventListener('resize', fit) }
  }, [])
  return createPortal(<div className={`pmf-scrim${inactive ? ' pmf-scrim--inactive' : ''}`} aria-hidden={inactive || undefined}
    onClick={e => { if (e.target === e.currentTarget && !busy && !inactive) latest.current() }}>
    <section ref={ref} className={`pmf-modal ${className}`} role="dialog" aria-modal={inactive ? undefined : true}
      inert={inactive ? '' : undefined} aria-labelledby={label} tabIndex={-1}
      onKeyDown={e => {
        if (inactive) return
        if (e.key === 'Escape') { e.preventDefault(); e.stopPropagation(); if (!busy) latest.current() }
        if (e.key === 'Tab') {
          const items = [...ref.current.querySelectorAll('button:not(:disabled), input:not(:disabled), textarea:not(:disabled)')]
          const first = items[0], last = items.at(-1)
          if (!first) { e.preventDefault(); return }
          if (e.shiftKey && (document.activeElement === first || document.activeElement === ref.current)) { e.preventDefault(); last.focus() }
          else if (!e.shiftKey && (document.activeElement === last || document.activeElement === ref.current)) { e.preventDefault(); first.focus() }
        }
      }}><div ref={contentRef} className="pmf-dialog-content">{children}</div></section>
  </div>, document.body)
}

// 닫기 확인 창. 하단 카드의 ×가 연다.
export default function CloseConfirm({ survey }) {
  const { busy, confirmClose } = survey
  return confirmClose && <Dialog label="pmf-close-title" onClose={survey.cancelClose} busy={busy} className="pmf-confirm">
    <h2 id="pmf-close-title">설문을 닫으시겠습니까?</h2>
    <p>이 설문을 닫으면 다시 표시되지 않습니다.</p>
    {survey.error && <p role="alert" className="pmf-error">{survey.error}</p>}
    <div className="pmf-confirm__actions">
      <button className="pmf-close" type="button" disabled={busy} onClick={survey.cancelClose}>계속 응답하기</button>
      <button className="pmf-submit" type="button" disabled={busy} onClick={survey.dismiss}>{busy ? '저장 중…' : '설문 닫기'}</button>
    </div>
  </Dialog>
}

export function InlineSurveyCard({ survey }) {
  const { draft, busy, complete, markViewed, isPreview } = survey
  const heading = useRef(null)
  const card = useRef(null)
  const content = useRef(null)

  useLayoutEffect(() => {
    const element = card.current
    const body = content.current
    if (!element || !body || typeof ResizeObserver !== 'function') return

    function fitContent() {
      element.style.setProperty('--pmf-inline-content-height', `${body.offsetHeight}px`)
    }

    fitContent()
    const observer = new ResizeObserver(fitContent)
    observer.observe(body)
    return () => observer.disconnect()
  }, [])

  useEffect(() => {
    if (complete || !heading.current) return
    if (isPreview) heading.current.scrollIntoView({ block: 'center' })
    const observer = new IntersectionObserver(entries => {
      if (!entries.some(entry => entry.isIntersecting && entry.intersectionRatio >= 0.5)) return
      markViewed()
      observer.disconnect()
    }, { threshold: 0.5 })
    observer.observe(heading.current)
    return () => observer.disconnect()
  }, [complete, markViewed, isPreview])

  function pick(choice) {
    if (busy) return
    markViewed()
    survey.interact('option_selected', { question: 'choice', step: 1, value: choice })
    survey.submitChoice(choice)
  }

  return <section ref={card} className="pmf-modal pmf-inline pmf-bottom-card" aria-labelledby={complete ? undefined : 'pmf-inline-title'}>
    <button className="pmf-x" type="button" aria-label="설문 닫기" disabled={busy}
      onClick={complete ? () => { if (survey.canFollowUp && !survey.followUpComplete) survey.skipFollowUp(); survey.hideComplete() } : () => survey.requestClose('dock_card')}>×</button>
    <div ref={content} className="pmf-inline__content">
      {complete ? <div key={survey.followUpComplete ? 'follow-up-complete' : 'complete'} className="pmf-inline__result">
        {survey.canFollowUp && !survey.followUpComplete
          ? <InlineFollowUp survey={survey} />
          : <p className="pmf-inline__thanks" role="status">
            {survey.followUpComplete ? '추가 의견도 보내주셔서 감사합니다!' : '소중한 의견 감사합니다!'}
          </p>}
      </div> :<div className="pmf-inline__question">
        <div className="pmf-heading" ref={heading}>
          <h2 id="pmf-inline-title">{PMF_QUESTION}</h2>
        </div>
        <div role="group" aria-labelledby="pmf-inline-title" className="pmf-options">
          {PMF_OPTIONS.map(([value, label]) => <button key={value} type="button" disabled={busy}
            className={draft.choice === value ? 'pmf-option is-selected' : 'pmf-option'} onClick={() => pick(value)}>
            {label}
          </button>)}
        </div>
        {busy && <p role="status" className="pmf-inline__saving">저장 중…</p>}
        {survey.error && !survey.confirmClose && <p role="alert" className="pmf-error">{survey.error}</p>}
      </div>}
    </div>
  </section>
}

// 첫 문항 답 바로 뒤 이유 문항 하나. 고르면 그 키만 보내고, 건너뛰면 서버 요청 없이 끝낸다.
function InlineFollowUp({ survey }) {
  const { draft, busy } = survey
  const question = followUpFor(draft.choice)
  const [other, setOther] = useState(false)
  const [text, setText] = useState('')
  const send = value => survey.submitFollowUp({ [question.id]: value, ...(value === 'other' ? { [`${question.id}_text`]: text } : {}) })
  return <div className="pmf-inline__question">
    <div className="pmf-heading"><h2 id="pmf-inline-follow-title">{question.title}</h2></div>
    <div role="group" aria-labelledby="pmf-inline-follow-title" className="pmf-options">
      {question.options.map(([value, label]) => <button key={value} type="button" disabled={busy}
        className={other && value === 'other' ? 'pmf-option is-selected' : 'pmf-option'}
        onClick={() => value === 'other' ? setOther(true) : send(value)}>{label}</button>)}
    </div>
    {other && <label className="pmf-other">직접 입력
      <textarea disabled={busy} maxLength={200} value={text} onChange={e => setText(e.target.value)} />
      <span>{text.length}/200</span>
    </label>}
    {other && <button className="pmf-submit" type="button" disabled={busy} onClick={() => send('other')}>제출하기</button>}
    {survey.error && <p role="alert" className="pmf-error">{survey.error}</p>}
    <button className="pmf-text-button" type="button" disabled={busy} onClick={survey.skipFollowUp}>건너뛰기</button>
  </div>
}
