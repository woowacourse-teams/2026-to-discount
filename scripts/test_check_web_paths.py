"""check-web.yml 의 paths 목록과 웹 시험이 실제로 읽는 api/ 파일을 맞댄다(#623).

웹 시험은 web/ 밖의 api/ 파일을 읽어 계약을 본다. paths 에 그 파일이 없으면 API만 바꾼 PR에서
웹 검사가 안 돌고, 목록에만 있고 시험이 안 읽으면 쓸데없이 돈다. 둘 다 여기서 잡는다.
PyYAML 은 구조 검사 워크플로에 설치되지 않으므로 쓰지 않는다.
"""
import posixpath
import re
import unittest
from fnmatch import fnmatchcase
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
WORKFLOW = ROOT / '.github' / 'workflows' / 'check-web.yml'
# 지금까지 찾은 수. 이보다 적으면 수집 정규식이 깨진 것이다(0건 통과 방지).
KNOWN_MIN = 9

API_FILE_CALL = re.compile(r'apiFile\(([^)]*)\)')
STRING_ARG = re.compile(r"""['"]([^'"]+)['"]""")
URL_TO_API = re.compile(r"""new URL\(\s*['"]([^'"]*\.\./api/[^'"]+)['"]\s*,\s*import\.meta\.url""")


def web_sources():
    web = ROOT / 'web'
    yield from sorted((web / 'src').rglob('*.js'))
    yield from sorted((web / 'src').rglob('*.jsx'))
    yield from sorted((web / 'scripts').glob('*.mjs'))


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
    # GitHub 글롭: ** 는 / 를 넘고, 글자 하나짜리 * 도 여기서는 같이 넘겨도 충분하다.
    return fnmatchcase(path, pattern.replace('**', '*'))


class CheckWebPathsTest(unittest.TestCase):
    def test_positive_signal_finds_known_reads(self):
        found = collect_read_paths()
        self.assertGreaterEqual(len(found), KNOWN_MIN, f'웹이 읽는 api 파일을 {len(found)}건만 찾았다(수집 정규식 점검): {sorted(found)}')
        self.assertIn('api/src/main/java/com/discounttracker/analytics/EventController.java', found)

    def test_read_files_exist(self):
        missing = [p for p in collect_read_paths() if not (ROOT / p).is_file()]
        self.assertEqual(missing, [], f'웹이 읽는다는 파일이 없다(경로를 잘못 풀었거나 파일이 옮겨졌다): {missing}')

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
