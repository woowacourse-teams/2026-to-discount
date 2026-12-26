import contextlib
import os
import subprocess
import sys
import tempfile
import threading
import unittest
from datetime import datetime, timedelta, timezone
from pathlib import Path
from unittest import mock

import stage_deploy as sd

KST = timezone(timedelta(hours=9))
STAGE = "delivery-discount-api-stage.service"
UNCOUNTABLE = object()  # 응답은 왔지만 offers를 셀 수 없는 경우


class FakeOps(sd.Ops):
    """서버 없이 순서만 본다. 이벤트는 문자열(동작)과 ('sleep', 초) 튜플로 쌓인다."""

    def __init__(self, *, health, now=None, active=(), fail=(), fail_times=None, prev=None):
        self.events = []
        self._health = health
        self.clock = now or datetime(2026, 10, 27, 3, 0, tzinfo=KST)
        self.active = set(active)
        self.fail = set(fail)  # 부를 때마다 실패하는 명령
        self.fail_times = dict(fail_times or {})  # 앞의 N번만 실패하는 명령
        self.links = {"current": Path(prev)} if prev else {}
        self.restarts = 0

    def now(self):
        return self.clock

    def sleep(self, seconds):
        self.events.append(("sleep", round(seconds)))
        self.clock += timedelta(seconds=seconds)

    def systemctl(self, action, unit):
        key = f"{action}:{'stage' if 'stage' in unit else 'primary'}"
        self.events.append(key)
        if key in self.fail:
            raise subprocess.CalledProcessError(1, key)
        if self.fail_times.get(key, 0) > 0:
            self.fail_times[key] -= 1
            raise subprocess.CalledProcessError(1, key)
        if action == "start":
            self.active.add(unit)
        elif action == "stop":
            self.active.discard(unit)
        elif action == "restart":
            self.restarts += 1

    def is_active(self, unit):
        return unit in self.active

    def probe(self, port):
        """health는 bool, 할인 브랜드 수(int, None=셀 수 없음은 UNCOUNTABLE), 또는 None(응답 없음)을 돌려준다."""
        h = self._health(self, port)
        if h is True:
            h = 10
        if h is False or h is None:
            return None
        return sd.Probe(None if h is UNCOUNTABLE else h, 10, 5)

    def link(self, link, target):
        which = "stage" if link.name == "stage.jar" else "current"
        self.links[which] = Path(target)
        self.events.append(f"link:{which}:{Path(target).name}")

    def readlink(self, link):
        return self.links.get("stage" if link.name == "stage.jar" else "current")


def acts(ops):
    return [e for e in ops.events if isinstance(e, str)]


class DeployTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        d = Path(self.tmp.name)
        self.jar = d / "delivery-discount-api-abc1234.jar"
        self.jar.write_bytes(b"jar")
        self.cfg = sd.Config(deploy_dir=d, stage_ready_s=3, primary_ready_s=3, failback_wait_s=15)
        self.logs = []

    def run_deploy(self, ops):
        return sd.deploy(self.cfg, ops, self.jar, log=self.logs.append)

    def test_success_keeps_the_stage_alive_while_primary_restarts(self):
        ops = FakeOps(health=lambda o, p: True, prev="/d/delivery-discount-api-old.jar")
        self.assertEqual(self.run_deploy(ops), sd.OK)
        ev = acts(ops)
        # 임시 인스턴스가 준비된 뒤에만 본 인스턴스를 재시작하고, 본 인스턴스가 준비된 뒤에만 임시 인스턴스를 내린다
        self.assertLess(ev.index("start:stage"), ev.index("restart:primary"))
        self.assertLess(ev.index("restart:primary"), ev.index("stop:stage"))
        self.assertEqual(ev.count("restart:primary"), 1)
        # 임시 인스턴스와 본 인스턴스 모두 새 jar를 가리킨다
        self.assertEqual(ops.links["stage"].name, self.jar.name)
        self.assertEqual(ops.links["current"].name, self.jar.name)
        # 본 인스턴스가 돌아올 시간을 주고 내린다
        self.assertIn(("sleep", 15), ops.events)
        self.assertLess(ops.events.index(("sleep", 15)), ops.events.index("stop:stage"))

    def test_stage_not_ready_leaves_primary_untouched(self):
        ops = FakeOps(health=lambda o, p: p != 8089, prev="/d/old.jar")
        self.assertEqual(self.run_deploy(ops), sd.STAGE_FAILED)
        ev = acts(ops)
        self.assertNotIn("restart:primary", ev)
        self.assertIn("stop:stage", ev)
        self.assertNotIn("link:current", " ".join(ev))
        self.assertEqual(ops.links["current"], Path("/d/old.jar"))

    def test_stage_start_command_failure_leaves_primary_untouched(self):
        ops = FakeOps(health=lambda o, p: True, fail={"start:stage"})
        self.assertEqual(self.run_deploy(ops), sd.STAGE_FAILED)
        self.assertNotIn("restart:primary", acts(ops))

    def test_primary_not_ready_rolls_back_to_previous_jar(self):
        # 8088은 되돌린 재시작(두 번째)이 끝나야 준비된다
        ops = FakeOps(health=lambda o, p: p == 8089 or o.restarts >= 2, prev="/d/delivery-discount-api-old.jar")
        self.assertEqual(self.run_deploy(ops), sd.ROLLED_BACK)
        ev = acts(ops)
        self.assertEqual(ev.count("restart:primary"), 2)
        self.assertEqual(ops.links["current"].name, "delivery-discount-api-old.jar")
        self.assertEqual(ev[-1], "stop:stage")
        # 되돌리는 동안에도 임시 인스턴스는 살아 있다(두 번째 재시작보다 stop이 뒤)
        self.assertLess(len(ev) - 1 - ev[::-1].index("restart:primary"), ev.index("stop:stage"))

    def test_rollback_failure_keeps_the_stage_as_lifeline(self):
        ops = FakeOps(health=lambda o, p: p == 8089, prev="/d/old.jar")
        self.assertEqual(self.run_deploy(ops), sd.NEEDS_HUMAN)
        self.assertNotIn("stop:stage", acts(ops))

    def test_first_deploy_without_previous_jar_cannot_roll_back(self):
        ops = FakeOps(health=lambda o, p: p == 8089, prev=None)
        self.assertEqual(self.run_deploy(ops), sd.NEEDS_HUMAN)
        self.assertEqual(acts(ops).count("restart:primary"), 1)
        self.assertNotIn("stop:stage", acts(ops))

    def test_waits_out_the_push_window(self):
        now = datetime(2026, 10, 27, 11, 10, tzinfo=KST)
        ops = FakeOps(health=lambda o, p: True, now=now, prev="/d/old.jar")
        self.assertEqual(self.run_deploy(ops), sd.OK)
        # 11:35까지 25분을 먼저 기다리고, 그 뒤에 임시 인스턴스를 시작한다
        self.assertEqual(ops.events[0], ("sleep", 25 * 60))
        self.assertLess(ops.events.index(("sleep", 25 * 60)), ops.events.index("start:stage"))

    def test_no_wait_outside_the_push_window_or_with_guard_off(self):
        for now, guard in ((datetime(2026, 10, 27, 10, 59, tzinfo=KST), True),
                           (datetime(2026, 10, 27, 11, 35, tzinfo=KST), True),
                           (datetime(2026, 10, 27, 11, 10, tzinfo=KST), False)):
            self.cfg.guard_window = guard
            ops = FakeOps(health=lambda o, p: True, now=now, prev="/d/old.jar")
            self.run_deploy(ops)
            self.assertFalse([e for e in ops.events if isinstance(e, tuple) and e[1] > 100], (now, guard))

    def test_waits_when_the_deploy_would_run_into_the_push_window(self):
        # 3+3+15초가 걸릴 수 있어 10:59:50 시작은 11:00 창에 닿는다
        ops = FakeOps(health=lambda o, p: True, now=datetime(2026, 10, 27, 10, 59, 50, tzinfo=KST), prev="/d/old.jar")
        self.run_deploy(ops)
        self.assertEqual(ops.events[0], ("sleep", 35 * 60 + 10))

    def test_relative_jar_path_is_linked_absolutely(self):
        ops = FakeOps(health=lambda o, p: True, prev="/d/old.jar")
        cwd = os.getcwd()
        os.chdir(self.jar.parent)
        self.addCleanup(os.chdir, cwd)
        sd.deploy(self.cfg, ops, Path(self.jar.name), log=self.logs.append)
        self.assertTrue(ops.links["stage"].is_absolute())
        self.assertEqual(ops.links["current"], self.jar.resolve())

    def test_leftover_stage_is_stopped_first(self):
        ops = FakeOps(health=lambda o, p: True, active={STAGE}, prev="/d/old.jar")
        self.assertEqual(self.run_deploy(ops), sd.OK)
        ev = acts(ops)
        self.assertEqual(ev[0], "stop:stage")
        self.assertLess(ev.index("stop:stage"), ev.index("start:stage"))

    def test_warns_when_primary_was_already_down(self):
        ops = FakeOps(health=lambda o, p: p == 8089 or o.restarts >= 1, prev="/d/old.jar")
        self.assertEqual(self.run_deploy(ops), sd.OK)
        self.assertTrue(any("무중단이 아닐 수" in m for m in self.logs))

    def test_primary_restart_command_failure_triggers_rollback(self):
        # 링크는 이미 새 jar인데 재시작 명령이 실패한 경우. 롤백 없이 끝나면 안 된다.
        ops = FakeOps(health=lambda o, p: True, prev="/d/delivery-discount-api-old.jar", fail_times={"restart:primary": 1})
        self.assertEqual(self.run_deploy(ops), sd.ROLLED_BACK)
        self.assertEqual(acts(ops).count("restart:primary"), 2)
        self.assertEqual(ops.links["current"].name, "delivery-discount-api-old.jar")
        self.assertEqual(acts(ops)[-1], "stop:stage")

    def test_failure_to_stop_the_stage_after_success_needs_a_human_but_still_prunes(self):
        for i in range(5):
            old = Path(self.tmp.name) / f"delivery-discount-api-old{i}.jar"
            old.write_bytes(b"x")
            os.utime(old, (1_700_000_000 + i, 1_700_000_000 + i))
        ops = FakeOps(health=lambda o, p: True, prev="/d/old.jar", fail={"stop:stage"})
        self.assertEqual(self.run_deploy(ops), sd.NEEDS_HUMAN)
        self.assertTrue(any("내리지 못했다" in m for m in self.logs))
        self.assertTrue(self.jar.exists())
        self.assertEqual(len(list(Path(self.tmp.name).glob("delivery-discount-api-*.jar"))), 3)

    def test_failure_to_stop_an_unready_stage_still_reports_stage_failed(self):
        ops = FakeOps(health=lambda o, p: p != 8089, prev="/d/old.jar", fail={"stop:stage"})
        self.assertEqual(self.run_deploy(ops), sd.STAGE_FAILED)
        self.assertNotIn("restart:primary", acts(ops))

    def test_leftover_stage_that_cannot_be_stopped_aborts_before_starting_another(self):
        ops = FakeOps(health=lambda o, p: True, active={STAGE}, prev="/d/old.jar", fail={"stop:stage"})
        self.assertEqual(self.run_deploy(ops), sd.STAGE_FAILED)
        self.assertNotIn("start:stage", acts(ops))
        self.assertNotIn("restart:primary", acts(ops))

    def test_failure_to_stop_the_stage_after_rollback_needs_a_human(self):
        ops = FakeOps(health=lambda o, p: p == 8089 or o.restarts >= 2, prev="/d/old.jar", fail={"stop:stage"})
        self.assertEqual(self.run_deploy(ops), sd.NEEDS_HUMAN)

    def test_missing_jar_does_nothing(self):
        ops = FakeOps(health=lambda o, p: True)
        self.assertEqual(sd.deploy(self.cfg, ops, Path(self.tmp.name) / "nope.jar", log=self.logs.append), sd.STAGE_FAILED)
        self.assertEqual(ops.events, [])


class OfferGateTest(unittest.TestCase):
    """health(o, port) -> 8088/8089가 각각 센 할인 브랜드 수. 0도 응답이다(None/False만 응답 없음)."""

    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        d = Path(self.tmp.name)
        self.jar = d / "delivery-discount-api-abc1234.jar"
        self.jar.write_bytes(b"jar")
        self.cfg = sd.Config(deploy_dir=d, stage_ready_s=3, primary_ready_s=3, failback_wait_s=15)
        self.logs = []

    def run_deploy(self, ops):
        return sd.deploy(self.cfg, ops, self.jar, log=self.logs.append)

    def deploy_counts(self, before, new, *, allow=False, after=None):
        self.cfg.allow_offer_drop = allow
        after = new if after is None else after
        ops = FakeOps(health=lambda o, p: (new if p == 8089 else (before if o.restarts == 0 else after)),
                      prev="/d/old.jar")
        return self.run_deploy(ops), ops

    def assert_blocked(self, ops, code):
        self.assertEqual(code, sd.STAGE_FAILED)
        self.assertNotIn("restart:primary", acts(ops))
        self.assertIn("stop:stage", acts(ops))
        self.assertEqual(ops.links["current"], Path("/d/old.jar"))

    def test_empty_new_version_is_blocked(self):
        code, ops = self.deploy_counts(50, 0)
        self.assert_blocked(ops, code)
        self.assertTrue(any("--allow-offer-drop" in m for m in self.logs))

    def test_sharply_smaller_is_blocked(self):
        code, ops = self.deploy_counts(50, 30)
        self.assert_blocked(ops, code)

    def test_slightly_smaller_goes_through(self):
        code, ops = self.deploy_counts(50, 45)
        self.assertEqual(code, sd.OK)
        self.assertEqual(acts(ops).count("restart:primary"), 1)

    def test_boundary_80_percent(self):
        self.assertEqual(self.deploy_counts(100, 80)[0], sd.OK)
        self.logs.clear()
        code, ops = self.deploy_counts(100, 79)
        self.assert_blocked(ops, code)

    def test_primary_already_down_before(self):
        self.assertEqual(self.deploy_counts(None, 40, after=40)[0], sd.OK)
        self.assertTrue(any("비교하지 않음" in m for m in self.logs))
        code, ops = self.deploy_counts(None, 0)
        self.assert_blocked(ops, code)

    def test_zero_before_and_zero_new_is_not_a_drop(self):
        self.assertEqual(self.deploy_counts(0, 0)[0], sd.OK)
        self.assertTrue(any("배포 전에도 0개" in m for m in self.logs))

    def test_intended_drop_with_flag(self):
        code, ops = self.deploy_counts(50, 0, allow=True, after=0)
        self.assertEqual(code, sd.OK)
        self.assertEqual(acts(ops).count("restart:primary"), 1)
        self.assertTrue(any(m.startswith("의도한 변화로 진행: --allow-offer-drop") for m in self.logs))

    def test_uncountable_new_version_is_blocked(self):
        code, ops = self.deploy_counts(50, UNCOUNTABLE)
        self.assert_blocked(ops, code)

    def test_success_logs_one_line_per_moment(self):
        self.assertEqual(self.deploy_counts(50, 45)[0], sd.OK)
        for prefix in ("배포 전:", "새 버전:", "배포 뒤:"):
            self.assertEqual(len([m for m in self.logs if m.startswith(prefix)]), 1, prefix)


class CountOfferBrandsTest(unittest.TestCase):
    def test_skips_brands_without_offers(self):
        body = [{"offers": [1]}, {"offers": []}, {"offers": [1, 2]}]
        self.assertEqual(sd.count_offer_brands(body), 2)

    def test_missing_or_non_list_offers_is_uncountable_not_zero(self):
        self.assertIsNone(sd.count_offer_brands([{"name": "x"}]))
        self.assertIsNone(sd.count_offer_brands([{"offers": None}]))
        self.assertIsNone(sd.count_offer_brands(["x"]))

    def test_empty_list_is_zero(self):
        self.assertEqual(sd.count_offer_brands([]), 0)


class RecordingStream:
    """write와 flush 호출 순서를 쌓는 가짜 표준 출력."""

    def __init__(self):
        self.calls = []

    def write(self, text):
        self.calls.append(("write", text))
        return len(text)

    def flush(self):
        self.calls.append(("flush",))


class DefaultLogFlushTest(unittest.TestCase):
    def test_default_log_flushes_after_every_line(self):
        with tempfile.TemporaryDirectory() as t:
            d = Path(t)
            jar = d / "delivery-discount-api-abc1234.jar"
            jar.write_bytes(b"jar")
            cfg = sd.Config(deploy_dir=d, stage_ready_s=3, primary_ready_s=3, failback_wait_s=15)
            ops = FakeOps(health=lambda o, p: True, prev="/d/old.jar")
            stream = RecordingStream()
            with contextlib.redirect_stdout(stream):
                self.assertEqual(sd.deploy(cfg, ops, jar), sd.OK)  # log를 안 준다
        calls = stream.calls
        contentful = [i for i, c in enumerate(calls) if c[0] == "write" and c[1].strip()]
        # 양성 신호: 줄이 하나도 안 나왔다면 아래 순서 단언이 빈 채로 통과하므로 먼저 실패시킨다
        self.assertTrue(contentful, "기본 로그가 표준 출력에 아무것도 쓰지 않았다")
        bounds = contentful[1:] + [len(calls)]
        for start, end in zip(contentful, bounds):
            self.assertIn(("flush",), calls[start + 1:end], f"{calls[start][1]!r} 뒤 다음 쓰기 전에 flush가 없다")

    def test_first_line_reaches_the_pipe_before_the_process_exits(self):
        code = "import sys, stage_deploy; stage_deploy.emit('첫 줄'); sys.stdin.readline()"
        env = dict(os.environ)
        env.pop("PYTHONUNBUFFERED", None)
        env["PYTHONPATH"] = str(Path(__file__).resolve().parent)
        child = subprocess.Popen([sys.executable, "-c", code], stdin=subprocess.PIPE, stdout=subprocess.PIPE,
                                 env=env)
        timer = threading.Timer(5, child.kill)  # 버퍼에 모였다면 읽기가 막히므로 5초 뒤 죽여 시험이 멈추지 않게 한다
        timer.start()
        try:
            line = child.stdout.readline()
        finally:
            timer.cancel()
            child.stdin.close()
            child.wait(timeout=5)
            child.stdout.close()
        self.assertEqual(line.decode("utf-8").strip(), "첫 줄")


class SystemctlTest(unittest.TestCase):
    """실제 Ops.systemctl이 어떤 실패든 CalledProcessError로 통일하는지. 호출부는 그것만 처리한다."""

    def fail_with(self, effect):
        with mock.patch.object(sd.subprocess, "run", side_effect=effect):
            with self.assertRaises(subprocess.CalledProcessError):
                sd.Ops().systemctl("restart", "x.service")

    def test_missing_sudo_is_a_failed_command(self):
        self.fail_with(FileNotFoundError("sudo"))

    def test_permission_error_is_a_failed_command(self):
        self.fail_with(PermissionError("denied"))

    def test_timeout_is_a_failed_command(self):
        self.fail_with(subprocess.TimeoutExpired("systemctl", 120))

    def test_non_zero_exit_keeps_its_stderr(self):
        with mock.patch.object(sd.subprocess, "run", side_effect=subprocess.CalledProcessError(1, "x", stderr="boom")):
            with self.assertRaises(subprocess.CalledProcessError) as caught:
                sd.Ops().systemctl("restart", "x.service")
        self.assertEqual(caught.exception.stderr, "boom")

    def test_success_runs_exactly_the_sudo_command_with_a_timeout(self):
        with mock.patch.object(sd.subprocess, "run") as run:
            sd.Ops().systemctl("stop", "x.service")
        run.assert_called_once_with(["sudo", "-n", "systemctl", "stop", "x.service"], check=True, timeout=120)

    def test_is_active_treats_unknown_as_not_active(self):
        with mock.patch.object(sd.subprocess, "run", side_effect=subprocess.TimeoutExpired("systemctl", 30)):
            self.assertFalse(sd.Ops().is_active("x.service"))
        with mock.patch.object(sd.subprocess, "run", side_effect=FileNotFoundError("systemctl")):
            self.assertFalse(sd.Ops().is_active("x.service"))
        with mock.patch.object(sd.subprocess, "run", return_value=mock.Mock(returncode=0)):
            self.assertTrue(sd.Ops().is_active("x.service"))


class WaitHealthyTest(unittest.TestCase):
    def test_returns_the_second_it_became_ready(self):
        ops = FakeOps(health=lambda o, p: len([e for e in o.events if isinstance(e, tuple)]) >= 2)
        self.assertEqual(sd.wait_healthy(ops, 8088, 10), 3)

    def test_returns_none_when_it_never_does(self):
        ops = FakeOps(health=lambda o, p: False)
        self.assertIsNone(sd.wait_healthy(ops, 8088, 4))


class PruneTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.d = Path(self.tmp.name)
        self.cfg = sd.Config(deploy_dir=self.d)
        self.jars = []
        for i in range(5):
            j = self.d / f"delivery-discount-api-{i:07d}.jar"
            j.write_bytes(b"x")
            os.utime(j, (1_700_000_000 + i, 1_700_000_000 + i))
            self.jars.append(j)

    def test_keeps_only_the_newest_three(self):
        sd.prune(self.cfg, lambda m: None)
        self.assertEqual(sorted(p.name for p in self.d.glob("*.jar")), sorted(j.name for j in self.jars[2:]))

    def test_never_deletes_what_a_link_points_to(self):
        try:
            (self.d / "current.jar").symlink_to(self.jars[0])
        except OSError:
            self.skipTest("심볼릭 링크를 만들 수 없는 환경")
        sd.prune(self.cfg, lambda m: None)
        self.assertTrue(self.jars[0].exists())
        self.assertFalse(self.jars[1].exists())


class RealLinkTest(unittest.TestCase):
    def test_link_replaces_atomically_and_readlink_follows(self):
        with tempfile.TemporaryDirectory() as t:
            d = Path(t)
            a, b = d / "a.jar", d / "b.jar"
            a.write_bytes(b"a")
            b.write_bytes(b"b")
            link = d / "current.jar"
            ops = sd.Ops()
            try:
                ops.link(link, a)
            except OSError:
                self.skipTest("심볼릭 링크를 만들 수 없는 환경")
            self.assertEqual(ops.readlink(link).name, "a.jar")
            ops.link(link, b)
            self.assertEqual(ops.readlink(link).name, "b.jar")
            self.assertFalse((d / "current.jar.next").exists())


if __name__ == "__main__":
    unittest.main()
