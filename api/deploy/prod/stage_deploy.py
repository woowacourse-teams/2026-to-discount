#!/usr/bin/env python3
"""운영 API 무중단 배포. 임시 인스턴스(stage)를 먼저 띄운 뒤, 그 사이 본 인스턴스를 교체한다.

순서(자세한 이유는 README.md):
  1. 임시 인스턴스(8089)를 새 jar로 띄워 준비될 때까지 기다린다. 실패하면 본 인스턴스는 건드리지 않는다.
  2. 본 인스턴스(8088)를 새 jar로 재시작한다. 이 약 5~8초 동안 nginx가 upstream의 `backup`인 임시 인스턴스로 넘긴다.
  3. 본 인스턴스가 준비되면, nginx가 본 인스턴스로 돌아올 시간을 주고 임시 인스턴스를 내린다.
  4. 본 인스턴스가 준비되지 않으면 이전 jar로 되돌려 재시작한다(임시 인스턴스가 그동안 받는다).

푸시 알림이 11:00~11:30(KST) 사이 아무 때나 나가므로, 두 인스턴스가 함께 떠 있는 이 스크립트는 그 시간대를 피한다.
"""
from __future__ import annotations

import argparse
import json
import os
import subprocess
import sys
import time
import urllib.request
from dataclasses import dataclass
from datetime import datetime, time as dtime, timedelta
from pathlib import Path

# 종료 코드
OK = 0
STAGE_FAILED = 1       # 임시 인스턴스가 안 떴다. 본 인스턴스는 그대로다.
ROLLED_BACK = 2        # 본 인스턴스가 안 떠서 이전 jar로 되돌렸다. 옛 버전이 돈다.
NEEDS_HUMAN = 3        # 되돌리기도 실패했다(임시 인스턴스를 켜 둔 채 끝낸다. 받아 줄 곳이 그것뿐이다). 또는 임시 인스턴스를 못 내렸다.


@dataclass
class Config:
    deploy_dir: Path
    primary_unit: str = "delivery-discount-api.service"
    stage_unit: str = "delivery-discount-api-stage.service"
    primary_port: int = 8088
    stage_port: int = 8089
    stage_ready_s: int = 60      # 새 jar가 뜨고 원장 첫 읽기(3~7초)까지 마치는 시간
    primary_ready_s: int = 30    # 기존 헬스체크와 같다. 2026-09-14 4.3초에 뜬 jar를 5초 헬스체크가 롤백한 일이 있었다
    failback_wait_s: int = 15    # nginx가 본 인스턴스를 다시 쓰기까지(fail_timeout 5초)와 여유
    keep_jars: int = 3
    window_start: dtime = dtime(11, 0)   # 푸시 요약이 나가는 시간대(KST)
    window_end: dtime = dtime(11, 35)    # 11:30까지 나가고 5분 여유
    guard_window: bool = True
    min_offer_ratio_pct: int = 80   # 새 버전 할인 브랜드 수가 배포 전의 이 비율보다 적으면 본 인스턴스를 바꾸지 않는다
    allow_offer_drop: bool = False  # 의도한 감소일 때만(--allow-offer-drop)

    @property
    def current_link(self) -> Path:
        return self.deploy_dir / "current.jar"

    @property
    def stage_link(self) -> Path:
        return self.deploy_dir / "stage.jar"


@dataclass(frozen=True)
class Probe:
    offer_brands: int | None   # 할인 브랜드 수. 셀 수 없으면 None
    total: int                 # 목록 원소 수
    ms: int                    # 응답 시간(요청 시작~본문 파싱 끝)


def count_offer_brands(body) -> int | None:
    """`offers`가 비어 있지 않은 원소 수. 원소에 offers 배열이 없으면 셀 수 없음(None). 0으로 읽지 않는다."""
    count = 0
    for item in body:
        if not isinstance(item, dict) or not isinstance(item.get("offers"), list):
            return None
        count += bool(item["offers"])
    return count


def describe(label: str, probe: Probe | None) -> str:
    if probe is None:
        return f"{label}: 측정 못 함(응답 없음)"
    if probe.offer_brands is None:
        return f"{label}: 할인 브랜드 셀 수 없음(응답 모양이 다름), 전체 {probe.total}개, 응답 {probe.ms}ms"
    return f"{label}: 할인 브랜드 {probe.offer_brands}개(전체 {probe.total}개), 응답 {probe.ms}ms"


def offer_gate(before: Probe | None, new: Probe | None, cfg: Config) -> tuple[bool, str]:
    """(진행 여부, 사유). 새 버전의 할인 브랜드가 비었거나 배포 전의 문턱보다 적으면 막는다."""
    b = before.offer_brands if before else None
    n = new.offer_brands if new else None
    if b is None:  # 비교 대상이 없다. 빈 새 버전만 막는다
        if not n:
            return False, "배포 전 수치가 없는데 새 버전 할인 브랜드가 0개이거나 셀 수 없다"
        return True, "배포 전 수치가 없어 비교하지 않음"
    if n is None:
        return False, f"새 버전 할인 브랜드를 셀 수 없다(배포 전 {b}개)"
    if b == 0:
        return (True, "배포 전에도 0개") if n == 0 else (True, "")
    if n * 100 < b * cfg.min_offer_ratio_pct:
        return False, f"새 버전 할인 브랜드가 배포 전의 {cfg.min_offer_ratio_pct}%보다 적다({b} → {n})"
    return True, ""


def emit(message) -> None:
    """로그 한 줄을 바로 내보낸다. 파이프에서는 print가 버퍼에 모였다가 종료 때 나가 줄별 시각이 한 순간으로 찍힌다(#213)."""
    print(message, flush=True)


class Ops:
    """서버에 닿는 동작 전부. 시험은 이 객체를 가짜로 바꾼다."""

    def now(self) -> datetime:
        from zoneinfo import ZoneInfo
        return datetime.now(ZoneInfo("Asia/Seoul"))

    def sleep(self, seconds: float) -> None:
        time.sleep(seconds)

    def systemctl(self, action: str, unit: str) -> None:
        cmd = ["sudo", "-n", "systemctl", action, unit]
        try:
            subprocess.run(cmd, check=True, timeout=120)
        except (subprocess.TimeoutExpired, OSError) as error:
            # 시간 초과, sudo나 systemctl이 없음 등도 "명령이 실패했다"로 통일한다. 호출부는 CalledProcessError만 처리한다.
            raise subprocess.CalledProcessError(1, cmd, stderr=str(error)) from error

    def is_active(self, unit: str) -> bool:
        try:
            r = subprocess.run(["systemctl", "is-active", "--quiet", unit], timeout=30)
        except (subprocess.TimeoutExpired, OSError):
            return False  # 모르면 켜져 있지 않다고 본다. 켜져 있었다면 다음 start가 실패해 STAGE_FAILED로 끝난다
        return r.returncode == 0

    def probe(self, port: int) -> Probe | None:
        """200이고 목록이면 측정값, 아니면 None. 어떤 실패든 "아직 아니다"다."""
        started = time.monotonic()
        try:
            with urllib.request.urlopen(f"http://127.0.0.1:{port}/api/brands", timeout=5) as r:
                body = json.load(r)
                if r.status != 200 or not isinstance(body, list):
                    return None
        except Exception:  # noqa: BLE001
            return None
        return Probe(count_offer_brands(body), len(body), int((time.monotonic() - started) * 1000))

    def healthy(self, port: int) -> bool:
        return self.probe(port) is not None

    def link(self, link: Path, target: Path) -> None:
        tmp = link.with_name(link.name + ".next")
        tmp.unlink(missing_ok=True)
        tmp.symlink_to(target)
        os.replace(tmp, link)  # 원자적 교체: 링크가 없는 순간이 없다

    def readlink(self, link: Path) -> Path | None:
        try:
            return Path(os.path.realpath(link)) if link.is_symlink() else None
        except OSError:
            return None


def wait_healthy(ops: Ops, port: int, seconds: int) -> int | None:
    """1초마다 본다. 준비되면 걸린 초, 끝내 안 되면 None."""
    for i in range(1, seconds + 1):
        if ops.healthy(port):
            return i
        ops.sleep(1)
    return None


def wait_out_push_window(cfg: Config, ops: Ops, log) -> None:
    if not cfg.guard_window:
        return
    now = ops.now()
    start = now.replace(hour=cfg.window_start.hour, minute=cfg.window_start.minute, second=0, microsecond=0)
    end = now.replace(hour=cfg.window_end.hour, minute=cfg.window_end.minute, second=0, microsecond=0)
    # 시작 시각만 보면 10:59 시작이 11:00 창과 겹친다. 가장 오래 걸릴 때의 끝 시각으로 판정한다.
    finish = now + timedelta(seconds=cfg.stage_ready_s + cfg.primary_ready_s + cfg.failback_wait_s)
    if not (now < end and start < finish):
        return
    wait = (end - now).total_seconds()
    log(f"푸시 요약 시간대(11:00~11:30 KST)라 {int(wait)}초 기다린다. 두 인스턴스가 겹치면 푸시가 두 번 나갈 수 있다")
    ops.sleep(wait)


def stop_stage(cfg: Config, ops: Ops, log) -> bool:
    """임시 인스턴스를 내린다. 명령이 실패해도 예외로 새지 않고 False를 돌려준다(호출부가 종료 코드를 정한다)."""
    try:
        ops.systemctl("stop", cfg.stage_unit)
        return True
    except subprocess.CalledProcessError:
        log("임시 인스턴스를 내리지 못했다. 수동 확인이 필요하다")
        return False


def prune(cfg: Config, log) -> None:
    """최근 jar만 남긴다. 링크가 가리키는 파일은 지우지 않는다."""
    jars = sorted(cfg.deploy_dir.glob("delivery-discount-api-*.jar"), key=lambda p: p.stat().st_mtime, reverse=True)
    keep = set(jars[: cfg.keep_jars])
    for link in (cfg.current_link, cfg.stage_link):
        if link.is_symlink():
            keep.add(Path(os.path.realpath(link)))
    for jar in jars:
        if Path(os.path.realpath(jar)) not in keep:
            jar.unlink()
            log(f"오래된 jar 삭제: {jar.name}")


def deploy(cfg: Config, ops: Ops, jar: Path, log=emit) -> int:
    jar = Path(jar).resolve()  # 상대 경로로 링크를 걸면 링크 폴더 기준으로 풀려 엉뚱한 곳을 가리킨다
    if not jar.is_file():
        log(f"jar가 없다: {jar}")
        return STAGE_FAILED

    wait_out_push_window(cfg, ops, log)

    # 지난 실행이 남긴 임시 인스턴스가 있으면 먼저 내린다(포트가 겹친다).
    if ops.is_active(cfg.stage_unit):
        log("남아 있던 임시 인스턴스를 먼저 내린다")
        if not stop_stage(cfg, ops, log):
            return STAGE_FAILED  # 포트가 겹쳐 새로 못 띄운다. 본 인스턴스는 그대로다

    before = ops.probe(cfg.primary_port)
    if before is None:
        log("경고: 배포 시작 시점에 본 인스턴스가 이미 준비 상태가 아니다. 이 배포는 무중단이 아닐 수 있다")
        log("배포 전: 측정 못 함(본 인스턴스 응답 없음)")
    else:
        log(describe("배포 전", before))

    # 1. 임시 인스턴스
    ops.link(cfg.stage_link, jar)
    log(f"임시 인스턴스를 새 jar로 시작: {jar.name}")
    try:
        ops.systemctl("start", cfg.stage_unit)
    except subprocess.CalledProcessError:
        log("임시 인스턴스 시작 명령이 실패했다. 본 인스턴스는 그대로다")
        return STAGE_FAILED
    took = wait_healthy(ops, cfg.stage_port, cfg.stage_ready_s)
    if took is None:
        log(f"임시 인스턴스가 {cfg.stage_ready_s}초 안에 준비되지 않았다. 내리고 끝낸다. 본 인스턴스는 그대로다")
        stop_stage(cfg, ops, log)
        return STAGE_FAILED
    log(f"임시 인스턴스 준비됨({took}초)")

    # 준비된 뒤 따로 한 번 잰다(기동 중 첫 응답은 느려 응답 시간이 왜곡된다). 본 인스턴스를 건드리기 전에 판정한다.
    new = ops.probe(cfg.stage_port)
    log(describe("새 버전", new))
    go, reason = offer_gate(before, new, cfg)
    if reason and go:
        log(reason)
    if not go:
        if not cfg.allow_offer_drop:
            log(f"{reason}. 임시 인스턴스를 내리고 끝낸다. 본 인스턴스는 그대로다. 의도한 변화면 --allow-offer-drop")
            stop_stage(cfg, ops, log)
            return STAGE_FAILED
        log(f"의도한 변화로 진행: --allow-offer-drop({reason})")

    # 2. 본 인스턴스 교체. 이전 jar를 기록해 둔다(되돌릴 대상).
    prev = ops.readlink(cfg.current_link)
    ops.link(cfg.current_link, jar)
    log("본 인스턴스를 재시작한다. 이 동안 nginx가 임시 인스턴스로 넘긴다")
    restarted = True
    try:
        ops.systemctl("restart", cfg.primary_unit)
    except subprocess.CalledProcessError:
        restarted = False
    took = wait_healthy(ops, cfg.primary_port, cfg.primary_ready_s) if restarted else None

    if took is None:
        return _rollback(cfg, ops, prev, log)
    log(f"본 인스턴스 준비됨({took}초)")

    # 3. 본 인스턴스로 돌아올 시간을 준 뒤 임시 인스턴스를 내린다.
    ops.sleep(cfg.failback_wait_s)
    after = ops.probe(cfg.primary_port)
    if after is None:
        log("본 인스턴스가 다시 준비 상태가 아니다. 임시 인스턴스를 남겨 둔다")
        return NEEDS_HUMAN
    log(describe("배포 뒤", after))
    stopped = stop_stage(cfg, ops, log)
    if stopped:
        log("임시 인스턴스를 내렸다. 배포 끝")
    prune(cfg, log)  # 본 인스턴스는 이미 새 jar다. 링크가 가리키는 jar는 지우지 않는다
    return OK if stopped else NEEDS_HUMAN


def _rollback(cfg: Config, ops: Ops, prev: Path | None, log) -> int:
    log(f"본 인스턴스가 {cfg.primary_ready_s}초 안에 준비되지 않았다")
    if prev is None:
        log("이전 jar 기록이 없다(첫 배포). 되돌릴 곳이 없어 임시 인스턴스를 남겨 둔다. 수동 확인이 필요하다")
        return NEEDS_HUMAN
    log(f"이전 jar로 되돌린다: {prev.name}")
    ops.link(cfg.current_link, prev)
    try:
        ops.systemctl("restart", cfg.primary_unit)
    except subprocess.CalledProcessError:
        log("되돌리는 재시작 명령도 실패했다. 임시 인스턴스를 남겨 둔다. 수동 확인이 필요하다")
        return NEEDS_HUMAN
    if wait_healthy(ops, cfg.primary_port, cfg.primary_ready_s) is None:
        log("이전 jar도 준비되지 않았다. 임시 인스턴스를 남겨 둔다. 수동 확인이 필요하다")
        return NEEDS_HUMAN
    ops.sleep(cfg.failback_wait_s)
    if not stop_stage(cfg, ops, log):
        return NEEDS_HUMAN
    log("이전 버전으로 복구했다. 임시 인스턴스를 내렸다")
    return ROLLED_BACK


def main(argv: list[str] | None = None) -> int:
    p = argparse.ArgumentParser(description="운영 API 무중단 배포(임시 인스턴스 교대)")
    p.add_argument("jar", help="새 jar의 경로(버전이 붙은 파일)")
    p.add_argument("--deploy-dir", default=os.environ.get("DEPLOY_DIR"), required=not os.environ.get("DEPLOY_DIR"),
                   help="jar와 링크(current.jar, stage.jar)가 있는 폴더. 환경변수 DEPLOY_DIR로도 준다")
    p.add_argument("--no-window-guard", action="store_true", help="푸시 시간대 대기를 건너뛴다(긴급 배포)")
    p.add_argument("--allow-offer-drop", action="store_true",
                   help="새 버전의 할인 브랜드가 배포 전의 80%보다 적어도 올린다(의도한 변화일 때만)")
    args = p.parse_args(argv)

    cfg = Config(deploy_dir=Path(args.deploy_dir), guard_window=not args.no_window_guard,
                 allow_offer_drop=args.allow_offer_drop)
    import fcntl  # 리눅스 서버에서만 돈다. 시험은 deploy()를 직접 부른다

    cfg.deploy_dir.mkdir(parents=True, exist_ok=True)
    with (cfg.deploy_dir / ".deploy.lock").open("w") as lock:
        try:
            fcntl.flock(lock, fcntl.LOCK_EX | fcntl.LOCK_NB)
        except BlockingIOError:
            print("다른 배포가 돌고 있다", file=sys.stderr)
            return STAGE_FAILED
        return deploy(cfg, Ops(), Path(args.jar))


if __name__ == "__main__":
    sys.exit(main())
