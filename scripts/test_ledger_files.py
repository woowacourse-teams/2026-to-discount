"""하루 한 파일로 나눈 원장과 방문자 표를 한 파일일 때와 같게 읽는지(ADR-011)."""
import json

import pytest

import active_users as au
import experiments as ex
import insight_behavior as ib
import snapshot as sn


def line(day, vid, event="page_view", hour=10, **extra):
    return {"ts": "%sT%02d:00:00+09:00" % (day, hour), "event": event, "visitorId": vid,
            "sessionId": "s_%s_%s" % (vid, day), "viewport": "390x844", "device": "mobile", **extra}


DAYS = {
    "2026-09-01": [line("2026-09-01", "a"), line("2026-09-01", "a", "offer_link_click", props={"brand": "bhc", "platform": "baemin"}),
                   line("2026-09-01", "b"), line("2026-09-01", "d", dev=True)],
    "2026-09-09": [line("2026-09-09", "a"), line("2026-09-09", "c", "banner_click", props={"brand": "bhc", "platform": "baemin"})],
    "2026-12-01": [line("2026-12-01", "a", "offer_link_click", props={"brand": "bhc", "platform": "baemin"}), line("2026-12-01", "d")],
    "2026-12-02": [line("2026-12-02", "b", "offer_link_click", props={"brand": "BBQ", "platform": "own"})],
}
OLD = ("2026-09-01", "2026-09-09")


def put(path, days):
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text("".join(json.dumps(e) + "\n" for d in days for e in DAYS[d]), encoding="utf-8")


def numbers(src):
    people, rows = ex.load(src)
    report = ib.build(people, rows, totals=ex.visitor_table(src)["totals"].get("behavior"))
    report.pop("generatedAt")
    visited, active = au.buckets(rows, people)
    return report, au.table(visited, active, 95), sn.sec_retention(people, rows, sn.base_args()), \
        sn.sec_retention_windows(people, rows, sn.base_args())


@pytest.fixture
def one(tmp_path):
    src = tmp_path / "one" / "events.jsonl"
    put(src, DAYS)
    return numbers(src)


def test_daily_files_read_like_one_file(tmp_path, one):
    src = tmp_path / "events.jsonl"
    put(src, OLD)
    for d in ("2026-12-01", "2026-12-02"):
        put(tmp_path / "events" / (d + ".jsonl"), [d])
    assert numbers(src) == one
    for d in OLD:
        put(tmp_path / "events" / "before" / (d + ".jsonl"), [d])
    assert numbers(src) == one, "나누기를 끝내기 전에는 나눈 파일을 읽지 않는다"
    src.rename(tmp_path / "events" / "before" / "whole.jsonl")
    assert numbers(src) == one


def table(tmp_path, through="2026-09-09"):
    visitors = {"a": {"days": list(OLD), "clicks": {OLD[0]: 1}, "last": OLD[1]}, "b": {"days": [OLD[0]], "last": OLD[0]},
                "c": {"days": [OLD[1]], "clicks": {OLD[1]: 1}, "last": OLD[1]}, "d": {"dev": True, "last": OLD[0]}}
    out = {"version": 1, "through": through, "visitors": visitors, "totals": {}}
    (tmp_path / "visitor-table.json").write_text(json.dumps(out), encoding="utf-8")
    return out


def test_visitor_table_replaces_deleted_days(tmp_path, one):
    src = tmp_path / "events.jsonl"
    for d in OLD:
        put(tmp_path / "events" / "before" / (d + ".jsonl"), [d])
    (tmp_path / "events" / "before" / "done.json").write_text("{}")
    for d in ("2026-12-01", "2026-12-02"):
        put(tmp_path / "events" / (d + ".jsonl"), [d])
    before = ib.counts(*ex.load(src))
    t = table(tmp_path)
    after = ib.counts(*ex.load(src))                        # 원본이 아직 있어도 표에 든 날은 다시 세지 않는다
    assert after["brands"]["bhc"]["clicks"] == 1
    t["totals"] = {"behavior": ex.add_counts(before, after, -1)}
    (tmp_path / "visitor-table.json").write_text(json.dumps(t), encoding="utf-8")
    assert numbers(src) == one
    for d in OLD:
        (tmp_path / "events" / "before" / (d + ".jsonl")).unlink()
    (tmp_path / "events" / "purged.json").write_text('{"through": "2026-09-09"}')
    assert numbers(src) == one


def test_missing_files_stop_instead_of_reading_zero(tmp_path):
    src = tmp_path / "events.jsonl"
    with pytest.raises(FileNotFoundError):
        ex.load(src)
    put(tmp_path / "events" / "2026-12-01.jsonl", ["2026-12-01"])
    (tmp_path / "events" / "purged.json").write_text('{"through": "2026-09-09"}')
    with pytest.raises(SystemExit):
        ex.load(src)
    table(tmp_path, through="2026-09-01")
    with pytest.raises(SystemExit):
        ex.load(src)


def test_returning_visitors_are_not_mistaken_for_a_crawler_burst(tmp_path):
    """표에 있는 사람은 처음 온 것이 아니다. 남은 원본의 첫날 몰려와도 봇이 아니다."""
    src = tmp_path / "events.jsonl"
    ids = ["r%d" % i for i in range(ex.BURST_MIN + 2)]
    src.write_text("".join(json.dumps(line("2026-12-01", v)) + "\n" for v in ids), encoding="utf-8")
    assert all(v.bot == "burst" for v in ex.load(src)[0].values())
    (tmp_path / "visitor-table.json").write_text(json.dumps({"version": 1, "through": "2026-09-09", "totals": {}, "visitors": {
        v: {"days": ["2026-09-01"], "last": "2026-09-01"} for v in ids}}), encoding="utf-8")
    assert not any(ex.excluded(v) for v in ex.load(src)[0].values())


def test_kept_verdict_goes_before_what_is_left(tmp_path):
    """지운 줄까지 보고 내린 판정(judged)이 남은 줄만 보고 내린 판정보다 앞선다."""
    src = tmp_path / "events.jsonl"
    resized = [line("2026-12-01", v, device="desktop", viewport=w) for v in ("p", "q") for w in ("390x844", "1280x800")]
    src.write_text("".join(json.dumps(e) + "\n" for e in [*resized, line("2026-12-01", "r")]), encoding="utf-8")
    (tmp_path / "visitor-table.json").write_text(json.dumps({"version": 1, "through": "2026-09-09", "totals": {}, "visitors": {
        "p": {"days": ["2026-09-01"], "last": "2026-09-01", "judged": "person"},
        "r": {"last": "2026-09-01", "judged": "bot"}, "gone": {"last": "2026-09-01", "judged": "bot"}}}), encoding="utf-8")
    people, _ = ex.load(src)
    assert {vid: ex.excluded(v) for vid, v in people.items()} == {"p": None, "q": "resize", "r": "table"}
