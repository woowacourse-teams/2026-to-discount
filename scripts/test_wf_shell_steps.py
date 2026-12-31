"""세션 워크플로(wf-*.yml)의 셸 단계 시험. 단계를 YAML에서 꺼내 가짜 gh와 함께 실제 bash로 돌린다."""
import json
import os
import re
import shlex
import shutil
import subprocess
import tempfile
import textwrap
import unittest
from pathlib import Path

WORKFLOWS = Path(__file__).resolve().parent.parent / '.github' / 'workflows'
SPEC = '# 설계\n\n## 만지는 경로\n\n- `{}`\n- `docs/a.md`\n\n## 시험\n'


def step(workflow, name):
    """이름이 name인 단계의 run 블록."""
    text = (WORKFLOWS / workflow).read_text(encoding='utf-8')
    m = re.search(r'^      - name: ' + re.escape(name) + r'\n(?:        .*\n)*?        run: \|\n((?:          .*\n|\n)+)', text, re.M)
    assert m, f'{workflow}에서 "{name}" 단계를 못 찾았다'
    assert '${{' not in m[1], '셸에 식을 끼우지 않고 env로 넘긴다'
    return textwrap.dedent(m[1])


def run(script, replies=(), cwd=None, **env):
    """script를 GitHub처럼 bash -e로 돌린다. replies는 (gh 인자에 든 글자, 출력, 종료 코드). 돌려주는 것: 종료 코드, 로그, gh 호출들, GITHUB_OUTPUT."""
    with tempfile.TemporaryDirectory() as d:
        d = Path(d)
        cases = ''.join(f"  *{shlex.quote(k)}*) printf '%s\\n' {shlex.quote(out)}; exit {rc};;\n" for k, out, rc in replies)
        (d / 'gh').write_text('#!/usr/bin/env bash\nprintf \'%s\\n\' "$*" >> "$GH_LOG"\n'
                              f'case "$*" in\n{cases}  *) exit 0;;\nesac\n', encoding='utf-8', newline='\n')
        (d / 'gh').chmod(0o755)
        (d / 's.sh').write_text(script, encoding='utf-8', newline='\n')
        for f in ('calls', 'out'):
            (d / f).touch()
        full = {**os.environ, 'PATH': f'{d}{os.pathsep}{os.environ["PATH"]}', 'GH_LOG': (d / 'calls').as_posix(),
                'GITHUB_OUTPUT': (d / 'out').as_posix(), 'RUNNER_TEMP': d.as_posix(), 'GH_REPO': 'o/r', 'ISSUE': '7', 'PR': '8', **env}
        p = subprocess.run([shutil.which('bash'), '-e', (d / 's.sh').as_posix()], env=full, cwd=cwd, capture_output=True, text=True, encoding='utf-8')
        fail = d / 'fail.md'
        return (p.returncode, p.stdout + p.stderr, (d / 'calls').read_text(encoding='utf-8'), (d / 'out').read_text(encoding='utf-8'),
                fail.read_text(encoding='utf-8') if fail.exists() else '')


class ConfirmLabelTest(unittest.TestCase):
    def go(self, body, *more):
        return run(step('wf-summary.yml', '확인대기 라벨'), [('api repos/o/r/pulls/8', body, 0), *more])

    def test_line_adds_label(self):
        rc, log, calls, *_ = self.go('본문\n## 결과\n바꾼 것\n확인대기: 표, 회차 로그에서, 내일 뒤\n확인대기: 하나 더')
        self.assertEqual(rc, 0, log)
        self.assertIn('확인대기 줄: 2', log)
        self.assertIn('issue edit 7 --add-label 확인대기', calls)

    def test_label_already_exists(self):
        rc, log, calls, *_ = self.go('## 결과\n확인대기: 표', ('label create', '', 1))
        self.assertEqual(rc, 0, log)
        self.assertIn('issue edit 7 --add-label 확인대기', calls)

    def test_label_add_failure_is_visible(self):
        self.assertNotEqual(self.go('## 결과\n확인대기: 표', ('issue edit', '', 1))[0], 0)

    def test_no_label(self):
        for body, says in (('## 결과\n다 확인함. 끝 조건 미확인 없음', '확인대기 줄: 0'),
                           ('확인대기: 결과 절 밖의 줄\n## 결과\n- 확인대기: 목록 줄', '확인대기 줄: 0'),
                           ('결과 절이 없는 본문', '결과 절이 없어'), ('', '결과 절이 없어')):
            with self.subTest(body=body):
                rc, log, calls, *_ = self.go(body)
                self.assertEqual(rc, 0, log)
                self.assertIn(says, log)
                self.assertNotIn('label', calls)

    def test_body_read_failure_is_visible(self):
        rc, _, calls, *_ = run(step('wf-summary.yml', '확인대기 라벨'), [('api', '', 1)])
        self.assertNotEqual(rc, 0)
        self.assertNotIn('label', calls)


class LocalOnlyTest(unittest.TestCase):
    def go(self, spec, *first):
        return run(step('wf-implement.yml', '로컬 전용 설계인지 확인'),
                   [*first, ('matching-refs', 'refs/heads/feat/7-x', 0), ('contents/docs/specs/issue-7-x.md', spec, 0),
                    ('contents/docs/specs', 'docs/specs/issue-7-x.md', 0)], SPEC='docs/specs/issue-7')

    def test_agents_path_backs_off(self):
        rc, log, calls, out, _ = self.go(SPEC.format('.claude/agents/designer.md'))
        self.assertEqual(rc, 0, log)
        self.assertIn('만지는 경로 2줄 읽음', log)
        self.assertEqual(out, 'local=true\n')
        edits = [c for c in calls.splitlines() if c.startswith('issue edit')]
        self.assertEqual(edits, ['issue edit 7 --add-label local', 'issue edit 7 --add-label local-queue'])
        self.assertIn('issue comment 7', calls)

    def test_missing_queue_label(self):
        # local은 남고 물러나되, 꺼내 갈 표시가 없다는 것을 댓글과 실패로 드러낸다.
        rc, _, calls, out, _ = self.go(SPEC.format('.claude/agents/designer.md'), ('--add-label local-queue', '', 1))
        self.assertNotEqual(rc, 0)
        self.assertEqual(out, 'local=true\n')
        self.assertIn('달지 못했다', calls)

    def test_goes_on_in_cloud(self):
        elsewhere = SPEC.format('scripts/a.py') + '\n## 배경\n- `.claude/agents/designer.md`\n'
        for name, spec, first, says in (
                ('다른 경로', elsewhere, (), '2줄 읽음'),
                ('절 없음', '# 설계\n- `.claude/agents/x.md`\n', (), '절이나 경로 줄 없음'),
                ('경로 줄 없음', '## 만지는 경로\n\n없음\n', (), '절이나 경로 줄 없음'),
                ('브랜치 없음', '', (('matching-refs', '', 0),), '설계 브랜치 없음'),
                ('조회 실패', '', (('matching-refs', '', 1),), '설계 브랜치 조회 실패'),
                ('문서 조회 실패', '', (('issue-7-x.md', '', 1),), '설계 문서 조회 실패')):
            with self.subTest(name):
                rc, log, calls, out, _ = self.go(spec, *first)
                self.assertEqual((rc, out), (0, ''), log)
                self.assertIn(says, log)
                self.assertNotIn('issue ', calls)


class FollowupFailureTest(unittest.TestCase):
    def test_comment(self):
        url = 'https://github.com/o/r/actions/runs/9'
        rc, log, calls, _, body = run(step('wf-followups.yml', '실패하면 PR 댓글'), RUN_URL=url, RUN_ID='9')
        self.assertEqual(rc, 0, log)
        self.assertEqual(calls.count('pr comment 8 -R o/r'), 1)
        self.assertIn(url, body)
        self.assertIn('`gh run rerun 9 -R o/r`', body)
        self.assertNotIn('issue-buffer:v1', body)  # 버퍼 댓글로 읽히면 안 된다


class ResultCommentReviewLineTest(unittest.TestCase):
    """남은 리뷰 지적 줄(#620). 둘째 줄은 꼴이 맞고 합이 첫 줄과 같을 때만 보인다."""
    SHA = 'a' * 40

    def line(self, reviews):
        """결과 댓글 본문에서 '남은 리뷰 지적:' 줄. reviews는 None이면 조회 실패."""
        script = step('wf-result-comment.yml', '결과 모아 댓글') + '\ncat "$RUNNER_TEMP/result.md"\n'
        raw = json.dumps(reviews, ensure_ascii=False)
        replies = [('pr list', '5', 0), ('pr view', self.SHA, 0), ('/reviews', raw, 0 if reviews is not None else 1)]
        rc, log, *_ = run(script, replies, REPO='o/r', BRANCH='feat/x', FOOTER='')
        self.assertEqual(rc, 0, log)
        return next(l for l in log.splitlines() if l.startswith('남은 리뷰 지적:'))

    def rv(self, body):
        return {'user': {'login': 'github-actions[bot]'}, 'commit_id': self.SHA, 'body': body}

    def test_kinds_shown_only_when_valid(self):
        for name, body, want in (
                ('합 일치', '리뷰: 지적 2건\n결함 1, 시험 1, 문서 0\n본문', '남은 리뷰 지적: 지적 2건 (결함 1, 시험 1, 문서 0)'),
                ('합 불일치', '리뷰: 지적 2건\n결함 1, 시험 0, 문서 0\n본문', '남은 리뷰 지적: 지적 2건'),
                ('꼴 다름', '리뷰: 지적 2건\n결함 1, 시험 1\n본문', '남은 리뷰 지적: 지적 2건'),
                ('CRLF', '리뷰: 지적 2건\r\n결함 1, 시험 1, 문서 0\r\n본문', '남은 리뷰 지적: 지적 2건 (결함 1, 시험 1, 문서 0)'),
                ('둘째 줄 없음', '리뷰: 지적 2건', '남은 리뷰 지적: 지적 2건'),
                ('지적 없음', '리뷰: 지적 없음', '남은 리뷰 지적: 지적 없음')):
            with self.subTest(name):
                self.assertEqual(self.line([self.rv(body)]), want)

    def test_no_review_and_read_failure(self):
        self.assertEqual(self.line([]), '남은 리뷰 지적: 리뷰 없음')
        self.assertEqual(self.line(None), '남은 리뷰 지적: 리뷰 조회 실패')


class ReviewCheckoutTest(unittest.TestCase):
    def test_checks_out_commit_pushed_after_event(self):
        def git(*a, cwd):
            return subprocess.run(['git', '-c', 'user.name=t', '-c', 'user.email=t@t', *a], cwd=cwd, check=True,
                                  capture_output=True, text=True, encoding='utf-8').stdout.strip()
        with tempfile.TemporaryDirectory() as d:
            src, work = Path(d) / 'src', Path(d) / 'work'
            src.mkdir()
            git('init', '-q', cwd=src)
            git('commit', '-q', '--allow-empty', '-m', 'event', cwd=src)
            git('clone', '-q', str(src), str(work), cwd=d)
            (src / 'new.txt').write_text('new')
            git('add', 'new.txt', cwd=src)
            git('commit', '-q', '-m', 'late push', cwd=src)
            sha = git('rev-parse', 'HEAD', cwd=src)
            rc, log, *_ = run(step('wf-review.yml', '리뷰할 커밋으로 체크아웃'), cwd=work, REVIEW_SHA=sha)
            self.assertEqual(rc, 0, log)
            self.assertEqual(git('rev-parse', 'HEAD', cwd=work), sha)
            self.assertTrue((work / 'new.txt').exists())


if __name__ == '__main__':
    unittest.main()
