import { API_BASE } from './api.js'

const registrationPromises = new WeakMap()

export function isIos(navigatorValue = globalThis.navigator) {
  if (!navigatorValue) return false
  return /iPad|iPhone|iPod/.test(navigatorValue.userAgent || '') || (
    navigatorValue.platform === 'MacIntel' && navigatorValue.maxTouchPoints > 1
  )
}

export function isStandalone(windowValue = globalThis.window, navigatorValue = globalThis.navigator) {
  return Boolean(
    navigatorValue?.standalone === true ||
    windowValue?.matchMedia?.('(display-mode: standalone)').matches,
  )
}

export function pushAvailability({
  windowValue = globalThis.window,
  navigatorValue = globalThis.navigator,
  notificationValue = globalThis.Notification,
  pushManagerValue = globalThis.PushManager,
} = {}) {
  if (isIos(navigatorValue) && !isStandalone(windowValue, navigatorValue)) return 'ios-install'
  if (!navigatorValue?.serviceWorker || !pushManagerValue || !notificationValue) return 'unsupported'
  if (notificationValue.permission === 'denied') return 'denied'
  return 'ready'
}

export function urlBase64ToUint8Array(value) {
  const padding = '='.repeat((4 - value.length % 4) % 4)
  const base64 = (value + padding).replace(/-/g, '+').replace(/_/g, '/')
  const decoded = globalThis.atob(base64)
  return Uint8Array.from(decoded, (character) => character.charCodeAt(0))
}

async function registration(navigatorValue) {
  if (!registrationPromises.has(navigatorValue)) {
    const promise = navigatorValue.serviceWorker.register('/sw.js')
      .then(() => navigatorValue.serviceWorker.ready)
      .catch((error) => {
        registrationPromises.delete(navigatorValue)
        throw error
      })
    registrationPromises.set(navigatorValue, promise)
  }
  return registrationPromises.get(navigatorValue)
}

function subscriptionBody(subscription, visitorId, analyticsEnabled) {
  const serialized = subscription.toJSON()
  return {
    endpoint: serialized.endpoint,
    keys: serialized.keys,
    visitorId,
    analyticsEnabled,
  }
}

const httpError = (what, status) => Object.assign(new Error(`${what} ${status}`), { status })

async function saveSubscription(subscription, visitorId, analyticsEnabled, fetchValue) {
  const response = await fetchValue(`${API_BASE}/api/push/subscriptions`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify(subscriptionBody(subscription, visitorId, analyticsEnabled)),
  })
  if (!response.ok) throw httpError('Push subscription', response.status)
}

export async function syncPushSubscription({
  subscription,
  visitorId,
  analyticsEnabled,
  fetchValue = globalThis.fetch,
} = {}) {
  await saveSubscription(subscription, visitorId, analyticsEnabled, fetchValue)
}

export async function currentSubscription({ navigatorValue = globalThis.navigator } = {}) {
  if (!navigatorValue?.serviceWorker) return null
  const worker = await registration(navigatorValue)
  return worker.pushManager.getSubscription()
}

// 앱 시작 때 브라우저에 이미 있는 구독을 서버에 다시 저장한다(브라우저가 주소를 바꿔도 다음 방문에 서버가 새 주소를 받는다).
// 구독이 없으면 보내지 않는다. 재시도와 실패 표시는 retry(createPushSyncRetry)가 맡는다.
export function startSubscriptionSync({ subscription, retry, visitorId, analyticsEnabled, fetchValue } = {}) {
  if (!subscription) return false
  retry?.start(() => syncPushSubscription({ subscription, visitorId, analyticsEnabled, fetchValue }))
  return true
}

// 켜기의 한 단계를 돌고, 실패하면 오류에 단계 이름을 붙여 그대로 던진다.
async function enableStep(step, run) {
  try {
    return await run()
  } catch (error) {
    throw Object.assign(error, { step })
  }
}

// push_enable_failed에 싣는 값. 오류 문구에는 구독 주소가 섞일 수 있어 이름과 HTTP 상태만 남긴다.
export function pushFailureProps(error) {
  return {
    reason: error?.step ?? 'unknown', // permission | key | worker | subscribe | save
    error: error?.name ?? 'unknown',
    ...(error?.status ? { status: error.status } : {}),
  }
}

export async function enablePush({
  visitorId,
  analyticsEnabled,
  navigatorValue = globalThis.navigator,
  notificationValue = globalThis.Notification,
  fetchValue = globalThis.fetch,
} = {}) {
  const permission = await enableStep('permission', async () => (notificationValue.permission === 'granted'
    ? 'granted'
    : notificationValue.requestPermission()))
  if (permission !== 'granted') return false

  const publicKey = await enableStep('key', async () => {
    const response = await fetchValue(`${API_BASE}/api/push/public-key`)
    if (!response.ok) throw httpError('Push public key', response.status)
    return (await response.json()).publicKey
  })
  const worker = await enableStep('worker', () => registration(navigatorValue))
  const existing = await enableStep('subscribe', () => worker.pushManager.getSubscription())
  const created = !existing
  const subscription = existing || await enableStep('subscribe', async () => worker.pushManager.subscribe({
    userVisibleOnly: true,
    applicationServerKey: urlBase64ToUint8Array(publicKey),
  }))
  try {
    await enableStep('save', () => saveSubscription(subscription, visitorId, analyticsEnabled, fetchValue))
  } catch (error) {
    if (created) await subscription.unsubscribe().catch(() => {})
    throw error
  }
  return true
}

export async function disablePush({
  navigatorValue = globalThis.navigator,
  fetchValue = globalThis.fetch,
} = {}) {
  const subscription = await currentSubscription({ navigatorValue })
  if (!subscription) return { localUnsubscribed: true, serverDeleted: true, endpoint: null }
  const endpoint = subscription.endpoint
  let localUnsubscribed = false
  try {
    localUnsubscribed = await subscription.unsubscribe()
  } catch {
    return { localUnsubscribed: false, serverDeleted: false, endpoint }
  }
  if (!localUnsubscribed) return { localUnsubscribed: false, serverDeleted: false, endpoint }

  try {
    await deletePushSubscription(endpoint, fetchValue)
    return { localUnsubscribed: true, serverDeleted: true, endpoint }
  } catch {
    return { localUnsubscribed: true, serverDeleted: false, endpoint }
  }
}

export async function deletePushSubscription(endpoint, fetchValue = globalThis.fetch) {
  const response = await fetchValue(`${API_BASE}/api/push/subscriptions`, {
    method: 'DELETE',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ endpoint }),
  })
  if (!response.ok) throw new Error(`Push unsubscribe ${response.status}`)
}
