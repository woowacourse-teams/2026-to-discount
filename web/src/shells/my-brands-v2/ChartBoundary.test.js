import test, { beforeEach } from 'node:test'
import assert from 'node:assert/strict'
import { build } from 'esbuild'
import { fileURLToPath } from 'node:url'

// 그래프 칸 오류 경계가 잡은 오류를 client_error로 남기는지(#550 리뷰). 이 경계가 잡으면 최상위 ErrorBoundary와
// window error 어느 쪽도 못 본다. 실제 ChartBoundary.jsx와 loadPriceChart.js를 묶고, react와 telemetry.js만 바꿔 끼운다.
const compiled = await build({
  stdin: {
    contents: "export { default as ChartBoundary } from './ChartBoundary.jsx'; export { loadPriceChart, resetPriceChartLoader } from './loadPriceChart.js'; export { reports } from 'telemetry-stub';",
    resolveDir: fileURLToPath(new URL('.', import.meta.url)),
  },
  bundle: true, write: false, format: 'esm', platform: 'node', jsx: 'automatic',
  plugins: [{
    name: 'chart-boundary-harness',
    setup(b) {
      b.onResolve({ filter: /^react(?:\/jsx-runtime)?$/ }, (a) => ({ path: a.path, namespace: 'stub' }))
      b.onResolve({ filter: /telemetry\.js$|^telemetry-stub$/ }, () => ({ path: 'telemetry', namespace: 'stub' }))
      // 그래프 조각은 테스트가 받지 않는다(load를 주입한다). recharts를 묶지 않게 밖으로 뺀다.
      b.onResolve({ filter: /PriceChart\.jsx$/ }, (a) => ({ path: a.path, external: true }))
      b.onLoad({ filter: /.*/, namespace: 'stub' }, (a) => ({
        contents: a.path === 'telemetry'
          ? 'export const reports = []; export const reportError = (kind, error, where) => reports.push({ kind, error, where });'
          : 'export class Component { constructor(props) { this.props = props } }; export const jsx = () => null; export const jsxs = jsx;',
      }))
    },
  }],
})
const { ChartBoundary, loadPriceChart, resetPriceChartLoader, reports } = await import(`data:text/javascript;base64,${Buffer.from(compiled.outputFiles[0].text).toString('base64')}`)

beforeEach(() => { reports.length = 0; resetPriceChartLoader() })

const info = { componentStack: '\n    at PriceChart\n    at Suspense' }

test('양성 신호: 경계는 오류를 잡으면 다시 시도 칸으로 바뀐다', () => {
  assert.deepEqual(ChartBoundary.getDerivedStateFromError(new Error('x')), { failed: true })
  assert.equal(typeof ChartBoundary.prototype.componentDidCatch, 'function')
})

test('그래프 조각 받기 실패는 chart_load로 남긴다', async () => {
  const offline = new Error('Failed to fetch dynamically imported module')
  const err = await loadPriceChart(async () => { throw offline }).catch((e) => e)
  assert.equal(err, offline)
  new ChartBoundary({}).componentDidCatch(err, info)
  assert.equal(reports.length, 1)
  assert.equal(reports[0].kind, 'chart_load')
  assert.equal(reports[0].error, offline)
  assert.equal(reports[0].where, info.componentStack)
})

test('그래프를 그리다 난 오류는 chart_render로 남긴다', () => {
  // 받기 실패와 같은 문구여도 받기에서 나온 오류가 아니면 렌더 오류다(문구가 아니라 출처로 가른다).
  new ChartBoundary({}).componentDidCatch(new Error('Failed to fetch dynamically imported module'), info)
  new ChartBoundary({}).componentDidCatch('문자열 오류', undefined)
  assert.deepEqual(reports.map((r) => r.kind), ['chart_render', 'chart_render'])
  assert.equal(reports[1].where, undefined)
})
