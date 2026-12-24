"""알림 안내 미리보기가 실험 모집단에 섞이지 않는지 검증한다."""
import contextlib
import io
import json
import tempfile
import unittest
from pathlib import Path

import experiments
from argparse import Namespace


class PreviewAggregationTest(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.temp_path = Path(temp.name)

    def test_preview_prompt_does_not_create_visitors_or_change_real_visitors(self):
        tmp_path = self.temp_path
        entries = [
            {"visitorId": "real", "event": "page_view", "ts": "2026-10-08T01:00:00Z"},
            *[{"visitorId": visitor, "event": event, "props": {"source": "preview"},
               "dev": True, "ts": "2026-10-07T01:00:00Z"}
              for visitor in ("preview-only", "real")
              for event in ("push_prompt_viewed", "push_prompt_enable_clicked", "push_prompt_closed")],
            {"visitorId": "real", "event": "push_prompt_viewed", "props": {"source": "offer"}},
            {"visitorId": "other", "event": "offer_link_click", "props": {"source": "preview"}},
        ]
        source = tmp_path / "events.jsonl"
        original = "\n".join(json.dumps(event) for event in entries)
        source.write_text(original, encoding="utf-8")
        people, rows = experiments.load(source)
        assert set(people) == {"real", "other"}
        assert len(rows) == 3
        assert not people["real"].dev
        assert people["real"].first_ts == "2026-10-08T01:00:00Z"
        assert people["real"].events["push_prompt_viewed"] == 1
        assert source.read_text(encoding="utf-8") == original


    def test_prompt_without_preview_dictionary_is_preserved(self):
        tmp_path = self.temp_path
        entries = [{"visitorId": str(index), "event": "push_prompt_closed", "props": props}
                   for index, props in enumerate((None, "preview", {}, {"source": "offer"}))]
        source = tmp_path / "events.jsonl"
        source.write_text("\n".join(json.dumps(event) for event in entries), encoding="utf-8")
        people, rows = experiments.load(source)
        assert len(people) == 4
        assert len(rows) == 4


def _top(rows, event):
    people = {}
    for r in rows:
        v = people.setdefault(r[1], experiments.Visitor(r[1]))
        v.days = {"d"}
    args = Namespace(event=event, prop="brand", limit=10, include_dev=False,
                     include_bots=False, only=None, since=None, until=None)
    buf = io.StringIO()
    with contextlib.redirect_stdout(buf):
        experiments.cmd_top(people, rows, args)
    return buf.getvalue()


def test_top_counts_every_event_in_a_comma_list():
    """--event 기본값(offer_link_click,banner_click)이 늘 빈 표가 되던 것을 막는다."""
    rows = [("d", "p1", "offer_link_click", {"brand": "A"}, "1", "s", "/"),
            ("d", "p2", "banner_click", {"brand": "B"}, "1", "s", "/"),
            ("d", "p3", "page_view", {"brand": "C"}, "1", "s", "/")]
    out = _top(rows, experiments.GOAL)
    assert out.splitlines()[0] == "offer_link_click,banner_click의 brand별 도달 인원"
    assert "A" in out and "B" in out and "C" not in out


def test_top_says_so_when_nobody_matches():
    out = _top([("d", "p1", "page_view", {"brand": "A"}, "1", "s", "/")], "banner_click")
    assert "해당 이벤트에 brand 값이 있는 사람이 없다" in out


class KstDayTest(unittest.TestCase):
    def test_converts_to_korean_date(self):
        assert experiments.kst_day("2026-12-23T16:30:00Z") == "2026-12-24"
        assert experiments.kst_day("2026-12-23T16:30:00.123Z") == "2026-12-24"
        assert experiments.kst_day("2026-12-24T00:30:00+09:00") == "2026-12-24"
        assert experiments.kst_day("2026-12-24T09:00:00") == "2026-12-24"

    def test_empty_and_broken_give_empty_string(self):
        assert experiments.kst_day("") == ""
        assert experiments.kst_day(None) == ""
        assert experiments.kst_day("깨진 값") == ""

    def test_load_uses_korean_day_for_rows_and_until(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        source = Path(temp.name) / "events.jsonl"
        lines = [{"visitorId": "a", "event": "page_view", "ts": "2026-12-23T16:30:00Z"},
                 {"visitorId": "b", "event": "page_view", "ts": "2026-12-23T14:00:00Z"}]
        source.write_text("\n".join(json.dumps(x) for x in lines), encoding="utf-8")
        people, rows = experiments.load(source)
        assert people["a"].days == {"2026-12-24"} and people["b"].days == {"2026-12-23"}
        people, rows = experiments.load(source, until="2026-12-24")
        assert set(people) == {"b"}
