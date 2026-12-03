"""Run against a fresh, isolated demo database. This script creates and changes sample data."""
import concurrent.futures
import os
import secrets
from session_client import Client

BASE = os.environ["DEMO_TEST_URL"]

def request(client, path, data=None, expected=200):
    return client.request(path, data, expected)

def login(name):
    client = Client(BASE)
    client.login(name, os.environ["DEMO_TEST_" + name.upper() + "_PASSWORD"])
    return client


manager, operator, admin = (login(s) for s in ("manager", "operator", "admin"))
get = lambda p: request(manager, p)
post = lambda p, data: request(manager, p, data)
request(operator, "/accounts/operator/role", {"role": "ADMIN"}, 403)
request(operator, "/profile", {"name": "演示操作员"})
temp_password = secrets.token_urlsafe(24)
request(admin, "/accounts", {"code": "second", "name": "操作员二", "role": "OPERATOR",
                             "password": temp_password, "currentPassword": os.environ["DEMO_TEST_ADMIN_PASSWORD"]})
other = Client(BASE)
other.login("second", temp_password)
personal = secrets.token_urlsafe(24)
other.request("/password", {"currentPassword": temp_password, "newPassword": personal})
other.login("second", personal)


def new_job(code, qty):
    post("/orders", {"code": code, "station": "A", "operator": "operator", "lines": [{"model": "M", "quantity": qty}]})


def match(code):
    return get("/orders/" + code + "/match")[0]


def assign(client, code, status=200):
    return request(client, "/orders/" + code + "/assign", {"fixtures": ["F-01"]}, status)


assert [f["code"] for f in match("WO-001")["candidates"]] == ["F-01"]
new_job("TEST-SHORT", 2)
assert match("TEST-SHORT")["shortage"] == 1
assign(manager, "TEST-SHORT", 409)
assert get("/orders/WO-001/match")[0]["candidates"][0]["code"] == "F-01"
new_job("TEST-RACE", 1)
manager2 = login("manager")


def compete(pair):
    client, code = pair
    try:
        assign(client, code)
        return code
    except AssertionError as exc:
        assert exc.args[0][1] == 409, exc
        return None


with concurrent.futures.ThreadPoolExecutor(max_workers=2) as pool:
    winners = list(filter(None, pool.map(compete, [(manager, "WO-001"), (manager2, "TEST-RACE")])))
assert len(winners) == 1
post("/orders/" + winners[0] + "/cancel", {})
assign(manager, "WO-001")
request(other, "/fixtures/F-01/actions", {"action": "borrow", "orderCode": "WO-001"}, 403)
for action in ("borrow", "damaged"):
    request(operator, "/fixtures/F-01/actions", {"action": action, "orderCode": "WO-001"})
post("/fixtures/F-01/actions", {"action": "repair"})
assert match("TEST-RACE")["candidates"][0]["code"] == "F-01"
history = get("/fixtures/F-01/history")
assert [e["toState"] for e in reversed(history["events"])] == ["IDLE", "ALLOCATED", "IDLE", "ALLOCATED", "BORROWED", "MAINTENANCE", "IDLE"]
assert len(history["idle"]) == 3 and history["idle"][0]["end"] is None
assert history["events"][1]["orderCode"] == "WO-001"
assert all(i["seconds"] >= 0 for i in history["idle"])
assert next(o for o in get("/workspace")["orders"] if o["code"] == "WO-001")["status"] == "DONE"
print("PASS: matching, shortage rollback, competing orders, cancellation, ownership, damaged return, repair, history, idle intervals, roles")
