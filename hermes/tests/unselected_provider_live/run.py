"""고정 Hermes 의 gateway 로 이름만 있는 기본 제공자를 실측한다(hermes/docs/contract/runs-api.md 「기본 제공자가 먼저 준비된다」).

profile 틀의 `providers` 와 `compression` 을 그대로 쓰고 주소만 기록 서버로 바꾼다. 밖으로 나가는 요청은 없다.
"""

import base64
import contextlib
import http.server
import json
import os
from pathlib import Path
import socket
import subprocess
import sys
import tempfile
import threading
import time
import urllib.error
import urllib.request

import yaml

HERMES = Path(__file__).resolve().parents[2]
UNSELECTED = "fos-unselected"
# 가짜 제공자의 문맥 한도다. 이 길이를 넘는 대화 요청은 실제 제공자처럼 거절한다.
WINDOW = 64_000
SUMMARY_MARK = "TURNS TO SUMMARIZE"
KEY = "k" * 48


class FakeProvider(http.server.BaseHTTPRequestHandler):
    """모델 호출을 기록하고 답하는 가짜 제공자다. `unselected` 서버는 기록만 하고 거절한다."""

    def log_message(self, *args):
        pass

    def answer(self, body, code=200):
        raw = json.dumps(body).encode()
        self.send_response(code)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(raw)))
        self.end_headers()
        self.wfile.write(raw)

    def do_GET(self):
        # 틀의 context_length 를 Hermes 가 읽지 않으면 이 값이 쓰여 긴 대화 검사가 실패한다.
        name = UNSELECTED if self.server.unselected else "chosen-model"
        self.answer({"object": "list", "data": [{"id": name, "object": "model", "context_length": WINDOW}]})

    def do_POST(self):
        body = json.loads(self.rfile.read(int(self.headers.get("Content-Length", 0))) or b"{}")
        text = json.dumps(body.get("messages") or [])
        size, summary = len(text) // 4, SUMMARY_MARK in text and not body.get("tools")
        self.server.calls.append({"model": body.get("model"), "summary": summary})
        if self.server.unselected or (summary and self.server.summary_fails):
            return self.answer({"error": {"message": "fixture rejected", "type": "invalid_request_error"}}, 400)
        if size > WINDOW:
            return self.answer({"error": {
                "message": f"This model's maximum context length is {WINDOW} tokens. Your messages resulted in {size} tokens.",
                "type": "invalid_request_error", "code": "context_length_exceeded"}}, 400)
        usage = {"prompt_tokens": size, "completion_tokens": 5, "total_tokens": size + 5}
        head = {"id": "x", "created": 1, "model": body.get("model")}
        message = {"role": "assistant", "content": "pong"}
        if not body.get("stream"):
            return self.answer({**head, "object": "chat.completion", "usage": usage,
                                "choices": [{"index": 0, "message": message, "finish_reason": "stop"}]})
        self.send_response(200)
        self.send_header("Content-Type", "text/event-stream")
        self.end_headers()
        for choices, tokens in (([{"index": 0, "delta": message, "finish_reason": None}], None),
                                ([{"index": 0, "delta": {}, "finish_reason": "stop"}], usage)):
            chunk = {**head, "object": "chat.completion.chunk", "choices": choices, "usage": tokens}
            self.wfile.write(f"data: {json.dumps(chunk)}\n\n".encode())
        self.wfile.write(b"data: [DONE]\n\n")


@contextlib.contextmanager
def provider(unselected):
    with http.server.ThreadingHTTPServer(("127.0.0.1", 0), FakeProvider) as server:
        server.calls, server.unselected, server.summary_fails = [], unselected, False
        thread = threading.Thread(target=server.serve_forever)
        thread.start()
        try:
            yield server
        finally:
            server.shutdown()
            thread.join()


def exhausted_codex():
    """한도가 풀리기 전인 ChatGPT 구독 계정 하나다. 토큰은 서명 없는 가짜 값이다."""
    now = time.time()

    def part(value):
        return base64.urlsafe_b64encode(json.dumps(value).encode()).decode().rstrip("=")

    return {"version": 1, "active_provider": "openai-codex", "providers": {}, "credential_pool": {"openai-codex": [{
        "id": "fixture", "label": "fixture", "auth_type": "oauth", "priority": 0, "source": "manual:device_code",
        "access_token": ".".join((part({"alg": "none"}), part({"exp": int(now) + 432000}), "x")), "refresh_token": "fixture",
        "base_url": "https://chatgpt.com/backend-api/codex", "last_status": "exhausted", "last_status_at": now,
        "last_error_code": 429, "last_error_reason": "usage_limit_reached",
        "last_error_message": "The usage limit has been reached", "last_error_reset_at": now + 86400, "request_count": 0}]}}


def write_home(home, chosen, unselected):
    template = yaml.safe_load((HERMES / "profile-template/config.yaml.template").read_text(encoding="utf-8"))
    providers = template["providers"]
    providers[UNSELECTED]["base_url"] = f"http://127.0.0.1:{unselected.server_port}/v1"
    providers["chosen"] = {"base_url": f"http://127.0.0.1:{chosen.server_port}/v1", "api_key": "fixture",
                           "models": {"chosen-model": {"context_length": WINDOW}}}
    home.mkdir()
    (home / "config.yaml").write_text(yaml.safe_dump({
        "model": {"provider": UNSELECTED, "default": UNSELECTED}, "providers": providers,
        "compression": template["compression"], "fallback_providers": template["fallback_providers"],
        "platform_toolsets": {"api_server": ["no_mcp"]}, "model_catalog": {"enabled": False},
        "auxiliary": {"title_generation": {"enabled": False}}}))
    (home / "auth.json").write_text(json.dumps(exhausted_codex()))
    # 기동 중 모델과 플러그인 목록을 최신화하는 외부 조회를 막는다.
    (home / "cache").mkdir()
    (home / "cache/plugin-catalog.json").write_text('{"entries": [], "removed": []}')
    (home / "models_dev_cache.json").write_text('{"fixture": {"id": "fixture", "models": {}}}')


class Gateway:
    def __init__(self, port, process):
        self.base, self.process = f"http://127.0.0.1:{port}", process

    def call(self, path, body=None, raw=False):
        request = urllib.request.Request(
            self.base + path, data=json.dumps(body).encode() if body else None,
            headers={"Authorization": f"Bearer {KEY}", "Content-Type": "application/json"})
        with urllib.request.urlopen(request, timeout=20) as response:
            return response.read().decode() if raw else json.load(response)

    def wait(self, action, ready, seconds):
        deadline = time.monotonic() + seconds
        while time.monotonic() < deadline:
            assert self.process.poll() is None, f"gateway 종료 코드 {self.process.returncode}"
            try:
                result = action()
            except (ConnectionError, urllib.error.URLError) as error:
                if isinstance(error, urllib.error.HTTPError):
                    raise
            else:
                if ready(result):
                    return result
            time.sleep(0.1)
        raise AssertionError("gateway 응답 대기 시간 초과")

    def run(self, text, session, name="chosen", model="chosen-model"):
        run_id = self.call("/v1/runs", {"input": text, "session_id": session, "provider": name, "model": model})["run_id"]
        result = self.wait(lambda: self.call(f"/v1/runs/{run_id}"),
                           lambda it: it["status"] in {"completed", "failed", "cancelled"}, 30)
        return run_id, result


@contextlib.contextmanager
def gateway(root):
    with socket.socket() as listener:
        listener.bind(("127.0.0.1", 0))
        port = listener.getsockname()[1]
    env = {"HOME": str(root), "HERMES_HOME": str(root / ".hermes"), "PATH": os.defpath, "TMPDIR": str(root),
           "NO_PROXY": "127.0.0.1,localhost", "HTTP_PROXY": "http://127.0.0.1:9", "HTTPS_PROXY": "http://127.0.0.1:9",
           "API_SERVER_ENABLED": "true", "API_SERVER_KEY": KEY, "API_SERVER_HOST": "127.0.0.1", "API_SERVER_PORT": str(port)}
    if os.environ.get("PYTHONPATH"):
        env["PYTHONPATH"] = os.environ["PYTHONPATH"]
    log = root / "gateway.log"
    with log.open("w") as output, subprocess.Popen(
        [sys.executable, "-m", "hermes_cli.main", "gateway", "run"], env=env, stdout=output, stderr=subprocess.STDOUT,
    ) as process:
        try:
            live = Gateway(port, process)
            live.wait(lambda: live.call("/health"), bool, 60)
            yield live
        except BaseException:
            print(log.read_text()[-6000:], file=sys.stderr)
            raise
        finally:
            if process.poll() is None:
                process.terminate()
                try:
                    process.wait(timeout=10)
                except subprocess.TimeoutExpired:
                    process.kill()
                    process.wait()


def long_turn(index):
    return f"part {index} " + "lorem ipsum dolor " * 1900


def check(root, chosen, unselected):
    write_home(root / ".hermes", chosen, unselected)
    with gateway(root) as live:
        # ChatGPT 의 한도가 찬 상태에서도 다른 제공자를 고른 실행은 답한다.
        _, answered = live.run("ping", "chosen-while-exhausted")
        assert answered["status"] == "completed" and answered["output"] == "pong", answered
        assert [call["model"] for call in chosen.calls] == ["chosen-model"], chosen.calls

        # 한도가 찬 ChatGPT 나 토큰이 없는 제공자를 고른 실행은 실패로 남고, 다른 제공자로 넘어가지 않는다.
        chosen.calls.clear()
        run_id, blocked = live.run("ping", "exhausted", "openai-codex", "gpt-5.5")
        assert blocked["status"] == "failed", blocked
        # Control Plane 이 한도 안내를 고르는 글이다(HermesRunResult.QUOTA_EXHAUSTED).
        assert "quota exhausted (429)" in live.call(f"/v1/runs/{run_id}/events", raw=True)
        _, signed_out = live.run("ping", "signed-out", "anthropic", "claude-sonnet-5-6")
        assert signed_out["status"] == "failed", signed_out
        assert chosen.calls == [], chosen.calls

        # 긴 대화의 요약은 고른 제공자가 맡는다.
        for index in range(10):
            _, turn = live.run(long_turn(index), "long")
            assert turn["status"] == "completed", (index, turn)
        assert any(call["summary"] for call in chosen.calls), "대화가 요약되지 않아 검사가 성립하지 않는다"

        # 요약이 끝내 실패하면 앞 내용을 버리고 성공하는 대신 실패로 남는다.
        chosen.calls.clear()
        chosen.summary_fails = True
        statuses = [live.run(long_turn(index), "summary-fails")[1]["status"] for index in range(9)]
        assert any(call["summary"] for call in chosen.calls), "요약을 시도하지 않아 검사가 성립하지 않는다"
        assert statuses[0] == "completed" and statuses[-1] == "failed", statuses
        assert "completed" not in statuses[statuses.index("failed"):], statuses

        # 이름만 있는 제공자로는 모델 요청이 하나도 나가지 않는다.
        assert unselected.calls == [], unselected.calls


if __name__ == "__main__":
    with tempfile.TemporaryDirectory(prefix="unselected-provider-live-") as tmp, provider(False) as real, provider(True) as named:
        check(Path(tmp), real, named)
    print("이름만 있는 기본 제공자 gateway 실측 통과")
