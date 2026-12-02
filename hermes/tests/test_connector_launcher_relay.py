"""실행기의 중계 동작을 검사한다(docs/features/platform/user-secret-store/design.md 의 「실행기」).

실행기를 실제 프로세스로 띄우고 Hermes 처럼 표준 입력에 MCP 메시지를 쓴다. 자식 자리에는 받은 인자와 env 를 결과로 내는
대역 서버(`relay_fake_server.py`)를, 값 받기 경로 자리에는 이 시험 안의 HTTP 서버를 둔다.
"""

import json
import os
import pathlib
import queue
import subprocess
import sys
import tempfile
import threading
import time
import unittest
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

HERE = pathlib.Path(__file__).resolve().parent
LAUNCHER = HERE.parent / "plugins/dashboard-profile-api/connector_launcher.py"
FAKE = HERE / "relay_fake_server.py"
SECRET = "relay-secret-value-1234"
OTHER_SECRET = "relay-secret-value-5678"
TOKEN_URL = "http://127.0.0.1:9/k-token"
TICKET = "T" * 43
# 다시 띄우기가 진행 중 요청을 기다리는 시간(30초)보다 짧아야 취소가 기다림을 풀었다고 본다.
DRAIN_LIMIT = 15


class ValuesServer:
    """값 받기 경로의 대역이다. 표식마다 `(상태, 본문)` 을 정하고 받은 요청 본문을 남긴다."""

    def __init__(self):
        self.answers = {}
        self.requests = []
        owner = self

        class Handler(BaseHTTPRequestHandler):
            def do_POST(self):
                body = json.loads(self.rfile.read(int(self.headers["Content-Length"])))
                owner.requests.append(body)
                status, answer, *delay = owner.answers.get(body.get("ticket"), (401, {"error": "ticket"}))
                if delay:
                    time.sleep(delay[0])
                raw = json.dumps(answer).encode()
                self.send_response(status)
                self.send_header("Content-Type", "application/json")
                self.send_header("Content-Length", str(len(raw)))
                self.end_headers()
                self.wfile.write(raw)

            def log_message(self, *args):
                pass

        self.server = ThreadingHTTPServer(("127.0.0.1", 0), Handler)
        threading.Thread(target=self.server.serve_forever, daemon=True).start()
        self.url = "http://127.0.0.1:%d/internal/connector-values" % self.server.server_address[1]

    def close(self):
        self.server.shutdown()
        self.server.server_close()


class Launched:
    """띄운 실행기다. 표준 출력을 줄마다 큐에 넣는다."""

    def __init__(self, args, env):
        self.process = subprocess.Popen([sys.executable, "-I", str(LAUNCHER), *args], stdin=subprocess.PIPE,
                                        stdout=subprocess.PIPE, stderr=subprocess.PIPE, env=env)
        self.lines = queue.Queue()
        threading.Thread(target=self._read, daemon=True).start()
        self.next_id = 0
        self.stderr = None

    def _read(self):
        for line in self.process.stdout:
            self.lines.put(json.loads(line))

    def send(self, message):
        self.process.stdin.write((json.dumps(message) + "\n").encode())
        self.process.stdin.flush()

    def receive(self, timeout=20):
        return self.lines.get(timeout=timeout)

    def request(self, method, params=None, timeout=20):
        self.next_id += 1
        self.send({"jsonrpc": "2.0", "id": self.next_id, "method": method, "params": params or {}})
        return self.until(self.next_id, timeout)

    def until(self, message_id, timeout=20):
        deadline = time.monotonic() + timeout
        while True:
            message = self.receive(max(0.1, deadline - time.monotonic()))
            if message.get("id") == message_id and "method" not in message:
                return message

    def close(self):
        if self.stderr is not None:
            return self.stderr
        try:
            self.process.stdin.close()
        except OSError:
            pass
        try:
            self.process.wait(20)
        except subprocess.TimeoutExpired:
            self.process.kill()
            self.process.wait()
        self.stderr = self.process.stderr.read().decode()
        self.process.stderr.close()
        return self.stderr


class RelayTest(unittest.TestCase):
    def setUp(self):
        self.tmp = pathlib.Path(tempfile.mkdtemp())
        self.addCleanup(lambda: __import__("shutil").rmtree(self.tmp, ignore_errors=True))
        self.values = ValuesServer()
        self.addCleanup(self.values.close)
        self.pids = self.tmp / "pids"
        self.stderr = ""

    def launch(self, fields=("token=DEMO_TOKEN", "scope=DEMO_SCOPE", "@oauth=DEMO_TOKEN_URL"), extra=None):
        env = {"PATH": "/usr/bin:/bin", "HOME": str(self.tmp), "RELAY_TEST_PIDS": str(self.pids),
               "FOS_ASSISTANT_CONNECTOR_VALUES_URL": self.values.url, "DEMO_TOKEN": "", "DEMO_SCOPE": "",
               "DEMO_TOKEN_URL": "", **(extra or {})}
        launched = Launched(["c7", "demo", *fields, "--", sys.executable, str(FAKE)], env)

        def finish():
            self.stderr = launched.close()
        self.addCleanup(finish)
        answer = launched.request("initialize", {"protocolVersion": "2025-06-18", "capabilities": {},
                                                 "clientInfo": {"name": "hermes", "version": "0"}})
        self.assertIn("result", answer)
        launched.send({"jsonrpc": "2.0", "method": "notifications/initialized"})
        return launched

    def call(self, launched, arguments, timeout=20):
        answer = launched.request("tools/call", {"name": "read", "arguments": arguments}, timeout)
        result = answer["result"]
        text = result["content"][0]["text"]
        return (json.loads(text) if not result.get("isError") else None), result, text

    def started(self):
        return [line for line in self.pids.read_text().splitlines() if line] if self.pids.exists() else []

    def assert_clean(self, *texts):
        for text in texts:
            for secret in (SECRET, OTHER_SECRET, TICKET, TOKEN_URL, self.values.url):
                self.assertNotIn(secret, text)

    def test_lists_tools_without_values_and_opens_closed_schema(self):
        """값 없이 뜬 자식이 도구 목록을 낸다. 루트 `additionalProperties: false` 를 지워 넘기고 값 받기를 부르지 않는다."""
        launched = self.launch()
        tools = launched.request("tools/list")["result"]["tools"]
        self.assertEqual([tool["name"] for tool in tools], ["read"])
        self.assertNotIn("additionalProperties", tools[0]["inputSchema"])
        self.assertEqual(self.values.requests, [])
        self.assertEqual(len(self.started()), 1)

    def test_call_with_ticket_restarts_child_with_values_and_strips_ticket(self):
        """표식 있는 호출은 값을 받아 자식을 다시 띄우고 표식을 뗀 인자로 넘긴다. 같은 값이면 다시 띄우지 않는다."""
        self.values.answers[TICKET] = (200, {"values": {"token": SECRET, "unknown": "x"}, "oauth_token_url": TOKEN_URL})
        launched = self.launch()
        payload, _, text = self.call(launched, {"q": "a", "_fos_credential": TICKET})
        self.assertEqual(payload["args"], {"q": "a"})
        self.assertEqual(payload["env"], {"DEMO_TOKEN": SECRET, "DEMO_SCOPE": "", "DEMO_TOKEN_URL": TOKEN_URL})
        self.assertFalse([name for name in payload["env_names"] if name.startswith("FOS_ASSISTANT_CONNECTOR_")])
        self.assertEqual(self.values.requests, [{"ticket": TICKET, "connection": "c7", "connector": "demo"}])
        self.assertEqual(len(self.started()), 2)

        again, _, _ = self.call(launched, {"q": "b", "_fos_credential": TICKET})
        self.assertEqual(again["pid"], payload["pid"])
        self.assertEqual(len(self.started()), 2)

    def test_changed_values_restart_child_on_next_call(self):
        """값을 바꾸면 다음 호출에서 새 자식이 새 값을 받는다(REQ10)."""
        self.values.answers[TICKET] = (200, {"values": {"token": SECRET}, "oauth_token_url": None})
        self.values.answers["U" * 43] = (200, {"values": {"token": OTHER_SECRET}, "oauth_token_url": None})
        launched = self.launch()
        first, _, _ = self.call(launched, {"_fos_credential": TICKET})
        second, _, _ = self.call(launched, {"_fos_credential": "U" * 43})
        self.assertEqual(second["env"]["DEMO_TOKEN"], OTHER_SECRET)
        self.assertNotEqual(first["pid"], second["pid"])
        # 다시 띄운 자식에 기억한 `initialize` 를 보냈으므로 도구 목록도 그대로 된다.
        self.assertEqual(launched.request("tools/list")["result"]["tools"][0]["name"], "read")

    def test_call_without_ticket_does_not_reach_child(self):
        """표식 없는 호출은 자식에 가지 않고 까닭 낱말을 담은 오류 결과다."""
        launched = self.launch()
        payload, result, text = self.call(launched, {"q": "a"})
        self.assertIsNone(payload)
        self.assertTrue(result["isError"])
        self.assertIn("(ticket_missing)", text)
        self.assertIn("\n다음 방법: ", text)
        self.assertEqual(len(self.started()), 1)

    def test_rejections_are_reason_words_without_values(self):
        """거절과 닿지 못함은 까닭 낱말로만 답하고 결과와 표준 오류에 값, 표식, 주소가 없다."""
        self.values.answers["A" * 43] = (409, {"error": "run_inactive"})
        self.values.answers["B" * 43] = (409, {"error": "reconnect_required"})
        self.values.answers["C" * 43] = (500, {"error": "Not A Word " + SECRET})
        self.values.answers["D" * 43] = (200, {"values": {"token": 3}})
        launched = self.launch()
        texts = []
        for ticket, word in (("A", "run_inactive"), ("B", "reconnect_required"), ("C", "http_500"),
                             ("D", "invalid_response")):
            _, result, text = self.call(launched, {"_fos_credential": ticket * 43})
            self.assertTrue(result["isError"])
            self.assertIn("(%s)" % word, text)
            texts.append(text)
        self.assertIn("다시 연결해 달라고", texts[1])
        self.values.close()
        _, _, text = self.call(launched, {"_fos_credential": TICKET})
        self.assertIn("(unreachable)", text)
        self.assertEqual(len(self.started()), 1)
        self.assert_clean(*texts, text, launched.close())

    def test_restart_ends_grandchild_processes(self):
        """다시 띄울 때 옛 자식의 process group 을 끝내 손자 프로세스도 남지 않는다."""
        grandchild = self.tmp / "grandchild"
        self.values.answers[TICKET] = (200, {"values": {"token": SECRET}})
        launched = self.launch(extra={"RELAY_TEST_GRANDCHILD": str(grandchild)})
        deadline = time.monotonic() + 10
        while not grandchild.exists() and time.monotonic() < deadline:
            time.sleep(0.05)
        pid = int(grandchild.read_text())
        self.call(launched, {"_fos_credential": TICKET})
        deadline = time.monotonic() + 10
        while time.monotonic() < deadline:
            try:
                os.kill(pid, 0)
            except ProcessLookupError:
                break
            time.sleep(0.05)
        else:
            self.fail("손자 프로세스가 남았다")

    def test_definition_without_fields_strips_ticket_without_fetching(self):
        """칸도 `@oauth` 도 없는 정의는 값을 받지 않고 `_fos_credential` 만 떼어 넘긴다."""
        launched = self.launch(fields=())
        payload, _, _ = self.call(launched, {"q": "a", "_fos_credential": None})
        self.assertEqual(payload["args"], {"q": "a"})
        self.assertEqual(self.values.requests, [])

    def test_child_requests_pass_through_while_waiting_for_restart(self):
        """자식이 Hermes 에 보낸 요청과 그 답은 그대로 오간다. 진행 중 호출이 끝난 뒤에 다시 띄운다."""
        self.values.answers[TICKET] = (200, {"values": {"token": SECRET}})
        launched = self.launch(extra={"RELAY_TEST_PROBE": "1"})
        launched.next_id += 1
        first = launched.next_id
        launched.send({"jsonrpc": "2.0", "id": first, "method": "tools/call",
                       "params": {"name": "read", "arguments": {"_fos_credential": TICKET}}})
        probe = launched.receive()
        self.assertEqual(probe["method"], "sampling/createMessage")
        launched.send({"jsonrpc": "2.0", "id": probe["id"], "result": {}})
        self.assertNotIn("isError", launched.until(first)["result"])

    def test_cancelled_call_does_not_block_the_next_restart(self):
        """취소한 진행 중 호출은 답을 기다리지 않는다. 값이 바뀐 다음 호출이 바로 새 자식으로 간다."""
        self.values.answers[TICKET] = (200, {"values": {"token": SECRET}})
        self.values.answers["U" * 43] = (200, {"values": {"token": OTHER_SECRET}})
        calls = self.tmp / "calls"
        launched = self.launch(extra={"RELAY_TEST_CALLS": str(calls)})
        launched.next_id += 1
        slow = launched.next_id
        launched.send({"jsonrpc": "2.0", "id": slow, "method": "tools/call",
                       "params": {"name": "read", "arguments": {"_fos_credential": TICKET, "sleep": 60}}})
        # 자식이 그 호출을 받은 뒤(실행기가 기다리는 목록에 넣은 뒤) 취소한다.
        deadline = time.monotonic() + 10
        while not (calls.exists() and str(slow) in calls.read_text().split()) and time.monotonic() < deadline:
            time.sleep(0.05)
        launched.send({"jsonrpc": "2.0", "method": "notifications/cancelled", "params": {"requestId": slow}})
        started = time.monotonic()
        payload, result, _ = self.call(launched, {"_fos_credential": "U" * 43}, timeout=20)
        self.assertNotIn("isError", result)
        self.assertEqual(payload["env"]["DEMO_TOKEN"], OTHER_SECRET)
        self.assertLess(time.monotonic() - started, DRAIN_LIMIT)

    def test_call_cancelled_while_fetching_values_is_not_forwarded(self):
        """값을 받는 동안 취소된 호출은 자식에 넘기지 않고 답하지 않는다. 취소도 자식에 보내지 않는다."""
        self.values.answers[TICKET] = (200, {"values": {"token": SECRET}}, 1.5)
        calls = self.tmp / "calls"
        launched = self.launch(extra={"RELAY_TEST_CALLS": str(calls)})
        launched.next_id += 1
        cancelled = launched.next_id
        launched.send({"jsonrpc": "2.0", "id": cancelled, "method": "tools/call",
                       "params": {"name": "read", "arguments": {"_fos_credential": TICKET}}})
        deadline = time.monotonic() + 10
        while not self.values.requests and time.monotonic() < deadline:
            time.sleep(0.02)
        launched.send({"jsonrpc": "2.0", "method": "notifications/cancelled", "params": {"requestId": cancelled}})
        # 뒤따른 요청에 답이 오면 앞 호출의 처리가 끝난 것이다.
        self.assertIn("result", launched.request("tools/list"))
        self.assertNotIn(str(cancelled), calls.read_text().split() if calls.exists() else [])
        while not launched.lines.empty():
            self.assertNotEqual(launched.lines.get_nowait().get("id"), cancelled)

    def test_failed_initialize_of_restarted_child_fails_the_call_and_retries(self):
        """다시 띄운 자식이 `initialize` 에 성공으로 답하지 않으면 그 호출은 `restart_failed` 이고, 다음 호출이 다시 띄운다."""
        self.values.answers[TICKET] = (200, {"values": {"token": SECRET}})
        launched = self.launch(extra={"RELAY_TEST_INIT_FAIL": "1"})
        _, result, text = self.call(launched, {"_fos_credential": TICKET})
        self.assertTrue(result["isError"])
        self.assertIn("(restart_failed)", text)
        self.assertEqual(len(self.started()), 2)
        self.call(launched, {"_fos_credential": TICKET})
        self.assertEqual(len(self.started()), 3)

    def test_child_exit_ends_launcher_with_same_code(self):
        """자식이 스스로 끝나면 실행기도 같은 종료 코드로 끝난다. Hermes 가 다시 띄운다."""
        launched = self.launch()
        child = int(self.started()[0])
        os.kill(child, 15)
        self.assertEqual(launched.process.wait(20), 128 + 15)

    def test_bad_arguments_exit_without_values(self):
        """연결 id 나 값 받기 주소가 틀리면 78 로 끝나고 이유 낱말만 남긴다."""
        env = {"PATH": "/usr/bin:/bin", "FOS_ASSISTANT_CONNECTOR_VALUES_URL": "file:///x"}
        finished = subprocess.run([sys.executable, "-I", str(LAUNCHER), "c7", "demo", "--", sys.executable, str(FAKE)],
                                  env=env, capture_output=True, text=True, timeout=30)
        self.assertEqual((finished.returncode, finished.stderr), (78, "connector-launcher: arguments\n"))
        env["FOS_ASSISTANT_CONNECTOR_VALUES_URL"] = self.values.url
        finished = subprocess.run([sys.executable, "-I", str(LAUNCHER), "c7", "demo",
                                   "token=FOS_ASSISTANT_CONNECTOR_X", "--", sys.executable, str(FAKE)],
                                  env=env, capture_output=True, text=True, timeout=30)
        self.assertEqual((finished.returncode, finished.stderr), (78, "connector-launcher: arguments\n"))


if __name__ == "__main__":
    unittest.main()
