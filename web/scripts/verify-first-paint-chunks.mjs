// 첫 화면이 받는 조각에 recharts가 없는지 빌드 결과(manifest)로 확인한다(#543).
// 진입 조각과 시안 셸 조각에서 정적 import(imports)를 따라간 조각 중 recharts를 담은 것이 없어야 한다.
// "없다"를 못 본 것으로 통과시키지 않으려고 먼저 양성 신호를 본다: recharts를 담은 조각이 하나는 있어야 하고,
// 그 조각은 동적 import로만 닿아야 한다.
import { spawnSync } from 'node:child_process'
import { mkdtempSync, readFileSync, rmSync } from 'node:fs'
import { tmpdir } from 'node:os'
import path from 'node:path'
import { fileURLToPath } from 'node:url'

const WEB = fileURLToPath(new URL('..', import.meta.url))
const out = mkdtempSync(path.join(tmpdir(), 'first-paint-'))
// recharts가 DOM에 남기는 클래스 이름. 모듈 경로는 번들에 남지 않아 문자열로 짚는다.
const MARKERS = ['recharts-surface', 'recharts-wrapper']

function fail(msg) {
  console.error(`verify-first-paint-chunks: ${msg}`)
  process.exitCode = 1
}

try {
  const vite = path.join(WEB, 'node_modules', 'vite', 'bin', 'vite.js')
  const run = spawnSync(process.execPath, [vite, 'build', '--manifest', '--outDir', out, '--emptyOutDir'], { cwd: WEB, stdio: 'inherit' })
  if (run.status !== 0) throw new Error(`vite build 실패(${run.status})`)

  const manifest = JSON.parse(readFileSync(path.join(out, '.vite', 'manifest.json'), 'utf8'))
  const entries = Object.entries(manifest)
  const hasRecharts = (key) => {
    const file = manifest[key].file
    if (!file.endsWith('.js')) return false
    const text = readFileSync(path.join(out, file), 'utf8')
    return MARKERS.some((m) => text.includes(m))
  }

  // 양성 신호: recharts를 담은 조각
  const rechartsKeys = entries.filter(([k]) => hasRecharts(k)).map(([k]) => k)
  if (rechartsKeys.length === 0) throw new Error('recharts를 담은 조각을 하나도 못 찾았다. 못 본 것을 "없다"로 통과시키지 않는다(MARKERS가 낡았을 수 있다)')

  // 정적으로 닿는 조각 모으기
  const reach = (starts) => {
    const seen = new Set()
    const stack = [...starts]
    while (stack.length) {
      const k = stack.pop()
      if (seen.has(k) || !manifest[k]) continue
      seen.add(k)
      stack.push(...(manifest[k].imports ?? []))
    }
    return seen
  }
  const entryKeys = entries.filter(([, v]) => v.isEntry).map(([k]) => k)
  const shellKey = entries.find(([k]) => k.endsWith('shells/my-brands-v2/MyBrandsV2Shell.jsx'))?.[0]
  if (entryKeys.length === 0) throw new Error('진입 조각(isEntry)을 못 찾았다')
  if (!shellKey) throw new Error('시안 셸 조각(MyBrandsV2Shell.jsx)을 manifest에서 못 찾았다')

  for (const [name, starts] of [['진입 조각', entryKeys], ['시안 셸 조각', [shellKey]]]) {
    const hit = [...reach(starts)].filter((k) => rechartsKeys.includes(k))
    if (hit.length) fail(`${name}의 정적 import에 recharts가 있다: ${hit.join(', ')}`)
  }

  // 양성 신호 2: recharts 조각은 PriceChart의 동적 조각이다(어딘가 dynamicImports로 닿는다)
  const dynamicTargets = new Set(entries.flatMap(([, v]) => v.dynamicImports ?? []))
  if (!rechartsKeys.some((k) => dynamicTargets.has(k))) fail(`recharts 조각이 동적 import로 닿지 않는다: ${rechartsKeys.join(', ')}`)

  if (!process.exitCode) console.log(`ok: recharts는 ${rechartsKeys.join(', ')}에만 있고 진입 조각, 시안 셸 조각의 정적 import에 닿지 않는다`)
} catch (e) {
  fail(e.message)
} finally {
  rmSync(out, { recursive: true, force: true })
}
