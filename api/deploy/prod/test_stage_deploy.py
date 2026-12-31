import contextlib
import http.server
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
SAME = object()


class FakeOps(sd.Ops):
    """서버 없이 순서만 본다. 이벤트는 문자열(동작)과 ('sleep', 초) 튜플로 쌓인다."""

    def __init__(self, *, health, now=None, active=(), fail=(), fail_times=None, prev=None, brand_counts=None,
                 readiness=None, after_counts=SAME):
        self.events = []
        self._readiness = readiness or (lambda o, port: "up")
        self.after_counts = after_counts  # 임시 인스턴스를 내린 뒤 본 인스턴스 측정값(없으면 brand_counts 그대로)
        self.measured = []
        self._health = health
        self.clock = now or datetime(2026, 10, 27, 3, 0, tzinfo=KST)
        self.active = set(active)
        self.fail = set(fail)  # 부를 때마다 실패하는 명령
        self.fail_times = dict(fail_times or {})  # 앞의 N번만 실패하는 명령
        self.links = {"current": Path(prev)} if prev else {}
        self.restarts = 0
        self.brand_counts = {8088: 200, 8089: 200, **(brand_counts or {})}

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

    def healthy(self, port):
        return self._health(self, port)

    def readiness(self, metrics_port):
        return self._readiness(self, metrics_port)

    def measure(self, port, samples=5):
        self.measured.append(port)
        brand_count = self.brand_counts[port]
        if port == 8088 and self.after_counts is not SAME and "stop:stage" in self.events:
            brand_count = self.after_counts
        return sd.Measurement(brand_count, None if brand_count is None else 12.0,
                              0 if brand_count is None else samples, samples)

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


class BrandCountTest(unittest.TestCase):
    """200을 주면서 할인을 잃는 새 버전을 본 인스턴스에 올리지 않는다."""

    setUp = DeployTest.setUp
    run_deploy = DeployTest.run_deploy

    def deploy_with(self, **brand_counts):
        ports = {"primary": 8088, "stage": 8089}
        ops = FakeOps(health=lambda o, p: True, prev="/d/old.jar",
                      brand_counts={ports[name]: count for name, count in brand_counts.items()},
                      after_counts=brand_counts["stage"])  # 배포 뒤 본 인스턴스는 새 버전과 같은 값을 준다
        return self.run_deploy(ops), acts(ops)

    def assert_primary_untouched(self, expected=sd.OFFERS_DROPPED, **brand_counts):
        code, events = self.deploy_with(**brand_counts)
        self.assertEqual(code, expected)
        self.assertNotIn("restart:primary", events)
        self.assertEqual(events[-1], "stop:stage")

    def test_empty_list_stops_the_deploy_with_the_offers_dropped_code(self):
        self.assert_primary_untouched(primary=232, stage=0)

    def test_large_drop_stops_the_deploy_with_the_offers_dropped_code(self):
        self.assert_primary_untouched(primary=200, stage=159)

    def test_small_drop_is_allowed(self):
        self.assertEqual(self.deploy_with(primary=200, stage=160)[0], sd.OK)

    def test_stage_that_stops_answering_stops_the_deploy_as_a_start_failure(self):
        self.assert_primary_untouched(expected=sd.STAGE_FAILED, primary=200, stage=None)

    def test_primary_already_down_only_needs_a_non_empty_list(self):
        # 본 인스턴스가 멈춘 채의 복구 배포는 막히지 않는다(설계 598)
        self.assertEqual(self.deploy_with(primary=None, stage=3)[0], sd.OK)
        self.assert_primary_untouched(primary=None, stage=0)

    def test_already_empty_primary_does_not_block_a_fix_that_serves_offers(self):
        self.assertEqual(self.deploy_with(primary=0, stage=1)[0], sd.OK)
        self.assert_primary_untouched(primary=0, stage=0)

    def test_intended_drop_can_be_accepted_and_says_so(self):
        self.cfg.accept_fewer_brands = True
        self.assertEqual(self.deploy_with(primary=200, stage=10)[0], sd.OK)
        self.assertIn("기준 미달이지만 --accept-fewer-brands로 배포한다", self.logs)

    def test_accepting_fewer_brands_still_blocks_zero_and_no_answer(self):
        self.cfg.accept_fewer_brands = True
        self.assert_primary_untouched(primary=200, stage=0)
        self.assert_primary_untouched(expected=sd.STAGE_FAILED, primary=200, stage=None)

    def test_rerun_hint_is_logged_only_when_the_option_would_help(self):
        hint = "의도한 변화면 --accept-fewer-brands를 붙여 stage_deploy.py를 직접 실행한다"
        for stage, expected, hinted in ((100, sd.OFFERS_DROPPED, True), (0, sd.OFFERS_DROPPED, False), (None, sd.STAGE_FAILED, False)):
            self.logs.clear()
            self.assert_primary_untouched(expected=expected, primary=200, stage=stage)
            self.assertEqual(hint in self.logs, hinted, stage)
            # 되돌린 수동 실행 선택지 이름이 돌아오지 않게 한다(#613)
            self.assertFalse(any("수동 실행" in m for m in self.logs), stage)

    def test_failure_to_stop_the_stage_after_blocking_needs_a_human(self):
        ops = FakeOps(health=lambda o, p: True, prev="/d/old.jar", fail={"stop:stage"}, brand_counts={8089: 0})
        self.assertEqual(self.run_deploy(ops), sd.NEEDS_HUMAN)
        self.assertNotIn("restart:primary", acts(ops))

    def test_counts_before_and_after_are_logged_on_one_line(self):
        self.deploy_with(primary=200, stage=198)
        self.assertIn("배포 전: 브랜드 200개, 응답 12ms(5회 중 5회) / 새 버전: 브랜드 198개, 응답 12ms(5회 중 5회)", self.logs)
        self.assertTrue(any(line.startswith("배포 뒤 본 인스턴스") for line in self.logs))
        self.assertIn("할인 브랜드 배포 전 200 / 새 버전 198 / 배포 뒤 198", self.logs)

    def test_zero_or_no_answer_after_the_deploy_needs_a_human_but_still_prunes(self):
        for after in (0, None):
            self.logs.clear()
            ops = FakeOps(health=lambda o, p: True, prev="/d/old.jar", after_counts=after)
            self.assertEqual(self.run_deploy(ops), sd.NEEDS_HUMAN, after)
            self.assertIn("stop:stage", acts(ops))
            self.assertIn(f"할인 브랜드 배포 전 200 / 새 버전 200 / 배포 뒤 {'응답 없음' if after is None else after}", self.logs)

    def test_primary_is_measured_after_the_stage_is_stopped(self):
        ops = FakeOps(health=lambda o, p: True, prev="/d/old.jar")
        self.run_deploy(ops)
        self.assertEqual(ops.measured, [8088, 8089, 8088])


class ReadinessTest(unittest.TestCase):
    """오퍼 파일을 다 읽기 전(readiness가 UP 아님)에는 재지 않는다."""

    setUp = DeployTest.setUp
    run_deploy = DeployTest.run_deploy

    def test_stage_is_not_measured_before_readiness_is_up(self):
        self.cfg.stage_metrics_port = 9091
        self.cfg.stage_ready_s = 10
        # 러너가 끝나기 전에는 목록이 200으로 []를 준다. 측정은 readiness UP 뒤에만 일어나야 한다
        ups_at = {"n": 0}

        def readiness(o, port):
            ups_at["n"] += 1
            return "up" if ups_at["n"] > 3 else "not_yet"

        ops = FakeOps(health=lambda o, p: True, prev="/d/old.jar", readiness=readiness)
        self.assertEqual(self.run_deploy(ops), sd.OK)
        first_measure_of_stage = ops.measured.index(8089)
        self.assertGreaterEqual(ups_at["n"], 4)
        self.assertEqual(first_measure_of_stage, 1)  # [본 인스턴스 배포 전, 임시 인스턴스, ...]
        self.assertGreaterEqual(ops.events.count(("sleep", 1)), 3)  # UP 전 세 번은 기다렸다

    def test_never_ready_stage_is_not_measured_and_fails_to_start(self):
        self.cfg.stage_metrics_port = 9091
        ops = FakeOps(health=lambda o, p: True, prev="/d/old.jar", readiness=lambda o, port: "not_yet")
        self.assertEqual(self.run_deploy(ops), sd.STAGE_FAILED)
        self.assertNotIn(8089, ops.measured)

    def test_missing_probe_falls_back_to_the_list_and_says_so(self):
        self.cfg.stage_metrics_port = 9091
        ops = FakeOps(health=lambda o, p: True, prev="/d/old.jar", readiness=lambda o, port: "absent")
        self.assertEqual(self.run_deploy(ops), sd.OK)
        self.assertIn("readiness 없음, 목록 응답으로 판정", self.logs)

    def test_probe_up_but_list_not_ok_is_not_ready(self):
        self.cfg.stage_metrics_port = 9091
        ops = FakeOps(health=lambda o, p: p != 8089, prev="/d/old.jar", readiness=lambda o, port: "up")
        self.assertEqual(self.run_deploy(ops), sd.STAGE_FAILED)

    def test_without_a_metrics_port_only_the_list_is_checked(self):
        self.cfg.primary_metrics_port = self.cfg.stage_metrics_port = None
        ops = FakeOps(health=lambda o, p: True, prev="/d/old.jar", readiness=lambda o, port: self.fail("부르면 안 된다"))
        self.assertEqual(self.run_deploy(ops), sd.OK)

    def test_default_ports_check_readiness_of_both_instances(self):
        """기본값만으로 임시 인스턴스(9091)와 본 인스턴스(9090)를 둘 다 본다. 빠지면 파일을 덜 읽은 새 버전을 재게 된다."""
        asked = []
        ops = FakeOps(health=lambda o, p: True, prev="/d/old.jar", readiness=lambda o, port: asked.append(port) or "up")
        self.assertEqual(self.run_deploy(ops), sd.OK)
        self.assertEqual(asked, [9091, 9090])


class OpsReadinessTest(unittest.TestCase):
    """실제 HTTP로 readiness 응답을 읽는다. 404만 '프로브 없음'이고 연결 거부 등은 아직 아니다."""

    serve = None

    def serve_status(self, status):
        class Handler(http.server.BaseHTTPRequestHandler):
            def do_GET(self):
                self.send_response(status)
                self.end_headers()

            def log_message(self, *arguments):
                pass

        server = http.server.HTTPServer(("127.0.0.1", 0), Handler)
        threading.Thread(target=server.serve_forever, daemon=True).start()
        self.addCleanup(server.server_close)
        self.addCleanup(server.shutdown)
        return server.server_port

    def test_statuses(self):
        self.assertEqual(sd.Ops().readiness(self.serve_status(200)), "up")
        self.assertEqual(sd.Ops().readiness(self.serve_status(404)), "absent")
        self.assertEqual(sd.Ops().readiness(self.serve_status(503)), "not_yet")

    def test_connection_refused_is_not_yet(self):
        server = http.server.HTTPServer(("127.0.0.1", 0), http.server.BaseHTTPRequestHandler)
        port = server.server_port
        server.server_close()
        self.assertEqual(sd.Ops().readiness(port), "not_yet")


class MainArgumentsTest(unittest.TestCase):
    def test_accept_fewer_brands_reaches_the_config(self):
        with tempfile.TemporaryDirectory() as t, mock.patch.object(sd, "deploy", return_value=sd.OK) as deploy:
            fake_fcntl = mock.Mock(LOCK_EX=1, LOCK_NB=2)
            with mock.patch.dict(sys.modules, {"fcntl": fake_fcntl}):
                self.assertEqual(sd.main(["x.jar", "--deploy-dir", t, "--accept-fewer-brands",
                                          "--stage-metrics-port", "9091"]), sd.OK)
        cfg = deploy.call_args.args[0]
        self.assertTrue(cfg.accept_fewer_brands)
        self.assertEqual((cfg.stage_metrics_port, cfg.primary_metrics_port), (9091, 9090))


class MeasureTest(unittest.TestCase):
    """실제 HTTP로 센다."""

    def serve(self, body, status=200):
        class Handler(http.server.BaseHTTPRequestHandler):
            def do_GET(self):
                self.send_response(status)
                self.end_headers()
                self.wfile.write(body)

            def log_message(self, *arguments):
                pass

        server = http.server.HTTPServer(("127.0.0.1", 0), Handler)
        threading.Thread(target=server.serve_forever, daemon=True).start()
        self.addCleanup(server.server_close)
        self.addCleanup(server.shutdown)
        return server.server_port

    def test_counts_brands_and_times_the_response(self):
        measured = sd.Ops().measure(self.serve(b'[{"brand": "a", "offers": [{}]}, {"brand": "b", "offers": [{}]}]'))
        self.assertEqual(measured.brand_count, 2)
        self.assertEqual((measured.samples_ok, measured.samples), (5, 5))
        self.assertGreater(measured.milliseconds, 0)

    def test_brands_without_offers_are_not_counted(self):
        measured = sd.Ops().measure(self.serve(b'[{"brand": "a", "offers": [{}]}, {"brand": "b", "offers": []}]'))
        self.assertEqual(measured.brand_count, 1)

    def test_item_without_the_offers_field_is_a_failed_measurement(self):
        for body in (b'[{"brand": "a"}]', b'["a"]', b'{"brand": "a", "offers": [{}]}'):
            self.assertIsNone(sd.Ops().measure(self.serve(body)).brand_count, body)

    def test_error_or_broken_body_is_not_measured(self):
        self.assertIsNone(sd.Ops().measure(self.serve(b"[]", status=500)).brand_count)
        self.assertIsNone(sd.Ops().measure(self.serve(b"<html>")).brand_count)

    def test_all_samples_failing_is_no_answer(self):
        measured = sd.Ops().measure(self.serve(b"<html>"))
        self.assertEqual((measured.brand_count, measured.milliseconds, measured.samples_ok), (None, None, 0))

    def test_one_failed_sample_does_not_hide_the_good_ones(self):
        counts = iter([ValueError("x"), 7, 7, 7, 7])

        def fetch(port):
            value = next(counts)
            if isinstance(value, Exception):
                raise value
            return value

        ops = sd.Ops()
        with mock.patch.object(ops, "fetch_brand_count", side_effect=fetch):
            measured = ops.measure(1)
        self.assertEqual((measured.brand_count, measured.samples_ok, measured.samples), (7, 4, 5))
        self.assertIn("5회 중 4회", str(measured))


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
