"""wf-approve.yml 의 리뷰 보류 시험. "병합" 단계를 가짜 gh와 함께 실제 bash로 돌린다. 검사는 모두 성공한 상태다."""
import json
import unittest

from test_wf_approve_verdict import done, verdict_jq
from test_wf_shell_steps import run, step

HEAD, OLD = 'a' * 40, 'b' * 40
APP = 'app[bot]'


def review(line, sha=HEAD, at='2027-01-01T00:00:00Z', who='github-actions[bot]', rid=1):
    return {'id': rid, 'user': {'login': who}, 'commit_id': sha, 'submitted_at': at, 'body': line + '\n본문', 'html_url': 'https://review'}


def hold(sha=HEAD, who=APP, before='', rid=1):
    return {'user': {'login': who}, 'body': f'{before}<!-- approve-hold:{sha}:{rid} -->\n병합하지 않았다'}


def lines(items):
    return '\n'.join(json.dumps(i, ensure_ascii=False) for i in items)


class HoldTest(unittest.TestCase):
    def go(self, reviews, comments=(), *first):
        return run(step('wf-approve.yml', '병합'),
                   [*first, ('/permission', 'write', 0), ('pr view', HEAD, 0), ('/check-runs', lines([done('a', 'success')]), 0),
                    ('/reviews', lines(reviews), 0), ('/comments', lines(comments), 0)],
                   REPO='o/r', NUM='8', IS_PR='true', WHO='u', BODY='/approve', BOT=APP, GITHUB_RUN_ID='999', VERDICT_JQ=verdict_jq())

    def merged(self, *a):
        rc, log, calls, *_ = self.go(*a)
        self.assertEqual(rc, 0, log)
        merge, comment = 'pr merge 8' in calls, 'pr comment 8' in calls
        self.assertNotEqual(merge, comment, log)  # 병합하거나 까닭을 남기거나 둘 중 하나만
        return merge, log

    def test_merges(self):
        for name, reviews, comments in (
                ('지적 없음', [review('리뷰: 지적 없음')], []),
                ('CRLF', [review('리뷰: 지적 없음\r')], []),
                ('마지막 리뷰가 지적 없음', [review('리뷰: 지적 없음', at='2027-01-02T00:00:00Z'), review('리뷰: 지적 2건')], []),
                ('마지막 리뷰가 목록 끝', [review('리뷰: 지적 2건'), review('리뷰: 지적 없음', at='2027-01-02T00:00:00Z')], []),
                ('같은 커밋의 두 번째 승인', [review('리뷰: 지적 2건')], [hold()]),
                ('리뷰 없는 PR의 두 번째 승인', [], [hold(rid='none')])):
            with self.subTest(name):
                self.assertTrue(self.merged(reviews, comments)[0])

    def test_holds(self):
        for name, reviews, comments, says in (
                ('지적 남음', [review('리뷰: 지적 2건')], [], '리뷰: 지적 2건 https://review'),
                ('모르는 형식', [review('리뷰: 지적 없음(추정)')], [], '지적 없음(추정)'),
                ('리뷰 없음', [], [], '자동 리뷰가 없다'),
                ('앞 커밋의 리뷰', [review('리뷰: 지적 없음', OLD)], [], '자동 리뷰가 없다'),
                ('다른 사람이 쓴 리뷰', [review('리뷰: 지적 없음', who='x')], [], '자동 리뷰가 없다'),
                ('커밋이 바뀜', [review('리뷰: 지적 1건')], [hold(OLD)], '지적 1건'),
                ('리뷰 없음으로 보류한 뒤 새 리뷰', [review('리뷰: 지적 3건')], [hold(rid='none')], '지적 3건'),
                ('지적으로 보류한 뒤 새 리뷰', [review('리뷰: 지적 1건'), review('리뷰: 지적 5건', at='2027-01-02T00:00:00Z', rid=2)], [hold()], '지적 5건'),
                ('남이 단 표식', [review('리뷰: 지적 1건')], [hold(who='x')], '지적 1건'),
                ('인용한 표식', [review('리뷰: 지적 1건')], [hold(before='> ')], '지적 1건')):
            with self.subTest(name):
                merge, log = self.merged(reviews, comments)
                self.assertFalse(merge)
                self.assertIn(says, log)
                self.assertRegex(log, rf'<!-- approve-hold:{HEAD}:(none|\d+) -->')

    def test_kind_line_does_not_change_verdict(self):
        k = '\n결함 0, 시험 2, 문서 0'
        self.assertTrue(self.merged([review('리뷰: 지적 없음\n결함 0, 시험 0, 문서 0')], [])[0])
        self.assertFalse(self.merged([review('리뷰: 지적 2건' + k)], [])[0])
        self.assertTrue(self.merged([review('리뷰: 지적 2건' + k)], [hold()])[0])  # 같은 리뷰의 두 번째 승인

    def test_kind_line_shown_only_when_valid(self):
        for name, body, want, not_want in (
                ('합 일치', '리뷰: 지적 2건\n결함 1, 시험 1, 문서 0', '지적 2건 (결함 1, 시험 1, 문서 0)', None),
                ('합 불일치', '리뷰: 지적 2건\n결함 1, 시험 0, 문서 0', '지적 2건 https://review', '결함'),
                ('꼴 다름', '리뷰: 지적 2건\n결함 1, 시험 1', '지적 2건 https://review', '결함'),
                ('CRLF', '리뷰: 지적 2건\r\n결함 1, 시험 1, 문서 0\r', '지적 2건 (결함 1, 시험 1, 문서 0)', None),
                ('둘째 줄 없음', '리뷰: 지적 2건', '지적 2건 https://review', '결함')):
            with self.subTest(name):
                merge, log = self.merged([review(body)], [])
                self.assertFalse(merge)
                self.assertIn(want, log)
                if not_want:
                    self.assertNotIn(not_want, log)

    def test_read_failure_never_merges(self):
        for path in ('/reviews', '/comments'):
            with self.subTest(path):
                rc, log, calls, *_ = self.go([review('리뷰: 지적 없음')], [hold()], (path, '', 1))
                self.assertNotEqual(rc, 0, log)
                self.assertIn('pr comment 8', calls)
                self.assertNotIn('pr merge', calls)


if __name__ == '__main__':
    unittest.main()
