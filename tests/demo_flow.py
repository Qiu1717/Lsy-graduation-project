"""Run against a fresh, isolated demo database. This script creates and changes sample data."""
import concurrent.futures
import os
import secrets
from session_client import Client
from fixture_statistics import check_statistics, nanos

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


def current_revision(path):
    changes = get(path + "/plan")["changes"]
    return changes[0]["id"] if changes else 0


def assign(client, code, status=200, revision=0):
    return request(client, "/orders/" + code + "/assign", {"fixtures": ["F-01"], "revision": revision}, status)


assert [f["code"] for f in match("WO-001")["candidates"]] == ["F-01"]
initial = get("/orders/WO-001/plan")
review = {f["code"]: f for f in initial["review"]}
assert set(review) == {"F-01", "F-02", "F-03"}
assert review["F-01"]["idleSince"] and review["F-03"]["idleSince"]
assert review["F-02"]["state"] == "MAINTENANCE" and review["F-02"]["idleSince"] is None
assert [f["station"] for f in initial["fits"] if f["owner"] == "F-03"] == ["B"]
assert not request(admin, "/orders/WO-001/plan")["review"]
new_job("TEST-SHORT", 2)
assert match("TEST-SHORT")["shortage"] == 1
assign(manager, "TEST-SHORT", 409)
# MySQL 默认排序规则忽略大小写，同一实物不能以两个拼写凑足数量。
request(manager, "/orders/TEST-SHORT/assign", {"fixtures": ["F-01", "f-01"], "revision": 0}, 404)
assert get("/orders/TEST-SHORT/history") == []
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
busy = next(f for f in get("/orders/TEST-SHORT/plan")["review"] if f["code"] == "F-01")
assert busy["orderCode"] == winners[0] and busy["state"] == "ALLOCATED" and busy["idleSince"] is None
post("/orders/" + winners[0] + "/cancel", {"revision": 0})
cancelled = get("/orders/" + winners[0] + "/history")
assert [e["actionName"] for e in cancelled] == ["撤销分配", "确认分配"]
before = get("/orders/WO-001/history")
assign(manager, "WO-001", revision=current_revision("/orders/WO-001"))
request(other, "/fixtures/F-01/actions", {"action": "borrow", "orderCode": "WO-001"}, 403)
for action in ("borrow", "damaged"):
    request(operator, "/fixtures/F-01/actions", {"action": action, "orderCode": "WO-001",
                                                 "note": "定位销断裂" if action == "damaged" else ""})
opened = get("/fixtures/F-01/history")["maintenance"][0]
assert opened["started"]["orderCode"] == "WO-001" and opened["started"]["note"] == "定位销断裂"
assert opened["finished"] is None and opened["seconds"] >= 0
maintaining = get("/fixtures/F-01/history")
assert maintaining["usage"]["currentIdleSeconds"] is None
assert maintaining["allocations"][0]["status"] == "RETURNED"
assert maintaining["allocations"][0]["ended"]["actionName"] == "损坏归还送修"
post("/fixtures/F-01/actions", {"action": "repair", "note": "更换定位销"})
assert match("TEST-RACE")["candidates"][0]["code"] == "F-01"
history = get("/fixtures/F-01/history")
assert [e["toState"] for e in reversed(history["events"])] == ["IDLE", "ALLOCATED", "IDLE", "ALLOCATED", "BORROWED", "MAINTENANCE", "IDLE"]
assert len(history["idle"]) == 3 and history["idle"][0]["end"] is None
assert history["events"][1]["orderCode"] == "WO-001"
assert all(i["seconds"] >= 0 for i in history["idle"])
assert history["usage"]["currentIdleSeconds"] == history["idle"][0]["seconds"]
assert [a["status"] for a in history["allocations"]] == ["RETURNED", "REVOKED"]
assert history["allocations"][0]["borrowed"]["actor"] == "operator"
measured_at = nanos(history["usage"]["measuredAt"])
events_by_time = list(reversed(history["events"]))
completed_at = [nanos(e["happened"]) for e in events_by_time[1:]] + [measured_at]
for state, field in (("IDLE", "idleSeconds"), ("ALLOCATED", "allocatedSeconds"),
                     ("BORROWED", "borrowedSeconds"), ("MAINTENANCE", "maintenanceSeconds")):
    elapsed_ns = sum(end - nanos(e["happened"])
                  for e, end in zip(events_by_time, completed_at) if e["toState"] == state)
    assert history["usage"][field] == elapsed_ns // 10**9
assert next(o for o in get("/workspace")["orders"] if o["code"] == "WO-001")["status"] == "DONE"
closed = history["maintenance"][0]
assert closed["started"] == opened["started"] and closed["started"]["actor"] == "operator"
assert (closed["finished"]["actor"], closed["finished"]["note"]) == ("manager", "更换定位销")
elapsed = nanos(closed["finished"]["happened"]) - nanos(closed["started"]["happened"])
assert closed["seconds"] == elapsed // 10**9
full = get("/orders/WO-001/history")
assert full[4:] == before
assert [e["actionName"] for e in full[:4]] == ["维修完成", "损坏归还送修", "登记领用", "确认分配"]
assert all(e["fixture"] == "F-01" and e["orderCode"] == "WO-001" for e in full)
assert [e["id"] for e in full] == sorted({e["id"] for e in full}, reverse=True)
assert request(admin, "/orders/WO-001/history") == full
assert request(operator, "/orders/WO-001/history") == full[1:]
assert get("/orders/TEST-SHORT/history") == []
request(manager, "/orders/MISSING/history", expected=404)
request(other, "/orders/WO-001/history", expected=403)

# 同一件夹具进入下一张工单，再次完好归还，旧工单的结单记录仍完整。
post("/orders", {"code": "TEST-REUSE", "station": "A", "operator": "second",
                 "lines": [{"model": "M", "quantity": 1}]})
assign(manager, "TEST-REUSE")
other_workspace = request(other, "/workspace")
assert "admin" not in {a["code"] for a in other_workspace["accounts"]}
assert all(set(a) == {"code", "name"} for a in other_workspace["accounts"])
assert {o["code"] for o in other_workspace["orders"]} == {"TEST-REUSE"}
assert {l["orderCode"] for l in other_workspace["lines"]} == {"TEST-REUSE"}
assert next(f for f in other_workspace["fixtures"] if f["code"] == "F-04")["orderCode"] is None
assert next(f for f in other_workspace["fixtures"] if f["code"] == "F-04")["state"] == "ALLOCATED"
for action in ("borrow", "return"):
    request(other, "/fixtures/F-01/actions", {"action": action, "orderCode": "TEST-REUSE"})
reused = request(other, "/orders/TEST-REUSE/history")
assert [e["actionName"] for e in reused] == ["完好归还", "登记领用", "确认分配"]
assert request(other, "/fixtures/F-01/history") == {
    "events": reused, "idle": [], "maintenance": [], "locations": [], "usage": None,
    "allocations": [{"status": "RETURNED", "assigned": reused[2], "borrowed": reused[1], "ended": reused[0]}],
}
returns = get("/fixtures/F-01/history")["allocations"]
assert [a["assigned"]["orderCode"] for a in returns[:2]] == ["TEST-REUSE", "WO-001"]
assert [a["status"] for a in returns] == ["RETURNED", "RETURNED", "REVOKED"]
assert request(other, "/workspace")["recent"] == reused
assert get("/orders/WO-001/history") == full

# 空闲送修无需关联工单，同一实物两次送修应形成两个独立区间。
post("/fixtures/F-01/actions", {"action": "service", "note": "复检"})
current, previous = get("/fixtures/F-01/history")["maintenance"]
assert previous == closed and current["finished"] is None
assert current["started"]["orderCode"] is None and current["started"]["note"] == "复检"
post("/fixtures/F-01/actions", {"action": "repair", "note": "复检通过"})
current, previous = request(admin, "/fixtures/F-01/history")["maintenance"]
assert previous == closed and current["finished"]["note"] == "复检通过"
assert current["finished"]["orderCode"] is None
assert request(other, "/orders/TEST-REUSE/history") == reused

# 两件实物分批归还时，工单同时展示已归还和仍占用的记录。
post("/orders", {"code": "TEST-MULTI", "station": "B", "operator": "operator",
                 "lines": [{"model": "M", "quantity": 1}, {"model": "J", "quantity": 1}]})
post("/orders/TEST-MULTI/assign", {"fixtures": ["F-03", "F-05"], "revision": 0})
for action in ("borrow", "return"):
    request(operator, "/fixtures/F-03/actions", {"action": action, "orderCode": "TEST-MULTI"})
snapshot = get("/workspace")
assert next(o for o in snapshot["orders"] if o["code"] == "TEST-MULTI")["status"] == "ACTIVE"
assert [f["code"] for f in snapshot["fixtures"] if f["orderCode"] == "TEST-MULTI"] == ["F-05"]
request(manager, "/orders/TEST-MULTI/cancel", {"revision": 0}, 409)
ongoing = request(operator, "/fixtures/F-05/history")
assert ongoing["usage"] is None
assert ongoing["allocations"][0]["status"] == "ACTIVE"
assert ongoing["allocations"][0]["borrowed"] is None and ongoing["allocations"][0]["ended"] is None
events = request(operator, "/orders/TEST-MULTI/history")
assert [e["actionName"] for e in events if e["fixture"] == "F-03"] == ["完好归还", "登记领用", "确认分配"]
assert [e["actionName"] for e in events if e["fixture"] == "F-05"] == ["确认分配"]
print("通过：整单分配、并发与回滚、撤销、借还、跨工单复用、履历权限、维修与闲置区间")

new_job("TEST-EDIT", 1)
path = "/orders/TEST-EDIT"
initial_plan = get(path + "/plan")
assert initial_plan["changes"] == [] and initial_plan["matches"][0]["quantity"] == 1
edit = {"station": "C", "operator": "second", "lines": [{"model": "T", "quantity": 1}], "revision": 0}
request(operator, path + "/plan", expected=403)
for reader in (operator, admin):
    request(reader, path + "/edit", edit, 403)
    request(reader, path + "/void", {"revision": 0}, 403)
request(manager, path + "/edit", {**edit, "lines": edit["lines"] * 2}, 400)
request(manager, path + "/edit", {**edit, "lines": [{"model": "T", "quantity": 1.5}]}, 400)
request(manager, path + "/edit", {**edit, "operator": "admin"}, 400)
request(manager, path + "/edit", {**edit, "operator": "SECOND"}, 404)
request(manager, path + "/edit", {**edit, "station": "c"}, 400)
assert get(path + "/plan") == initial_plan

# 两名管理员从同一版发起编辑，只允许一个提交成功。
def try_edit(client):
    try:
        request(client, path + "/edit", edit)
        return "已保存"
    except AssertionError as exc:
        assert exc.args[0][1] == 409, exc
        return "版本冲突"

with concurrent.futures.ThreadPoolExecutor(max_workers=2) as pool:
    assert set(pool.map(try_edit, (manager, manager2))) == {"已保存", "版本冲突"}
plan = get(path + "/plan")
revision = plan["changes"][0]["id"]
assert plan["job"]["operator"] == "second" and plan["job"]["station"] == "C"
assert plan["lines"] == [{"orderCode": "TEST-EDIT", "model": "T", "quantity": 1}]
assert {f["code"] for f in plan["matches"][0]["candidates"]} == {"F-07", "F-08"}
request(manager, path + "/void", {"revision": 0}, 409)
request(manager, path + "/assign", {"fixtures": ["F-07"], "revision": 0}, 409)
request(manager, path + "/assign", {"fixtures": ["F-07"]}, 400)
request(manager, path.lower() + "/assign", {"fixtures": ["F-07"], "revision": revision}, 404)
post(path + "/assign", {"fixtures": ["F-07"], "revision": revision})
request(manager, path + "/edit", {**edit, "revision": revision}, 409)
request(manager, path + "/void", {"revision": revision}, 409)
grant_manager = {"role": "MANAGER", "currentPassword": os.environ["DEMO_TEST_ADMIN_PASSWORD"]}
request(admin, "/accounts/second/role", grant_manager, 409)
request(manager, path + "/cancel", {}, 400)
post(path + "/cancel", {"revision": revision})
request(manager, path + "/void", {"revision": revision}, 409)
previous_round = revision
revision = get(path + "/plan")["changes"][0]["id"]
assert revision > previous_round
old_events = request(other, path + "/history")
assert [e["actionName"] for e in old_events] == ["撤销分配", "确认分配"]

# 撤销分配后可以重指操作员；两个操作员在同一实物上的记录按当时的归属区分。
post(path + "/edit", {**edit, "operator": "operator", "revision": revision})
assert request(operator, path + "/history") == []
assert request(other, "/fixtures/F-07/history")["events"] == old_events
assert request(other, "/fixtures/F-07/history")["allocations"][0]["status"] == "REVOKED"
revision = get(path + "/plan")["changes"][0]["id"]
post(path + "/assign", {"fixtures": ["F-07"], "revision": revision})
request(manager2, path + "/cancel", {"revision": previous_round}, 409)
assert get(path + "/plan")["job"]["status"] == "ACTIVE"
post(path + "/cancel", {"revision": revision})
assert request(other, "/fixtures/F-07/history")["events"] == old_events
assert len(request(operator, path + "/history")) == 2 and len(get(path + "/history")) == 4
assert request(admin, path + "/plan")["matches"] == []
revision = get(path + "/plan")["changes"][0]["id"]
post(path + "/void", {"revision": revision})
archived = get(path + "/plan")
assert archived["job"]["status"] == "CANCELLED" and archived["matches"] == []
assert archived["changes"][0]["actor"] == "manager" and archived["changes"][0]["actionName"] == "取消工单"
assert archived["lines"] == plan["lines"] and len(get(path + "/history")) == 4
for operation, body in (("edit", edit), ("void", {"revision": revision}), ("assign", {"fixtures": ["F-07"]})):
    request(manager, path + "/" + operation, body, 409)
request(manager, path + "/match", expected=409)

# 待分配工单的原操作员改角色后，必须先重新指定操作员才能确认分配。
new_code = "TEST-NEW-OWNER"
post("/orders", {"code": new_code, "station": "C", "operator": "second", "lines": edit["lines"]})
request(admin, "/accounts/second/role", grant_manager)
pending = "/orders/" + new_code
request(manager, pending + "/assign", {"fixtures": ["F-07"], "revision": 0}, 409)
post(pending + "/edit", {**edit, "operator": "operator"})
post(pending + "/assign", {"fixtures": ["F-07"], "revision": get(pending + "/plan")["changes"][0]["id"]})
assert get(pending + "/plan")["job"]["status"] == "ACTIVE"
print("通过：工单编辑、同时提交、旧版本拦截、重新匹配、操作员改派、历史归属与取消归档")

def availability(code, enabled, expected=200):
    return request(admin, "/accounts/" + code + "/availability",
                   {"enabled": enabled, "currentPassword": os.environ["DEMO_TEST_ADMIN_PASSWORD"]}, expected)

assert availability("admin", False, 400)["message"]
request(manager, "/accounts/operator/availability", {"enabled": False}, 403)
request(operator, "/accounts/manager/availability", {"enabled": False}, 403)
for message in (availability("operator", False, 409)["message"],
                request(admin, "/accounts/operator/role", grant_manager, 409)["message"]):
    assert "WO-002" in message and "WO-003" in message
assert request(operator, "/me")["role"] == "OPERATOR"

# 验证已有会话、首次改密和已有待分配工单在停用、恢复及交接时的行为。
shift_initial = secrets.token_urlsafe(24)
request(admin, "/accounts", {"code": "shift", "name": "晚班操作员", "role": "OPERATOR",
                             "password": shift_initial, "currentPassword": os.environ["DEMO_TEST_ADMIN_PASSWORD"]})
shift = Client(BASE)
shift.login("shift", shift_initial)
shift_job = {"code": "TEST-SHIFT", "station": "C", "operator": "shift", "lines": edit["lines"]}
post("/orders", shift_job)
request(admin, "/accounts/shift/availability", {"enabled": False, "currentPassword": "错误口令"}, 403)
availability("shift", False)
availability("shift", False)
assert not next(a for a in get("/workspace")["accounts"] if a["code"] == "shift")["enabled"]
assert "已停用" in Client(BASE).login("shift", shift_initial, 403)["message"]
request(manager, "/orders", {**shift_job, "code": "TEST-DISABLED"}, 400)
request(manager, "/orders/TEST-SHIFT/assign", {"fixtures": ["F-08"], "revision": 0}, 409)
assert get("/orders/TEST-SHIFT/plan")["job"]["status"] == "PENDING"
post("/orders/TEST-SHIFT/edit", {**shift_job, "operator": "operator", "revision": 0})
shift_revision = current_revision("/orders/TEST-SHIFT")
post("/orders/TEST-SHIFT/assign", {"fixtures": ["F-08"], "revision": shift_revision})
post("/orders/TEST-SHIFT/cancel", {"revision": shift_revision})
availability("shift", True)
request(shift, "/me", expected=401)
assert shift.login("shift", shift_initial)["mustChange"]
shift_password = secrets.token_urlsafe(24)
request(shift, "/password", {"currentPassword": shift_initial, "newPassword": shift_password})
assert not shift.login("shift", shift_password)["mustChange"]
availability("shift", True)
assert request(shift, "/me")["code"] == "shift"

# 并发停用与确认分配只能一方成功，拒绝停用时账号可继续办理归还。
post("/orders", {**shift_job, "code": "TEST-PAUSE"})
def attempt(operation):
    try:
        operation()
        return 200
    except AssertionError as exc:
        assert exc.args[0][1] == 409, exc
        return 409

with concurrent.futures.ThreadPoolExecutor(max_workers=2) as pool:
    stopped, assigned = pool.map(attempt, (lambda: availability("shift", False),
        lambda: post("/orders/TEST-PAUSE/assign", {"fixtures": ["F-08"], "revision": 0})))
assert sorted((stopped, assigned)) == [200, 409]
snapshot = get("/workspace")
assert next(a for a in snapshot["accounts"] if a["code"] == "shift")["enabled"] == (assigned == 200)
assert (next(f for f in snapshot["fixtures"] if f["code"] == "F-08")["orderCode"] == "TEST-PAUSE") == (assigned == 200)
if stopped == 200:
    availability("shift", True)
    shift.login("shift", shift_password)
    post("/orders/TEST-PAUSE/assign", {"fixtures": ["F-08"], "revision": 0})
for action in ("borrow", "return"):
    assert "TEST-PAUSE" in availability("shift", False, 409)["message"]
    request(shift, "/fixtures/F-08/actions", {"action": action, "orderCode": "TEST-PAUSE"})
audit = get("/orders/TEST-PAUSE/history")
availability("shift", False)
request(shift, "/workspace", expected=401)
assert get("/orders/TEST-PAUSE/history") == audit
availability("shift", True)
assert shift.login("shift", shift_password)["role"] == "OPERATOR"
print("通过：账号启停、会话失效、恢复登录、关联工单提示、待分配工单交接、并发停用与分配")

# 两名管理员同时停用对方，仍应保有一个可以恢复账号的管理员。
backup_initial, backup_password = secrets.token_urlsafe(24), secrets.token_urlsafe(24)
admin_password = os.environ["DEMO_TEST_ADMIN_PASSWORD"]
request(admin, "/accounts", {"code": "backup-admin", "name": "值班管理员", "role": "ADMIN",
                             "password": backup_initial, "currentPassword": admin_password})
backup = Client(BASE)
backup.login("backup-admin", backup_initial)
request(backup, "/password", {"currentPassword": backup_initial, "newPassword": backup_password})
backup.login("backup-admin", backup_password)

def stop_peer(args):
    client, target, password = args
    try:
        request(client, "/accounts/" + target + "/availability", {"enabled": False, "currentPassword": password})
        return True
    except AssertionError as exc:
        assert exc.args[0][1] in (401, 403), exc
        return False

peers = [(admin, "backup-admin", admin_password), (backup, "admin", backup_password)]
with concurrent.futures.ThreadPoolExecutor(max_workers=2) as pool:
    outcomes = list(pool.map(stop_peer, peers))
assert sum(outcomes) == 1
survivor, target, password = peers[outcomes.index(True)]
request(survivor, "/accounts/" + target + "/availability", {"enabled": True, "currentPassword": password})
assert all(a["enabled"] for a in request(survivor, "/workspace")["accounts"] if a["role"] == "ADMIN")
print("通过：两名管理员同时停用对方时，保留一个可恢复账号的管理员")

# 用独立的工位、型号、夹具与工单验证台账修改。
for code, name in (("X", "总装一线"), ("Y", "总装二线")):
    post("/stations", {"code": code, "name": name})
post("/models", {"code": "K", "name": "压紧钳", "stations": ["X", "Y"]})
post("/fixtures", {"code": "K-01", "model": "K", "location": "架 1", "stations": ["X", "Y"]})
details = {"station": "X", "operator": "operator", "lines": [{"model": "K", "quantity": 1}]}
work = "/orders/TEST-CATALOG"
post("/orders", {"code": "TEST-CATALOG", **details})
snapshot = get("/fixtures/K-01/history")
location = {"previousLocation": "架 1", "location": "架 2", "state": "BORROWED"}
request(operator, "/fixtures/K-01/location", location, 403)
post("/fixtures/K-01/location", location)
post("/fixtures/K-01/location", location)
request(manager, "/fixtures/K-01/location", {**location, "location": "架 3"}, 409)
after = get("/fixtures/K-01/history")
assert after["events"] == snapshot["events"]
assert len(after["idle"]) == 1 and after["idle"][0]["start"] == snapshot["idle"][0]["start"]
assert len(after["locations"]) == 1 and after["locations"][0]["actor"] == "manager"
assert after["locations"][0]["previousLocation"] == "架 1" and after["locations"][0]["location"] == "架 2"
assert request(operator, "/fixtures/K-01/history")["locations"] == []
candidate = get(work + "/match")[0]["candidates"][0]
assert candidate["code"] == "K-01" and candidate["location"] == "架 2" and candidate["state"] == "IDLE"

station_edit = {"name": "总装一线", "enabled": False}
request(operator, "/stations/X", station_edit, 403)
request(manager, "/stations/x", station_edit, 404)
assert get(work + "/match")[0]["candidates"] == [candidate]
post("/stations/X", station_edit)
assert get(work + "/match")[0]["shortage"] == 1
request(manager, "/orders", {"code": "TEST-DISABLED-STATION", **details}, 400)
request(manager, work + "/assign", {"fixtures": ["K-01"], "revision": 0}, 409)
assert get(work + "/plan")["job"]["status"] == "PENDING"
post("/stations/X", {"name": "总装一线"})
assert not next(s for s in get("/workspace")["stations"] if s["code"] == "X")["enabled"]
post("/stations/X", {**station_edit, "enabled": True})

model_edit = {"name": "装配压紧钳", "stations": ["Y"]}
request(operator, "/models/K", model_edit, 403)
request(manager, "/models/K", {**model_edit, "stations": ["Y", "Y"]}, 400)
request(manager, "/models/k", model_edit, 404)
assert get(work + "/match")[0]["candidates"] == [candidate]
post("/models/K", model_edit)
assert get(work + "/match")[0]["candidates"] == []
assert get(work + "/plan")["fits"] == [{"owner": "K-01", "station": "Y"}]
request(manager, work + "/assign", {"fixtures": ["K-01"], "revision": 0}, 409)
assert {f["station"] for f in get("/workspace")["fits"] if f["owner"] == "K-01"} == {"Y"}
post(work + "/edit", {**details, "station": "Y", "revision": 0})
post(work + "/assign", {"fixtures": ["K-01"], "revision": current_revision(work)})
post("/stations/Y", {"name": "总装二线", "enabled": False})
post("/models/K", {**model_edit, "stations": ["X"]})
request(operator, "/fixtures/K-01/actions", {"action": "borrow", "orderCode": "TEST-CATALOG"})
request(manager, "/fixtures/K-01/location", {"previousLocation": "工位 Y", "location": "架 3"}, 409)
request(operator, "/fixtures/K-01/actions", {"action": "return", "orderCode": "TEST-CATALOG"})
assert get(work + "/plan")["job"]["status"] == "DONE"
assert [e["actionName"] for e in get(work + "/history")] == ["完好归还", "登记领用", "确认分配"]
assert len(get("/fixtures/K-01/history")["locations"]) == 1
print("通过：工位启停、型号适配更新、位置留痕、候选重算、状态保护和已分配工单正常领还")

whole = get("/fixtures?size=50")
assert whole["total"] == len(whole["rows"]) == sum(whole["counts"].values())
assert any(f["state"] == "IDLE" and f["idleSince"] for f in whole["rows"])
assert all(f["idleSince"] is None for f in whole["rows"] if f["state"] != "IDLE")
first, second_page = get("/fixtures?size=2"), get("/fixtures?size=2&page=2")
assert first["rows"] + second_page["rows"] == whole["rows"][:4]
assert first["counts"] == second_page["counts"] == whole["counts"]
assert get("/fixtures?size=2&page=999")["rows"][-1] == whole["rows"][-1]
assert {f["owner"] for f in first["fits"]}.issubset({f["code"] for f in first["rows"]})

combined = get("/fixtures?model=M&station=A&state=IDLE&location=%E5%B7%A5%E8%A3%85%E5%BA%93&keyword=F-01")
assert [f["code"] for f in combined["rows"]] == ["F-01"]
assert combined["total"] == combined["counts"]["IDLE"] == 1
assert get("/fixtures?model=K&station=Y")["total"] == 0
assert get("/fixtures?keyword=%25")["total"] == 0
assert get("/fixtures?keyword=f-01")["total"] == 1
assert get("/fixtures?idleDays=1")["total"] == 0
assert get("/fixtures?state=MAINTENANCE")["total"] == whole["counts"]["MAINTENANCE"]
assert get("/fixtures?state=MAINTENANCE")["counts"] == whole["counts"]
for query in ("state=OTHER", "page=-1", "size=51", "idleDays=-1", "idleDays=1.5"):
    request(manager, "/fixtures?" + query, expected=400)

plain = request(operator, "/fixtures?keyword=F-04")["rows"][0]
masked = request(shift, "/fixtures?keyword=F-04")["rows"][0]
assert plain["orderCode"] == "WO-002" and masked["orderCode"] is None
assert plain["state"] == masked["state"] == "ALLOCATED"
assert request(login("admin"), "/fixtures?keyword=F-04")["rows"][0]["orderCode"] == "WO-002"
print("通过：夹具组合筛选、分页与汇总、闲置字段、参数校验和工单可见范围")

# 账号管理记录与实际业务结果一致，重置记录只保存操作类型。
audit_admin = login("admin")
audit_password = os.environ["DEMO_TEST_ADMIN_PASSWORD"]
route = "/accounts/shift"
audit_route = route + "/history"
previous = request(audit_admin, audit_route)
request(shift, audit_route, expected=403)
request(manager, audit_route, expected=403)
request(manager, route + "/profile", {"name": "无权修改"}, 403)
request(audit_admin, route + "/profile", {"name": "无权修改", "currentPassword": "错误密码"}, 403)
request(audit_admin, route + "/profile", {"name": "   ", "currentPassword": audit_password}, 400)
assert request(audit_admin, audit_route) == previous
request(audit_admin, route + "/profile", {"name": "装配操作员", "currentPassword": audit_password})
assert request(shift, "/me")["name"] == "装配操作员"
request(audit_admin, route + "/profile", {"name": " 装配操作员 ", "currentPassword": audit_password})
change = request(audit_admin, audit_route)
assert change["total"] == previous["total"] + 1
assert (change["rows"][0]["actor"], change["rows"][0]["actionName"],
        change["rows"][0]["previousValue"], change["rows"][0]["nextValue"]) == (
        "admin", "NAME_CHANGED", "晚班操作员", "装配操作员")
request(shift, "/profile", {"name": "装配班操作员"})
assert request(audit_admin, audit_route)["rows"][0]["actor"] == "shift"
request(audit_admin, route + "/role", {"role": "MANAGER", "currentPassword": audit_password})
request(shift, "/me", expected=401)
replacement = secrets.token_urlsafe(24)
request(audit_admin, route + "/password", {"password": replacement, "currentPassword": audit_password})
latest = request(audit_admin, audit_route)
assert latest["rows"][0]["actionName"] == "PASSWORD_RESET"
assert latest["rows"][0]["nextValue"] is None and latest["rows"][0]["previousValue"] is None
assert latest["rows"][1]["actionName"] == "ROLE_CHANGED"
assert (latest["rows"][1]["previousValue"], latest["rows"][1]["nextValue"]) == ("OPERATOR", "MANAGER")
assert shift.login("shift", replacement)["mustChange"]
for i in range(11):
    request(audit_admin, route + "/profile", {"name": f"值班人员 {i}", "currentPassword": audit_password})
all_records = []
for page_index in range(1, 4):
    page_result = request(audit_admin, audit_route + f"?page={page_index}")
    if page_result["page"] != page_index:
        break
    all_records.extend(page_result["rows"])
assert len(all_records) == latest["total"] + 11
assert [line["id"] for line in all_records] == sorted({line["id"] for line in all_records}, reverse=True)
assert all_records[-1]["actionName"] == "CREATED" and all_records[-1]["nextValue"] == "OPERATOR"
assert {"ENABLED", "DISABLED"}.issubset({line["actionName"] for line in all_records})
request(audit_admin, audit_route + "?page=0", expected=400)
assert replacement not in repr(all_records) and audit_password not in repr(all_records)
print("通过：人员资料、账号操作记录、分页、失败不留成功记录和口令不入审计")

report = "/fixture-statistics"
administrator = login("admin")
request(operator, report, expected=403)
request(Client(BASE), report, expected=401)
for criteria in ("state=OTHER", "idleDays=-1", "idleDays=1.5"):
    request(manager, report + "?" + criteria, expected=400)

all_stats = get(report)
assert all_stats["total"]["fixtures"] == whole["total"]
assert all_stats["total"]["idleFixtures"] == whole["counts"]["IDLE"]
assert {row["model"] for row in all_stats["models"]} == {"J", "K", "M", "T"}
assert sum(row["summary"]["fixtures"] for row in all_stats["models"]) == all_stats["total"]["fixtures"]
assert all_stats["total"]["idleSeconds"] >= all_stats["total"]["currentIdleSeconds"]

scoped = request(administrator, report + "?model=K&station=X&state=IDLE")
assert [row["model"] for row in scoped["models"]] == ["K"]
assert scoped["total"] == scoped["models"][0]["summary"]
assert scoped["total"]["fixtures"] == scoped["total"]["idleFixtures"] == 1
assert get(report + "?model=K&station=Y")["total"]["fixtures"] == 0
assert get(report + "?model=M&station=A&idleDays=1")["models"] == []
occupied_stats = get(report + "?state=BORROWED")["total"]
assert occupied_stats["fixtures"] == whole["counts"]["BORROWED"]
assert occupied_stats["idleFixtures"] == occupied_stats["currentIdleSeconds"] == 0
print("通过：按型号、工位、状态及闲置天数汇总、空结果和统计权限")
check_statistics(manager)
