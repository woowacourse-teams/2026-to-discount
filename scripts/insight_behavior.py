"""/insight E 구역(사용자 반응)에 쓸 집계를 JSON 한 장으로 만든다.

  python3 scripts/insight_behavior.py --out behavior.json [--src 원장.jsonl]

방문자 거르기(개발, 봇, 합성)는 experiments.load()/keep() 그대로다. 숫자가 snapshot.py와
갈라지지 않게 같은 걸 쓴다. 관리자 API(`GET /api/admin/insight/behavior`)가 이 파일을 읽는다.

비율은 분모(N)가 MIN_N 미만이거나 분자가 분모보다 크면 null이다. 노출 이벤트가 클릭보다
적게 잡히는 칸이 있다(snapshot 시험 머리말의 138% 사건).
"""
import argparse
import collections
import datetime
import json
import os
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import experiments as ex  # noqa: E402
import snapshot as sn  # noqa: E402

MIN_N = 30
TOP_BRANDS = 30
PLATFORMS = ("baemin", "coupangeats", "yogiyo", "ddangyo")  # 배달앱. 브랜드별 앱 칸은 이 넷만 센다
EXTRA = ("own", "naverpay")
REACTION = PLATFORMS + EXTRA  # 앱별 반응과 주간 클릭의 칸
CLICKS = ("offer_link_click", "banner_click")  # 앱으로 나가는 길(experiments.GOAL)
# 브랜드 clicks는 카드 칩(offer_link_click)만 센다. 분모가 카드 노출이라 배너 클릭을 섞으면 비율이 부푼다.
AMOUNT_BANDS = (("~3천", 0), ("3~5천", 3000), ("5~7천", 5000), ("7천+", 7000))  # (이름, 하한 원)
RETENTION_WEEKS = 4


def rate(num, den):
    """N이 작거나 분자가 분모를 넘으면 그리지 않는다(null)."""
    if den < MIN_N or num > den:
        return None
    return round(num / den, 4)


def reaction_key(pr):
    """이벤트가 세어질 반응 칸. 자사 클릭 중 네이버페이는 own과 겹치지 않게 따로 센다."""
    p = pr.get("platform")
    if p == "own" and pr.get("via") == "naverpay":
        return "naverpay"
    return p


def counts(people, rows, args=None):
    """원장에서 센 숫자만 담은 겹친 dict. 사람은 수로만 남긴다.

    칸마다 더하고 뺄 수 있다(ex.add_counts). 원본을 지우는 도구가 "지우기 전 - 지운 뒤"를 방문자 표의
    totals.behavior에 굳히고, build()가 그것을 지금 센 값에 더한다. 그래서 지우는 순간의 화면 숫자는 그대로다.
    그 뒤로는 원본이 다 지워질 만큼(3개월 넘게) 쉬었다가 다시 누른 사람을 한 번 더 센다.
    """
    args = args or sn.base_args()
    week_click = collections.defaultdict(collections.Counter)
    week_brand = collections.defaultdict(lambda: collections.defaultdict(collections.Counter))  # 주 -> 앱|all -> 브랜드 -> 카드 칩 클릭
    plat = {p: collections.Counter() for p in REACTION}
    clickers = {p: set() for p in REACTION}
    seen = collections.defaultdict(set)  # 깔때기: 단계 -> 방문자
    brand = collections.defaultdict(collections.Counter)
    brand_clickers = collections.defaultdict(set)
    brand_plat = collections.defaultdict(collections.Counter)  # 브랜드 -> 앱 -> 카드 칩 클릭(할인 유형별 반응을 앱별로 나눈다)
    # 배너 대 카드: 노출과 클릭 이벤트 수, 노출을 본 사람과 그중 누른 사람
    bvc = {k: {"impressions": 0, "clicks": 0, "viewers": set(), "clickers": set()} for k in ("banner", "card")}
    bands = {b: collections.Counter() for b, _lo in AMOUNT_BANDS}
    reactions = collections.defaultdict(collections.Counter)  # 브랜드 -> 반응 값 -> 수
    reactors = collections.defaultdict(set)
    for day, vid, ev, props, _ts, _sid, _path in rows:
        if not ex.keep(people[vid], args):
            continue
        pr = props if isinstance(props, dict) else {}
        p = pr.get("platform")
        side = {"banner_impression": ("banner", "impressions"), "banner_click": ("banner", "clicks"),
                "brand_impression": ("card", "impressions"), "offer_link_click": ("card", "clicks")}.get(ev)
        if side:
            bvc[side[0]][side[1]] += 1
            bvc[side[0]]["viewers" if side[1] == "impressions" else "clickers"].add(vid)
        if ev == "brand_impression":
            band = band_of(pr.get("bestAmount"))
            if band:
                bands[band]["impressions"] += 1
        if ev == "offer_link_click":
            # 카드의 최고 후보를 누른 클릭만 그 금액대로 센다(노출 쪽 bestAmount와 같은 값). 나머지는 따로 센다.
            band = band_of(pr.get("amount")) if pr.get("best") in (True, "true") else None
            if band:
                bands[band]["clicks"] += 1
        if ev == "brand_reaction" and pr.get("brand"):
            reactions[pr["brand"]][str(pr.get("reaction"))] += 1
            reactors[pr["brand"]].add(vid)
        if ev in ("page_view", "brand_impression"):
            seen[ev].add(vid)
        b = pr.get("brand")
        if b and b != "none":  # 브랜드 없는 배너는 앱 합계에만 센다(bannerProps가 "none"을 채운다)
            key = {"brand_impression": "impressions", "brand_expand": "expands",
                   "offer_link_click": "clicks", "banner_click": "bannerClicks"}.get(ev)
            if ev == "cart_toggle" and pr.get("state") == "add":
                key = "cartAdds"
            if key:
                brand[b][key] += 1
            if ev == "offer_link_click":
                brand_clickers[b].add(vid)
                wk = sn.week_of(day).isoformat()
                if p in PLATFORMS:  # 앱 합(all)과 앱별이 어긋나지 않게 네 앱의 클릭만 센다
                    brand_plat[b][p] += 1
                    week_brand[wk]["all"][b] += 1
                    week_brand[wk][p][b] += 1
        if ev in CLICKS:
            seen["click"].add(vid)
        p = reaction_key(pr)
        if p not in plat:
            continue
        if ev in CLICKS:
            week_click[sn.week_of(day).isoformat()][p] += 1
            clickers[p].add(vid)
            plat[p]["clicks"] += 1
        key = {"banner_impression": "bannerImpressions", "banner_click": "bannerClicks",
               "banner_dismiss": "bannerDismisses"}.get(ev)
        if key:
            plat[p][key] += 1
    return {
        "weekClicks": {w: dict(c) for w, c in week_click.items()},
        "weekBrands": {w: {k: dict(c) for k, c in per.items()} for w, per in week_brand.items()},
        "platforms": {p: dict(plat[p], clickers=len(clickers[p])) for p in REACTION},
        "seen": {k: len(v) for k, v in seen.items()},
        "brands": {b: dict(c, clickers=len(brand_clickers[b])) for b, c in brand.items()},
        "brandPlatforms": {b: dict(c) for b, c in brand_plat.items()},
        "bannerVsCard": {k: {"impressions": v["impressions"], "clicks": v["clicks"], "viewers": len(v["viewers"]),
                             "viewerClickers": len(v["viewers"] & v["clickers"])} for k, v in bvc.items()},
        "bands": {b: dict(c) for b, c in bands.items()},
        "reactions": {b: dict(c) for b, c in reactions.items()},
        "reactors": {b: len(v) for b, v in reactors.items()},
    }


def build(people, rows, args=None, totals=None):
    """화면에 낼 표. totals는 방문자 표에 굳은 숫자(원본을 지운 날의 몫)다."""
    args = args or sn.base_args()
    n = counts(people, rows, args)
    if totals:
        n = ex.add_counts(totals, n)
    # 사람의 방문 날짜는 원본과 방문자 표를 합친 것이다.
    kept = {vid for _day, vid, *_ in rows if ex.keep(people[vid], args)}
    kept |= {vid for vid, v in people.items() if getattr(v, "table_days", None) and ex.keep(v, args)}
    days = [day for day, vid, *_ in rows if vid in kept]
    days += [d for vid in kept for d in getattr(people[vid], "table_days", ())]

    def some(d):
        """0이 된 칸은 없는 칸이다."""
        return {k: v for k, v in d.items() if v}

    out_plat = {}
    for p in REACTION:
        d = collections.Counter(n["platforms"][p])
        out_plat[p] = {
            "clicks": d["clicks"], "clickers": d["clickers"],
            "bannerImpressions": d["bannerImpressions"], "bannerClicks": d["bannerClicks"],
            "bannerDismisses": d["bannerDismisses"],
            "bannerClickRate": rate(d["bannerClicks"], d["bannerImpressions"]),
            "bannerDismissRate": rate(d["bannerDismisses"], d["bannerImpressions"]),
        }
    brand = {b: collections.Counter(c) for b, c in n["brands"].items() if any(c.values())}
    top = sorted(brand, key=lambda b: -brand[b]["clicks"])[:TOP_BRANDS]
    brands = [{"brand": b, "clicks": brand[b]["clicks"], "clickers": brand[b]["clickers"],
               "impressions": brand[b]["impressions"], "expands": brand[b]["expands"],
               "bannerClicks": brand[b]["bannerClicks"], "cartAdds": brand[b]["cartAdds"],
               "clickRate": rate(brand[b]["clicks"], brand[b]["impressions"]),
               "byPlatform": {p: n["brandPlatforms"].get(b, {}).get(p, 0) for p in PLATFORMS}} for b in top]

    def top1(c):
        c = some(c)
        if not c:
            return None
        b, clicks = max(sorted(c.items()), key=lambda kv: kv[1])  # 같으면 이름순 앞
        return {"brand": b, "clicks": clicks}

    total_brand = collections.defaultdict(collections.Counter)  # 앱|all -> 브랜드 -> 전체 기간 카드 칩 클릭
    for per in n["weekBrands"].values():
        for k, c in per.items():
            total_brand[k].update(c)
    weeks = [{"week": w, "byPlatform": {p: c.get(p, 0) for p in REACTION},
              "topBrands": {k: top1(n["weekBrands"].get(w, {}).get(k, {})) for k in ("all",) + PLATFORMS}}
             for w, c in sorted(n["weekClicks"].items()) if some(c)]
    funnel = [{"step": s, "visitors": n["seen"].get(k, 0)} for s, k in (
        ("방문", "page_view"), ("브랜드 노출", "brand_impression"),
        ("앱으로 이동", "click"))]  # 펼침은 뺀다: 칩을 바로 눌러 나가는 길이 있어 단계가 겹치지 않는다
    banner_vs_card = {k: {"impressions": v["impressions"], "clicks": v["clicks"],
                          "clickRate": rate(v["clicks"], v["impressions"]),
                          "viewers": v["viewers"], "viewerClickers": v["viewerClickers"],
                          "visitorRate": rate(v["viewerClickers"], v["viewers"])}
                      for k, v in n["bannerVsCard"].items()}
    bands = {b: collections.Counter(n["bands"][b]) for b, _lo in AMOUNT_BANDS}
    amount_bands = [{"band": b, "impressions": bands[b]["impressions"], "clicks": bands[b]["clicks"],
                     "clickRate": rate(bands[b]["clicks"], bands[b]["impressions"])} for b, _lo in AMOUNT_BANDS]
    reactions = {b: some(c) for b, c in n["reactions"].items() if some(c)}
    top_react = sorted(reactions, key=lambda b: (-sum(reactions[b].values()), b))[:TOP_BRANDS]
    brand_reactions = [{"brand": b, "total": sum(reactions[b].values()), "people": n["reactors"][b],
                        "byReaction": dict(sorted(reactions[b].items()))} for b in top_react]
    return {
        "generatedAt": datetime.datetime.now().astimezone().isoformat(timespec="seconds"),
        "range": {"from": min(days) if days else None, "to": max(days) if days else None},
        "minN": MIN_N, "platforms": list(REACTION), "deliveryPlatforms": list(PLATFORMS),
        "weeklyClicks": weeks,
        "topBrandsTotal": {k: top1(total_brand[k]) for k in ("all",) + PLATFORMS},
        "platformReaction": out_plat, "brands": brands, "funnel": funnel,
        "bannerVsCard": banner_vs_card, "amountBands": amount_bands,
        "retention": retention(people, kept, max(days) if days else None),
        "brandReactions": brand_reactions,
    }


def band_of(amount):
    """금액(원) -> 구간 이름. 숫자가 아니면(없음, 'none') None."""
    try:
        a = float(amount)
    except (TypeError, ValueError):
        return None
    if a <= 0:
        return None
    return [b for b, lo in AMOUNT_BANDS if a >= lo][-1]


def retention(people, kept, last_day):
    """첫 방문 주 코호트마다 복귀율. 정의는 snapshot.came_back(첫 방문일 기준 일 창) 하나다.

    D1, D2–7, D8–14는 snapshot 창 그대로, "1"~"4"는 첫 방문일 +7k~+7k+6일(k주 뒤).
    2026-12 전에는 "k주 뒤"가 다음 달력 주라 일요일 첫 방문자는 하루 뒤, 월요일 첫
    방문자는 7일 뒤를 봐 코호트마다 관측 창이 달랐다. 창이 안 닫힌 사람은 분모에서 뺀다.
    """
    if not last_day:
        return []
    last = datetime.date.fromisoformat(last_day)
    windows = sn.WINDOWS + tuple((str(k), 7 * k, 7 * k + 6) for k in range(1, RETENTION_WEEKS + 1))
    cohorts = collections.defaultdict(list)
    for vid in kept:
        ds = sorted(datetime.date.fromisoformat(d) for d in people[vid].days if d)
        if ds:
            cohorts[ds[0] - datetime.timedelta(days=ds[0].weekday())].append(ds)
    out = []
    for w in sorted(cohorts):
        members = cohorts[w]
        back = {}
        for name, a, b in windows:
            seen = [r for r in (sn.came_back(ds[0], ds, a, b, last) for ds in members) if r is not None]
            back[name] = rate(sum(seen), len(seen)) if seen else None
        out.append({"week": w.isoformat(), "visitors": len(members), "returned": back})
    return out


def main(argv=None):
    ap = argparse.ArgumentParser(description=__doc__,
                                 formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--src", help="원장 파일. 없으면 서버에서 받는다")
    ap.add_argument("--out", required=True)
    a = ap.parse_args(argv)
    if not a.src:
        # ex.fetch는 캐시가 있으면 다시 안 받는다. 낡은 원장에 새 generatedAt을 붙여 내보내지 않는다.
        ex.drop_cache()
    src = ex.fetch(a.src)
    people, rows = ex.load(src)
    report = build(people, rows, totals=ex.visitor_table(src).get("totals", {}).get("behavior"))
    tmp = a.out + ".tmp"  # API가 이 파일을 읽는다. 다 쓴 뒤 바꿔 끼워 반쪽 파일을 보이지 않는다.
    with open(tmp, "w", encoding="utf-8", newline="\n") as fh:
        json.dump(report, fh, ensure_ascii=False, indent=1)
    os.replace(tmp, a.out)
    print(a.out)
    return 0


def demo():
    class P:
        dev = False
        bot = None
        returning = False
        days = ("2026-11-02",)

        def looks_developer(self):
            return False

    pr = lambda **k: k  # noqa: E731
    rs = [("2026-11-02", "v1", "banner_impression", pr(platform="baemin"), "", "s", "/")] * 40
    rs += [("2026-11-02", "v1", "banner_click", pr(platform="baemin"), "", "s", "/")] * 3
    rs += [("2026-11-03", "v2", "banner_click", pr(platform="yogiyo"), "", "s", "/")] * 50
    out = build({"v1": P(), "v2": P()}, rs)
    b, y = out["platformReaction"]["baemin"], out["platformReaction"]["yogiyo"]
    assert b["bannerClickRate"] == 0.075  # 3/40
    assert y["bannerClickRate"] is None   # 노출 0, 클릭이 더 많다 -> 안 그린다
    assert rate(5, 29) is None            # N 30 미만
    assert out["weeklyClicks"][0]["week"] == "2026-11-02"
    assert "appOpenRate" not in b  # 앱 열림 성공률은 싣지 않는다(사용자 결정 11-18)
    rs2 = [("2026-11-02", "v1", "brand_impression", pr(brand="bhc"), "", "s", "/")] * 40
    rs2 += [("2026-11-02", "v1", "offer_link_click", pr(brand="bhc", platform="baemin"), "", "s", "/")] * 4
    top = build({"v1": P()}, rs2)["brands"][0]
    assert (top["brand"], top["clicks"], top["clickRate"]) == ("bhc", 4, 0.1)
    assert top["byPlatform"] == {"baemin": 4, "coupangeats": 0, "yogiyo": 0, "ddangyo": 0}
    rs3 = rs2 + [("2026-11-02", "v9", "banner_click", pr(brand="bhc", platform="baemin"), "", "s", "/"),
                 ("2026-11-02", "v9", "banner_click", pr(brand="none", platform="baemin"), "", "s", "/")]
    out3 = build({"v1": P(), "v9": P()}, rs3)
    assert [b["brand"] for b in out3["brands"]] == ["bhc"]      # "none"은 순위에 없다
    assert out3["brands"][0]["clickers"] == 1                    # 배너만 누른 사람은 안 센다
    tb = out3["weeklyClicks"][0]["topBrands"]                     # 배너 클릭(v9)은 주간 1등 브랜드에 안 센다
    assert out3["topBrandsTotal"]["all"] == {"brand": "bhc", "clicks": 4}   # 전체 기간 1등
    assert tb["all"] == {"brand": "bhc", "clicks": 4} and tb["baemin"] == tb["all"] and tb["yogiyo"] is None
    # 배너 대 카드: 배너 40노출 4클릭(v1 3, v2 1), 카드는 bhc 40노출 4클릭(v1)
    bvc = build({"v1": P(), "v2": P()}, rs[:43] + rs2 + rs[43:44])["bannerVsCard"]
    assert bvc["banner"]["clickRate"] == 0.1 and bvc["card"]["clickRate"] == 0.1
    assert bvc["banner"]["viewers"] == 1 and bvc["banner"]["viewerClickers"] == 1  # v2는 노출 없이 눌러 분모에 없다
    # 금액대: 최고 후보 클릭만 그 금액대로 센다
    rs4 = [("2026-11-02", "v1", "brand_impression", pr(brand="a", bestAmount=5000), "", "s", "/")] * 30
    rs4 += [("2026-11-02", "v1", "offer_link_click", pr(brand="a", platform="baemin", amount=5000, best=True), "", "s", "/")] * 3
    rs4 += [("2026-11-02", "v1", "offer_link_click", pr(brand="a", platform="baemin", amount=5000, best=False), "", "s", "/")]
    b5 = {x["band"]: x for x in build({"v1": P()}, rs4)["amountBands"]}["5~7천"]
    assert (b5["impressions"], b5["clicks"], b5["clickRate"]) == (30, 3, 0.1)
    assert band_of("none") is None and band_of(2999) == "~3천" and band_of(7000) == "7천+"
    # 재방문: 11-02 주 첫 방문 30명 중 10명이 다음 주에 온다. 자료 끝(11-23 주) 이후 주는 null
    ps, rs5 = {}, []
    for i in range(30):
        v = P()
        v.days = ("2026-11-02", "2026-11-10") if i < 10 else ("2026-11-02",)
        ps["r%d" % i] = v
        rs5.append(("2026-11-02", "r%d" % i, "page_view", {}, "", "s", "/"))
    rs5.append(("2026-11-23", "r0", "page_view", {}, "", "s", "/"))
    ret = build(ps, rs5)["retention"][0]
    assert ret["visitors"] == 30 and ret["returned"]["1"] == 0.3333 and ret["returned"]["3"] is None
    # 브랜드 반응
    rs6 = [("2026-11-02", "v1", "brand_reaction", pr(brand="bhc", reaction="like"), "", "s", "/")] * 2
    rs6 += [("2026-11-02", "v2", "brand_reaction", pr(brand="bhc", reaction="none"), "", "s", "/")]
    br = build({"v1": P(), "v2": P()}, rs6)["brandReactions"][0]
    assert br == {"brand": "bhc", "total": 3, "people": 2, "byReaction": {"like": 2, "none": 1}}
    # 자사앱과 네이버페이: via로 갈라 겹치지 않는다. 브랜드 표는 배달앱 넷만 센다
    click = lambda **k: ("2026-11-02", "v1", "offer_link_click", pr(brand="bhc", **k), "", "s", "/")  # noqa: E731
    rs7 = [click(platform="own", via="none")] * 3 + [click(platform="own", via="naverpay")] * 2
    rs7 += [click(platform="baemin")]
    out7 = build({"v1": P()}, rs7)
    react = out7["platformReaction"]
    assert [react[k]["clicks"] for k in ("own", "naverpay", "baemin")] == [3, 2, 1]
    assert [react[k]["clickers"] for k in ("own", "naverpay", "baemin")] == [1, 1, 1]
    week = out7["weeklyClicks"][0]["byPlatform"]
    assert (week["own"], week["naverpay"]) == (3, 2)
    assert out7["platforms"] == ["baemin", "coupangeats", "yogiyo", "ddangyo", "own", "naverpay"]
    assert out7["deliveryPlatforms"] == ["baemin", "coupangeats", "yogiyo", "ddangyo"]
    assert list(out7["brands"][0]["byPlatform"]) == out7["deliveryPlatforms"]
    assert "own" not in out7["topBrandsTotal"] and out7["topBrandsTotal"]["all"] == {"brand": "bhc", "clicks": 1}


if __name__ == "__main__":
    demo()
    raise SystemExit(main())
