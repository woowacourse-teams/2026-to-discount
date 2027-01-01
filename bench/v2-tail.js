
let data = null
const listeners = new Set()
export const logoDataReady = import.meta.env.SSR ? new Promise(() => {}) : import('virtual:logo-data').then((m) => { data = m.default; for (const f of listeners) f(); performance.mark('logos-ready') })
export const subscribeLogos = (f) => { listeners.add(f); return () => listeners.delete(f) }
export const getLogos = () => data
export const inlineLogo = (name) => data?.[logoFileName(name)] ?? null
