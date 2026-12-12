"""在 demo_flow 样例完成后，用单件履历独立核对夹具排行和借还趋势。"""
from collections import Counter
from datetime import date, datetime, timedelta
from math import isclose


def nanos(stamp):
    # 数据库事件精确到微秒，报表查询时刻还可能带有纳秒。
    main, _, fraction = stamp.partition(".")
    seconds = (datetime.fromisoformat(main) - datetime(1970, 1, 1)).total_seconds()
    return int(seconds) * 10**9 + int(fraction.ljust(9, "0"))


def check_statistics(manager):
    fixtures = manager.request("/fixtures?size=50")
    assert len(fixtures["rows"]) == fixtures["total"]
    histories = {f["code"]: manager.request("/fixtures/" + f["code"] + "/history") for f in fixtures["rows"]}
    assert len(histories["F-01"]["maintenance"]) == 2
    assert histories["F-02"]["maintenance"][0]["finished"] is None
    assert histories["F-06"]["allocations"][0]["status"] == "ACTIVE"

    for query in ("", "?model=M&station=A&state=IDLE", "?state=MAINTENANCE", "?state=BORROWED", "?idleDays=1"):
        rows = manager.request("/fixtures" + (query + "&" if query else "?") + "size=50")["rows"]
        report = manager.request("/fixture-statistics" + query)
        assert report["total"]["fixtures"] == len(rows)
        now = report["measuredAt"]
        today = date.fromisoformat(now[:10])
        borrowed, returned = Counter(), Counter()
        first_dates = []
        rankings = {"longestIdle": [], "utilization": [], "repairs": []}
        for fixture in rows:
            code, model = fixture["code"], fixture["model"]
            history = histories[code]
            created = history["events"][-1]["happened"]
            first_dates.append(created[:10])
            lifetime = nanos(now) - nanos(created)
            used = 0
            for allocation in history["allocations"]:
                if not allocation["borrowed"]:
                    continue
                start = allocation["borrowed"]["happened"]
                borrowed[start[:10]] += 1
                end = now
                if allocation["ended"]:
                    end = allocation["ended"]["happened"]
                    returned[end[:10]] += 1
                used += nanos(end) - nanos(start)
            idle = fixture["idleSince"]
            if idle and (seconds := (nanos(now) - nanos(idle)) // 10**9):
                rankings["longestIdle"].append((seconds, code, model))
            if used:
                rankings["utilization"].append((100 * used / lifetime, code, model))
            if history["maintenance"]:
                rankings["repairs"].append((len(history["maintenance"]), code, model))

        assert report["firstRecord"] == min(first_dates, default=None)
        days = [(today - timedelta(days=i)).isoformat() for i in range(29, -1, -1)]
        assert report["movements"] == [
            {"date": day, "borrowed": borrowed[day], "returned": returned[day]} for day in days
        ], query
        for metric, values in rankings.items():
            expected = sorted(values, key=lambda v: (-v[0], v[1]))[:5]
            actual = report[metric]
            assert len(actual) == len(expected), (query, metric, actual, expected)
            for rank, (value, code, model) in zip(actual, expected):
                assert (rank["code"], rank["model"]) == (code, model), (query, metric, rank, code)
                assert isclose(rank["value"], value, rel_tol=1e-12), (query, metric, rank, value)
    print("通过：逐笔核对连续闲置、利用率、送修次数、近 30 天每日借还及筛选结果")


if __name__ == "__main__":
    import os
    from session_client import Client

    manager = Client(os.environ["DEMO_TEST_URL"])
    manager.login("manager", os.environ["DEMO_TEST_MANAGER_PASSWORD"])
    check_statistics(manager)
