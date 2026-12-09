"""为集成回归启动只使用临时目录的 MySQL。"""
from contextlib import contextmanager
import os
from pathlib import Path
import secrets
import socket
import subprocess
import time


def free_port():
    with socket.socket() as listener:
        listener.bind(("127.0.0.1", 0))
        return listener.getsockname()[1]


def finish(proc):
    if proc.poll() is None:
        proc.terminate()
        try:
            proc.wait(timeout=15)
        except subprocess.TimeoutExpired:
            proc.kill()
            proc.wait(timeout=5)


@contextmanager
def mysql_runtime(bin_dir: Path, directory: Path):
    bin_dir = bin_dir.resolve()
    suffix = ".exe" if os.name == "nt" else ""
    server, client, admin = (bin_dir / (name + suffix) for name in ("mysqld", "mysql", "mysqladmin"))
    if not all(tool.is_file() for tool in (server, client, admin)):
        raise RuntimeError("--mysql-bin 须指向包含 mysqld、mysql 和 mysqladmin 的目录")

    mysql_dir = directory / "mysql"
    mysql_dir.mkdir()
    data_dir = mysql_dir / "data"
    log_path = mysql_dir / "mysql.log"
    args = [str(server), "--no-defaults", f"--basedir={bin_dir.parent}", f"--datadir={data_dir}",
            f"--log-error={log_path}"]
    initialize = subprocess.run([*args, "--initialize-insecure"], cwd=mysql_dir, capture_output=True, timeout=120)
    if initialize.returncode:
        log = log_path.read_text(errors="replace") if log_path.exists() else initialize.stderr.decode(errors="replace")
        raise RuntimeError("MySQL 初始化失败\n" + log[-3000:])

    port = free_port()
    root_password, password = (secrets.token_urlsafe(32) for _ in range(2))
    init_sql = mysql_dir / "init.sql"
    init_sql.write_text(
        f"ALTER USER 'root'@'localhost' IDENTIFIED BY '{root_password}';\n"
        "CREATE DATABASE fixture_test CHARACTER SET utf8mb4;\n"
        f"CREATE USER 'fixture_test'@'127.0.0.1' IDENTIFIED BY '{password}';\n"
        "GRANT SELECT,INSERT,UPDATE,DELETE,CREATE,REFERENCES ON fixture_test.* TO 'fixture_test'@'127.0.0.1';\n",
        encoding="ascii",
    )
    root_config = mysql_dir / "root.cnf"
    app_config = mysql_dir / "app.cnf"
    for config, username, secret in ((root_config, "root", root_password), (app_config, "fixture_test", password)):
        config.write_text(f"[client]\nuser={username}\npassword={secret}\n", encoding="ascii")

    network = ["--protocol=TCP", "--host=127.0.0.1", f"--port={port}", "--ssl-mode=REQUIRED", "--connect-timeout=2"]
    # Windows 禁用子监控进程，使超时清理只处理本次启动的服务。
    platform_options = ["--no-monitor"] if os.name == "nt" else []
    proc = subprocess.Popen([*args, "--bind-address=127.0.0.1", f"--port={port}", "--mysqlx=OFF",
                             "--skip-log-bin", f"--init-file={init_sql}", *platform_options],
                            cwd=mysql_dir, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    try:
        ready = None
        for _ in range(100):
            if proc.poll() is not None:
                break
            ready = subprocess.run([str(client), f"--defaults-file={app_config}", *network,
                                    "--database=fixture_test", "--batch", "--skip-column-names",
                                    "--execute=SELECT VERSION(),@@default_storage_engine"],
                                   cwd=mysql_dir, capture_output=True, text=True, timeout=5)
            if ready.returncode == 0:
                break
            time.sleep(.2)
        if ready is None or ready.returncode:
            log = log_path.read_text(errors="replace")[-3000:] if log_path.exists() else ""
            for secret in (root_password, password):
                log = log.replace(secret, "[已隐藏]")
            raise RuntimeError("临时 MySQL 未就绪\n" + log)
        version, engine = ready.stdout.strip().split("\t")
        if not version.startswith("8.") or engine.upper() != "INNODB":
            raise RuntimeError(f"验收需 MySQL 8 和 InnoDB，实际为 {version} / {engine}")
        print(f"MySQL {version} / {engine}",flush=True)
        yield {
            "DEMO_DB_URL": f"jdbc:mysql://127.0.0.1:{port}/fixture_test?sslMode=REQUIRED",
            "DEMO_DB_USER": "fixture_test",
            "DEMO_DB_PASSWORD": password,
        }
    finally:
        try:
            if proc.poll() is None:
                stopped = subprocess.run([str(admin), f"--defaults-file={root_config}", *network, "shutdown"],
                                         cwd=mysql_dir, capture_output=True, timeout=10)
                if stopped.returncode == 0:
                    proc.wait(timeout=10)
        finally:
            finish(proc)
