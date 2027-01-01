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


def required_jq():
    """'필수 검사' 계산 jq 프로그램(required=$(jq -Rn '…' files.txt) 한 줄)을 워크플로에서 꺼낸다."""
    text = WORKFLOW.read_text(encoding='utf-8')
    m = re.search(r"required=\$\(jq -Rn '([^']+)'", text)
    assert m, 'wf-approve.yml 에서 required 계산 줄을 못 찾았다'
    return m.group(1)


def required_for(files):
    assert shutil.which('jq'), 'jq 가 없다(skip 하지 않고 실패시킨다)'
    p = subprocess.run(['jq', '-c', '-Rn', required_jq()], input=''.join(f + '\n' for f in files),
                       capture_output=True, text=True, encoding='utf-8', check=True)
    return json.loads(p.stdout)


def run(checks, run_id='999', required=()):
    # 워크플로와 같은 호출: gh api --jq '.check_runs[]' 가 낸 객체 줄들을 jq 한 번으로 모아 판정한다.
    assert shutil.which('jq'), 'jq 가 없다(skip 하지 않고 실패시킨다)'
    p = subprocess.run(['jq', '-c', '-s', '--arg', 'run', run_id, '--argjson', 'required', json.dumps(list(required)),
                        '{checks: .} | ' + verdict_jq()],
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


class RequiredChecksTest(unittest.TestCase):
    """PR이 바꾼 경로가 요구하는 검사(#623). 요구가 비면 위 시험과 똑같다."""

    def test_required_present_is_success(self):
        self.assertEqual(run([done('check-api', 'success')], required=['check-api']),
                         {'verdict': 'success', 'failed': []})

    def test_old_name_only_is_missing(self):
        self.assertEqual(run([done('check', 'success')], required=['check-api']),
                         {'verdict': 'missing', 'failed': [], 'missing': ['check-api']})

    def test_no_checks_yet_is_missing(self):
        # push 직후라 검사가 아직 없다. 병합하지 않고, 안내가 기다리라고도 말한다(#627 리뷰).
        self.assertEqual(run([], required=['check-api']), {'verdict': 'missing', 'failed': [], 'missing': ['check-api']})

    def test_only_one_of_two_is_missing(self):
        self.assertEqual(run([done('check', 'success'), done('check-web', 'success')], required=['check-api', 'check-web']),
                         {'verdict': 'missing', 'failed': [], 'missing': ['check-api']})

    def test_skipped_required_is_missing(self):
        self.assertEqual(run([done('check', 'success'), done('check-api', 'skipped')], required=['check-api'])['verdict'], 'missing')

    def test_failure_wins_over_missing(self):
        self.assertEqual(run([done('check-api', 'failure')], required=['check-api', 'check-web']),
                         {'verdict': 'failure', 'failed': ['check-api']})

    def test_running_required_is_pending(self):
        self.assertEqual(run([running('check-api'), done('check', 'success')], required=['check-api'])['verdict'], 'pending')

    def test_no_requirement_keeps_old_behaviour(self):
        self.assertEqual(run([done('check', 'success')], required=[]), {'verdict': 'success', 'failed': []})
        self.assertEqual(run([], required=[]), {'verdict': 'none', 'failed': []})

    def test_required_name_computation(self):
        self.assertEqual(required_for(['api/x']), ['check-api'])
        self.assertEqual(required_for(['web/x', 'api/y']), ['check-api', 'check-web'])
        self.assertEqual(required_for(['docs/x', '.github/workflows/a.yml']), [])
        self.assertEqual(required_for(['apiary/x', 'webs/y']), [])


def check_name(workflow):
    """workflow 의 jobs: 아래 첫 작업이 만드는 check run 이름(작업 name: 이 있으면 그것, 없으면 작업 id)."""
    text = (WORKFLOW.parent / workflow).read_text(encoding='utf-8')
    m = re.search(r'^jobs:\n(?:[ \t]*(?:#.*)?\n)*  ([A-Za-z0-9_-]+):\n((?:    .*\n|[ \t]*\n)*)', text, re.M)
    assert m, f'{workflow} 에서 jobs: 아래 작업 id 를 못 읽었다'
    name = re.search(r'^    name: *(.+?) *$', m.group(2), re.M)
    return name.group(1).strip('\'"') if name else m.group(1)


class JobNameTest(unittest.TestCase):
    """작업 이름(check run 이름)과 required 계산의 이름이 어긋나면 모든 /approve 가 missing 으로 멈춘다(#623, CHANGE-PROPAGATION 22절)."""

    def test_job_names_match_required(self):
        names = {check_name('check-api.yml'), check_name('check-web.yml')}
        self.assertEqual(len(names), 2, names)  # 양성 신호: 두 파일에서 서로 다른 이름을 읽었다
        self.assertEqual(names, set(required_for(['api/x', 'web/x'])))


if __name__ == '__main__':
    unittest.main()
