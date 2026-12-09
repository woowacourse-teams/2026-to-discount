import test from 'node:test'
import assert from 'node:assert/strict'
import { sourceProps } from './analytics.js'

test('외부 리퍼러는 호스트만, UTM은 세 값만 싣는다', () => {
  assert.deepEqual(
    sourceProps('https://m.search.naver.com/search?query=쿠폰', 'https://beggars.kr/?utm_source=test&utm_medium=qa&q=비밀&fbclid=x', 'beggars.kr'),
    { refHost: 'm.search.naver.com', utm_source: 'test', utm_medium: 'qa' },
  )
})

test('내부 이동과 리퍼러 없음은 아무것도 안 싣는다', () => {
  assert.deepEqual(sourceProps('https://beggars.kr/b/x', 'https://beggars.kr/', 'beggars.kr'), {})
  assert.deepEqual(sourceProps('', 'https://beggars.kr/?q=1', 'beggars.kr'), {})
})
