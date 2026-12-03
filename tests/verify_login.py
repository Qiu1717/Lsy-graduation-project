"""Starts an isolated server and verifies authentication and the workshop flow."""
import argparse
import os
from pathlib import Path
import secrets
import socket
import subprocess
import sys
import tempfile
import time
import urllib.error
import urllib.request
from session_client import Client

ROOT = Path(__file__).resolve().parents[1]


def check(base, initial):
    guest = Client(base)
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
    limited.request("/me",expected=401)
    for _ in range(5):
        guest.login("lock_check","invalid",401)
    guest.login("lock_check",probe,401)
    env = dict(os.environ, DEMO_TEST_URL=base, PYTHONDONTWRITEBYTECODE="1")
    env.update({"DEMO_TEST_"+k.upper()+"_PASSWORD":v for k,v in permanent.items()})
    subprocess.run([sys.executable,str(ROOT/"tests/demo_flow.py")],env=env,check=True)
    print("PASS: login, first use, password policy, session rotation/revocation, logout, role checks, CSRF, account lock")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--jar",type=Path,default=ROOT/"target/fixture-demo-0.1.0.jar")
    parser.add_argument("--java",default="java")
    args = parser.parse_args()
    # Resolve the JVM itself so terminating a Windows launcher cannot leave the server running.
    settings = subprocess.run([args.java,"-XshowSettings:properties","-version"],capture_output=True,
                              text=True,errors="replace",check=True)
    home = next(l.split("=",1)[1].strip() for l in settings.stderr.splitlines() if l.strip().startswith("java.home ="))
    java = Path(home)/"bin"/("java.exe" if os.name=="nt" else "java")
    initial = {k:secrets.token_urlsafe(24) for k in ("admin","manager","operator")}
    env = {**os.environ, **{"FIXTURE_INITIAL_"+k.upper():v for k,v in initial.items()}}
    with socket.socket() as listener:
        listener.bind(("127.0.0.1",0))
        port = listener.getsockname()[1]
    base = "http://127.0.0.1:"+str(port)
    with tempfile.TemporaryDirectory() as directory:
        logpath = Path(directory)/"server.log"
        with logpath.open("wb") as log:
            proc = subprocess.Popen([str(java),"-jar",str(args.jar.resolve()),"--server.address=127.0.0.1",
                                     "--server.port="+str(port),
                                     "--spring.datasource.url=jdbc:h2:mem:login;MODE=MySQL;DATABASE_TO_LOWER=TRUE",
                                     "--spring.profiles.active=default"], cwd=directory,env=env,
                                    stdout=log,stderr=subprocess.STDOUT)
            try:
                for _ in range(150):
                    if proc.poll() is not None:
                        raise RuntimeError(logpath.read_text(errors="replace")[-3000:])
                    try:
                        response=Client(base).login("manager",initial["manager"])
                        if response["mustChange"]: break
                    except (OSError, AssertionError): time.sleep(.2)
                else: raise RuntimeError("Test service did not initialize")
                check(base,initial)
            finally:
                if proc.poll() is None:
                    proc.terminate()
                    proc.wait(timeout=15)


if __name__ == "__main__":
    main()
