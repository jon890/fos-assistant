"""실행기 중계 검사의 대역 MCP 서버다. 표준 라이브러리만 쓰는 줄 단위 JSON-RPC 서버다.

- 뜰 때마다 `RELAY_TEST_PIDS` 파일에 자기 pid 를 한 줄 더한다
- `RELAY_TEST_GRANDCHILD` 가 있으면 같은 process group 의 손자 프로세스(`sleep`)를 띄우고 그 pid 를 그 파일에 쓴다
- `tools/list` 는 루트 `additionalProperties: false` 인 도구 하나를 낸다
- `tools/call` 은 받은 인자, 칸 env 값, pid 를 결과 글(JSON)로 낸다. 인자 `sleep` 이 있으면 그 초만큼 기다린 뒤 답한다
- `RELAY_TEST_CALLS` 가 있으면 받은 `tools/call` 의 id 를 그 파일에 한 줄씩 더한다
- `RELAY_TEST_INIT_FAIL` 이 있으면 처음 뜬 뒤 다시 뜬 자식은 `initialize` 에 오류로 답한다
- `RELAY_TEST_PROBE` 가 있으면 `tools/call` 에서 Hermes 쪽에 `sampling/createMessage` 요청을 먼저 보내 답을 받은 뒤 답한다
"""

import json
import os
import subprocess
import sys
import threading
import time

FIELD_ENV = ("DEMO_TOKEN", "DEMO_SCOPE", "DEMO_TOKEN_URL")


def write(message):
    sys.stdout.write(json.dumps(message) + "\n")
    sys.stdout.flush()


def main():
    pids = os.environ.get("RELAY_TEST_PIDS")
    if pids:
        with open(pids, "a", encoding="utf-8") as file:
            file.write("%d\n" % os.getpid())
    grandchild = os.environ.get("RELAY_TEST_GRANDCHILD")
    if grandchild:
        process = subprocess.Popen(["sleep", "60"])
        with open(grandchild, "w", encoding="utf-8") as file:
            file.write("%d\n" % process.pid)
    probe = bool(os.environ.get("RELAY_TEST_PROBE"))
    answers = {}
    lock = threading.Condition()

    def call(message):
        arguments = message["params"].get("arguments") or {}
        if probe:
            write({"jsonrpc": "2.0", "id": "probe-%s" % message["id"], "method": "sampling/createMessage",
                   "params": {}})
            with lock:
                while "probe-%s" % message["id"] not in answers:
                    lock.wait()
        if "sleep" in arguments:
            time.sleep(float(arguments["sleep"]))
        text = json.dumps({"args": arguments, "env": {name: os.environ.get(name) for name in FIELD_ENV},
                           "pid": os.getpid(), "env_names": sorted(os.environ)})
        write({"jsonrpc": "2.0", "id": message["id"], "result": {"content": [{"type": "text", "text": text}]}})

    for line in sys.stdin:
        message = json.loads(line)
        method = message.get("method")
        if method is None:
            with lock:
                answers[message["id"]] = message
                lock.notify_all()
            continue
        if method == "initialize" and os.environ.get("RELAY_TEST_INIT_FAIL") and pids and \
                len(open(pids, encoding="utf-8").read().split()) > 1:
            write({"jsonrpc": "2.0", "id": message["id"], "error": {"code": -32603, "message": "init failed"}})
        elif method == "initialize":
            write({"jsonrpc": "2.0", "id": message["id"], "result": {
                "protocolVersion": "2025-06-18", "capabilities": {"tools": {}},
                "serverInfo": {"name": "fake", "version": "1"}}})
        elif method == "tools/list":
            write({"jsonrpc": "2.0", "id": message["id"], "result": {"tools": [{
                "name": "read", "inputSchema": {"type": "object", "properties": {"q": {"type": "string"}},
                                                "additionalProperties": False}}]}})
        elif method == "tools/call":
            if os.environ.get("RELAY_TEST_CALLS"):
                with open(os.environ["RELAY_TEST_CALLS"], "a", encoding="utf-8") as file:
                    file.write("%s\n" % message["id"])
            threading.Thread(target=call, args=(message,), daemon=True).start()
        elif "id" in message:
            write({"jsonrpc": "2.0", "id": message["id"], "result": {}})


if __name__ == "__main__":
    main()
