"""별도의 로컬 PostgreSQL·Redis와 시험 워커를 실행한다. 종료 시 이 프로세스가 만든 컨테이너만 정리한다."""
import os
from pathlib import Path
import secrets
import subprocess
import sys
import time
from urllib.parse import urlsplit


def docker(*args):
    return subprocess.check_output(["docker", *args], text=True).strip()


def start(build, output):
    if not os.getenv("GMS_KEY"):
        raise RuntimeError("GMS_KEY required")
    runtime = "--runtime" in sys.argv
    if runtime:
        jar = build / "backend/build/libs/platform.jar"
        if not jar.is_file():
            raise FileNotFoundError(jar)
        entry = ["-jar", str(jar)]
    else:
        cp = (build / "backend/build/worker.cp").read_text().strip()
        entry = ["-cp", cp, "com.team12.platform.PlatformApplication"]
    output.mkdir()
    password = secrets.token_hex(16)
    containers = []
    try:
        pg = docker("run", "-d", "--rm", "-p", "127.0.0.1::5432", "-e", "POSTGRES_USER=platform",
                    "-e", "POSTGRES_DB=qa125", "-e", f"POSTGRES_PASSWORD={password}",
                    "pgvector/pgvector:0.8.7-pg16-bookworm", "-c", "track_commit_timestamp=on")
        containers.append(pg)
        redis = docker("run", "-d", "--rm", "-p", "127.0.0.1::6379", "-e", f"REDIS_PASSWORD={password}",
                       "redis:7.4-alpine", "sh", "-c",
                       'exec redis-server --appendonly yes --appendfsync everysec --requirepass "$REDIS_PASSWORD"')
        containers.append(redis)
        port = docker("port", pg, "5432").split(":")[-1]
        redis_port = docker("port", redis, "6379").split(":")[-1]
        env = dict(os.environ, DB_URL=f"jdbc:postgresql://127.0.0.1:{port}/qa125", DB_USERNAME="platform",
                   DB_PASSWORD=password, REDIS_HOST="127.0.0.1", REDIS_PORT=redis_port, REDIS_PASSWORD=password,
                   GMS_ENABLED="true", QKOK_CLASSIFIER_AI_MAX_CONCURRENT_ROOMS="4")
        for _ in range(60):
            if subprocess.call(["docker", "exec", pg, "pg_isready", "-h", "localhost", "-U", "platform", "-d", "qa125"],
                               stdout=subprocess.DEVNULL) == 0:
                break
            time.sleep(.5)
        proxy = urlsplit(env.get("HTTPS_PROXY", ""))
        options = []
        if proxy.hostname and proxy.port:
            options.extend([f"-Dhttps.proxyHost={proxy.hostname}", f"-Dhttps.proxyPort={proxy.port}"])
        if Path("/etc/ssl/certs/java/cacerts").is_file():
            options.append("-Djavax.net.ssl.trustStore=/etc/ssl/certs/java/cacerts")
        command = ["java", "-Xmx768m", *options, *entry,
                   "--spring.profiles.active=persister,classifier", "--spring.main.web-application-type=none",
                   "--spring.flyway.enabled=true", "--logging.level.root=WARN",
                   "--logging.level.com.team12.platform.PlatformApplication=INFO"]
        with (output / "worker.log").open("w") as log:
            worker = subprocess.Popen(command, env=env, cwd=build, stdout=log, stderr=subprocess.STDOUT)
            try:
                for _ in range(120):
                    if worker.poll() is not None:
                        raise RuntimeError("Startup failed")
                    if "Started PlatformApplication" in (output / "worker.log").read_text():
                        break
                    time.sleep(.5)
                else:
                    raise TimeoutError("Worker startup")
                if runtime:
                    (output / "runtime").touch()
                print("Ready", flush=True)
                (output / "containers").write_text(pg + "\n" + redis + "\n")
                while not (output / "stop").exists() and worker.poll() is None:
                    time.sleep(1)
            finally:
                worker.terminate()
                worker.wait(timeout=45)
    finally:
        for cid in containers:
            docker("stop", cid)


if __name__ == "__main__":
    start(Path(sys.argv[1]).resolve(), Path(sys.argv[2]).resolve())
