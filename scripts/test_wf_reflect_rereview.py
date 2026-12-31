"""wf-reflect.yml "재리뷰 부르기" 시험. 셸은 가짜 gh로 돌리고, 언제 도는지는 단계의 if와 자리로 본다."""
import re
import unittest

from test_wf_shell_steps import WORKFLOWS, run, step

NAME = '재리뷰 부르기'
ADD = '[app] api -X POST repos/o/r/issues/8/labels -f labels[]=rereview'
WF = (WORKFLOWS / 'wf-reflect.yml').read_text(encoding='utf-8')


def go(*pr, more=()):
    """pr은 PR 조회가 내는 줄. 호출마다 어느 토큰인지 앞에 적는다."""
    script = 'gh() { command gh "[$GH_TOKEN]" "$@"; }\n' + step('wf-reflect.yml', NAME)
    return run(script, [*more, ('pulls/8', '\n'.join(pr), 0)], GH_TOKEN='gha', APP_TOKEN='app')


class RereviewTest(unittest.TestCase):
    def test_adds_label_once_with_app_token(self):
        rc, log, calls, *_ = go('state=open', 'draft=false', 'label=web')
        self.assertEqual(rc, 0, log)
        self.assertEqual(calls.count(ADD), 1)
        self.assertNotIn('DELETE', calls)
        self.assertNotIn('pr comment', calls)

    def test_label_already_in_repo(self):
        rc, log, calls, *_ = go('state=open', 'draft=false', more=[('label create', '', 1)])
        self.assertEqual(rc, 0, log)
        self.assertIn(ADD, calls)

    def test_leftover_label_is_removed_first(self):
        rc, log, calls, *_ = go('state=open', 'draft=false', 'label=rereview')
        self.assertEqual(rc, 0, log)
        self.assertLess(calls.index('DELETE repos/o/r/issues/8/labels/rereview'), calls.index(ADD))

    def test_leftover_label_removal_failure(self):
        for err, rc_want in (('gh: Not Found (HTTP 404)', 0), ('gh: Server Error (HTTP 502)', 1)):
            with self.subTest(err=err):
                rc, log, calls, *_ = go('state=open', 'draft=false', 'label=rereview', more=[('-X DELETE', err, 1)])
                self.assertEqual((rc, ADD in calls), (rc_want, rc_want == 0), log)

    def test_conflict_is_reported(self):
        for mergeable, rc_want in (('false', 1), ('null', 0)):
            with self.subTest(mergeable=mergeable):
                rc, log, calls, _, comment = go('state=open', 'draft=false', f'mergeable={mergeable}')
                self.assertEqual((rc, ADD in calls, '충돌' in comment), (rc_want, rc_want == 0, rc_want == 1), log)

    def test_skips(self):
        for pr in (('state=open', 'draft=false', 'label=automerge-wait'), ('state=open', 'draft=true'), ('state=closed', 'draft=false')):
            with self.subTest(pr=pr):
                rc, log, calls, *_ = go(*pr)
                self.assertEqual(rc, 0, log)
                self.assertEqual(len(calls.splitlines()), 1, calls)

    def test_failure_is_visible(self):
        for why, more in (('라벨 부착 실패', ('-X POST', '', 1)), ('PR 조회 실패', ('pulls/8', '', 1))):
            with self.subTest(why=why):
                rc, log, calls, _, comment = go('state=open', 'draft=false', more=[more])
                self.assertEqual(rc, 1, log)
                self.assertIn('[gha] pr comment 8', calls)
                self.assertIn(why, comment)
                self.assertNotIn('rereview 라벨을 달았다', log)

    def test_runs_only_after_successful_push_and_session(self):
        # 상태 함수(always, failure, cancelled)가 없으면 앞 단계가 실패한 잡에서는 돌지 않는다. 커밋이 없으면 push가 skipped다.
        cond = re.search(rf'- name: {NAME}\n        if: (.*)\n', WF)[1]
        self.assertEqual(cond, "steps.push.outcome == 'success'")
        at = [WF.index(f'- name: {n}\n') for n in ('브랜치 push', '결과물 확인', '실패하면 blocked 라벨과 원인 댓글', NAME)]
        self.assertEqual(at, sorted(at))


class KeepTest(unittest.TestCase):
    """push 단계는 "세션 커밋 보관"이 branch를 낼 때만 돈다."""

    def go(self, git):
        script = f'git() {{ case "$1" in {git} status) ;; rev-list) echo 1;; esac; }}\n' + step('wf-reflect.yml', '세션 커밋 보관')
        return run(script, BRANCH='feat/7-x', START='aaa')

    def test_no_commit_means_no_push(self):
        rc, log, _, out, _ = self.go('rev-parse) echo aaa;;')
        self.assertEqual(rc, 0, log)
        self.assertNotIn('branch=', out)

    def test_commit_means_push(self):
        rc, log, _, out, _ = self.go('rev-parse) echo bbb;;')
        self.assertEqual(rc, 0, log)
        self.assertIn('branch=feat/7-x', out)


if __name__ == '__main__':
    unittest.main()
