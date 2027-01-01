import assert from 'node:assert/strict'
import { readFile } from 'node:fs/promises'
import test from 'node:test'
import {
  disablePush,
  enablePush,
  pushFailureProps,
  isIos,
  isStandalone,
  pushAvailability,
  currentSubscription,
  startSubscriptionSync,
  syncPushSubscription,
} from './pushNotifications.js'

function subscription() {
  return {
    endpoint: 'https://push.example/subscription',
    toJSON: () => ({
      endpoint: 'https://push.example/subscription',
      keys: { p256dh: 'key', auth: 'auth' },
    }),
    unsubscribe: async () => true,
  }
}

function navigatorWith(existing = null, created = subscription()) {
  const pushManager = {
    getSubscription: async () => existing,
    subscribe: async () => created,
  }
  return {
    userAgent: 'Chrome',
    serviceWorker: {
      register: async () => undefined,
      ready: Promise.resolve({ pushManager }),
    },
  }
}

test('iOS는 홈 화면 실행 전까지 권한 요청 대상으로 보지 않는다', () => {
  const ios = { userAgent: 'Mozilla iPhone', standalone: false }
  assert.equal(isIos(ios), true)
  assert.equal(isStandalone({ matchMedia: () => ({ matches: false }) }, ios), false)
  assert.equal(pushAvailability({
    navigatorValue: { ...ios, serviceWorker: {} },
    windowValue: { matchMedia: () => ({ matches: false }) },
    notificationValue: { permission: 'default' },
    pushManagerValue: function PushManager() {},
  }), 'ios-install')
})

test('일반 Safari가 알림 API를 감춰도 iOS 설치 안내 대상으로 본다', () => {
  const ios = { userAgent: 'Mozilla iPad', standalone: false }
  assert.equal(pushAvailability({
    navigatorValue: ios,
    windowValue: { matchMedia: () => ({ matches: false }) },
    notificationValue: undefined,
    pushManagerValue: undefined,
  }), 'ios-install')
})

test('사용자 동작 뒤 구독을 만들고 visitorId와 함께 저장한다', async () => {
  const requests = []
  const fetchValue = async (url, options = {}) => {
    requests.push({ url, options })
    if (url.endsWith('/public-key')) return { ok: true, json: async () => ({ publicKey: 'AQ' }) }
    return { ok: true }
  }
  const enabled = await enablePush({
    visitorId: 'v_123',
    analyticsEnabled: true,
    navigatorValue: navigatorWith(),
    notificationValue: { permission: 'default', requestPermission: async () => 'granted' },
    fetchValue,
  })

  assert.equal(enabled, true)
  const body = JSON.parse(requests[1].options.body)
  assert.equal(body.visitorId, 'v_123')
  assert.equal(body.analyticsEnabled, true)
  assert.equal(body.endpoint, 'https://push.example/subscription')
})

test('새 구독 저장이 실패하면 새 브라우저 구독만 해제한다', async () => {
  const created = subscription()
  let unsubscribed = false
  created.unsubscribe = async () => { unsubscribed = true; return true }
  const fetchValue = async (url) => url.endsWith('/public-key')
    ? { ok: true, json: async () => ({ publicKey: 'AQ' }) }
    : { ok: false, status: 503 }

  await assert.rejects(enablePush({
    visitorId: 'v_new',
    analyticsEnabled: true,
    navigatorValue: navigatorWith(null, created),
    notificationValue: { permission: 'granted' },
    fetchValue,
  }), /Push subscription 503/)
  assert.equal(unsubscribed, true)
})

test('기존 구독 저장이 실패하면 브라우저 구독을 유지한다', async () => {
  const existing = subscription()
  let unsubscribed = false
  existing.unsubscribe = async () => { unsubscribed = true; return true }
  const fetchValue = async (url) => url.endsWith('/public-key')
    ? { ok: true, json: async () => ({ publicKey: 'AQ' }) }
    : { ok: false, status: 503 }

  await assert.rejects(enablePush({
    visitorId: 'v_existing',
    analyticsEnabled: true,
    navigatorValue: navigatorWith(existing),
    notificationValue: { permission: 'granted' },
    fetchValue,
  }), /Push subscription 503/)
  assert.equal(unsubscribed, false)
})

test('기존 구독은 해제할 수 있다', async () => {
  const existing = subscription()
  let unsubscribed = false
  existing.unsubscribe = async () => { unsubscribed = true; return true }
  const requests = []
  const fetchValue = async (url, options = {}) => {
    requests.push({ url, options })
    return { ok: true }
  }
  const navigatorValue = navigatorWith(existing)

  assert.deepEqual(await disablePush({ navigatorValue, fetchValue }), {
    localUnsubscribed: true,
    serverDeleted: true,
    endpoint: existing.endpoint,
  })
  assert.equal(requests[0].options.method, 'DELETE')
  assert.equal(unsubscribed, true)
})

test('브라우저 구독 해제 실패 시 서버 구독을 삭제하지 않는다', async () => {
  const existing = subscription()
  existing.unsubscribe = async () => false
  const requests = []

  const result = await disablePush({
    navigatorValue: navigatorWith(existing),
    fetchValue: async (...args) => { requests.push(args); return { ok: true } },
  })

  assert.deepEqual(result, {
    localUnsubscribed: false,
    serverDeleted: false,
    endpoint: existing.endpoint,
  })
  assert.equal(requests.length, 0)
})

test('브라우저 해제 후 서버 삭제 실패를 분리해 반환한다', async () => {
  const existing = subscription()
  const result = await disablePush({
    navigatorValue: navigatorWith(existing),
    fetchValue: async () => ({ ok: false, status: 503 }),
  })

  assert.deepEqual(result, {
    localUnsubscribed: true,
    serverDeleted: false,
    endpoint: existing.endpoint,
  })
})

test('브라우저 구독 조회와 서버 동기화를 분리할 수 있다', async () => {
  const existing = subscription()
  const requests = []
  const fetchValue = async (url, options = {}) => {
    requests.push({ url, options })
    return { ok: true }
  }

  await syncPushSubscription({
    subscription: existing,
    visitorId: 'v_local',
    analyticsEnabled: true,
    fetchValue,
  })

  assert.equal(requests.length, 1)
  assert.equal(JSON.parse(requests[0].options.body).visitorId, 'v_local')
})

// 앱 시작 경로(PushNotificationSetting의 effect): currentSubscription → startSubscriptionSync.
// 재시도 래퍼는 넘긴 작업을 바로 돌려 POST까지 가는지 본다.
async function startupSync(existing) {
  let lookups = 0
  const base = navigatorWith(existing)
  const navigatorValue = {
    ...base,
    serviceWorker: {
      register: base.serviceWorker.register,
      ready: base.serviceWorker.ready.then((worker) => ({
        pushManager: { getSubscription: async () => { lookups += 1; return worker.pushManager.getSubscription() } },
      })),
    },
  }
  const requests = []
  const fetchValue = async (url, options = {}) => { requests.push({ url, options }); return { ok: true } }
  const tasks = []
  const retry = { start: (task) => tasks.push(task()) }

  const found = await currentSubscription({ navigatorValue })
  const started = startSubscriptionSync({
    subscription: found, retry, visitorId: 'v_now', analyticsEnabled: false, fetchValue,
  })
  await Promise.all(tasks)
  return { lookups, requests, started }
}

test('앱 시작: 기존 구독이 있으면 현재 visitorId와 동의 값으로 한 번 저장한다', async () => {
  const { lookups, requests, started } = await startupSync(subscription())

  assert.equal(lookups, 1)
  assert.equal(started, true)
  assert.equal(requests.length, 1)
  assert.equal(requests[0].options.method, 'POST')
  assert.ok(requests[0].url.endsWith('/api/push/subscriptions'))
  const body = JSON.parse(requests[0].options.body)
  assert.equal(body.endpoint, 'https://push.example/subscription')
  assert.equal(body.visitorId, 'v_now')
  assert.equal(body.analyticsEnabled, false)
})

test('앱 시작: 기존 구독이 없으면 조회는 했고 저장은 하지 않는다', async () => {
  const { lookups, requests, started } = await startupSync(null)

  assert.equal(lookups, 1)
  assert.equal(started, false)
  assert.equal(requests.length, 0)
})

test('PushNotificationSetting이 앱 시작 때 currentSubscription → startSubscriptionSync를 부른다', async () => {
  const source = await readFile(new URL('./PushNotificationSetting.jsx', import.meta.url), 'utf8')
  assert.match(source, /import \{[^}]*\bstartSubscriptionSync\b[^}]*\} from '\.\/pushNotifications\.js'/)
  assert.match(source, /currentSubscription\(\)[\s\S]*?startSubscriptionSync\(\{/)
  assert.match(source, /refreshSubscription\(\{ initialize: true \}\)/)
})

// 알림 켜기가 어느 단계에서 왜 끝났는지(push_enable_failed). 그 전에는 거절만 남고 나머지는 기록 없이 끝났다.
async function failureOf(options) {
  try {
    await enablePush({ visitorId: 'v', analyticsEnabled: true, navigatorValue: navigatorWith(),
      notificationValue: { permission: 'granted' },
      fetchValue: async (url) => url.endsWith('/public-key') ? { ok: true, json: async () => ({ publicKey: 'AQ' }) } : { ok: true },
      ...options })
  } catch (error) { return pushFailureProps(error) }
  throw new Error('실패하지 않았다')
}
const named = (name) => Object.assign(new Error('https://push.example/비밀 원문'), { name })

test('실패한 단계와 오류 이름을 남긴다', async () => {
  assert.deepEqual(await failureOf({ notificationValue: { permission: 'default', requestPermission: async () => { throw named('TypeError') } } }),
    { reason: 'permission', error: 'TypeError' })
  assert.deepEqual(await failureOf({ notificationValue: undefined }), { reason: 'permission', error: 'TypeError' })
  assert.deepEqual(await failureOf({ fetchValue: async () => { throw named('TypeError') } }), { reason: 'key', error: 'TypeError' })
  assert.deepEqual(await failureOf({ navigatorValue: { serviceWorker: { register: async () => { throw named('SecurityError') } } } }),
    { reason: 'worker', error: 'SecurityError' })
  const blocked = { serviceWorker: { register: async () => undefined, ready: Promise.resolve({
    pushManager: { getSubscription: async () => null, subscribe: async () => { throw named('AbortError') } } }) } }
  assert.deepEqual(await failureOf({ navigatorValue: blocked }), { reason: 'subscribe', error: 'AbortError' })
})

test('서버가 거절하면 HTTP 상태를 남긴다', async () => {
  assert.deepEqual(await failureOf({ fetchValue: async () => ({ ok: false, status: 503 }) }), { reason: 'key', error: 'Error', status: 503 })
  assert.deepEqual(await failureOf({ fetchValue: async (url) => url.endsWith('/public-key')
    ? { ok: true, json: async () => ({ publicKey: 'AQ' }) } : { ok: false, status: 429 } }),
  { reason: 'save', error: 'Error', status: 429 })
})

test('오류 문구는 싣지 않는다. 구독 주소가 섞일 수 있다', () => {
  assert.equal(JSON.stringify(pushFailureProps(named('AbortError'))).includes('push.example'), false)
  assert.deepEqual(pushFailureProps(undefined), { reason: 'unknown', error: 'unknown' })
})
