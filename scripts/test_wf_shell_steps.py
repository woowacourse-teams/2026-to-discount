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
        # --input <파일>이 있으면 그 내용을 한 줄 JSON으로 호출 줄 끝에 덧붙인다. 같은 인자로 두 번 부르는 호출을 본문으로 가른다.
        (d / 'gh').write_text('#!/usr/bin/env bash\nline="$*"; prev=""\n'
                              'for a in "$@"; do if [ "$prev" = --input ]; then line="$line $(jq -c . "$a")"; fi; prev="$a"; done\n'
                              'printf \'%s\\n\' "$line" >> "$GH_LOG"\n'
                              f'case "$line" in\n{cases}  *) exit 0;;\nesac\n', encoding='utf-8', newline='\n')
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

    def test_counts_lines_without_a_date_and_still_labels(self):
        """#638: 날짜가 없어도 라벨은 붙고, 없는 줄 수만 기록에 남는다. 날짜는 마지막 쉼표 뒤(언제)만 센다."""
        for body, says in (('확인대기: 표, 회차 로그에서, 2027-01-09 뒤\n확인대기: 표, 로그에서, 다음 배포 뒤', '확인대기 줄: 2, 날짜 없는 줄: 1'),
                           ('확인대기: 표, 회차 로그에서, 2027-01-09 뒤', '확인대기 줄: 1, 날짜 없는 줄: 0'),
                           ('확인대기: 표, 2027-01-01 회차 로그에서, 그 회차 뒤', '확인대기 줄: 1, 날짜 없는 줄: 1'),
                           ('확인대기: 표', '확인대기 줄: 1, 날짜 없는 줄: 1')):
            with self.subTest(body=body):
                rc, log, calls, *_ = self.go('## 결과\n' + body)
                self.assertEqual(rc, 0, log)
                self.assertIn(says, log)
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


KEEP_WORKFLOWS = ('wf-design.yml', 'wf-implement.yml', 'wf-reflect.yml')
BRANCH = 'feat/7-x'


def git(*a, cwd, check=True):
    return subprocess.run(['git', '-c', 'user.name=t', '-c', 'user.email=t@t', '-c', 'commit.gpgsign=false', *a], cwd=cwd,
                          check=check, capture_output=True, text=True, encoding='utf-8').stdout.strip()


def commit(w, name, text, msg):
    (w / name).write_bytes(text.encode('utf-8'))
    git('add', name, cwd=w)
    git('commit', '-q', '-m', msg, cwd=w)
    return git('rev-parse', 'HEAD', cwd=w)


def cond(workflow, name):
    """이름이 name인 단계의 if: 식."""
    text = (WORKFLOWS / workflow).read_text(encoding='utf-8')
    m = re.search(r'^      - name: ' + re.escape(name) + r'\n(?:        .*\n)*?        if: (.*)\n', text, re.M)
    assert m, f'{workflow}에서 "{name}" 단계의 if를 못 찾았다'
    return m[1]


def checkout_cond(workflow):
    """"세션 커밋 보관" 뒤 첫 checkout 단계의 if: 식."""
    text = (WORKFLOWS / workflow).read_text(encoding='utf-8')
    text = text[text.index('      - name: 세션 커밋 보관\n'):]
    m = re.search(r'^      - if: (.*)\n        uses: actions/checkout', text, re.M)
    assert m, f'{workflow}에서 보관 뒤 checkout 단계를 못 찾았다'
    return m[1]


class GitCase(unittest.TestCase):
    def tmp(self):
        d = tempfile.mkdtemp()
        self.addCleanup(shutil.rmtree, d, True)
        return Path(d)

    def repo(self, root, branch=BRANCH, name='work'):
        """main에 base 커밋 하나, origin/main 참조, branch 체크아웃. 돌려주는 것: 저장소 경로."""
        w = root / name
        w.mkdir()
        git('init', '-q', '-b', 'main', cwd=w)
        commit(w, 'f.txt', 'base\n', 'base')
        git('update-ref', 'refs/remotes/origin/main', 'main', cwd=w)
        if branch != 'main':
            git('checkout', '-q', '-b', branch, cwd=w)
        return w

    def keep(self, wf, w, tmp, start='', prev='', branch=BRANCH):
        """"세션 커밋 보관" 단계를 w에서 돌린다. design은 PREV, START, implement와 reflect는 BRANCH, START를 받는다."""
        env = {'PREV': prev, 'START': start} if wf == 'wf-design.yml' else {'BRANCH': branch, 'START': start}
        return run(step(wf, '세션 커밋 보관'), cwd=w, RUNNER_TEMP=tmp.as_posix(), **env)

    def patches(self, tmp):
        return sorted((tmp / 'patches').glob('*.patch'))


class KeepCommitsTest(GitCase):
    def test_commits_kept_when_session_failed(self):
        # 세션 실패 여부는 단계 본문에 없다(실패 뒤에도 도는지는 IfConditionTest). 커밋과 안 된 변경이 있는 작업 트리를 준다.
        for wf in KEEP_WORKFLOWS:
            with self.subTest(wf):
                tmp = self.tmp()
                w = self.repo(tmp)
                start = git('rev-parse', 'HEAD', cwd=w)
                commit(w, 'f.txt', 'base\none\n', 'one')
                commit(w, 's.txt', 'two\n', 'two')
                (w / 'f.txt').write_bytes(b'base\none\ndirty\n')
                rc, log, _, out, _ = self.keep(wf, w, tmp, start=start)
                self.assertEqual(rc, 0, log)
                self.assertIn(f'branch={BRANCH}', out.splitlines())
                self.assertEqual(len(self.patches(tmp)), 2)
                if wf != 'wf-design.yml':
                    self.assertIn('n=2', out.splitlines())
                    self.assertIn('dirty=1', out.splitlines())
                    self.assertTrue((tmp / 'patches' / 'uncommitted.diff').read_text(encoding='utf-8').strip())

    def test_no_new_commit(self):
        for wf in KEEP_WORKFLOWS:
            with self.subTest(wf):
                tmp = self.tmp()
                w = self.repo(tmp)
                rc, log, _, out, _ = self.keep(wf, w, tmp, start=git('rev-parse', 'HEAD', cwd=w))
                self.assertNotIn('branch=', out)
                self.assertEqual(self.patches(tmp), [])
                if wf == 'wf-design.yml':
                    self.assertNotEqual(rc, 0)
                    self.assertIn('새 커밋 없음', log)
                else:
                    self.assertEqual(rc, 0, log)
                    self.assertIn('n=0', out.splitlines())  # 양성 신호: 세어서 0이었다

    def test_wrong_branch_name(self):
        for wf in KEEP_WORKFLOWS:
            for bad in ('main', 'fix/7-x'):
                with self.subTest(wf=wf, branch=bad):
                    tmp = self.tmp()
                    w = self.repo(tmp, branch=bad)
                    start = git('rev-parse', 'HEAD', cwd=w)
                    commit(w, 's.txt', 'x\n', 'x')
                    rc, log, _, out, _ = self.keep(wf, w, tmp, start=start, branch=bad)
                    self.assertNotEqual(rc, 0, log)
                    self.assertNotIn('branch=', out)
                    self.assertEqual(self.patches(tmp), [])

    def test_design_redo_keeps_only_this_run(self):
        tmp = self.tmp()
        w = self.repo(tmp)
        commit(w, 'old.txt', 'old\n', 'earlier run')
        start = git('rev-parse', 'HEAD', cwd=w)
        commit(w, 'new.txt', 'new\n', 'this run')
        rc, log, _, out, _ = self.keep('wf-design.yml', w, tmp, start=start, prev=BRANCH)
        self.assertEqual(rc, 0, log)
        self.assertEqual(len(self.patches(tmp)), 1)  # 양성 신호: 이전 실행 커밋은 빠지고 이번 것만 있다
        self.assertIn('this run', self.patches(tmp)[0].read_text(encoding='utf-8'))

    def test_design_redo_on_other_branch_fails(self):
        tmp = self.tmp()
        w = self.repo(tmp, branch='feat/7-y')
        start = git('rev-parse', 'HEAD', cwd=w)
        commit(w, 'new.txt', 'new\n', 'this run')
        rc, log, _, out, _ = self.keep('wf-design.yml', w, tmp, start=start, prev=BRANCH)
        self.assertNotEqual(rc, 0, log)
        self.assertNotIn('branch=', out)


class IfConditionTest(unittest.TestCase):
    """세션이 실패해도 커밋이 올라가려면 보관, 두 번째 checkout, push가 모두 !cancelled()여야 한다(CHANGE-PROPAGATION 18절)."""

    def test_keep_checkout_push_run_after_failure(self):
        for wf in KEEP_WORKFLOWS:
            with self.subTest(wf):
                for what, expr in (('세션 커밋 보관', cond(wf, '세션 커밋 보관')), ('checkout', checkout_cond(wf)),
                                   ('브랜치 push', cond(wf, '브랜치 push'))):
                    self.assertIn('!cancelled()', expr, f'{wf} {what}')

    def test_draft_pr_only_after_success(self):
        self.assertNotIn('cancelled()', cond('wf-design.yml', '초안 PR 만들기'))


class PushTest(GitCase):
    """실제 bare 저장소를 origin으로 두고, 보관 단계가 만든 패치를 두 번째 checkout 역할의 클론에 적용해 push한다."""

    def setup_flow(self, wf):
        """돌려주는 것: origin(bare), 클론, 패치 폴더의 부모, 세션 작업 저장소, START(design은 쓰지 않음)."""
        root = self.tmp()
        origin = root / 'origin.git'
        git('init', '-q', '--bare', '-b', 'main', str(origin), cwd=root)
        w = self.repo(root)
        git('remote', 'add', 'origin', origin.as_posix(), cwd=w)
        git('push', '-q', 'origin', 'main', cwd=w)
        if wf != 'wf-design.yml':  # 설계가 올려 둔 브랜치에서 이어 간다
            commit(w, 'design.md', 'design\n', 'design')
            git('push', '-q', 'origin', BRANCH, cwd=w)
        start = git('rev-parse', 'HEAD', cwd=w)
        commit(w, 'f.txt', 'base\nsession\n', 'one')
        commit(w, 's.txt', 'two\n', 'two')
        rc, log, *_ = self.keep(wf, w, root, start=start)
        self.assertEqual(rc, 0, log)
        return origin, root, w, start

    def other_push(self, origin, wf):
        """그사이 다른 사람이 같은 줄을 바꿔 올린다. 돌려주는 것: 그 커밋."""
        o = self.tmp()
        git('clone', '-q', origin.as_posix(), str(o / 'o'), cwd=o)
        c = o / 'o'
        if wf == 'wf-design.yml':
            git('checkout', '-q', '-b', BRANCH, cwd=c)
        else:
            git('checkout', '-q', BRANCH, cwd=c)
        sha = commit(c, 'f.txt', 'base\nother\n', 'other')
        git('push', '-q', 'origin', f'HEAD:refs/heads/{BRANCH}', cwd=c)
        return sha

    def push(self, wf, origin, root, start):
        """두 번째 checkout 역할의 클론(implement, reflect는 브랜치 끝, design은 main)에서 "브랜치 push"를 돌린다."""
        c = self.tmp() / 'clone'
        args = ['clone', '-q'] + (['-b', BRANCH] if wf != 'wf-design.yml' else []) + [origin.as_posix(), str(c)]
        git(*args, cwd=root)
        env = {'B': BRANCH} if wf == 'wf-design.yml' else {'BRANCH': BRANCH, 'START': start}
        return c, run(step(wf, '브랜치 push'), cwd=c, RUNNER_TEMP=root.as_posix(), **env)

    def remote(self, origin):
        """origin의 feat/7-x 끝 커밋. 없으면 빈 문자열."""
        return git('rev-parse', '-q', '--verify', f'refs/heads/{BRANCH}', cwd=origin, check=False)

    def test_pushes_patches(self):
        for wf in KEEP_WORKFLOWS:
            with self.subTest(wf):
                origin, root, w, start = self.setup_flow(wf)
                c, (rc, log, *_) = self.push(wf, origin, root, start)
                self.assertEqual(rc, 0, log)
                # 양성 신호: 원격 브랜치가 생겼고 세션이 만든 작업 트리와 같다(거부 시험이 환경 탓으로 초록이 되지 않게).
                self.assertEqual(git('rev-parse', f'refs/heads/{BRANCH}^{{tree}}', cwd=origin), git('rev-parse', 'HEAD^{tree}', cwd=w))
                self.assertEqual(self.remote(origin), git('rev-parse', 'HEAD', cwd=c))

    def test_rejected_push_fails(self):
        for wf in KEEP_WORKFLOWS:
            with self.subTest(wf):
                origin, root, w, start = self.setup_flow(wf)
                before = self.remote(origin)
                hook = origin / 'hooks' / 'pre-receive'
                hook.write_text('#!/bin/sh\necho denied >&2\nexit 1\n', newline='\n')
                hook.chmod(0o755)
                _, (rc, log, *_) = self.push(wf, origin, root, start)
                self.assertNotEqual(rc, 0, log)
                self.assertEqual(self.remote(origin), before)

    def test_patch_conflict_fails(self):
        for wf in KEEP_WORKFLOWS:
            with self.subTest(wf):
                origin, root, w, start = self.setup_flow(wf)
                other = self.other_push(origin, wf)
                _, (rc, log, *_) = self.push(wf, origin, root, start)
                self.assertNotEqual(rc, 0, log)
                self.assertEqual(self.remote(origin), other)


class FailCommentPushTest(unittest.TestCase):
    """push가 거부되거나 건너뛰어졌는데 실패 댓글이 "올렸다"고 적지 않는다(CHANGE-PROPAGATION 20절)."""

    def comment(self, wf, push_ok, session='failure', pushed='2', dirty='1'):
        rc, log, _, _, fail = run(step(wf, '실패하면 blocked 라벨과 원인 댓글'), BRANCH=BRANCH, PUSHED=pushed, PUSH_OK=push_ok,
                                  SESSION=session, DIRTY=dirty, SUBTYPE='', DENIED='', DENIED_READ='', RUN_URL='https://x/runs/9')
        self.assertEqual(rc, 0, log)
        return fail

    def test_says_pushed_only_when_push_succeeded(self):
        for wf in ('wf-implement.yml', 'wf-reflect.yml'):
            with self.subTest(wf):
                fail = self.comment(wf, 'success')
                self.assertIn('커밋 2개를 올렸다', fail)  # 양성 신호
                self.assertIn('커밋 안 된 파일: 1개', fail)
                for name, kw in (('push 실패', dict(push_ok='failure')), ('push 건너뜀', dict(push_ok='')),
                                 ('세션은 성공', dict(push_ok='success', session='success')),
                                 ('새 커밋 없음', dict(push_ok='success', pushed='0'))):
                    with self.subTest(wf=wf, case=name):
                        fail = self.comment(wf, **kw)
                        self.assertNotIn('올렸다', fail)
                        self.assertIn('실패했다', fail)

    def test_unknown_dirty_is_not_zero(self):
        for wf in ('wf-implement.yml', 'wf-reflect.yml'):
            with self.subTest(wf):
                self.assertIn('커밋 안 된 파일: 모름', self.comment(wf, 'failure', dirty=''))


def step_keys(workflow, name):
    """이름이 name인 단계의 id와 env. 돌려주는 것: (id 또는 None, env 사전)."""
    text = (WORKFLOWS / workflow).read_text(encoding='utf-8')
    m = re.search(r'^      - name: ' + re.escape(name) + r'\n((?:        .*\n)*?)        run: \|', text, re.M)
    assert m, f'{workflow}에서 "{name}" 단계를 못 찾았다'
    head = m[1]
    sid = re.search(r'^        id: (\S+)$', head, re.M)
    env = {}
    e = re.search(r'^        env:\n((?:          .*\n)+)', head, re.M)
    if e:
        for line in e[1].splitlines():
            k, _, v = line.strip().partition(': ')
            env[k] = v
    return (sid[1] if sid else None), env


class FailCommentWiringTest(unittest.TestCase):
    """FailCommentPushTest는 PUSH_OK, PUSHED, DIRTY를 손으로 넣는다. 워크플로가 그 값을 실패 댓글 단계로 넘기는 연결을 여기서 본다.
    연결이 끊기면 PUSH_OK가 늘 비어 "올렸다"가 조용히 사라지거나, keep을 가리켜 push 거부에도 "올렸다"가 찍힌다."""

    def test_push_result_reaches_fail_comment(self):
        for wf in ('wf-implement.yml', 'wf-reflect.yml'):
            with self.subTest(wf):
                self.assertEqual(step_keys(wf, '세션 커밋 보관')[0], 'keep')
                self.assertEqual(step_keys(wf, '브랜치 push')[0], 'push')
                text = (WORKFLOWS / wf).read_text(encoding='utf-8')
                for sid in ('keep', 'push'):  # 같은 id가 다른 단계에 또 있으면 steps.<id>가 어느 쪽인지 흐려진다
                    self.assertEqual(len(re.findall(r'^        id: ' + sid + r'$', text, re.M)), 1, sid)
                _, env = step_keys(wf, '실패하면 blocked 라벨과 원인 댓글')
                self.assertEqual(env.get('PUSH_OK'), '${{ steps.push.outcome }}')
                self.assertEqual(env.get('PUSHED'), '${{ steps.keep.outputs.n }}')
                self.assertEqual(env.get('DIRTY'), '${{ steps.keep.outputs.dirty }}')


BUN_WORKFLOWS = ('wf-design.yml', 'wf-followups.yml', 'wf-implement.yml', 'wf-reflect.yml', 'wf-review.yml', 'wf-summary.yml')


class BunCacheStepTest(unittest.TestCase):
    """#641: 자체 실행기만 bun 캐시를 원래 홈 아래 실행기별 폴더에 고정한다. 여섯 파일이 같은 단계를 갖는다."""

    def go(self, self_hosted='true', before=None, bad_home=False):
        """단계를 돌린다. before(cache 폴더)로 사전 상태를 만든다. 돌려주는 것: (GITHUB_ENV 줄들, 캐시 폴더, HOME, RUNNER_TEMP)."""
        with tempfile.TemporaryDirectory() as d:
            d = Path(d)
            home, tmp, genv = d / 'h', d / 't', d / 'env'
            home.touch() if bad_home else home.mkdir()
            tmp.mkdir()
            genv.touch()
            cache = home / '.cache' / 'wf-bun' / 'r1'
            if before:
                cache.mkdir(parents=True)
                before(cache)
            rc, log, *_ = run(step('wf-design.yml', '빈 HOME'), HOME=home.as_posix(), RUNNER_TEMP=tmp.as_posix(),
                              GITHUB_ENV=genv.as_posix(), RUNNER_NAME='r1', SELF_HOSTED=self_hosted)
            self.assertEqual(rc, 0, log)
            lines = genv.read_text(encoding='utf-8').splitlines()
            return lines, cache.exists() and sorted(p.name for p in cache.iterdir()), home, tmp

    def test_six_files_same_step(self):
        first = None
        for wf in BUN_WORKFLOWS:
            with self.subTest(wf):
                cur = (step(wf, '빈 HOME'), step_keys(wf, '빈 HOME')[1])
                first = first or cur
                self.assertEqual(cur, first)
        self.assertEqual(first[1], {'SELF_HOSTED': "${{ runner.environment == 'self-hosted' }}"})

    def test_self_hosted_sets_cache_dir(self):
        lines, names, home, tmp = self.go()
        cache = [l for l in lines if l.startswith('BUN_INSTALL_CACHE_DIR=')]
        self.assertEqual(len(cache), 1)
        self.assertTrue(cache[0].endswith('/h/.cache/wf-bun/r1'), cache)  # 윈도 bash는 경로 앞을 /tmp로 적기도 해 끝만 본다
        self.assertNotIn('/t/home', cache[0])  # 빈 HOME 아래가 아니다
        self.assertIn(f'HOME={tmp.as_posix()}/home', lines)
        self.assertEqual(names, ['.stamp'])

    def test_host_runner_leaves_cache_dir_alone(self):
        lines, names, *_ = self.go('false')
        self.assertTrue(any(l.startswith('HOME=') for l in lines))  # 양성 신호: 같은 실행에서 단계는 돌았다
        self.assertFalse(any(l.startswith('BUN_INSTALL_CACHE_DIR') for l in lines))
        self.assertIs(names, False)

    def test_unusable_home_keeps_session_going(self):
        lines, names, _, tmp = self.go(bad_home=True)
        self.assertEqual(lines, [f'HOME={tmp.as_posix()}/home'])
        self.assertIs(names, False)

    def age(self, days):
        def before(cache):
            (cache / 'pkg').write_text('x')
            (cache / '.stamp').touch()
            t = (cache / '.stamp').stat().st_mtime - days * 86400
            os.utime(cache / '.stamp', (t, t))
        return before

    def test_old_stamp_clears_cache(self):
        self.assertEqual(self.go(before=self.age(40))[1], ['.stamp'])

    def test_recent_stamp_keeps_cache(self):
        self.assertEqual(self.go(before=self.age(10))[1], ['.stamp', 'pkg'])


class ReviewPostTest(GitCase):
    SHA = 'c' * 40
    REVIEW = {'summary': '리뷰: 지적 2건\n결함 2, 시험 0, 문서 0',
              'comments': [{'path': 'f.txt', 'line': 2, 'body': '[결함] 첫째'}, {'path': 'f.txt', 'line': 3, 'body': '[결함] 둘째'}]}

    def go(self, replies, review=None, sha=SHA, write=True):
        """리뷰 등록 단계. review는 review.json에 쓸 글(기본은 REVIEW). 돌려주는 것: 종료 코드, 로그, POST 본문들."""
        tmp = self.tmp()
        w = self.repo(tmp)
        if write:
            (tmp / 'review.json').write_text(review if review is not None else json.dumps(self.REVIEW, ensure_ascii=False), encoding='utf-8')
        rc, log, calls, *_ = run(step('wf-review.yml', '리뷰 등록'), replies, cwd=w, RUNNER_TEMP=tmp.as_posix(), REVIEW_SHA=sha, PR='8')
        posts = [json.loads(re.search(r'(\{.*\})$', l)[1]) for l in calls.splitlines() if l.startswith('api -X POST')]
        return rc, log, posts

    def test_line_comments(self):
        rc, log, posts = self.go([('reviews', self.SHA, 0)])
        self.assertEqual(rc, 0, log)
        self.assertEqual(len(posts), 1)
        self.assertEqual(posts[0]['commit_id'], self.SHA)
        self.assertEqual([(c['path'], c['line'], c['side']) for c in posts[0]['comments']], [('f.txt', 2, 'RIGHT'), ('f.txt', 3, 'RIGHT')])

    def test_rejected_line_comments_fall_back_to_summary(self):
        # 줄 댓글이 든 첫 요청에만 "side" 키가 있다. 그것으로 가른다.
        rc, log, posts = self.go([('"side"', '', 1), ('reviews', self.SHA, 0)])
        self.assertEqual(rc, 0, log)
        self.assertIn('줄 단위 등록 실패, 요약으로 등록', log)
        self.assertEqual(len(posts), 2)
        self.assertNotIn('comments', posts[1])
        self.assertEqual(posts[1]['commit_id'], self.SHA)
        self.assertIn(self.REVIEW['summary'], posts[1]['body'])
        self.assertIn('- `f.txt:2` [결함] 첫째', posts[1]['body'])
        self.assertIn('- `f.txt:3` [결함] 둘째', posts[1]['body'])

    def test_both_rejected_fails(self):
        rc, log, posts = self.go([('reviews', '', 1)])
        self.assertNotEqual(rc, 0, log)
        self.assertEqual(len(posts), 2)

    def test_bad_input_posts_nothing(self):
        for name, kw in (('파일 없음', dict(write=False)), ('빈 파일', dict(review='')),
                         ('summary 없음', dict(review='{"comments": []}')), ('summary가 문자열 아님', dict(review='{"summary": 5}')),
                         ('head 없음', dict(sha=''))):
            with self.subTest(name):
                rc, log, posts = self.go([], **kw)
                self.assertNotEqual(rc, 0, log)
                self.assertEqual(posts, [])

    def test_no_comments_key(self):
        rc, log, posts = self.go([('reviews', self.SHA, 0)], review='{"summary": "리뷰: 지적 없음"}')
        self.assertEqual(rc, 0, log)
        self.assertEqual(len(posts), 1)
        self.assertEqual(posts[0]['comments'], [])


class ReviewNoIssueCommentTest(unittest.TestCase):
    """#632: 이슈 번호 없는 브랜치의 PR에 자동 리뷰를 하지 않은 까닭을 한 번만 남긴다."""
    MARK = '<!-- wf-review:no-issue -->'

    def go(self, replies):
        """돌려주는 것: 종료 코드, 로그, `pr comment` 호출 수, skip.md 글."""
        with tempfile.TemporaryDirectory() as d:
            rc, log, calls, *_ = run(step('wf-review.yml', '이슈 번호 없으면 PR 댓글'), replies, RUNNER_TEMP=Path(d).as_posix(), BRANCH='fix/no-number')
            skip = Path(d, 'skip.md')
            return rc, log, calls.count('pr comment'), skip.read_text(encoding='utf-8') if skip.exists() else ''

    def existing(self, login, body):
        return [('issues/8/comments', json.dumps({'user': {'login': login}, 'body': body}), 0)]

    def test_posts_once_when_no_marker(self):
        rc, log, n, skip = self.go([('issues/8/comments', '', 0)])
        self.assertEqual(rc, 0, log)
        self.assertEqual(n, 1)  # 양성 신호
        self.assertIn(self.MARK, skip)
        self.assertIn('fix/no-number', skip)

    def test_bot_marker_is_not_repeated(self):
        rc, log, n, skip = self.go(self.existing('github-actions[bot]', self.MARK + '\n본문'))
        self.assertEqual(rc, 0, log)
        self.assertEqual((n, skip), (0, ''))

    def test_marker_by_someone_else_does_not_count(self):
        rc, log, n, _ = self.go(self.existing('someone', self.MARK))
        self.assertEqual((rc, n), (0, 1), log)

    def test_unreadable_comments_fail_without_posting(self):
        rc, log, n, _ = self.go([('issues/8/comments', '', 1)])
        self.assertNotEqual(rc, 0, log)
        self.assertEqual(n, 0)

    def test_job_runs_for_non_feat_branch(self):
        text = (WORKFLOWS / 'wf-review.yml').read_text(encoding='utf-8')
        cond = re.search(r'^  review:\n    if: >-\n((?:      .*\n)+)', text, re.M)[1]
        self.assertNotIn('startsWith', cond)
        self.assertIn('head.repo.full_name == github.repository', cond)
        self.assertIn('!github.event.pull_request.draft', cond)


class ReviewFailCommentTest(unittest.TestCase):
    """#632: 워크플로 검증으로 건너뛴 리뷰에는 실제로 풀리는 다음 할 일을 적는다. 모르면 지금 문구를 쓴다."""
    NAME = '실패하면 PR 댓글'
    PLAIN = '리뷰 세션이 실패했다. 로그: http://run/1 . 다시 돌리려면 rereview 라벨을 단다.\n'

    def go(self, files='web/a.js', rc=0, outcome='success', exec_file=''):
        code, log, calls, _, body = run(step('wf-review.yml', self.NAME), [('pulls/8/files', files, rc)], RUN_URL='http://run/1',
                                        CLAUDE=outcome, EXEC_FILE=exec_file, GITHUB_WORKFLOW_REF='o/r/.github/workflows/review-session.yml@refs/pull/8/merge')
        self.assertEqual((code, calls.count('pr comment 8')), (0, 1), log)
        return body

    def test_pr_changes_review_workflow(self):
        for f in ('.github/workflows/review-session.yml', '.github/workflows/wf-review.yml'):
            with self.subTest(f):
                body = self.go('web/a.js\n' + f)
                self.assertIn('이 커밋에는 실패한 검사가 남아 /approve 로 병합되지 않는다', body)  # wf-approve는 실패한 검사를 보류보다 먼저 거절한다
                self.assertIn('사람이 직접 병합한다', body)
                self.assertNotIn('rereview 라벨을 단다', body)

    def test_pr_leaves_review_workflow_alone(self):
        for f in ('web/a.js', '.github/workflows/tests.yml', 'docs/.github/workflows/wf-review.yml'):
            with self.subTest(f):
                body = self.go(f)
                self.assertIn('기본 브랜치를 합쳐 push한 뒤 rereview 라벨을 단다', body)
                self.assertNotIn('/approve', body)

    def test_other_failures_keep_the_plain_text(self):
        f = '.github/workflows/wf-review.yml'
        self.assertEqual(self.go(f, outcome='failure'), self.PLAIN)  # 세션 단계가 실패
        self.assertEqual(self.go(f, outcome='skipped'), self.PLAIN)  # 세션 앞에서 실패
        self.assertEqual(self.go(f, exec_file='/tmp/e.json'), self.PLAIN)  # 세션은 돌았고 리뷰 파일이 없음
        self.assertEqual(self.go(f, rc=1), self.PLAIN)  # 바뀐 파일을 못 읽음

    def test_env_wiring(self):
        env = step_keys('wf-review.yml', self.NAME)[1]
        self.assertEqual(env['CLAUDE'], '${{ steps.claude.outcome }}')
        self.assertEqual(env['EXEC_FILE'], '${{ steps.claude.outputs.execution_file }}')


if __name__ == '__main__':
    unittest.main()
