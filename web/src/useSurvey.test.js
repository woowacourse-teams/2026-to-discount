import test from 'node:test'
import assert from 'node:assert/strict'
import { build } from 'esbuild'
import { fileURLToPath } from 'node:url'

// 실제 useSurvey의 자격 조회 effect를 돌린다. react와 계측만 바꿔 끼운다.
const compiled = await build({
  stdin: {
    contents: "export { useSurvey } from './useSurvey.js'; export { effects, events } from 'react';",
    resolveDir: fileURLToPath(new URL('.', import.meta.url)),
  },
  bundle: true, write: false, format: 'esm', platform: 'node',
  define: { 'import.meta.env': '{}' },
  plugins: [{
    name: 'use-survey-harness',
    setup(build) {
      build.onResolve({ filter: /^react$|\/analytics\.js$|\/api\.js$|\/analytics-context\.js$/ }, args => ({ path: args.path, namespace: 'stub' }))
      build.onLoad({ filter: /.*/, namespace: 'stub' }, args => ({ loader: 'js', contents: /react/.test(args.path) ? `
        export const effects = [];
        export const events = [];
        export const useEffect = effect => effects.push(effect);
        export const useRef = value => ({ current: value });
        export const useState = value => [value, () => {}];
        export const useCallback = fn => fn;
      ` : /analytics-context/.test(args.path) ? `
        export const getAnalyticsContext = () => ({ visitorId: 'v', sessionId: 's' });
      ` : /api/.test(args.path) ? `
        export const API_BASE = '';
      ` : `
        import { events } from 'react';
        export const track = (name, props) => events.push([name, props]);
      ` }))
    },
  }],
})
const { useSurvey, effects, events } = await import(`data:text/javascript;base64,${Buffer.from(compiled.outputFiles[0].text).toString('base64')}`)

test('assigned는 대상 판정을 받은 페이지에서 한 번만 나가고 자리는 목록 사이다', async () => {
  const listeners = []
  const stubs = {
    location: { search: '', pathname: '/', hash: '' },
    document: { visibilityState: 'visible', addEventListener: (_, f) => listeners.push(f), removeEventListener() {} },
    localStorage: { getItem: () => null, setItem() {} },
    fetch: async () => ({ ok: true, json: async () => ({ surveyId: 'pmf-2026-11', enabled: true, eligible: true, state: 'available', round: 1 }) }),
  }
  const saved = Object.fromEntries(Object.keys(stubs).map(k => [k, Object.getOwnPropertyDescriptor(globalThis, k)]))
  for (const [k, v] of Object.entries(stubs)) Object.defineProperty(globalThis, k, { value: v, configurable: true, writable: true })
  try {
    effects.length = 0
    useSurvey()
    effects[0]()
    await new Promise(r => setTimeout(r, 20))
    listeners[0]() // 탭 복귀로 자격을 다시 조회한다
    await new Promise(r => setTimeout(r, 20))
    const assigned = events.filter(([name, p]) => name === 'survey_interaction' && p.action === 'assigned')
    assert.equal(assigned.length, 1)
    assert.equal(assigned[0][1].surveyArm, 'inline')
    assert.ok([2, 3, 4].includes(assigned[0][1].surveyBeforeCard))
    assert.equal(assigned[0][1].round, 1)
  } finally {
    for (const [k, d] of Object.entries(saved)) d ? Object.defineProperty(globalThis, k, d) : delete globalThis[k]
  }
})
