// 로고 묶음(ADR-005): 모두 담겼는지, 기다리는 동안과 못 받았을 때 무엇을 그리는지, 서버가 첫 화면 몫만 넣는지 본다.
import test from 'node:test'
import assert from 'node:assert/strict'
import { readFile } from 'node:fs/promises'
import { readLogoData } from '../scripts/logo-data.mjs'
import { FIRST_LOGOS, inlineFirstLogos } from './firstLogos.js'
import { BLANK, getLogoData, inlineLogoSrc, startLogoData, subscribeLogoData, whenLogoSrc } from './logoData.js'
import { LOGO_WEBP } from './logoManifest.js'
import { brandLogoSrc } from './logoSrc.js'

const data = readLogoData()
const names = Object.keys(data)

test('WebP가 있는 로고가 빠짐없이 묶음에 들어간다', () => {
  assert.ok(names.length > 200, `묶음이 비었거나 줄었다: ${names.length}`)
  assert.deepEqual(new Set(names), LOGO_WEBP)
  for (const name of names) assert.match(data[name], /^data:image\/webp;base64,[A-Za-z0-9+/]+=*$/)
})

test('받기 전에는 투명 그림, 로고 없는 브랜드는 null', () => {
  assert.equal(getLogoData().ready, false)
  assert.equal(inlineLogoSrc(names[0]), BLANK)
  assert.equal(inlineLogoSrc('있을리없는브랜드이름'), null)
})

test('못 받으면 파일 주소로 돌아간다', () => {
  assert.equal(inlineLogoSrc(names[0], { ready: true, data: {} }), brandLogoSrc(names[0]))
})

test('받으면 그려 둔 로고에 알리고 기다리던 자리에 그림을 준다', async () => {
  let told = 0
  const stop = subscribeLogoData(() => { told++ })
  const waiting = whenLogoSrc(names[0])
  await startLogoData(async () => ({ default: data }))
  stop()
  assert.equal(told, 1)
  assert.equal(await waiting, data[names[0]])
  assert.equal(inlineLogoSrc(names[1]), data[names[1]])
})

test('서버 HTML은 앞의 몇 장만 그림을 담고 로고 파일 주소를 남기지 않는다', () => {
  const list = names.slice(0, FIRST_LOGOS + 2)
  const html = [...list, list[0]].map((name) => `<img src="${brandLogoSrc(name)}" alt="">`).join('')
  const out = inlineFirstLogos(html, data)
  const srcs = [...out.matchAll(/src="([^"]+)"/g)].map((m) => m[1])
  assert.deepEqual(srcs, [...list.slice(0, FIRST_LOGOS).map((name) => data[name]), BLANK, BLANK, data[list[0]]])
  assert.doesNotMatch(out, /\/logos\//)
})

test('묶음은 앱 번들과 따로 받는다', async () => {
  const main = await readFile(new URL('./main.jsx', import.meta.url), 'utf8')
  assert.match(main, /import\('virtual:logo-data'\)/)
  assert.doesNotMatch(main, /from 'virtual:logo-data'/)
})
