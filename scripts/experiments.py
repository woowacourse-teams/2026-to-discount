#!/usr/bin/env python3
"""방문 원장(events.jsonl)으로 실험을 세우고 검증한다.

  scripts/experiments.py audit                     # 개발 트래픽 판정과 근거
  scripts/experiments.py daily                     # 일별 방문자·전환율
  scripts/experiments.py segments                  # 차원별 전환율 일람
  scripts/experiments.py compare --by variant      # 갈래별 전환율 + z검정
  scripts/experiments.py compare --by period:2026-08-19 --only returning
  scripts/experiments.py paths                     # 실제로 밟은 순서
  scripts/experiments.py funnel --steps brand_expand,offer_link_click
  scripts/experiments.py features                  # 기능별 사용량과 수명
  scripts/experiments.py events                    # 이벤트별 도달 인원
  scripts/experiments.py top --event offer_link_click --prop brand
  scripts/experiments.py power --baseline 0.34 --lift 0.15

원장이 없으면 서버에서 받아온다(--src로 로컬 파일 지정 가능).

집계 단위는 방문자다. 한 사람이 여러 번 눌러도 1로 센다 — 2026-08-24
실측에서 b갈래 클릭 115회 중 43회가 한 사람이었고, 1인당 평균만 보면
"b가 두 배 낫다"로 읽혔지만 전환율 차이는 없었다(p=0.89).

개발 트래픽 판정은 이 파일에만 있다. 옛 규칙(desktop이면서 폭 400px
미만)은 안드로이드 폰 사용자 365명을 개발자로 몰아냈다 — device를
matchMedia('(hover: hover)')로 정하는데 일부 안드로이드 브라우저가
hover:hover를 보고하기 때문이다. 지금 규칙은 세션 전체를 봐야 하므로
이벤트 하나만 보는 서버·브라우저 쪽에서는 판정하지 않는다.
"""
import argparse
import collections
import contextlib
import datetime
import json
from urllib.parse import unquote
import math
import os
import re
import shutil
import subprocess
import sys
import tarfile
import time

CACHE_MAX_AGE = 6 * 3600  # 초. 같은 날 여러 번 묻는 분석은 캐시를 쓴다.
REMOTE_HOST = os.environ.get("EVENTS_HOST", "<서버>")
REMOTE_KEY = os.environ.get("EVENTS_KEY", os.path.expanduser("<키 파일>"))
REMOTE_PATH = os.environ.get(
    "EVENTS_PATH", "<서버>/delivery-discount-api/data/events.jsonl")

# 전환 = 배달앱으로 나가는 모든 길. 오퍼 칩과 배너 둘 다다.
#
# 한동안 offer_link_click 하나로 셌는데, 2026-08-19에 배너를 도입하면서
# 나가는 길이 하나 더 생겼다. banner_click은 그 전 구간에서 구조적으로 0이라
# 옛 정의로 전후를 비교하면 개편 이후가 무조건 낮게 나온다 — "재방문
# 반토막"으로 읽었던 것이 실은 이 착시였다(ANALYTICS-CAPABILITY.md §5.2).
GOAL = "offer_link_click,banner_click"

# 배포 확인이 넣는 붙박이 방문자. 사람이 아니다.
#
# 손으로 만든 검증용 id도 여기 합친다(v_dev*, v_verify1) — 실사용자 id는
# 브라우저가 만든 난수(v_<hex16>)라 이런 이름이 나올 수 없다. 원장에는
# dev 플래그가 안 찍혀(전부 null) `Visitor.looks_developer()`가 못 잡는다.
#
# 예전에는 survey_report.py만 이 목록을 따로 들고 있었다 — 그래서
# snapshot.py의 설문 집계에는 이 답들이 그대로 섞여 들어갔다(2026-09-07
# 실측: survey_answer 응답자가 survey_report.py 8명 vs snapshot.py 11명).
# 이 파일 머리말이 "두 벌로 두면 숫자가 갈라진다"고 스스로 적어 뒀는데
# 정작 이 목록이 그 꼴이 나 있었다. load()에서 한 번에 걸러 모든 집계가
# 같은 사람 수를 보게 한다.
SYNTHETIC = {"v_deploycheck", "v_dev1", "v_dev2", "v_dev3", "v_dev4", "v_verify1",
             # 이름은 실사용자 꼴이지만 개발 브라우저다(2026-09-14 PostHog 조회).
             # 한 id가 Mac UA와 devtools의 "Android 15; Pixel 9" UA를 번갈아
             # 내고 device_type/os가 엇갈린다(Mobile+Mac OS X, Desktop+Android)
             # — 크롬 반응형 모드다. 09-02 20:14 설문 응답으로 mi000LmqFc0RW를
             # 받은 것이 이 id라, 그날 "중복 발급 피해자"도 개발자였다.
             "v_084cba657c823409"}

# 창을 조절한 흔적으로 보는 폭. 폰은 세션 내내 폭이 하나다.
DESKTOP_WIDTH = 800


class Visitor:
    __slots__ = ("id", "dev", "widths", "devices", "referrers", "visits",
                 "days", "sessions", "events", "variant", "dwell",
                 "bot", "first_ts", "ips", "sess_widths", "table_days",
                 "table_clicks", "judged")

    def __init__(self, vid):
        self.id = vid
        self.dev = False
        # (날짜, ipHash). 솔트가 날마다 바뀌어 하루 안에서만 이어진다.
        self.ips = set()
        self.widths = set()
        self.sess_widths = collections.defaultdict(set)  # 세션별 폭
        self.devices = set()
        self.referrers = set()
        self.visits = 1
        self.days = set()
        self.sessions = set()
        self.events = collections.Counter()
        self.bot = None      # 서버가 적어 준 크롤러 이름
        self.first_ts = None  # 소급 판정용 — 언제 처음 나타났나
        self.variant = None
        self.dwell = 0
        # 아래 셋은 방문자 표에서 온 값(원본을 지운 날). 원본 줄에는 없다.
        self.table_days = set()
        self.table_clicks = {}   # 날짜 -> 할인 링크와 배너 클릭 수
        self.judged = None       # 원본이 있을 때 내린 판정(resize, bot, person)

    @property
    def returning(self):
        return self.visits > 1 or len(self.sessions) > 1

    def looks_developer(self):
        """명시 표시가 있거나, 한 세션 안에서 창 크기를 바꿔 가며 봤거나."""
        if self.dev:
            return "명시(?dev=1)"
        if self.judged == "resize":
            return "창 조절(방문자 표)"
        if self.judged:     # bot, person: 지운 원본까지 보고 내린 판정이 남은 줄만 본 판정보다 앞선다
            return None
        # 전체 기간 폭이 아니라 한 세션 안에서 바뀐 폭만 본다. 모니터 두 대, 다른 날,
        # 폰 회전, 인앱 뷰포트는 사람이다(#511 회귀).
        if "mobile" in self.devices:
            return None
        for ws in self.sess_widths.values():
            if len(ws) > 1 and max(ws) >= DESKTOP_WIDTH:
                return "창 조절(폭 %s)" % ",".join(str(w) for w in sorted(ws))
        return None


_KST = datetime.timezone(datetime.timedelta(hours=9))


def kst_day(ts):
    """원장 시각(Z, +09:00 등)의 한국 날짜 YYYY-MM-DD. 빈 값, 깨진 값은 빈 문자열."""
    try:
        t = datetime.datetime.fromisoformat((ts or "").replace("Z", "+00:00"))
    except ValueError:
        return ""
    # 오프셋이 없는 값은 쓰인 날짜 그대로 둔다(예전 ts[:10]과 같다).
    return (t.astimezone(_KST) if t.tzinfo else t).date().isoformat()


# ---- 원장 파일 ---------------------------------------------------------
#
# 자리와 읽는 순서는 API의 EventLogFiles.java와 같다. 한쪽만 바꾸면 같은 줄을 두 번 세거나 빠뜨린다.
#
#   events.jsonl                    한 파일로 쓰던 때의 기록
#   events/2027-01-04.jsonl         그날(한국 날짜) 서버가 쓴 기록
#   events/before/2026-08-01.jsonl  events.jsonl을 날짜로 나눈 것. 나누기를 끝낸 뒤에만 읽는다
#   events/before/whole.jsonl       나누기를 끝낸 events.jsonl(읽지 않는다). done.json은 이것을 지운 뒤의 표시
#   events/purged.json              여기 적힌 날까지는 원본이 없고 방문자 표에만 있다
#   visitor-table.json              방문자 표. through까지 담겼으므로 원본은 그다음 날부터 읽는다

DAY_FILE = re.compile(r"(\d{4}-\d{2}-\d{2})\.jsonl")
TABLE_VERSION = 1


def ledger_dir(src):
    src = os.fspath(src)
    return src[:-len(".jsonl")] if src.endswith(".jsonl") else src + ".d"


def visitor_table(src):
    """방문자 표. 원본을 지운 적이 없으면 표가 없어도 된다(빈 표). 지웠는데 없거나 덜 담겼으면 멈춘다."""
    purged = os.path.join(ledger_dir(src), "purged.json")
    through = None
    if os.path.exists(purged):
        with open(purged, encoding="utf-8") as fh:
            through = json.load(fh)["through"]
    path = os.path.join(os.path.dirname(os.path.abspath(src)), "visitor-table.json")
    if not os.path.exists(path):
        if through:
            raise SystemExit("원본을 %s까지 지웠는데 방문자 표가 없다: %s" % (through, path))
        return {"through": None, "visitors": {}, "totals": {}}
    with open(path, encoding="utf-8") as fh:
        table = json.load(fh)
    if table["version"] != TABLE_VERSION or (through and table["through"] < through):
        raise SystemExit("방문자 표의 버전이나 날짜가 원본을 지운 기록과 맞지 않는다: %s" % path)
    return table


def ledger_files(src, through=None):
    """읽을 파일을 날짜순으로. through까지는 방문자 표에 있으니 뺀다. 하나도 없으면 0건이 아니라 오류다."""
    src, folder = os.fspath(src), ledger_dir(src)
    before = os.path.join(folder, "before")

    def days(where):
        names = os.listdir(where) if os.path.isdir(where) else []
        found = sorted(m.group(1) for m in map(DAY_FILE.fullmatch, names) if m)
        return [os.path.join(where, d + ".jsonl") for d in found if not through or d > through]

    split = any(os.path.exists(os.path.join(before, f)) for f in ("whole.jsonl", "done.json"))
    files = (days(before) if split else []) + ([src] if os.path.exists(src) else []) + days(folder)
    if not files:
        raise FileNotFoundError("원장이 없다: %s" % src)
    return files


def ledger_lines(src, through=None):
    for path in ledger_files(src, through):
        with open(path, encoding="utf-8") as fh:
            yield from fh


def add_counts(a, b, sign=1):
    """숫자만 든 겹친 dict 둘을 칸마다 더한다. 원본을 지운 날의 몫(방문자 표의 totals)을 지금 센 값에 더할 때 쓴다."""
    out = dict(a)
    for k, v in b.items():
        if isinstance(v, dict):
            out[k] = add_counts(out.get(k, {}), v, sign)
        else:
            out[k] = out.get(k, 0) + sign * v
    return out


def judge(v, judged):
    v.judged = judged
    if judged == "bot" and v.bot is None:
        v.bot = "table"


def merge_table(people, table, until=None):
    """방문자 표를 방문자에 더한다. 원본 줄(rows)에는 넣지 않는다. 브랜드, 시각, 세션은 표에 없다."""
    for vid, row in table["visitors"].items():
        if vid in SYNTHETIC:
            continue
        days = {d for d in row.get("days", ()) if not until or d < until}
        if not days and (until or not row.get("dev")):
            # 판정만 남긴 방문자다. 원본에 줄이 남아 있을 때만 쓰고, 방문자를 새로 만들지 않는다.
            if row.get("judged") and vid in people:
                judge(people[vid], row["judged"])
            continue
        v = people.get(vid)
        if v is None:
            v = people[vid] = Visitor(vid)
        v.dev = v.dev or bool(row.get("dev"))
        judge(v, row.get("judged"))
        v.table_days = days
        v.table_clicks = {d: n for d, n in row.get("clicks", {}).items() if not until or d < until}
        v.days |= days or {row["last"]}


def load(src, until=None):
    """원장을 방문자 단위로 접는다. 이벤트 원문은 들고 있지 않는다.

    until(YYYY-MM-DD)을 주면 그날 앞(KST 날짜 기준)까지만 읽는다. 지난
    주의 스냅샷을 그 시점 원장으로 다시 만들 때 쓴다.

    원본을 지운 날은 방문자의 방문 날짜와 클릭 수만 방문자 표에서 온다.
    rows에는 원본이 있는 날의 줄만 있다.
    """
    table = visitor_table(src)
    people = {}
    rows = []  # (날짜, 방문자, 이벤트, props, 시각, 세션, 경로)
    with contextlib.closing(ledger_lines(src, table["through"])) as fh:
        for line in fh:
            line = line.strip()
            if not line:
                continue
            try:
                e = json.loads(line)
            except ValueError:
                continue
            if until and kst_day(e.get("ts")) >= until:
                continue
            # 미리보기는 원장에 남기되 실험 방문자와 이벤트 집계에는 포함하지 않는다.
            props = e.get("props")
            if (e.get("event") in {
                    "push_prompt_viewed", "push_prompt_enable_clicked", "push_prompt_closed",
                } and isinstance(props, dict) and props.get("source") == "preview"):
                continue
            vid = e.get("visitorId")
            if not vid or vid in SYNTHETIC:
                continue
            v = people.get(vid)
            if v is None:
                v = people[vid] = Visitor(vid)
            if e.get("dev") is True:
                v.dev = True
            if e.get("bot") and v.bot is None:
                v.bot = e["bot"]
            ts = e.get("ts") or ""
            if ts and (v.first_ts is None or ts < v.first_ts):
                v.first_ts = ts
            vp = e.get("viewport") or ""
            if "x" in vp:
                try:
                    w = int(vp.split("x")[0])
                    v.widths.add(w)
                    if e.get("sessionId"):
                        v.sess_widths[e["sessionId"]].add(w)
                except ValueError:
                    pass
            if e.get("device"):
                v.devices.add(e["device"])
            if e.get("referrer"):
                v.referrers.add(e["referrer"])
            if isinstance(e.get("visitCount"), int):
                v.visits = max(v.visits, e["visitCount"])
            if e.get("sessionId"):
                v.sessions.add(e["sessionId"])
            if e.get("variant") and v.variant is None:
                v.variant = e["variant"]
            if isinstance(e.get("dwellMs"), int):
                v.dwell += e["dwellMs"]
            day = kst_day(e.get("ts"))
            if e.get("ipHash"):
                v.ips.add((day, e["ipHash"]))
            v.days.add(day)
            v.events[e.get("event")] += 1
            rows.append((day, vid, e.get("event"), e.get("props") or {},
                         e.get("ts") or "", e.get("sessionId") or "",
                         e.get("path") or ""))
    merge_table(people, table, until)
    mark_crawler_bursts(people)
    mark_idle_reloaders(people)
    return people, rows


CACHE = os.path.join(os.path.dirname(os.path.abspath(__file__)), ".events", "events.jsonl")


def fetch(src):
    if src:
        return src
    # 캐시가 있으면 영영 다시 안 받던 탓에 2026-10-15 사본 하나로 주간
    # 스냅샷 6개(10-05~11-09)가 같은 값을 찍었다. 오래되면 새로 받는다.
    cache = os.path.dirname(CACHE)
    fresh = os.path.isdir(cache) and time.time() - os.path.getmtime(cache) < CACHE_MAX_AGE
    if not fresh:
        print("원장을 받아온다 (%s)" % REMOTE_HOST, file=sys.stderr)
        # 받다 끊기면 반쪽 사본이 캐시로 남지 않게 임시 폴더에 받고 바꾼다.
        tmp = cache + ".part"
        shutil.rmtree(tmp, ignore_errors=True)
        os.makedirs(tmp)
        where, name = os.path.split(REMOTE_PATH)
        # 나누기를 끝냈다는 표시가 있을 때만 옛 파일을 빼고 받는다. 표시 없이 빼면 나눈 파일을 읽지 않아 그만큼이 조용히 빠진다.
        remote = ("cd '%s' && tar -czf - $(test -e '%s/before/done.json' && echo --exclude=whole.jsonl)"
                  " $(ls -d '%s' '%s' visitor-table.json 2>/dev/null)"
                  % (where, ledger_dir(name), name, ledger_dir(name)))
        # 윈도에는 /dev/stdout이 없어 scp가 매번 실패했다(2026-12-03 예약 실행). 파일로 바로 받는다.
        packed = os.path.join(tmp, "ledger.tar.gz")
        with open(packed, "wb") as out:
            code = subprocess.call(
                ["ssh", "-i", REMOTE_KEY, "-o", "StrictHostKeyChecking=accept-new", REMOTE_HOST, remote],
                stdout=out)
        # tar의 1은 "담는 사이에 파일이 자랐다"이다. 서버가 계속 이어 쓰는 파일이라 정상이다.
        if code not in (0, 1):
            raise SystemExit("원장을 받지 못했다(종료 코드 %d)" % code)
        with tarfile.open(packed) as tar:
            tar.extractall(tmp, filter="data")
        os.remove(packed)
        if name != os.path.basename(CACHE):
            raise SystemExit("원장 이름이 events.jsonl이 아니다: %s" % name)
        ledger_files(os.path.join(tmp, name), visitor_table(os.path.join(tmp, name))["through"])
        drop_cache()
        os.replace(tmp, cache)
    return CACHE


def drop_cache():
    shutil.rmtree(os.path.dirname(CACHE), ignore_errors=True)


# ---- 통계 -------------------------------------------------------------

def ztest(c1, n1, c2, n2):
    """두 비율 차이의 z와 양측 p. 표본이 비면 (0, 1)."""
    if n1 == 0 or n2 == 0:
        return 0.0, 1.0
    p1, p2 = c1 / n1, c2 / n2
    p = (c1 + c2) / (n1 + n2)
    se = math.sqrt(p * (1 - p) * (1 / n1 + 1 / n2))
    if se == 0:
        return 0.0, 1.0
    z = (p2 - p1) / se
    return z, math.erfc(abs(z) / math.sqrt(2))


def wilson(c, n, z=1.96):
    """작은 표본에서도 안 무너지는 신뢰구간. 정규근사는 0%/100%에서 폭이 0이 된다."""
    if n == 0:
        return 0.0, 0.0
    p = c / n
    d = 1 + z * z / n
    centre = (p + z * z / (2 * n)) / d
    half = z * math.sqrt(p * (1 - p) / n + z * z / (4 * n * n)) / d
    return max(0.0, centre - half), min(1.0, centre + half)


def sample_size(baseline, lift, power=0.80, alpha=0.05):
    """갈래당 필요한 사람 수. lift는 상대 변화(0.15 = 15% 개선)."""
    p1 = baseline
    p2 = baseline * (1 + lift)
    if not 0 < p2 < 1:
        return None
    za, zb = 1.959964, 0.841621 if power == 0.80 else 1.281552
    pbar = (p1 + p2) / 2
    num = (za * math.sqrt(2 * pbar * (1 - pbar))
           + zb * math.sqrt(p1 * (1 - p1) + p2 * (1 - p2))) ** 2
    return math.ceil(num / (p2 - p1) ** 2)


# ---- 집단 나누기 ------------------------------------------------------

def bucket(v, by):
    """방문자를 어떤 이름의 집단에 넣을지. 빈 값이면 집계에서 뺀다."""
    if by == "variant":
        return v.variant
    if by == "returning":
        return "재방문" if v.returning else "신규"
    if by == "device":
        return "/".join(sorted(v.devices)) or None
    if by == "referrer":
        return "/".join(sorted(v.referrers)) or None
    if by == "width":
        return str(min(v.widths)) if v.widths else None
    if by.startswith("period:"):
        # 첫 방문 시점으로 가르는 코호트다. 같은 사람이 양쪽에 걸치지
        # 않으므로 "개편 뒤에 들어온 사람"과 "그 전부터 있던 사람"을
        # 비교한다 — 활동 시점으로 가르는 것과 답하는 질문이 다르다.
        cut = by.split(":", 1)[1]
        return "%s 전 유입" % cut if min(v.days) < cut else "%s 후 유입" % cut
    raise SystemExit("모르는 기준: %s" % by)


# 크롤러가 몰려온 흔적. 서버가 `bot` 이름을 적기 시작한 2026-08-29 이전
# 데이터에는 이름이 없어서, 남은 자국으로 되짚는 수밖에 없다.
#
# 자국은 뚜렷하다(2026-08-28 실측): 같은 뷰포트를 쓰는 방문자 31명이 10초
# 안에 처음 나타나 한 페이지씩 보고 사라졌다. 봇은 localStorage가 매번
# 비어 있어 요청마다 새 사람이 된다 — 사람은 이렇게 못 모인다.
#
# 사람을 봇으로 잘못 모는 쪽이 훨씬 나쁘므로(개발 트래픽 규칙이 안드로이드
# 폰 368명을 잡아먹었던 그 사고) 문턱을 넉넉히 둔다. 진짜 사람 여럿이
# 우연히 같은 초에 같은 폭으로 들어올 일은 이 규모에서 없다.
BURST_MIN = 8          # 이만큼 몰려야 본다
BURST_WINDOW_S = 120   # 이 시간 안에 처음 나타난 무리


def mark_crawler_bursts(people):
    """이름 없는 옛 봇을 되짚어 표시한다. 표시만 하고 지우지 않는다."""
    by_width = collections.defaultdict(list)
    for v in people.values():
        # 방문자 표에 있으면 처음 온 사람이 아니다. 원본의 첫 줄이 처음 나타난 때가 아니라서 여기서 빼지 않으면 사람이 봇이 된다.
        if v.bot or v.judged or v.table_days or not v.first_ts or len(v.widths) != 1:
            continue
        by_width[next(iter(v.widths))].append(v)

    for _w, group in by_width.items():
        group.sort(key=lambda v: v.first_ts)
        i = 0
        while i < len(group):
            j = i
            while j + 1 < len(group) and _gap(group[i].first_ts, group[j + 1].first_ts) <= BURST_WINDOW_S:
                j += 1
            if j - i + 1 >= BURST_MIN:
                for v in group[i:j + 1]:
                    v.bot = "burst"
            i = j + 1


# 화면을 열기만 하고 아무것도 안 누르는 방문자 중, 사람의 빈도를 넘는 쪽.
# 2026-10-11 ~ 10-12에 v_fa46ff74d778e5ba가 이틀 동안 세션 145개를 냈다. 이벤트는
# 진입, 이탈, 노출뿐이고 ipHash가 7개였다. 봇이라고 밝히지 않아 위 두 판정을
# 모두 빠져나갔고, 메인 화면 A/B에서 기존 안의 방문자당 세션을 1.94 대비 2.41로
# 부풀렸다(docs/metrics/HOME-AB-20261014.md). 새 할인을 "보기만 하고" 가는 사람은
# 실제로 있다(14일에 25번 온 사람). 그래서 하루 평균 세션과 총 세션 둘 다 높을 때만 잡는다.
IDLE_ACTIONLESS = {"page_view", "page_exit", "brand_impression", "banner_impression",
                   "survey_impression", "push_prompt_viewed", "push_prompt_closed",
                   "push_notification_displayed", "first_guide"}
IDLE_MIN_SESSIONS = 40
IDLE_MIN_SESSIONS_PER_DAY = 20


def mark_idle_reloaders(people):
    """동작 없이 하루 20세션 넘게 여는 방문자를 봇으로 표시한다. 지우지 않는다(--include-bots)."""
    for v in people.values():
        if v.bot or v.judged or len(v.sessions) < IDLE_MIN_SESSIONS:
            continue
        if v.table_clicks or any(n for e, n in v.events.items() if e not in IDLE_ACTIONLESS):
            continue
        if len(v.sessions) / max(1, len(v.days)) >= IDLE_MIN_SESSIONS_PER_DAY:
            v.bot = "idle-reload"


def _gap(a, b):
    try:
        return abs((datetime.datetime.fromisoformat(b)
                    - datetime.datetime.fromisoformat(a)).total_seconds())
    except ValueError:
        return float("inf")


DEV_REASONS = ("dev", "resize")


def excluded(v):
    """사람으로 세지 않는 사유. 사람이면 None.

    모든 집계(experiments, active_users, snapshot, insight_behavior)가 이 함수
    하나로 뺀다. 2026-12 전에는 active_users가 dev·bot만 빼고 snapshot은 창 조절까지
    빼서 같은 날 방문자가 약 10% 달랐다.

        dev     서버가 적은 ?dev=1 표시
        resize  한 세션에서 창 폭을 바꿔 가며 본 데스크톱(looks_developer)
        그 외   서버가 적은 크롤러 이름, 소급 판정 burst, idle-reload
    """
    if v.dev:
        return "dev"
    if v.looks_developer():
        return "resize"
    return v.bot or None


def keep(v, args):
    # 봇은 기본으로 뺀다. 지우지 않고 표시만 해 두므로
    # --include-bots로 다시 볼 수 있다 — 판정을 되돌릴 수 있어야 한다.
    # 기본 플래그에서는 excluded(v)와 같다. 개발과 봇을 따로 되살릴 수 있게 둘을 나눠 본다.
    if v.looks_developer() and not args.include_dev:
        return False
    if v.bot and not args.include_bots:
        return False
    if args.only == "returning" and not v.returning:
        return False
    if args.only == "new" and v.returning:
        return False
    if args.since and max(v.days) < args.since:
        return False
    if args.until and min(v.days) > args.until:
        return False
    return True


def population(people, args):
    return [v for v in people.values() if keep(v, args)]


def _split(text):
    """쉼표로 나눈 이름들. 앞뒤 공백과 빈 조각은 버린다."""
    return tuple(g.strip() for g in text.split(",") if g.strip())


def goals(args):
    """전환으로 볼 이벤트들. 쉼표로 여럿 받는다 — 합집합이다."""
    return _split(args.goal)


# ---- 명령 -------------------------------------------------------------

def cmd_audit(people, rows, args):
    reasons = collections.Counter()
    for v in people.values():
        reasons[v.looks_developer() and v.looks_developer().split("(")[0] or "사람"] += 1
    print("전체 방문자 %d명" % len(people))
    for r, n in reasons.most_common():
        print("  %-10s %5d" % (r, n))
    print()
    bots = collections.Counter(v.bot for v in people.values() if v.bot)
    if bots:
        print()
        print("크롤러 %d명 (위 수에 포함, 집계에서는 기본으로 뺀다 — --include-bots)"
              % sum(bots.values()))
        for name, n in bots.most_common():
            # burst는 서버가 bot 이름을 적기 전(2026-08-29 이전) 데이터를
            # 몰려온 흔적으로 되짚은 것이다. 그 뒤로는 이름이 찍힌다.
            label = name + (" (소급 판정)" if name == "burst" else "")
            print("  %-16s %5d" % (label, n))
    print()
    print("옛 규칙(desktop & 폭<400)이 걸렀을 사람 중 지금 사람으로 보는 수:")
    n = sum(1 for v in people.values()
            if "desktop" in v.devices and v.widths and min(v.widths) < 400
            and not v.looks_developer())
    print("  %d명 — 이들이 안드로이드 폰 사용자다" % n)
    print()
    blind_spots(people)


def blind_spots(people):
    """지금 규칙이 놓칠 수 있는 사람을 보여만 준다. 빼지는 않는다.

    지금 규칙은 "한 세션 안에서 폭이 여러 개이고 최대가 800px 이상"이다.
    그래서 **창을 한 번도 안 바꾼 개발자를 못 잡는다.** 구멍이 있다는
    사실 자체를 안 보이게 두면 "걸렀다"가 검증 불가능한 주장이 된다.

    그런데 자동으로 빼지는 않는다. 아래 둘 다 추정이고, 추정으로 사람을
    걷어내다 106명을 잃은 것이 바로 dev_suspect 사고였다(§4.3). 게다가
    실측 효과가 작다 — 부피 이상치를 빼면 전환율이 1.3%p 내려가고
    ipHash로 이어 붙인 쪽은 0.03%p 움직인다. 지표를 뒤집을 크기가 아니다.

    빼야 한다고 판단되면 그때 사람이 결정한다. 여기서는 세어서 보여준다.
    """
    devs = {v.id for v in people.values() if v.looks_developer()}
    explicit = {v.id for v in people.values() if v.dev}
    bots = {v.id for v in people.values() if v.bot}

    # ① 명시 개발자와 같은 날 같은 망을 쓴 사람. ipHash는 날짜별 솔트라
    #    하루 안에서만 이어진다 — "같은 기기"가 아니라 "같은 날 같은 망"
    #    까지만 말할 수 있다. 공용 와이파이면 애먼 사람이 걸린다.
    dev_ips = set()
    for vid in explicit:
        dev_ips |= people[vid].ips
    linked = {v.id for v in people.values()
              if v.id not in devs and v.id not in bots and (v.ips & dev_ips)}

    # ② 개발자만큼 무겁게 쓰는데 개발자로 안 잡힌 사람. 진짜 헤비 유저일
    #    수도 있어서 이름을 "개발자"라고 안 붙인다.
    heavy = {v.id for v in people.values()
             if v.id not in devs and v.id not in bots
             and len(v.sessions) >= 5 and sum(v.events.values()) >= 100}

    print("지금 규칙이 못 잡는 자리 (참고용 — 집계에서 빼지 않는다):")
    print("  명시 개발자와 같은 날 같은 ipHash   %4d명" % len(linked))
    print("  세션 5회+ 이면서 이벤트 100건+      %4d명" % len(heavy))
    print("  둘 다 해당                        %4d명" % len(linked & heavy))
    print("  창을 한 번도 안 바꾼 개발자는 규칙상 안 잡힌다.")


def cmd_daily(people, rows, args):
    gs = goals(args)
    per = collections.defaultdict(lambda: [set(), set()])
    for day, vid, ev, _p, _ts, _sid, _path in rows:
        v = people[vid]
        if not keep(v, args):
            continue
        per[day][0].add(vid)
        if ev in gs:
            per[day][1].add(vid)
    print("날짜         방문자   전환   전환율")
    for day in sorted(per):
        seen, conv = per[day]
        print("%s  %6d  %5d   %5.1f%%"
              % (day, len(seen), len(conv), len(conv) / len(seen) * 100))


def median(values):
    """가운데 값. 헤비 유저 한 명에 안 흔들린다."""
    if not values:
        return 0
    ordered = sorted(values)
    mid = len(ordered) // 2
    if len(ordered) % 2:
        return ordered[mid]
    return (ordered[mid - 1] + ordered[mid]) / 2


def table(groups, goal_name):
    """집단별 전환율 표와, 가장 큰 두 집단의 z검정.

    groups는 {이름: (사람 수, 전환한 사람 수, [전환자별 횟수])}.

    전환율만 내면 왜곡은 안 생기지만 왜곡이 있었는지를 눈치챌 단서가
    없다. 애초에 "b가 두 배 낫다"는 오독을 잡아낸 것이 중앙값과 최다
    한 명이었다(2026-08-24: b의 클릭 115회 중 43회가 한 사람).
    """
    print("집단                방문자   전환    전환율   95%% 구간      중앙  최다1명   (%s)"
          % goal_name)
    order = sorted(groups.items(), key=lambda kv: -kv[1][0])
    for name, (n, c, counts) in order:
        lo, hi = wilson(c, n)
        print("  %-16s %6d %6d   %5.1f%%   %4.1f~%4.1f%%  %5g %7d"
              % (name, n, c, c / n * 100 if n else 0, lo * 100, hi * 100,
                 median(counts), max(counts) if counts else 0))
        # 한 사람이 그 집단 전체 행동의 상당 부분을 차지하면 짚어 준다.
        total = sum(counts)
        if counts and max(counts) >= max(3, total * 0.25):
            print("       ! 최다 1명이 이 집단 %s %d회 중 %d회 (%.0f%%)"
                  % (goal_name, total, max(counts), max(counts) / total * 100))
    if len(order) >= 2:
        (n1, (a_n, a_c, _a)), (n2, (b_n, b_c, _b)) = order[0], order[1]
        z, p = ztest(a_c, a_n, b_c, b_n)
        verdict = "유의" if p < 0.05 else "판정 불가"
        print("\n  %s vs %s:  z=%.2f  p=%.4f  %s" % (n1, n2, z, p, verdict))
        if p >= 0.05:
            base = a_c / a_n if a_n else 0
            need = sample_size(base, 0.15) if base else None
            if need:
                print("  상대 15%% 차이를 잡으려면 갈래당 %d명 필요 (현재 %d/%d)"
                      % (need, a_n, b_n))


def cmd_compare(people, rows, args):
    # [사람 수, 전환한 사람 수, 전환자별 횟수]
    #
    # 전환은 사람 단위로 센다 — 한 사람이 43번 눌러도 1이다. 이상치를
    # 골라 빼는 대신 배제가 필요 없는 단위로 세면, 누구를 이상치로 볼지
    # 정하는 판단(그 자체로 편향이다)을 안 해도 된다.
    #
    # 횟수는 버리지 않고 따로 들고 있다가 분포 진단으로 낸다.
    gs = goals(args)
    groups = collections.defaultdict(lambda: [0, 0, []])
    for v in population(people, args):
        name = bucket(v, args.by)
        if name is None:
            continue
        groups[name][0] += 1
        hits = sum(v.events[g] for g in gs)
        if hits:
            groups[name][1] += 1
            groups[name][2].append(hits)
    if not groups:
        raise SystemExit("해당하는 방문자가 없다")
    table(dict(groups), args.goal)


def cmd_segments(people, rows, args):
    for by in ("returning", "variant", "device", "referrer"):
        print("== %s ==" % by)
        try:
            cmd_compare(people, rows, argparse.Namespace(**{**vars(args), "by": by}))
        except SystemExit as e:
            print("  %s" % e)
        print()


def cmd_events(people, rows, args):
    pop = {v.id for v in population(people, args)}
    reach = collections.Counter()
    total = collections.Counter()
    for v in people.values():
        if v.id not in pop:
            continue
        for ev, n in v.events.items():
            reach[ev] += 1
            total[ev] += n
    print("이벤트                   도달 인원  전체 건수  1인당")
    for ev, n in reach.most_common():
        print("  %-22s %6d %9d  %5.2f" % (ev, n, total[ev], total[ev] / n))
    print("\n모수 %d명" % len(pop))


def sequences(rows, pop, scope):
    """(사람 또는 세션)마다 시각순 이벤트 목록. 연속 중복은 접는다."""
    bucket = collections.defaultdict(list)
    for _day, vid, ev, _props, ts, sid, _path in rows:
        if vid not in pop:
            continue
        bucket[vid if scope == "visitor" else (vid, sid)].append((ts, ev))
    out = {}
    for key, items in bucket.items():
        seq = []
        for _ts, ev in sorted(items):
            if not seq or seq[-1] != ev:
                seq.append(ev)
        out[key] = seq
    return out


def cmd_funnel(people, rows, args):
    """단계를 시각순으로 밟은 사람만 다음 단계로 넘긴다.

    순서를 안 보면 흐름이 아니라 교집합이 된다 — 링크를 먼저 누르고
    나중에 분류를 바꾼 사람까지 통과했다. 실측에서 마지막 단계가
    139명(순서 무시) 대 81명(시각순) 대 44명(같은 세션)으로 갈렸다.

    기본 범위가 세션인 이유: 몇 주에 걸친 행동을 한 흐름으로 묶으면
    이어서 한 일이 아닌 것을 이어진 것으로 센다.
    """
    steps = args.steps.split(",")
    pop = {v.id for v in population(people, args)}
    if not pop:
        raise SystemExit("해당하는 방문자가 없다")
    seqs = sequences(rows, pop, args.scope)
    base = len(seqs)
    unit = "방문자" if args.scope == "visitor" else "세션"

    alive = list(seqs.values())
    print("단계                     도달     전체 대비  직전 대비   (모수 %d %s)"
          % (base, unit))
    prev = base
    for i, step in enumerate(steps):
        kept = []
        for seq in alive:
            # 앞 단계를 밟은 지점 뒤에서만 다음 단계를 찾는다.
            at = -1
            ok = True
            for st in steps[:i + 1]:
                nxt = next((j for j in range(at + 1, len(seq)) if seq[j] == st), None)
                if nxt is None:
                    ok = False
                    break
                at = nxt
            if ok:
                kept.append(seq)
        alive = kept
        n = len(alive)
        print("  %-22s %6d   %6.1f%%   %6.1f%%"
              % (step, n, n / base * 100, n / prev * 100 if prev else 0))
        prev = n


def cmd_paths(people, rows, args):
    """가정한 흐름 대신 실제로 밟은 순서를 센다.

    퍼널은 단계를 미리 정해야 하는데, 그 단계가 실제 경로가 아니면
    "여기서 78% 이탈"처럼 없는 이탈이 만들어진다. 실측에서 전환한
    세션 대부분은 첫 동작이 곧바로 링크였고, 펼침(brand_expand)은
    링크 앞보다 뒤에 오는 경우가 더 많았다 — 전 단계가 아니라 사후
    확인 행동이었다.
    """
    gs = goals(args)
    pop = {v.id for v in population(people, args)}
    seqs = sequences(rows, pop, args.scope)
    skip = set(args.ignore.split(",")) if args.ignore else set()
    paths = collections.Counter()
    conv = collections.Counter()
    for seq in seqs.values():
        # 뺄 이벤트를 걷고 나서 다시 접는다. 먼저 접으면 사이에 끼어
        # 있던 page_exit이 빠지면서 같은 동작이 둘로 남는다.
        trimmed = []
        for e in seq:
            if e in skip or (trimmed and trimmed[-1] == e):
                continue
            trimmed.append(e)
        key = " > ".join(trimmed[:args.depth]) if trimmed else "(아무것도 안 함)"
        paths[key] += 1
        if any(g in trimmed for g in gs):
            conv[key] += 1
    unit = "방문자" if args.scope == "visitor" else "세션"
    total = len(seqs)
    print("첫 %d동작 (연속 중복 접음, %s %d개)" % (args.depth, unit, total))
    print("경로                                       수   비중   그중 전환")
    for key, n in paths.most_common(args.limit):
        print("  %-40s %5d %5.1f%%  %5d" % (key[:40], n, n / total * 100, conv[key]))


def cmd_features(people, rows, args):
    """기능별 사용량. 무엇이 쓰이고 무엇이 죽었는지 한 장으로 본다.

    침투율만 보면 죽은 기능을 못 잡는다 — 한 달 누적이라 예전에 잘
    쓰이던 것도 높게 남는다. 최근 7일을 나란히 두면 갈린다.
    """
    pop = {v.id for v in population(people, args)}
    days = sorted({d for d, vid, *_ in rows if vid in pop})
    if not days:
        raise SystemExit("해당하는 방문자가 없다")
    recent_days = set(days[-args.window:])

    seen = collections.defaultdict(set)
    count = collections.Counter()
    recent = collections.defaultdict(set)
    first, last = {}, {}
    recent_pop = set()
    for day, vid, ev, _props, _ts, _sid, _path in rows:
        if vid not in pop:
            continue
        seen[ev].add(vid)
        count[ev] += 1
        first.setdefault(ev, day)
        last[ev] = max(last.get(ev, ""), day)
        if day in recent_days:
            recent[ev].add(vid)
            recent_pop.add(vid)

    gs = goals(args)
    goal_users = set().union(*(seen[g] for g in gs))
    n = len(pop)
    print("모수 %d명 · 최근 %d일 %d명 (%s~%s)"
          % (n, args.window, len(recent_pop), days[-args.window], days[-1]))
    print()
    print("기능(이벤트)             건수  사용자  침투율  최근%2d일  수명"
          % args.window)
    for ev, c in count.most_common():
        if ev in ("page_view", "page_exit"):
            continue
        users = seen[ev]
        now = len(recent[ev]) / len(recent_pop) * 100 if recent_pop else 0
        print("  %-22s %6d %6d %6.1f%% %7.1f%%  %s~%s"
              % (ev, c, len(users), len(users) / n * 100, now,
                 first[ev][5:], last[ev][5:]))

    # 전환율 대비는 따로 낸다. 같은 표에 두면 인과로 읽힌다.
    print()
    print("기능을 쓴 사람의 전환율 — %s" % args.goal)
    print("**이건 인과가 아니다.** 무엇이든 조작하는 사람이 링크도 누른다.")
    print("기능                     쓴 사람  안 쓴 사람   차이")
    for ev, _c in count.most_common():
        if ev in ("page_view", "page_exit") or ev in gs:
            continue
        users = seen[ev]
        others = pop - users
        if not users or not others:
            continue
        a = len(users & goal_users) / len(users) * 100
        b = len(others & goal_users) / len(others) * 100
        print("  %-22s %6.1f%%  %8.1f%%  %+6.1f%%p" % (ev, a, b, a - b))


def cmd_top(people, rows, args):
    pop = {v.id for v in population(people, args)}
    events = set(_split(args.event))   # 쉼표로 여럿이면 합집합. 한 사람이 같은 값을 두 이벤트에서 내도 한 번 센다
    seen = collections.defaultdict(set)
    for _, vid, ev, props, _ts, _sid, _path in rows:
        if ev not in events or vid not in pop:
            continue
        val = props.get(args.prop)
        if val:
            seen[val].add(vid)
    print("%s의 %s별 도달 인원" % (args.event, args.prop))
    if not seen:
        print("해당 이벤트에 %s 값이 있는 사람이 없다" % args.prop)
    for val, who in sorted(seen.items(), key=lambda kv: -len(kv[1]))[:args.limit]:
        print("  %-24s %5d" % (val, len(who)))


def cmd_power(people, rows, args):
    print("기준 전환율 %.1f%%, 상대 개선 목표별 갈래당 필요 인원 (검정력 80%%)"
          % (args.baseline * 100))
    for lift in (0.05, 0.10, 0.15, 0.20, 0.30, 0.50):
        n = sample_size(args.baseline, lift)
        print("  +%4.0f%%  →  %s명" % (lift * 100, "{:,}".format(n) if n else "불가"))


def cmd_entry(people, rows, args):
    """어느 주소로 들어와서 무엇을 했나.

    브랜드 페이지(/brand/이름)를 앱 안으로 들인 뒤에 필요해진 명령이다.
    그전에는 경로가 "/" 하나뿐이라 볼 것이 없었다.

    새 이벤트를 만들지 않았다. 원장은 모든 이벤트에 path를 이미 싣고
    있고 sessionId가 sessionStorage라 페이지를 옮겨도 이어진다 — 들어온
    자리와 나간 자리가 같은 세션 안에 남는다. 계측을 늘리는 것보다
    이미 있는 값을 읽는 편이 싸고, 늘린 계측은 계약 검사와 서버
    화이트리스트를 같이 고쳐야 한다.

    보는 법:
      - "그 자리 전환"이 낮은데 세션이 많으면, 그 주소로 들어온 사람이
        앱으로 못 나가고 있다는 뜻이다.
      - "홈으로 이어감"은 브랜드 페이지가 막다른 곳이 아닌지를 본다.
        검색으로 들어온 사람이 전체 목록까지 갔다는 신호다.
    """
    gs = goals(args)
    pop = {v.id for v in population(people, args)}

    # 세션마다: 처음 밟은 경로, 거쳐 간 경로들, 목표 달성 여부.
    first, seen, hit = {}, collections.defaultdict(set), set()
    for _day, vid, ev, _props, ts, sid, path in rows:
        if vid not in pop:
            continue
        key = (vid, sid)
        p = path or "(없음)"
        if key not in first or ts < first[key][0]:
            first[key] = (ts, p)
        seen[key].add(p)
        if ev in gs:
            hit.add(key)

    def bucket(p):
        # 브랜드가 108개라 주소를 그대로 세면 표가 아니라 목록이 된다.
        return "/brand/*" if p.startswith("/brand/") else p

    stat = collections.defaultdict(lambda: [0, 0, 0])
    for key, (_ts, p) in first.items():
        b = stat[bucket(p)]
        b[0] += 1
        if key in hit:
            b[1] += 1
        # 브랜드 페이지로 들어와 홈까지 간 세션. 탈출구가 쓰이는지 본다.
        if p.startswith("/brand/") and "/" in seen[key]:
            b[2] += 1

    total = len(first)
    if total == 0:
        print("세션이 없다")
        return
    print("들어온 자리   세션    비중   그 자리 전환   홈으로 이어감")
    for b, (n, conv, home) in sorted(stat.items(), key=lambda kv: -kv[1][0]):
        home_txt = "%5d" % home if b == "/brand/*" else "    -"
        print("  %-12s %5d %5.1f%%  %5d %5.1f%%   %s"
              % (b[:12], n, n / total * 100, conv, conv / n * 100, home_txt))

    # 브랜드별로도 본다 — 어느 브랜드가 검색에서 걸리는지가 다음 판단의
    # 근거다. 상위만 찍는다.
    per = collections.Counter()
    for _key, (_ts, p) in first.items():
        if p.startswith("/brand/"):
            per[unquote(p[len("/brand/"):])] += 1
    if per:
        print()
        print("브랜드 페이지로 들어온 세션 상위")
        for name, n in per.most_common(args.limit):
            print("  %-24s %4d" % (name[:24], n))


COMMANDS = {
    "audit": cmd_audit, "daily": cmd_daily, "compare": cmd_compare,
    "segments": cmd_segments, "events": cmd_events, "funnel": cmd_funnel,
    "top": cmd_top, "power": cmd_power, "paths": cmd_paths,
    "features": cmd_features, "entry": cmd_entry,
}


def main(argv=None):
    p = argparse.ArgumentParser(description=__doc__,
                                formatter_class=argparse.RawDescriptionHelpFormatter)
    p.add_argument("command", choices=sorted(COMMANDS))
    p.add_argument("--src", help="원장 파일. 없으면 서버에서 받는다")
    p.add_argument("--by", default="variant", help="compare 기준: variant|returning|device|referrer|width|period:YYYY-MM-DD")
    p.add_argument("--goal", default=GOAL, help="전환으로 볼 이벤트")
    p.add_argument("--only", choices=("returning", "new"), help="이 무리만")
    p.add_argument("--since", help="이 날 이후에도 온 사람만")
    p.add_argument("--until", help="이 날 이전에 처음 온 사람만")
    p.add_argument("--include-dev", action="store_true", help="개발 트래픽도 센다")
    p.add_argument("--include-bots", action="store_true", help="크롤러도 센다")
    p.add_argument("--steps", default="page_view,brand_expand,offer_link_click")
    p.add_argument("--scope", choices=("session", "visitor"), default="session",
                   help="흐름을 어디까지 한 덩어리로 볼지. 기본은 세션")
    p.add_argument("--depth", type=int, default=3, help="paths: 앞에서 몇 동작까지")
    p.add_argument("--ignore", default="page_view,page_exit,banner_impression",
                   help="paths: 경로에서 뺄 이벤트")
    p.add_argument("--event", default=GOAL)
    p.add_argument("--prop", default="brand")
    p.add_argument("--limit", type=int, default=15)
    p.add_argument("--window", type=int, default=7, help="features: 최근 며칠을 현재로 볼지")
    p.add_argument("--baseline", type=float, default=0.34)
    p.add_argument("--lift", type=float, default=0.15)
    # 윈도우 콘솔은 기본이 cp949라 한글 출력에서 죽는다. parse_args보다
    # 먼저 해야 한다 — 도움말도 한글이라 --help가 그대로 죽었다.
    if hasattr(sys.stdout, "reconfigure"):
        sys.stdout.reconfigure(encoding="utf-8", errors="replace")

    args = p.parse_args(argv)

    if args.command == "power":   # 원장이 필요 없다
        return cmd_power({}, [], args)
    people, rows = load(fetch(args.src))
    COMMANDS[args.command](people, rows, args)


def _top_output(event):
    """cmd_top을 다른 사람이 낸 두 이벤트 행에 돌려 {값: 인원}으로 돌려준다."""
    import contextlib
    import io
    people = {"p1": Visitor("p1"), "p2": Visitor("p2")}
    for v in people.values():
        v.days = {"d"}
    rows = [("d", "p1", "offer_link_click", {"brand": "A"}, "1", "s", "/"),
            ("d", "p2", "banner_click", {"brand": "B"}, "1", "s", "/")]
    args = argparse.Namespace(event=event, prop="brand", limit=10, include_dev=False,
                              include_bots=False, only=None, since=None, until=None)
    buf = io.StringIO()
    with contextlib.redirect_stdout(buf):
        cmd_top(people, rows, args)
    got = {}
    for line in buf.getvalue().splitlines()[1:]:
        parts = line.split()
        if len(parts) == 2 and parts[1].isdigit():
            got[parts[0]] = int(parts[1])
    return got


def selftest():
    """계산이 틀리면 여기서 걸린다."""
    z, p = ztest(200, 575, 57, 316)
    assert abs(z + 5.28) < 0.05 and p < 1e-6, (z, p)
    z, p = ztest(50, 200, 52, 200)
    assert p > 0.5, p
    assert median([1, 1, 43]) == 1, "헤비 유저가 중앙값을 못 움직인다"
    assert median([2, 4]) == 3
    assert median([]) == 0

    lo, hi = wilson(0, 30)
    assert lo == 0 and 0.05 < hi < 0.2, (lo, hi)
    assert 1300 < sample_size(0.34, 0.15) < 1500, sample_size(0.34, 0.15)
    assert sample_size(0.185, 0.15) > sample_size(0.34, 0.15)

    # 전환은 이벤트 하나가 아니다 — 배너로 나간 사람도 전환이다.
    ns = argparse.Namespace(goal=GOAL)
    assert goals(ns) == ("offer_link_click", "banner_click"), goals(ns)
    assert goals(argparse.Namespace(goal="a, b ,")) == ("a", "b")

    # top은 쉼표로 나눈 이벤트를 합집합으로 센다. 예전에는 늘 빈 표였다.
    assert _top_output(GOAL) == {"A": 1, "B": 1}, _top_output(GOAL)

    v = Visitor("x")
    v.sess_widths = {"s1": {390}, "s2": {1280}}
    assert v.looks_developer() is None        # 두 세션 서로 다른 폭은 사람
    v.sess_widths = {"s1": {390, 1280}}
    v.devices = {"desktop"}
    assert v.looks_developer()                # 한 세션 안 폭 변경 데스크톱
    v.devices = {"mobile"}
    v.sess_widths = {"s1": {390, 844}}
    assert v.looks_developer() is None        # 모바일 회전은 사람

    # 열기만 하는 방문자: 하루 72세션이면 봇, 14일에 25세션이면 사람, 한 번이라도 누르면 사람
    idle, glancer, clicker = Visitor("i"), Visitor("g"), Visitor("c")
    idle.sessions, idle.days = {str(i) for i in range(145)}, {"10-11", "10-12"}
    idle.events = collections.Counter(page_view=141, page_exit=156, banner_impression=148)
    glancer.sessions, glancer.days = {str(i) for i in range(25)}, {str(d) for d in range(14)}
    glancer.events = collections.Counter(page_view=25)
    clicker.sessions, clicker.days = set(idle.sessions), set(idle.days)
    clicker.events = collections.Counter(page_view=141, offer_link_click=1)
    mark_idle_reloaders({"i": idle, "g": glancer, "c": clicker})
    assert idle.bot == "idle-reload" and glancer.bot is None and clicker.bot is None

    # 퍼널은 순서를 지켜야 한다. 링크를 먼저 누른 사람은 통과하면 안 된다.
    rows = [
        ("d", "정순", "brand_expand", {}, "1", "s", "/"),
        ("d", "정순", "offer_link_click", {}, "2", "s", "/"),
        ("d", "역순", "offer_link_click", {}, "1", "s", "/"),
        ("d", "역순", "brand_expand", {}, "2", "s", "/"),
    ]
    seqs = sequences(rows, {"정순", "역순"}, "session")
    assert seqs[("정순", "s")] == ["brand_expand", "offer_link_click"]
    assert seqs[("역순", "s")] == ["offer_link_click", "brand_expand"]

    # 사이에 낀 이벤트를 걷어내도 같은 동작이 둘로 남지 않는다.
    rows2 = [("d", "v", e, {}, str(i), "s", "/") for i, e in enumerate(
        ["offer_link_click", "page_exit", "offer_link_click"])]
    seq = sequences(rows2, {"v"}, "session")[("v", "s")]
    trimmed = []
    for e in seq:
        if e == "page_exit" or (trimmed and trimmed[-1] == e):
            continue
        trimmed.append(e)
    assert trimmed == ["offer_link_click"], trimmed
    print("ok")


if __name__ == "__main__":
    if "--selftest" in sys.argv:
        selftest()
    else:
        main()
