"""활성 사용자 집계 규칙. dev·bot 제외와 기간 창이 맞는지."""
import collections
import datetime

import active_users as au
import experiments as ex


def FakeVisitor(dev=False, bot=None, widths=()):
    v = ex.Visitor("x")
    v.dev, v.bot, v.widths = dev, bot, set(widths)
    # 창 조절 판정은 #511부터 세션별 폭을 본다. 한 세션에서 본 폭으로 채운다. devices는 비워 둔다.
    if widths:
        v.sess_widths["s"] = set(widths)
    return v


def test_widths_seen_in_different_sessions_are_not_a_resize():
    """#511: 모니터 두 대, 다른 날, 폰 회전은 사람이다. 폭 800과 1440을 다른 세션에서 봤으면 제외하지 않는다."""
    v = FakeVisitor()
    v.sess_widths["s1"] = {800}
    v.sess_widths["s2"] = {1440}
    assert ex.excluded(v) is None


def test_every_exclusion_reason_drops_the_visitor():
    """dev 표시, 창 조절, 서버 봇, 소급 봇 모두 ex.excluded 하나로 빠진다."""
    people = {"a": FakeVisitor(widths=[390]), "dev": FakeVisitor(dev=True),
              "resize": FakeVisitor(widths=[800, 1440]), "bot": FakeVisitor(bot="bingbot"),
              "burst": FakeVisitor(bot="burst"), "idle": FakeVisitor(bot="idle-reload")}
    assert {k: ex.excluded(v) for k, v in people.items()} == {
        "a": None, "dev": "dev", "resize": "resize", "bot": "bingbot",
        "burst": "burst", "idle": "idle-reload"}
    rows = [("2026-12-02", k, "page_view", {}, "", "", "") for k in people]
    visited, _ = au.buckets(rows, people)
    assert visited["2026-12-02"] == {"a"}


def test_visits_and_clicks_are_counted_separately():
    """방문과 활성은 다른 숫자다 — 화면만 보고 나간 사람은 아직 아무 일도 안 했다."""
    people = {"a": FakeVisitor(), "b": FakeVisitor(),
              "dev": FakeVisitor(dev=True), "bot": FakeVisitor(bot="crawler")}
    rows = [
        ("2026-09-20", "a", "page_view", {}, "", "", ""),
        ("2026-09-20", "a", "offer_link_click", {}, "", "", ""),
        ("2026-09-20", "b", "page_view", {}, "", "", ""),
        ("2026-09-20", "dev", "offer_link_click", {}, "", "", ""),
        ("2026-09-20", "bot", "page_view", {}, "", "", ""),
    ]
    visited, active = au.buckets(rows, people)
    assert visited["2026-09-20"] == {"a", "b"}          # dev·bot은 빠진다
    assert active["2026-09-20"] == {"a"}


def test_a_window_counts_each_person_once():
    """WAU는 7일 동안의 **고유** 사람 수다. 매일 온 사람을 일곱 번 세면 안 된다."""
    visited = collections.defaultdict(set)
    for i in range(7):
        visited[(datetime.date(2026, 9, 20) - datetime.timedelta(days=i)).isoformat()] = {"a"}
    visited["2026-09-20"] = {"a", "b"}
    assert au.window(visited, datetime.date(2026, 9, 20), 7) == 2
    assert au.window(visited, datetime.date(2026, 9, 20), 1) == 2
    assert au.window(visited, datetime.date(2026, 9, 19), 1) == 1


def test_the_table_ends_on_the_last_day_with_data():
    people = {"a": FakeVisitor()}
    rows = [("2026-09-20", "a", "banner_click", {}, "", "", "")]
    visited, active = au.buckets(rows, people)
    got = au.table(visited, active, 3)
    assert [r["date"] for r in got] == ["2026-09-18", "2026-09-19", "2026-09-20"]
    assert got[-1]["dau_active"] == 1 and got[-1]["wau_active"] == 1
