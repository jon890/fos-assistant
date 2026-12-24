"""Spring의 실제 support·claim과 SDK 자식을 잇는 loopback 시험 fixture다."""

import asyncio
import http.server
import importlib
import json
import logging
import os
import pathlib
import shutil
import subprocess
import sys
import tempfile
import signal
import threading
import types
import urllib.parse
from unittest import mock

REPO = pathlib.Path(__file__).resolve().parents[5]
sys.path.insert(0, str(REPO / "hermes/plugins/dashboard-profile-api/tests"))
from test_connector_execute import ConnectorExecuteTest


def real_bun():
    """PATH 의 bun 이 mise 같은 shim 이면 HOME 없는 제한 env 에서 「No version is set」 으로 끝난다.
    bun 이 스스로 알리는 실행 파일 경로로 한 번 풀고, 풀지 못하면 PATH 의 bun 을 그대로 쓴다."""
    found = shutil.which("bun")
    try:
        resolved = subprocess.run([found or "bun", "-e", "console.log(process.execPath)"],
                                  capture_output=True, text=True, check=True, timeout=30).stdout.strip()
    except (OSError, subprocess.SubprocessError):
        return found
    return resolved if resolved and os.path.isabs(resolved) and os.access(resolved, os.X_OK) else found


class Fixture(ConnectorExecuteTest):
    def setUp(self):
        if not (REPO / "connectors/tossinvest/node_modules").is_dir():
            raise RuntimeError("tossinvest 의존성이 없다. "
                               "bun install --frozen-lockfile --cwd connectors/tossinvest 를 먼저 돌린다.")
        self.temporary = tempfile.TemporaryDirectory(prefix="fos-producer-")
        self.base = pathlib.Path(self.temporary.name).resolve()
        self.addCleanup(self.temporary.cleanup)
        self.trade = subprocess.Popen(["bun", str(REPO / "test/e2e/financial/trading_http.ts")],
                                      stdin=subprocess.PIPE, stdout=subprocess.PIPE, text=True)
        self.addCleanup(self.stop_trade)
        self.destination = self.counter()["url"]
        generated = subprocess.run(["bun", str(REPO / "connectors/tossinvest/tests/fixtures/trading-entry.ts"),
                                    "--generate", self.destination], capture_output=True, text=True, check=True)
        self.connector_root = pathlib.Path(generated.stdout.strip()).resolve()
        self.addCleanup(shutil.rmtree, self.connector_root)
        self.operator_list({"tossinvest": {"root": str(self.connector_root), "command": real_bun()}})
        type(self).profile_root = self.base / "profiles"
        self.profile_root.mkdir()
        self.guard_module = importlib.import_module(self.plugin.__name__ + ".connector_guard")
        self.guard = None
        self.profile_name = None
        self.prepares = self.executes = 0
        self.addCleanup(self.assert_no_child_left)
        os.environ["HERMES_DASHBOARD_PROFILE_API_SECRET"] = sys.argv[2]
        os.environ["FOS_CONNECTOR_EXECUTIONS_BASE_URL"] = sys.argv[1]

    def counter(self, **command):
        self.trade.stdin.write(json.dumps(command) + "\n")
        self.trade.stdin.flush()
        return json.loads(self.trade.stdout.readline())

    def stop_trade(self):
        self.trade.stdin.close()
        self.trade.wait(timeout=10)

    def configure(self, body):
        self.guard = body["guard"]
        self.profile_name = body["profile"]
        profile = self.profile_root / self.profile_name
        profile.mkdir(exist_ok=True)
        self.profile = profile
        (profile / self.plugin.MANAGED_MARKER).touch()
        (profile / ".env").write_text("TOSSINVEST_CLIENT_ID=fake-client-id-for-tests\n"
                                      "TOSSINVEST_CLIENT_SECRET=fake-client-secret-for-tests\n"
                                      "TOSSINVEST_ACCOUNT_SEQ=7\n")
        manifest = self.plugin._connector_manifest("tossinvest")
        self.entry = {"server": manifest["server"], "mcp_server": "tossinvest", "allowlist_added": True,
                      "mode": "bind", "vault": "c1", "skills": list(manifest["skills"]), "guard": self.guard}
        (profile / self.plugin.CONNECTOR_STATE).write_text(json.dumps({"tossinvest": self.entry}))
        self.prepares = self.executes = 0
        self.counter(reset=True, mode=body.get("mode", "ok"))
        return {"ok": True}

    async def send(self, path, method, body=None, token="valid"):
        # 카탈로그는 `?include=standard` 를 싣고 온다. starlette 처럼 경로와 query 를 나눠 넘긴다.
        path, _, raw_query = path.partition("?")
        query = urllib.parse.parse_qs(raw_query)
        request = types.SimpleNamespace(url=types.SimpleNamespace(path=path), method=method, token=token,
            state=types.SimpleNamespace(), query_params=types.SimpleNamespace(getlist=lambda key: query.get(key, []),
                                                                              keys=lambda: list(query)))
        async def tree():
            return body
        async def raw():
            return json.dumps(body).encode()
        async def next_handler(current):
            return types.SimpleNamespace(status_code=401, body=b"null")
        request.json, request.body = tree, raw
        response = await self.gate(request, next_handler)
        return response.status_code, json.loads(response.body)

    def state(self):
        manifest = self.plugin._connector_manifest("tossinvest")
        state = self.guard_module._guard_support(self.profile_name, manifest, self.entry)
        return {"profile": self.profile_name, "policy_hook": True, "connectors": [{"plugin": "tossinvest",
            "enabled": True, "configured": True, "restart_required": False, "mode": "bind", "execution_guard": state}]}


Fixture.setUpClass()
logging.disable(logging.CRITICAL)
fixture = Fixture()
fixture.setUp()
# 운영 대시보드처럼 이벤트 루프 하나에서 요청을 처리한다. HTTP 스레드마다 asyncio.run 으로 새 루프를 만들면
# plugin 의 전역 asyncio.Lock 을 두 루프가 함께 잡을 때 기다린 요청이 멈추고, 그 뒤 이 프로세스의 요청이 모두 실패한다.
loop = asyncio.new_event_loop()
threading.Thread(target=loop.run_forever, daemon=True).start()
fixture.request = lambda path, method, body=None, token="valid": asyncio.run_coroutine_threadsafe(
    fixture.send(path, method, body, token), loop).result()


class Handler(http.server.BaseHTTPRequestHandler):
    def log_message(self, *args):
        pass

    def do_GET(self):
        self.handle_request()

    def do_POST(self):
        self.handle_request()

    def handle_request(self):
        body = json.loads(self.rfile.read(int(self.headers.get("Content-Length", "0"))) or "null")
        status = 200
        if self.path == "/fixture/configure":
            answer = fixture.configure(body)
        elif self.path == "/fixture/counters":
            answer = {**fixture.counter(), "prepare": fixture.prepares, "execute": fixture.executes}
        elif self.path == "/fixture/manifest-change":
            fixture.rewrite("assistant.json", lambda value: value.update(title="변경한 선언"))
            answer = {"ok": True}
        elif self.path.startswith("/api/connectors?"):
            answer = fixture.state()
        else:
            if self.path.endswith("/prepare"):
                fixture.prepares += 1
            if self.path.endswith("/execute"):
                fixture.executes += 1
            token = "valid" if self.headers.get("Authorization") == "Bearer " + sys.argv[2] else "wrong"
            status, answer = fixture.request(self.path, self.command, body, token=token)
        encoded = json.dumps(answer, ensure_ascii=False).encode()
        self.send_response(status)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(encoded)))
        # 닫는다고 헤더에 적는다. http.server 의 HTTP/1.0 응답은 연결을 닫으면서도 이를 적지 않아 JDK HttpClient 와 bun fetch 가 닫힌 연결을 재사용하다 EOF 로 끝난다.
        self.send_header("Connection", "close")
        self.end_headers()
        self.wfile.write(encoded)


server = http.server.ThreadingHTTPServer(("127.0.0.1", 0), Handler)
signal.signal(signal.SIGTERM, lambda signum, frame: threading.Thread(target=server.shutdown).start())
print(json.dumps({"url": "http://127.0.0.1:%d" % server.server_port}), flush=True)
try:
    server.serve_forever()
finally:
    server.server_close()
    loop.call_soon_threadsafe(loop.stop)
    fixture.doCleanups()
    Fixture.doClassCleanups()
