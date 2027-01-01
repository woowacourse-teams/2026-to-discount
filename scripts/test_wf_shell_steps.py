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


class PriorReviewInputTest(unittest.TestCase):
    """재리뷰 입력(#622). 실제 git 저장소(A→B)와 가짜 gh로 돌린다."""
    BOT = 'github-actions[bot]'

    def git(self, *a, cwd):
        return subprocess.run(['git', '-c', 'user.name=t', '-c', 'user.email=t@t', *a], cwd=cwd, check=True,
                              capture_output=True, text=True, encoding='utf-8').stdout.strip()

    def commit(self, w, name, text, msg):
        (w / name).write_text(text)
        self.git('add', name, cwd=w)
        self.git('commit', '-q', '-m', msg, cwd=w)
        return self.git('rev-parse', 'HEAD', cwd=w)

    def linear(self, w):
        """A→B. PR이 f.txt만 바꾼다. 돌려주는 것: A, REVIEW_SHA."""
        self.commit(w, 'g.txt', 'x\n', 'M0')
        self.git('branch', '-M', 'main', cwd=w)
        self.git('checkout', '-q', '-b', 'pr', cwd=w)
        a = self.commit(w, 'f.txt', 'a\n', 'A')
        b = self.commit(w, 'f.txt', 'a\nb\n', 'B')
        return a, b

    def merged_main(self, w):
        """M0 → A(PR, f.txt, 앞 리뷰) / M1(main, g.txt) → A에 M1 병합 → C(PR, f.txt)."""
        self.commit(w, 'g.txt', 'x\n', 'M0')
        self.git('branch', '-M', 'main', cwd=w)
        self.git('checkout', '-q', '-b', 'pr', cwd=w)
        a = self.commit(w, 'f.txt', 'a\n', 'A')
        self.git('checkout', '-q', 'main', cwd=w)
        self.commit(w, 'g.txt', 'x\nfrom main\n', 'M1')
        self.git('checkout', '-q', 'pr', cwd=w)
        self.git('-c', 'core.editor=true', 'merge', '-q', '--no-edit', 'main', cwd=w)
        return a, self.commit(w, 'f.txt', 'a\nfix\n', 'C')

    def deleted_and_korean(self, w):
        """A에서 넣은 t.txt를 앞 리뷰 뒤 지우고, 한글 이름 파일을 고친다."""
        self.commit(w, 'g.txt', 'x\n', 'M0')
        self.git('branch', '-M', 'main', cwd=w)
        self.git('checkout', '-q', '-b', 'pr', cwd=w)
        self.commit(w, 't.txt', 'my test\n', 'A0')
        a = self.commit(w, '한글 이름.txt', 'a\n', 'A')
        self.git('rm', '-q', 't.txt', cwd=w)
        return a, self.commit(w, '한글 이름.txt', 'a\nkorean\n', 'B')

    def go(self, reviews, comments=((), 0), build=None, base=True):
        """reviews: 리뷰 dict 목록(None이면 조회 실패). commit_id 'A'는 앞 커밋, 'B'는 REVIEW_SHA로 바뀐다.
        build: 저장소를 만드는 함수(기본 linear). base: False면 origin/main이 없다."""
        with tempfile.TemporaryDirectory() as d:
            w = Path(d) / 'w'
            w.mkdir()
            self.git('init', '-q', cwd=w)
            a, b = (build or self.linear)(w)
            if base:
                self.git('update-ref', 'refs/remotes/origin/main', 'main', cwd=w)
            sub = {'A': a, 'B': b}
            raw = '\n'.join(json.dumps({**r, 'commit_id': sub.get(r['commit_id'], r['commit_id'])}, ensure_ascii=False)
                            for r in (reviews or []))
            cm = '\n'.join(json.dumps(c, ensure_ascii=False) for c in comments[0])
            genv = Path(d) / 'genv'
            genv.touch()
            tmp = Path(d) / 'tmp'
            tmp.mkdir()
            rc, log, calls, *_ = run(step('wf-review.yml', '앞 리뷰 입력 준비'),
                                     [('/comments', cm, comments[1]), ('reviews?per', raw, 0 if reviews is not None else 1)],
                                     cwd=w, REVIEW_SHA=b, BASE='main', GITHUB_ENV=genv.as_posix(), RUNNER_TEMP=tmp.as_posix())
            self.files = {n: (tmp / n).read_text(encoding='utf-8') if (tmp / n).exists() else None
                          for n in ('prior-review.md', 'delta.diff')}
            self.want_diff = self.git('diff', a, b, '--', 'f.txt', cwd=w)
            return rc, log, a, b, genv.read_text(encoding='utf-8')

    def rv(self, body='리뷰: 지적 1건', sha='A', user=None, id=11, at='2027-01-01T00:00:00Z'):
        return {'id': id, 'user': {'login': user or self.BOT}, 'commit_id': sha, 'body': body, 'submitted_at': at}

    def test_rereview(self):
        c = {'path': 'f.txt', 'line': 2, 'body': '[결함] 줄 지적'}
        rc, log, a, b, env = self.go([self.rv()], ([c], 0))
        self.assertEqual(rc, 0, log)
        self.assertIn(f'재리뷰: 앞 리뷰 11 @{a[:7]}, 변경분 ', log)
        self.assertIn('REVIEW_MODE=rereview', env)
        prior = self.files['prior-review.md']
        for s in ('리뷰: 지적 1건', 'f.txt:2', '[결함] 줄 지적', a):
            self.assertIn(s, prior)
        self.assertEqual(self.files['delta.diff'].strip(), self.want_diff)

    def test_full_review_cases(self):
        for name, reviews, says in (
                ('앞 리뷰 없음', [], '앞 리뷰 없음'),
                ('작성자 다름', [self.rv(user='someone')], '앞 리뷰 없음'),
                ('첫 줄 다름', [self.rv(body='요약\n리뷰: 지적 1건')], '앞 리뷰 없음'),
                ('같은 커밋', [self.rv(sha='B')], '같은 커밋'),
                ('저장소에 없는 커밋', [self.rv(sha='f' * 40)], '조상 아님'),
                ('리뷰 목록 조회 실패', None, '리뷰 목록 조회 실패')):
            with self.subTest(name):
                rc, log, _, _, env = self.go(reviews)
                self.assertEqual(rc, 0, log)
                self.assertIn(f'전체 리뷰: {says}', log)
                self.assertIn('REVIEW_MODE=full', env)
                self.assertNotIn('rereview', env)
                self.assertEqual(self.files, {'prior-review.md': None, 'delta.diff': None})

    def test_comment_failure_is_full_review(self):
        rc, log, _, _, env = self.go([self.rv()], ([], 1))
        self.assertEqual(rc, 0, log)
        self.assertIn('전체 리뷰: 줄 댓글 조회 실패', log)
        self.assertNotIn('rereview', env)
        self.assertEqual(self.files, {'prior-review.md': None, 'delta.diff': None})

    def test_last_of_many(self):
        rc, log, a, _, _ = self.go([self.rv(id=2, at='2027-01-01T01:00:00Z'), self.rv(id=1, at='2027-01-01T00:00:00Z')])
        self.assertEqual(rc, 0, log)
        self.assertIn('재리뷰: 앞 리뷰 2 ', log)

    def test_latest_unusable_does_not_fall_back_to_older(self):
        # 가장 늦은 리뷰를 못 쓰면 옛 리뷰(A)로 내려가지 않는다. 내려가면 가장 늦은 리뷰의 지적이 빠진다.
        older = self.rv(id=1, sha='A', at='2027-01-01T00:00:00Z')
        for name, latest, says in (
                ('같은 커밋에서 다시 부름', self.rv(id=2, sha='B', at='2027-01-01T01:00:00Z'), '같은 커밋'),
                ('최신 커밋이 강제 push로 사라짐', self.rv(id=2, sha='e' * 40, at='2027-01-01T01:00:00Z'), '조상 아님')):
            with self.subTest(name):
                rc, log, _, _, env = self.go([older, latest])
                self.assertEqual(rc, 0, log)
                self.assertIn(f'전체 리뷰: {says}', log)
                self.assertNotIn('rereview', env)
                self.assertEqual(self.files, {'prior-review.md': None, 'delta.diff': None})

    def test_main_merge_is_not_in_delta(self):
        rc, log, a, _, env = self.go([self.rv()], build=self.merged_main)
        self.assertEqual(rc, 0, log)
        self.assertIn('REVIEW_MODE=rereview', env)
        delta = self.files['delta.diff']
        self.assertIn('+fix', delta)  # 양성 신호: PR 파일의 변경은 들어 있다
        self.assertEqual(delta.strip(), self.want_diff)
        self.assertNotIn('g.txt', delta)
        self.assertNotIn('from main', delta)

    def test_deleted_and_korean_files_are_in_delta(self):
        rc, log, _, _, env = self.go([self.rv()], build=self.deleted_and_korean)
        self.assertIn('REVIEW_MODE=rereview', env, log)
        self.assertIn('-my test', self.files['delta.diff'])
        self.assertIn('+korean', self.files['delta.diff'])

    def test_unreadable_pr_files_is_full_review(self):
        rc, log, _, _, env = self.go([self.rv()], base=False)
        self.assertEqual(rc, 0, log)
        self.assertIn('전체 리뷰: PR 파일 목록 실패', log)
        self.assertNotIn('rereview', env)
        self.assertEqual(self.files, {'prior-review.md': None, 'delta.diff': None})


if __name__ == '__main__':
    unittest.main()
