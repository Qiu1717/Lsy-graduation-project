"""构建 JAR，执行 npm ci --prefix tests/browser 后，用本机 Chrome 验收三角色操作。"""
import argparse
import json
import os
from pathlib import Path
import secrets
import subprocess
import tempfile

from verify_login import ROOT, application, ready_session


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--bootstrap-empty", action="store_true", help="从空台账创建人员、工位、型号和实物")
    mode = "empty" if parser.parse_args().bootstrap_empty else "demo"
    jar = (ROOT / "target/fixture-demo-0.1.0.jar").resolve(strict=True)
    # 直接运行实际 JVM，避免 Windows 上关闭启动器后残留子进程。
    settings = subprocess.run(["java", "-XshowSettings:properties", "-version"],
                              capture_output=True, text=True, errors="replace", check=True)
    home = next(line.split("=", 1)[1].strip() for line in settings.stderr.splitlines()
                if line.strip().startswith("java.home ="))
    java = Path(home) / "bin" / ("java.exe" if os.name == "nt" else "java")
    roles = ("admin",) if mode == "empty" else ("manager", "operator", "admin")
    initial = {role: secrets.token_urlsafe(24) for role in roles}
    os.environ["FIXTURE_LOGIN_DEMO_SHORTCUTS"] = "true"
    with tempfile.TemporaryDirectory() as directory:
        with application(java, jar, Path(directory), initial, database=None, mode=mode) as (proc, base, log):
            if base.endswith(":18761"):
                raise RuntimeError("不能使用演示端口进行测试")
            ready_session(proc, base, log, initial["admin"], True, database=None, account="admin")
            subprocess.run(["node", str(ROOT / "tests/browser/flow.cjs")], check=True,
                           input=json.dumps({"base": base, "initial": initial, "mode": mode}), text=True)


if __name__ == "__main__":
    main()
