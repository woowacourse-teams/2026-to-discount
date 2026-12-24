import test from 'node:test'
import assert from 'node:assert/strict'
import { build } from 'esbuild'
import { fileURLToPath } from 'node:url'

// 실제 SurveyCard의 effect를 실행한다. 브라우저의 노출 판정을 모사해 문항 계측 시점을 검증한다.
const compiled = await build({
  stdin: {
    contents: "export { default as CloseConfirm, InlineSurveyCard as SurveyCard } from './SurveyCard.jsx'; export { effects } from 'react';",
    resolveDir: fileURLToPath(new URL('.', import.meta.url)), // pathname은 윈도에서 /C:/...가 되어 경로를 못 찾는다
  },
  bundle: true, write: false, format: 'esm', platform: 'node', jsx: 'automatic',
  plugins: [{
    name: 'survey-effect-harness',
    setup(build) {
      build.onResolve({ filter: /^react(?:\/jsx-runtime)?$|^react-dom$/ }, args => ({ path: args.path, namespace: 'hooks' }))
      build.onLoad({ filter: /.*/, namespace: 'hooks' }, () => ({ contents: `
        export const effects = [];
        export const useEffect = (effect, dependencies) => effects.push({ effect, dependencies });
        export const useLayoutEffect = () => {};
        export const useRef = value => ({ current: value ?? {} });
        export const useState = value => [value, () => {}];
        export const jsx = (type, props) => ({ type, props });
        export const jsxs = jsx;
        export const Fragment = 'fragment';
        export const createPortal = children => children;
      ` }))
    },
  }],
})
const { SurveyCard, CloseConfirm, effects } = await import(`data:text/javascript;base64,${Buffer.from(compiled.outputFiles[0].text).toString('base64')}`)

function observeSurvey(complete = false) {
  effects.length = 0
  const events = []
  const observers = []
  globalThis.IntersectionObserver = class {
    constructor(callback, options) { Object.assign(this, { callback, options }); observers.push(this) }
    observe() {}
    disconnect() { this.disconnected = true }
  }
  try {
    SurveyCard({ survey: { draft: {}, complete, markViewed: () => events.push('viewed') } })
    for (const { effect } of effects) effect()
    return { events, observers }
  } finally {
    delete globalThis.IntersectionObserver
  }
}

test('질문 영역의 절반 이상이 화면에 들어올 때만 노출을 기록한다', () => {
  const { events, observers: [observer] } = observeSurvey()
  assert.deepEqual(events, [])
  assert.equal(observer.options.threshold, 0.5)
  observer.callback([{ isIntersecting: true, intersectionRatio: 0.4 }])
  assert.deepEqual(events, [])
  observer.callback([{ isIntersecting: true, intersectionRatio: 0.5 }])
  assert.deepEqual(events, ['viewed'])
  assert.equal(observer.disconnected, true)
})

test('응답 완료 문구는 문항 노출로 기록하지 않는다', () => {
  assert.deepEqual(observeSurvey(true), { events: [], observers: [] })
})

function walk(node, visit) {
  if (!node || typeof node !== 'object') return
  if (Array.isArray(node)) { node.forEach(n => walk(n, visit)); return }
  visit(node)
  if (typeof node.type === 'function') walk(node.type(node.props), visit)
  else walk(node.props?.children, visit)
}
function buttons(tree) {
  const found = []
  walk(tree, n => { if (n.type === 'button') found.push(n.props) })
  return found
}
const inlineSurvey = (calls, extra = {}) => ({
  draft: { choice: 'very_disappointed' }, complete: true, canFollowUp: true, followUpComplete: false,
  skipFollowUp: () => calls.push('skip'), hideComplete: () => calls.push('hide'),
  submitFollowUp: a => calls.push(['submit', a]), ...extra,
})

test('인라인 이유 문항에서 건너뛰기는 서버 요청 없이 건너뛰기 신호만 낸다', () => {
  const calls = []
  const skip = buttons(SurveyCard({ survey: inlineSurvey(calls) })).find(b => b.children === '건너뛰기')
  skip.onClick()
  assert.deepEqual(calls, ['skip'])
})

test('인라인 이유 문항이 떠 있을 때 ×는 건너뛰기를 남기고 닫는다', () => {
  const calls = []
  buttons(SurveyCard({ survey: inlineSurvey(calls) })).find(b => b['aria-label'] === '설문 닫기').onClick()
  assert.deepEqual(calls, ['skip', 'hide'])
})

test('이유 문항 응답이 저장된 뒤 ×는 건너뛰기를 남기지 않는다', () => {
  const calls = []
  buttons(SurveyCard({ survey: inlineSurvey(calls, { followUpComplete: true }) })).find(b => b['aria-label'] === '설문 닫기').onClick()
  assert.deepEqual(calls, ['hide'])
})

test('이유 문항 선택지를 누르면 그 문항 키 하나만 보낸다', () => {
  const calls = []
  const [first] = buttons(SurveyCard({ survey: inlineSurvey(calls) })).filter(b => b.className?.startsWith('pmf-option'))
  first.onClick()
  assert.equal(calls[0][0], 'submit')
  assert.deepEqual(Object.keys(calls[0][1]), ['benefit'])
})

const labels = tree => buttons(tree).map(b => b.children)
const first = ['많이 아쉬워요', '조금 아쉬워요', '괜찮아요', '이제 잘 안 써요']

test('대상자에게 첫 문항과 보기 넷이 눌러 열지 않고도 바로 보인다', () => {
  const tree = SurveyCard({ survey: { draft: {}, complete: false, markViewed() {} } })
  assert.deepEqual(labels(tree).filter(l => first.includes(l)), first)
})

test('보기를 누르면 그 자리에서 바로 저장한다', () => {
  const picked = []
  const events = []
  const tree = SurveyCard({ survey: { draft: {}, complete: false, markViewed() {}, interact: (...a) => events.push(a), submitChoice: c => picked.push(c) } })
  buttons(tree).find(b => b.children === '많이 아쉬워요').onClick()
  assert.deepEqual(picked, ['very_disappointed'])
})

test('답한 뒤 같은 자리에 이유 문항 하나가 이어진다', () => {
  const tree = SurveyCard({ survey: inlineSurvey([]) })
  const shown = labels(tree)
  assert.equal(shown.includes('건너뛰기'), true)
  assert.equal(first.some(l => shown.includes(l)), false)
})

test('×는 닫기 확인을 연다', () => {
  const closed = []
  buttons(SurveyCard({ survey: { draft: {}, complete: false, markViewed() {}, requestClose: () => closed.push('close') } })).find(b => b['aria-label'] === '설문 닫기').onClick()
  assert.deepEqual(closed, ['close'])
})

test('닫기 확인 창은 약속 문구를 지키고 닫기를 확정하거나 취소한다', () => {
  globalThis.document ??= { body: {} }
  const calls = []
  const survey = { confirmClose: true, busy: false, cancelClose: () => calls.push('cancel'), dismiss: () => calls.push('dismiss') }
  const bs = buttons(CloseConfirm({ survey }))
  bs.find(b => b.children === '계속 응답하기').onClick()
  bs.find(b => b.children === '설문 닫기').onClick()
  assert.deepEqual(calls, ['cancel', 'dismiss'])
  assert.equal(JSON.stringify(CloseConfirm({ survey })).includes('이 설문을 닫으면 다시 표시되지 않습니다.'), true)
  assert.equal(CloseConfirm({ survey: { ...survey, confirmClose: false } }), false)
})
