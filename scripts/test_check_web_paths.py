"""check-web.yml 의 paths 목록과 웹 시험이 실제로 읽는 api/ 파일을 맞댄다(#623).

웹 시험은 web/ 밖의 api/ 파일을 읽어 계약을 본다. paths 에 그 파일이 없으면 API만 바꾼 PR에서
웹 검사가 안 돌고, 목록에만 있고 시험이 안 읽으면 쓸데없이 돈다. 둘 다 여기서 잡는다.
PyYAML 은 구조 검사 워크플로에 설치되지 않으므로 쓰지 않는다.
"""
import os
import posixpath
import re
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
WORKFLOW = ROOT / '.github' / 'workflows' / 'check-web.yml'
# 지금까지 찾은 수. 이보다 적으면 수집 정규식이 깨진 것이다(0건 통과 방지).
KNOWN_MIN = 9

API_FILE_CALL = re.compile(r'apiFile\(([^)]*)\)')
STRING_ARG = re.compile(r"""['"]([^'"]+)['"]""")
# apiFile 인자가 모두 문자열 상수인 꼴. 변수나 백틱이 섞이면 어느 파일을 읽는지 글자로 알 수 없다.
ALL_STRINGS = re.compile(r"""\s*(?:['"][^'"]+['"]\s*,?\s*)+""")
URL_TO_API = re.compile(r"""new URL\(\s*['"]([^'"]*\.\./api/[^'"]+)['"]\s*,\s*import\.meta\.url""")


# 수집하는 두 꼴이 아닌데 api/ 를 가리킬 수 있는 글자. 'api' 조각, 'api/src… 경로, ../api 폴더, apiDir() 직접 호출.
# ../api 뒤는 / 나 따옴표만 본다. '../../api.js'(web/src/api.js 가져오기)는 폴더가 아니다.
API_HINT = re.compile(r"""['"]api['"]|['"`]api/src/|\.\./api(?:/|['"])|\bapiDir\(""")
# 위 글자가 있지만 api/ 저장소 파일을 읽는 자리가 아닌 줄. (파일, 앞뒤 공백을 뺀 줄) -> 이유.
# 줄 단위로 둔다. 같은 파일에 새 읽기 자리가 생기면 그 줄은 여기 없으므로 실패한다.
KNOWN_NON_READS = {
    ('web/scripts/api-repo.mjs', "path.join(WEB, '..', 'api'),"): 'apiFile 이 쓰는 api 폴더 후보(apiFile 읽기는 따로 수집한다)',
    ('web/scripts/api-repo.mjs', 'export function apiDir() {'): 'apiDir 정의',
    ('web/scripts/api-repo.mjs', 'return path.join(apiDir(), ...parts)'): 'apiFile 정의',
    ('web/src/ssrHome.test.js', "const ssr = await readFile(path.join(web, 'api', 'ssr.js'), 'utf8')"): 'web/api/ssr.js(웹 안의 Vercel 함수)를 읽는다',
    ('web/src/ssrFallback.test.js', "entryPoints: [path.join(web, 'api', 'ssr.js')], outfile: out, bundle: true, format: 'esm', platform: 'node', logLevel: 'silent',"): 'web/api/ssr.js(웹 안의 Vercel 함수)를 묶는다',
}
SKIP_DIRS = {'node_modules', 'dist', '.vercel'}
SOURCE_SUFFIXES = {'.js', '.jsx', '.mjs', '.cjs'}


def web_sources():
    """web/ 아래 모든 js 계열 파일(의존성, 빌드 결과 제외). npm test 가 도는 하위 폴더도 포함한다."""
    found = []
    for dirpath, dirnames, filenames in os.walk(ROOT / 'web'):
        dirnames[:] = [d for d in dirnames if d not in SKIP_DIRS]  # node_modules 는 들어가지도 않는다
        found += [Path(dirpath) / f for f in filenames if Path(f).suffix in SOURCE_SUFFIXES]
    return sorted(found)


def unknown_api_hints():
    """api/ 를 가리킬 수 있는데 수집하는 두 꼴로 잡히지 않는 줄. (파일, 줄 번호, 줄)."""
    result = []
    for src in web_sources():
        rel_src = src.relative_to(ROOT).as_posix()
        for no, line in enumerate(src.read_text(encoding='utf-8').splitlines(), 1):
            if not API_HINT.search(line) or URL_TO_API.search(line):
                continue
            if (rel_src, line.strip()) in KNOWN_NON_READS:
                continue
            result.append((rel_src, no, line.strip()))
    return result


def collect_read_paths():
    """웹 시험이 읽는 api/ 파일의 저장소 상대 경로 -> 읽는 파일들."""
    found = {}
    for src in web_sources():
        text = src.read_text(encoding='utf-8')
        rel_src = src.relative_to(ROOT).as_posix()
        for m in API_FILE_CALL.finditer(text):
            parts = STRING_ARG.findall(m.group(1))
            if parts:
                found.setdefault('api/' + '/'.join(parts), set()).add(rel_src)
        for m in URL_TO_API.finditer(text):
            target = posixpath.normpath(posixpath.join(posixpath.dirname(rel_src), m.group(1)))
            found.setdefault(target, set()).add(rel_src)
    return found


def unreadable_api_file_calls():
    """인자가 문자열 상수만이 아니라서 읽는 파일을 못 모으는 apiFile 호출. 정의 줄(...parts)은 뺀다."""
    return [(src.relative_to(ROOT).as_posix(), m.group(0)) for src in web_sources()
            for m in API_FILE_CALL.finditer(src.read_text(encoding='utf-8'))
            if not ALL_STRINGS.fullmatch(m.group(1))
            and (src.relative_to(ROOT).as_posix(), m.group(0)) != ('web/scripts/api-repo.mjs', 'apiFile(...parts)')]


def workflow_paths():
    """on.pull_request.paths, on.push.paths 를 꺼낸다(한 줄짜리 흐름 목록, 또는 여러 줄 - 목록)."""
    lines = WORKFLOW.read_text(encoding='utf-8').splitlines()
    result = {}
    section = None
    i = 0
    while i < len(lines):
        line = lines[i]
        m = re.match(r'^  (pull_request|push):\s*$', line)
        if m:
            section = m.group(1)
        elif re.match(r'^\S', line):
            section = None
        if section and re.match(r'^    paths:', line):
            rest = line.split(':', 1)[1].strip()
            if rest.startswith('['):
                buf = rest
                while ']' not in buf:
                    i += 1
                    buf += ' ' + lines[i].strip()
                items = STRING_ARG.findall(buf.split(']')[0])
            else:
                items = []
                while i + 1 < len(lines) and re.match(r'^\s+-\s', lines[i + 1]):
                    i += 1
                    items += STRING_ARG.findall(lines[i]) or [lines[i].split('-', 1)[1].strip()]
            result[section] = items
        i += 1
    return result


def matches(pattern, path):
    # GitHub 글롭: ** 는 / 를 넘고 * 는 넘지 않는다. fnmatch 의 * 는 / 를 넘으므로 정규식으로 맞댄다.
    parts = ['.*' if t == '**' else '[^/]*' if t == '*' else re.escape(t) for t in re.split(r'(\*\*|\*)', pattern)]
    return re.fullmatch(''.join(parts), path) is not None


class CheckWebPathsTest(unittest.TestCase):
    def test_positive_signal_finds_known_reads(self):
        found = collect_read_paths()
        self.assertGreaterEqual(len(found), KNOWN_MIN, f'웹이 읽는 api 파일을 {len(found)}건만 찾았다(수집 정규식 점검): {sorted(found)}')
        self.assertIn('api/src/main/java/com/discounttracker/analytics/EventController.java', found)

    def test_sources_include_nested_scripts(self):
        # 양성 신호: npm test 가 직접 돌리는 하위 폴더 시험도 훑는다.
        rels = {s.relative_to(ROOT).as_posix() for s in web_sources()}
        self.assertIn('web/scripts/dev/load-tbt.test.mjs', rels)
        self.assertIn('web/src/report.test.js', rels)
        self.assertIn('web/scripts/api-repo.mjs', rels)
        self.assertFalse(any('/node_modules/' in r for r in rels))

    def test_no_unknown_api_read_form(self):
        unknown = unknown_api_hints()
        self.assertEqual(unknown, [], 'api/ 를 가리키는 줄인데 apiFile(...) 나 new URL(\'../../api/...\') 꼴이 아니다. '
                         'apiFile 로 바꾸거나, 읽기가 아니면 KNOWN_NON_READS 에 이유와 함께 더한다: ' + repr(unknown))

    def test_api_file_args_are_string_constants(self):
        self.assertEqual(unreadable_api_file_calls(), [], 'apiFile 인자는 문자열 상수로만 쓴다(변수, 백틱이면 읽는 파일을 못 모은다)')
        for bad in ('...CONTRACT', 'p', '`src/x`', "'src', name"):
            self.assertIsNone(ALL_STRINGS.fullmatch(bad), bad)

    def test_repo_root_path_is_a_hint(self):
        self.assertRegex("path.join(REPO, 'api/src/main/resources/brands.yml')", API_HINT)

    def test_known_non_reads_still_present(self):
        # 예외 목록이 낡으면 지워야 한다. 남은 예외는 실제 줄과 맞아야 한다.
        present = set()
        for src in web_sources():
            rel_src = src.relative_to(ROOT).as_posix()
            for line in src.read_text(encoding='utf-8').splitlines():
                if API_HINT.search(line):
                    present.add((rel_src, line.strip()))
        stale = [k for k in KNOWN_NON_READS if k not in present]
        self.assertEqual(stale, [], f'KNOWN_NON_READS 에 있지만 더는 없는 줄: {stale}')

    def test_read_files_exist(self):
        missing = [p for p in collect_read_paths() if not (ROOT / p).is_file()]
        self.assertEqual(missing, [], f'웹이 읽는다는 파일이 없다(경로를 잘못 풀었거나 파일이 옮겨졌다): {missing}')

    def test_single_star_stays_in_folder(self):
        self.assertTrue(matches('api/c/**', 'api/c/sub/x.json'))
        self.assertTrue(matches('api/c/*', 'api/c/x.json'))
        self.assertFalse(matches('api/c/*', 'api/c/sub/x.json'))

    def test_pull_request_and_push_paths_equal(self):
        paths = workflow_paths()
        self.assertTrue(paths.get('pull_request'), 'pull_request paths 를 못 읽었다')
        self.assertTrue(paths.get('push'), 'push paths 를 못 읽었다')
        self.assertEqual(paths['pull_request'], paths['push'])

    def test_every_read_file_is_in_paths(self):
        patterns = workflow_paths()['pull_request']
        uncovered = {p: sorted(s) for p, s in collect_read_paths().items()
                     if not any(matches(pat, p) for pat in patterns)}
        self.assertEqual(uncovered, {}, f'check-web.yml paths 에 없는 파일(읽는 시험): {uncovered}')

    def test_no_stale_api_pattern(self):
        read = list(collect_read_paths())
        stale = [pat for pat in workflow_paths()['pull_request']
                 if pat.startswith('api/') and not any(matches(pat, p) for p in read)]
        self.assertEqual(stale, [], f'paths 에 있지만 웹 시험이 안 읽는 api 패턴: {stale}')


if __name__ == '__main__':
    unittest.main()
