// 브랜드 로고를 모두 글자(data URI)로 바꿔 한 조각에 담는다(ADR-005).
//
// 생성 파일을 저장소에 두지 않는다. 로고 한 장을 넣을 때마다 1.4MB 파일이 커밋에 다시 실리기 때문이다.
// 빌드할 때 public/logos/webp를 읽어 가상 모듈 virtual:logo-data로 내보낸다. 키는 파일 이름이다(logoSrc.js의 logoFileName).
// WebP가 없거나 PNG와 해시가 안 맞는 로고는 담지 않는다. 화면은 그 로고만 예전처럼 파일로 받는다.
import { readFileSync } from 'node:fs'
import { dirname, join, resolve } from 'node:path'
import { fileURLToPath } from 'node:url'
import { buildManifest, buildWebpList } from './build-logo-manifest.mjs'

const LOGO_DIR = resolve(dirname(fileURLToPath(import.meta.url)), '..', 'public', 'logos')
const MODULE = 'virtual:logo-data'
const RESOLVED = '\0logo-data'

export function readLogoData(dir = LOGO_DIR) {
  const manifest = buildManifest(dir)
  return Object.fromEntries(buildWebpList(manifest, dir).map((name) => {
    const bytes = readFileSync(join(dir, 'webp', `${name}.${manifest[name]}.webp`))
    return [name, `data:image/webp;base64,${bytes.toString('base64')}`]
  }))
}

export function logoDataPlugin() {
  return {
    name: 'logo-data',
    resolveId: (id) => (id === MODULE ? RESOLVED : null),
    load: (id) => (id === RESOLVED ? `export default ${JSON.stringify(readLogoData())}` : null),
  }
}
