"""在独立的 H2 或 MySQL 中验证登录及车间业务。"""
import argparse
from contextlib import ExitStack, contextmanager, nullcontext
import os
from pathlib import Path
import secrets
import subprocess
import sys
import tempfile
import time
from mysql_runtime import finish, free_port, mysql_runtime
from session_client import Client

ROOT = Path(__file__).resolve().parents[1]


def check(base, initial):
    guest = Client(base)
    assert guest.request("/login-options") == []
    token = guest.request("/csrf")["token"]
    assert token and any(c.name == "JSESSIONID" for c in guest.cookies)
    before = next(iter(guest.cookies)).value
    guest.request("/workspace", expected=401)
    guest.request("/login", {"username": "manager", "password": initial["manager"]}, 403, csrf=False)
    guest.login("manager", "Demo1234", 401)
    assert guest.login("manager", initial["manager"])["mustChange"]
    cookie = next(iter(guest.cookies))
    assert cookie.value != before and cookie.has_nonstandard_attr("HttpOnly")
    assert cookie.get_nonstandard_attr("SameSite").lower() == "strict"
    guest.request("/workspace", expected=403)
    guest.request("/password", {"currentPassword":initial["manager"], "newPassword":"short"}, 400)

    permanent = {}
    for code, password in initial.items():
        first, second = Client(base), Client(base)
        assert first.login(code,password)["mustChange"]
        second.login(code,password)
        permanent[code] = secrets.token_urlsafe(24)
        first.request("/password", {"currentPassword":password, "newPassword":permanent[code]})
        second.request("/workspace",expected=401)
        first.request("/me",expected=401)
        first.login(code,password,401)
        assert not first.login(code,permanent[code])["mustChange"]
        first.request("/logout",{})
        first.request("/me",expected=401)

    admin, worker = Client(base), Client(base)
    admin.login("admin",permanent["admin"])
    original_name = admin.request("/me")["name"]
    admin.request("/profile", {"name":"旧标签页"}, 401, account="operator")
    assert admin.request("/me", account="admin")["name"] == original_name
    worker.login("operator",permanent["operator"])
    worker.request("/accounts/manager/password", {"password":secrets.token_urlsafe(24)}, 403)
    reset = secrets.token_urlsafe(24)
    admin.request("/accounts/operator/password", {"password":reset}, 403)
    admin.request("/accounts/operator/password", {"password":reset,"currentPassword":permanent["admin"]})
    worker.request("/workspace",expected=401)
    assert worker.login("operator",reset)["mustChange"]
    worker.request("/password", {"currentPassword":reset, "newPassword":permanent["operator"]})
    admin.request("/profile", {"name":"测试"}, 403, csrf=False)

    probe = secrets.token_urlsafe(24)
    admin.request("/accounts", {"code":"lock_check", "name":"测试", "role":"OPERATOR",
                               "password":probe,"currentPassword":permanent["admin"]})
    limited = Client(base)
    limited.login("lock_check",probe)
    admin.request("/accounts/lock_check/role", {"role":"MANAGER","currentPassword":permanent["admin"]})
    recent = admin.request("/workspace")["accountChanges"]
    assert recent[0]["accountCode"] == "lock_check" and recent[0]["actionName"] == "ROLE_CHANGED"
    assert set(recent[0]) == {"id", "accountCode", "actor", "actionName", "happened"}
    for code in ("manager", "operator"):
        session = Client(base)
        session.login(code, permanent[code])
        assert "accountChanges" not in session.request("/workspace")
    limited.request("/me",expected=401)
    for _ in range(5):
        guest.login("lock_check","invalid",401)
    guest.login("lock_check",probe,401)
    env = dict(os.environ, DEMO_TEST_URL=base, PYTHONDONTWRITEBYTECODE="1")
    env.update({"DEMO_TEST_"+k.upper()+"_PASSWORD":v for k,v in permanent.items()})
    subprocess.run([sys.executable,str(ROOT/"tests/demo_flow.py")],env=env,check=True)
    print("通过：登录、首次改密、会话更新与失效、角色校验、CSRF 和登录锁定")
    return permanent


@contextmanager
def application(java, jar, directory, initial, database, mode="demo", file_h2=False):
    port = free_port()
    base = f"http://127.0.0.1:{port}"
    env = {**os.environ, "FIXTURE_BOOTSTRAP_MODE": mode}
    for role in ("ADMIN", "MANAGER", "OPERATOR"):
        env.pop(f"FIXTURE_INITIAL_{role}",None)
    env.update({f"FIXTURE_INITIAL_{role.upper()}": password for role, password in initial.items()})
    command = [str(java), "-jar", str(jar), "--server.address=127.0.0.1", f"--server.port={port}"]
    if database:
        command.append("--spring.profiles.active=mysql")
        env.update(database)
    else:
        h2 = "file:./bootstrap;WRITE_DELAY=0" if file_h2 else "mem:login"
        command.extend(["--spring.profiles.active=default",
                        f"--spring.datasource.url=jdbc:h2:{h2};MODE=MySQL;DATABASE_TO_LOWER=TRUE"])
    logpath = directory / f"server-{port}.log"
    with logpath.open("wb") as log:
        proc = subprocess.Popen(command,cwd=directory,env=env,stdout=log,stderr=subprocess.STDOUT)
        try:
            yield proc, base, logpath
        finally:
            finish(proc)


def ready_session(proc, base, logpath, password, must_change, database, account="manager"):
    for _ in range(150):
        if proc.poll() is not None:
            log = logpath.read_text(errors="replace")[-4000:]
            if database:
                log = log.replace(database["DEMO_DB_PASSWORD"],"[已隐藏]")
            raise RuntimeError(log)
        client = Client(base)
        try:
            if client.login(account,password)["mustChange"] == must_change:
                return client
        except (OSError,AssertionError):
            pass
        time.sleep(.2)
    raise RuntimeError("测试服务在规定时间内未完成初始化")


def check_empty(admin, base, initial_password):
    assert Client(base).request("/login-options") == []
    def set_password(client, code, current):
        personal = secrets.token_urlsafe(24)
        client.request("/password", {"currentPassword": current, "newPassword": personal})
        assert not client.login(code,personal)["mustChange"]
        return personal

    admin.request("/workspace",expected=403)
    personal_admin = set_password(admin,"admin",initial_password)
    empty = admin.request("/workspace")
    assert [account["code"] for account in empty["accounts"]] == ["admin"]
    for key in ("stations", "models", "fixtures", "orders", "lines", "fits", "modelFits", "recent"):
        assert not empty[key]
    assert admin.request("/fixtures")["total"] == 0
    assert admin.request("/fixture-statistics")["total"]["fixtures"] == 0

    clients = {}
    for code, name, role in (("fixture_lead","工装班长","MANAGER"),("fixture_user","车间操作员","OPERATOR")):
        temporary = secrets.token_urlsafe(24)
        admin.request("/accounts", {"code": code, "name": name, "role": role, "password": temporary,
                                    "currentPassword": personal_admin})
        client = Client(base)
        assert client.login(code,temporary)["mustChange"]
        set_password(client,code,temporary)
        clients[role] = client
    manager, operator = clients["MANAGER"], clients["OPERATOR"]
    manager.request("/stations", {"code": "ST-01", "name": "装配工位"})
    manager.request("/models", {"code": "MODEL-01", "name": "定位夹具", "stations": ["ST-01"]})
    manager.request("/fixtures", {"code": "ITEM-01", "model": "MODEL-01", "location": "货架 01",
                                  "stations": ["ST-01"]})
    manager.request("/orders", {"code": "ORDER-01", "station": "ST-01", "operator": "fixture_user",
                                "lines": [{"model": "MODEL-01", "quantity": 1}]})
    plan = manager.request("/orders/ORDER-01/plan")
    assert [f["code"] for f in plan["matches"][0]["candidates"]] == ["ITEM-01"]
    manager.request("/orders/ORDER-01/assign", {"fixtures": ["ITEM-01"], "revision": 0})
    for action in ("borrow", "return"):
        operator.request("/fixtures/ITEM-01/actions", {"action": action, "orderCode": "ORDER-01"})
    assert manager.request("/orders/ORDER-01/plan")["job"]["status"] == "DONE"
    assert [e["actionName"] for e in admin.request("/orders/ORDER-01/history")] == ["完好归还", "登记领用", "确认分配"]
    assert admin.request("/fixture-statistics")["total"]["fixtures"] == 1
    print("通过：管理员首次改密、自建人员、工位、型号和夹具，完成首单分配、领用和归还")
    return personal_admin


def verify_empty(java, jar, directory, database):
    with application(java,jar,directory,{},database,"empty",file_h2=True) as (proc,_,logpath):
        assert proc.wait(timeout=45) != 0
        assert b"FIXTURE_INITIAL_ADMIN" in logpath.read_bytes()
    print("通过：缺少首个管理员的临时口令时，空库初始化终止")

    initial = {"admin": secrets.token_urlsafe(24)}
    with ExitStack() as apps:
        first = apps.enter_context(application(java,jar,directory,initial,database,"empty",file_h2=True))
        second = apps.enter_context(application(java,jar,directory,initial,database,"empty")) if database else None
        proc,base,logpath = first
        admin = ready_session(proc,base,logpath,initial["admin"],True,database,"admin")
        if second:
            ready_session(*second,initial["admin"],True,database,"admin")
            print("通过：两个 MySQL 应用实例同时启动后共享同一首个管理员")
        personal_admin = check_empty(admin,base,initial["admin"])
        before = admin.request("/workspace")
    with application(java,jar,directory,{},database,file_h2=True) as (proc,base,logpath):
        admin = ready_session(proc,base,logpath,personal_admin,False,database,"admin")
        assert admin.request("/workspace") == before
        assert admin.request("/orders/ORDER-01/history")
    print("通过：撤去初始口令并以默认模式重启后，保留已录入数据")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--jar",type=Path,default=ROOT/"target/fixture-demo-0.1.0.jar")
    parser.add_argument("--java",default="java")
    parser.add_argument("--mysql-bin",type=Path,help="MySQL 8 的 bin 目录，提供后使用独立的 MySQL 数据目录")
    parser.add_argument("--bootstrap-empty",action="store_true",help="验收空库建档、首张工单和无初始口令重启")
    args = parser.parse_args()
    # 使用实际 JVM 路径，关闭测试进程时也能覆盖 Windows 启动器的情况。
    settings = subprocess.run([args.java,"-XshowSettings:properties","-version"],capture_output=True,
                              text=True,errors="replace",check=True)
    home = next(l.split("=",1)[1].strip() for l in settings.stderr.splitlines() if l.strip().startswith("java.home ="))
    java = Path(home)/"bin"/("java.exe" if os.name=="nt" else "java")
    initial = {k:secrets.token_urlsafe(24) for k in ("admin","manager","operator")}
    jar = args.jar.resolve(strict=True)
    with tempfile.TemporaryDirectory() as directory:
        directory = Path(directory)
        runtime = mysql_runtime(args.mysql_bin,directory) if args.mysql_bin else nullcontext()
        with runtime as database:
            if args.bootstrap_empty:
                verify_empty(java,jar,directory,database)
                return
            with application(java,jar,directory,initial,database) as (proc,base,logpath):
                ready_session(proc,base,logpath,initial["manager"],True,database)
                permanent = check(base,initial)
                if database:
                    manager = Client(base)
                    manager.login("manager",permanent["manager"])
                    before = manager.request("/workspace")
                    order_history = manager.request("/orders/WO-001/history")
                    fixture_events = manager.request("/fixtures/F-01/history")["events"]
                    admin = Client(base)
                    admin.login("admin",permanent["admin"])
                    account_history = admin.request("/accounts/shift/history")
            if database:
                with application(java,jar,directory,initial,database) as (proc,base,logpath):
                    manager = ready_session(proc,base,logpath,permanent["manager"],False,database)
                    assert manager.request("/workspace") == before
                    assert order_history and manager.request("/orders/WO-001/history") == order_history
                    assert fixture_events and manager.request("/fixtures/F-01/history")["events"] == fixture_events
                    admin = Client(base)
                    admin.login("admin",permanent["admin"])
                    assert account_history["total"] and admin.request("/accounts/shift/history") == account_history
                print("通过：MySQL 中的账号、工单、夹具履历与账号操作记录在应用重启后保留")


if __name__ == "__main__":
    main()
