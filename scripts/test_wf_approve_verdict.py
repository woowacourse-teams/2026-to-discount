"""wf-approve.yml 의 검사 판정식(VERDICT_JQ) 시험(설계 577). 식을 YAML에서 꺼내 고정 입력으로 jq 에 돌린다."""
import json
import re
import shutil
import subprocess
import textwrap
import unittest
from pathlib import Path

WORKFLOW = Path(__file__).resolve().parent.parent / '.github' / 'workflows' / 'wf-approve.yml'


def verdict_jq():
    text = WORKFLOW.read_text(encoding='utf-8')
    m = re.search(r'^( +)VERDICT_JQ: \|\n((?:\1 +.*\n|\n)+)', text, re.M)
    assert m, 'wf-approve.yml 에서 VERDICT_JQ 블록을 못 찾았다'
    return textwrap.dedent(m.group(2))


def run(checks, run_id='999'):
    # 워크플로와 같은 호출: gh api --jq '.check_runs[]' 가 낸 객체 줄들을 jq 한 번으로 모아 판정한다.
    assert shutil.which('jq'), 'jq 가 없다(skip 하지 않고 실패시킨다)'
    p = subprocess.run(['jq', '-c', '-s', '--arg', 'run', run_id, '{checks: .} | ' + verdict_jq()],
                       input=''.join(json.dumps(c) + '\n' for c in checks), capture_output=True, text=True,
                       encoding='utf-8', check=True)
    return json.loads(p.stdout)


def done(name, conclusion, url=''):
    return {'name': name, 'status': 'completed', 'conclusion': conclusion, 'details_url': url}


def running(name, url=''):
    return {'name': name, 'status': 'in_progress', 'conclusion': None, 'details_url': url}


class VerdictTest(unittest.TestCase):
    def test_success(self):
        self.assertEqual(run([done('a', 'success'), done('b', 'success')]),
                         {'verdict': 'success', 'failed': []})

    def test_failure_wins_over_running(self):
        self.assertEqual(run([done('a', 'failure'), running('b')]),
                         {'verdict': 'failure', 'failed': ['a']})

    def test_running(self):
        self.assertEqual(run([running('a'), done('b', 'success')])['verdict'], 'pending')

    def test_no_checks(self):
        self.assertEqual(run([]), {'verdict': 'none', 'failed': []})

    def test_only_skipped(self):
        self.assertEqual(run([done('a', 'skipped'), done('b', 'skipped')])['verdict'], 'none')

    def test_cancelled_without_success_is_pending(self):
        # 시험이 취소되고 자동 리뷰만 성공하면 시험을 통과하지 못한 커밋이 병합된다(PR #578 리뷰).
        self.assertEqual(run([done('pytest', 'cancelled'), done('review', 'success')])['verdict'], 'pending')

    def test_cancelled_then_rerun_success(self):
        self.assertEqual(run([done('pytest', 'cancelled'), done('pytest', 'success')])['verdict'], 'success')

    def test_only_cancelled_is_pending(self):
        self.assertEqual(run([done('pytest', 'cancelled')])['verdict'], 'pending')

    def test_skipped_does_not_fail_when_one_succeeds(self):
        self.assertEqual(run([done('a', 'skipped'), done('b', 'success')])['verdict'], 'success')

    def test_only_neutral_is_success(self):
        self.assertEqual(run([done('a', 'neutral')]), {'verdict': 'success', 'failed': []})

    def test_other_conclusions_fail_in_order(self):
        # else 갈래를 failure 로 좁히면 timed_out 검사가 있는 PR이 병합된다(PR #578 리뷰).
        self.assertEqual(run([done('a', 'timed_out'), done('b', 'action_required'), done('c', 'success')]),
                         {'verdict': 'failure', 'failed': ['a', 'b']})

    def test_own_run_excluded(self):
        own = 'https://github.com/o/r/actions/runs/999/job/1'
        other = 'https://github.com/o/r/actions/runs/9990/job/2'
        self.assertEqual(run([running('merge', own), done('a', 'success')])['verdict'], 'success')
        self.assertEqual(run([running('x', other), done('a', 'success')])['verdict'], 'pending')


if __name__ == '__main__':
    unittest.main()
