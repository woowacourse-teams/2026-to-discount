// 브랜드 정적 페이지 설명문의 "최고 할인"이 앱 카드와 같은 확정 금액만 적는지 본다(#545).
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { brandPage } from '../scripts/prerender.mjs'

const page = (offers) => brandPage({ name: '테스트', category: 'chicken', offers }, [], '2026-12-24', '')
const description = (html) => html.match(/<meta name="description" content="([^"]*)"/)[1]

test('랜덤 7,000원과 확정 5,500원이면 5,500원을 적는다', () => {
  const d = description(page([
    { platform: 'coupangeats', amount: 7000, certainty: 'random' },
    { platform: 'yogiyo', amount: 5500 },
  ]))
  assert.match(d, /최고 할인은 5,500원/)
  assert.ok(!d.includes('7,000원'))
})

test('특정메뉴뿐이면 금액 문장이 없고 본문에는 남는다', () => {
  const html = page([{ platform: 'baemin', amount: 12000, certainty: 'menuOnly', qualifier: '특정메뉴' }])
  const d = description(html)
  assert.match(d, /앱마다 확인할 수 있습니다/)
  assert.ok(!d.includes('최고 할인은'))
  assert.match(html, /<dd>12,000원 \(특정메뉴\)<\/dd>/)
})

test('묶음 행사는 금액 대신 원문을 적고 정렬용 금액은 어디에도 없다', () => {
  const html = page([
    { platform: 'baemin', amount: 9000, kind: 'bundle', rawText: '1+1' },
    { platform: 'yogiyo', amount: 3000 },
  ])
  assert.match(description(html), /최고 할인은 3,000원/)
  assert.match(html, /<dd>1\+1<\/dd>/)
  assert.ok(!html.includes('9,000원'))
})

test('자사 오퍼는 own 대신 자사앱으로 적는다', () => {
  const html = page([{ platform: 'own', amount: 2000 }, { platform: 'baemin', amount: 3000 }])
  assert.match(html, /<h3>자사앱<\/h3>/)
  assert.ok(!html.includes('<h3>own</h3>'))
})

test('품절 확정 8,000원은 빼고 4,000원을 적는다', () => {
  const d = description(page([
    { platform: 'baemin', amount: 8000, soldOut: true },
    { platform: 'yogiyo', amount: 4000 },
  ]))
  assert.match(d, /최고 할인은 4,000원/)
})
