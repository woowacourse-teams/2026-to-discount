# 견줄 네 버전을 web/ 사본에 만든다. v0 지금, v1 모두 앱 번들에, v2 모두 따로 한 조각에, v3 첫 화면 몫만 서버 HTML에,
# v4 첫 화면 몫은 서버 HTML에 넣고 전체는 따로 한 조각에(v2 + v3).
import shutil,os,sys,subprocess
W,OUT=sys.argv[1],sys.argv[2]; GONE='스타벅스'
def sub(p,*rs):
    s=open(p).read()
    for a,b in rs:
        assert a in s,(p,a); s=s.replace(a,b,1)
    open(p,'w').write(s)
def v1(d):
    sub(f'{d}/src/logoSrc.js',("import { LOGO_MANIFEST","import LOGO_DATA from 'virtual:logo-data'\nimport { LOGO_MANIFEST"),("  if (!version) return null\n","  if (!version) return null\n  if (LOGO_DATA[fileName]) return LOGO_DATA[fileName]\n"))
def v2(d):
    s=open(f'{d}/src/logoSrc.js').read()+open(os.path.join(os.path.dirname(os.path.abspath(__file__)),'v2-tail.js')).read(); open(f'{d}/src/logoSrc.js','w').write(s)
    p=f'{d}/src/logos.jsx'
    sub(p,("import { assetSrc, brandLogoSrc } from './logoSrc.js'","import { useSyncExternalStore } from 'react'\nimport { assetSrc, brandLogoSrc, getLogos, inlineLogo, subscribeLogos } from './logoSrc.js'"),("  const src = brandLogoSrc(name)\n","  useSyncExternalStore(subscribeLogos, getLogos, () => null)\n  const src = brandLogoSrc(name)\n"))
    s=open(p).read(); i=s.index('export function BrandLogo'); open(p,'w').write(s[:i]+s[i:].replace("          src={src}\n","          src={inlineLogo(name) ?? undefined}\n",1))
    sub(f'{d}/src/brandColor.js',("import { brandLogoSrc } from","import { inlineLogo, logoDataReady } from"),("extractSeed(brandLogoSrc(brandName))","logoDataReady.then(() => extractSeed(inlineLogo(brandName)))"))
def v3(d):
    sub(f'{d}/api/ssr.js',("const ROOT_OPEN",open(os.path.join(os.path.dirname(os.path.abspath(__file__)),'v3-head.js')).read()+"const ROOT_OPEN"),("body = inject(template, await render(data)","body = inject(template, inlineFirst(await render(data))"))
    sub(f'{d}/src/brandColor.js',("extractSeed(brandLogoSrc(brandName))","extractSeed([...document.images].find((i) => i.alt === brandName && i.src.startsWith('data:'))?.src ?? brandLogoSrc(brandName))"))
def v4(d):
    v2(d)
    sub(f'{d}/src/logos.jsx',("src={inlineLogo(name) ?? undefined}","src={inlineLogo(name) ?? (import.meta.env.SSR ? src : undefined)}"))
    head=open(os.path.join(os.path.dirname(os.path.abspath(__file__)),'v3-head.js')).read().replace("if (seen.size >= FIRST) return m;","if (seen.size >= FIRST) return '';")
    sub(f'{d}/api/ssr.js',("const ROOT_OPEN",head+"const ROOT_OPEN"),("body = inject(template, await render(data)","body = inject(template, inlineFirst(await render(data))"))
def plugin(d):
    sub(f'{d}/vite.config.js',("import { resolveApiBase } from './src/apiBase.js'","""import { resolveApiBase } from './src/apiBase.js'
import { readdirSync, readFileSync } from 'node:fs'
const logoData = { name: 'logo-data', resolveId: (id) => (id === 'virtual:logo-data' ? '\\0logo-data' : null),
  load: (id) => id === '\\0logo-data' ? `export default ${JSON.stringify(Object.fromEntries(readdirSync('public/logos/webp').map((f) => [f.split('.')[0], 'data:image/webp;base64,' + readFileSync('public/logos/webp/' + f).toString('base64')])))}` : null }"""),("plugins: [react(), {","plugins: [react(), logoData, {"))
env={**os.environ,'VITE_API_BASE_URL':'https://localhost:4801'}; ps=[]
for side in 'ab':
    for name,f in (('v0',None),('v1',v1),('v2',v2),('v3',v3),('v4',v4)):
        d=f'{OUT}/{name}{side}'; shutil.copytree(W,d,ignore=shutil.ignore_patterns('node_modules','dist','dist-server')); os.symlink(os.path.abspath(f'{W}/node_modules'),f'{d}/node_modules')
        if f in (v1,v2,v4): plugin(d)
        if f: f(d)
        if side=='a':
            n=0
            for p in (f'{d}/public/logos',f'{d}/public/logos/webp'):
                for x in os.listdir(p):
                    if x.startswith(GONE+'.'): os.remove(f'{p}/{x}'); n+=1
            assert n==2,n
        ps.append((d,subprocess.Popen(['npm','run','build'],cwd=d,env=env,stdout=open(d+'.log','w'),stderr=subprocess.STDOUT)))
for d,p in ps:
    if p.wait(): print(open(d+'.log').read()[-2000:]); sys.exit(1)
    print(os.path.basename(d),sorted((os.path.getsize(f'{d}/dist/assets/{x}'),x) for x in os.listdir(f'{d}/dist/assets') if x.startswith('index') or 'logo-data' in x))
