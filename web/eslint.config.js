// 구문 트리로만 볼 수 있는 규칙만 ESLint가 맡는다. 일반 규칙(안 쓰는 변수, hooks 등)은 oxlint(.oxlintrc.json).
// 문구 규칙의 근거는 mono/docs/COPY-STYLE.md, 옛 scripts/check-copy.mjs(정규식)를 대신한다.
import globals from 'globals'
import reactHooks from 'eslint-plugin-react-hooks'

const DEV_WORDS = /대조|표기|파서|관측|판독|추정|실측|정정/
const msg = (m) => `사용자 문구 규칙(COPY-STYLE): ${m}`

export default [
  { linterOptions: { reportUnusedDisableDirectives: 'off' } },
  { ignores: ['dist/**', 'dist-server/**', 'node_modules/**', 'public/**'] },
  {
    files: ['src/**/*.{js,jsx}', 'middleware.js', 'api/**/*.js'],
    languageOptions: {
      ecmaVersion: 'latest',
      sourceType: 'module',
      parserOptions: { ecmaFeatures: { jsx: true } },
      globals: { ...globals.browser, ...globals.node },
    },
    // 규칙은 oxlint가 본다. 소스의 eslint-disable react-hooks/... 주석이 알아보도록 등록만 한다.
    plugins: { 'react-hooks': reactHooks },
    rules: {
      'no-restricted-syntax': ['error',
        { selector: 'JSXText[value=/[^니]다\\.?\\s*$/]', message: msg('평서형 "…다."로 끝난다. "…요", "…세요", "…니다"로 쓴다') },
        { selector: `JSXText[value=${DEV_WORDS}]`, message: msg('개발자 말(대조, 표기, 파서, 관측, 판독, 추정, 실측, 정정)') },
        { selector: 'JSXText[value=/\\d+시(\\s*\\d+분)?(?!\\s*(오픈|부터|까지|~|이전|이후|전|후|간))/]', message: msg('시각 뒤에 "오픈", "부터", "까지"가 없다(예: 오전 10시 오픈)') },
        // 이벤트 이름은 고정 문자열이어야 API 허용 목록(ALLOWED_EVENTS)과 맞출 수 있다(verify-analytics-event-contract.mjs).
        { selector: "CallExpression[callee.name='track'] > :first-child:not(Literal)", message: 'track()의 이벤트 이름은 고정 문자열로 쓴다' },
      ],
      'no-restricted-imports': ['error', { paths: [{ name: 'posthog-js', message: 'posthog-js는 src/posthog.js에서만 import한다' }],
        patterns: [{ group: ['posthog-js/*'], message: 'posthog-js는 src/posthog.js에서만 import한다' }] }],
    },
  },
  { files: ['src/posthog.js'], rules: { 'no-restricted-imports': 'off' } },
  { files: ['src/analytics.js', 'src/**/*.test.{js,jsx}'], rules: { 'no-restricted-syntax': 'off' } },
]
