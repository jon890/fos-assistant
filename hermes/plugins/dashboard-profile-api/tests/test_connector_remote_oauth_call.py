"""단추로 연결하는 원격 플러그인의 확인 도구와 승인한 쓰기가 토큰 통로의 토큰을 헤더로 보내는 규칙을 검사한다.

근거는 docs/features/connectors/google-drive/design.md 의 「원격 플러그인의 단추 선언」 과 「토큰 넣기와 갱신」 이다. 실제 제공자에는 닿지 않는다.
원격 서버와 토큰 통로를 loopback 의 빈 포트에 띄운다. 토큰과 통로 주소는 로그와 응답에 남지 않아야 한다.
"""

import http.server
import json
import threading
import unittest

import shared_path  # noqa: F401

import test_connector_call as call_base
import test_connector_remote_call as remote_call
from dashboard_profile_api_support import REMOTE, remote_oauth_connector

TOKEN = "access-token-for-test"
MARK = "mark-for-test"
REJECTED = (200, {"ok": False, "error": "credential_rejected"})


class RemoteOAuthCallTest(remote_call.RemoteCase):
    """원격 호출 검사의 준비를 그대로 쓰고 플러그인만 단추 연결로 바꾼다."""

    def setUp(self):
        super().setUp()
        self.passage = {"status": 200, "body": {"access_token": TOKEN, "expires_at": None}, "hits": 0}
        case = self

        class Passage(http.server.BaseHTTPRequestHandler):
            def do_GET(self):
                case.passage["hits"] += 1
                body = json.dumps(case.passage["body"]).encode()
                self.send_response(case.passage["status"])
                self.send_header("Content-Length", str(len(body)))
                self.end_headers()
                self.wfile.write(body)

            def log_message(self, *args):
                pass

        server = http.server.ThreadingHTTPServer(("127.0.0.1", 0), Passage)
        thread = threading.Thread(target=server.serve_forever, daemon=True)
        thread.start()
        self.addCleanup(thread.join)
        self.addCleanup(server.server_close)
        self.addCleanup(server.shutdown)
        self.token_url = "http://127.0.0.1:%d/internal/connector-token/%s" % (server.server_port, MARK)
        self.remote_root = remote_oauth_connector(self.base / "remote-oauth")
        self.rewrite_remote("assistant.json", lambda value: value["tools"].update(
            write_item={"risk": "WRITE", "outbound": False}))
        self.point_to("/mcp")
        self.install()

    def call(self, **extra):
        return self.request(remote_call.CALL, "POST", {"tool": "list_items", "values": {},
                                                       "oauth_token_url": self.token_url, **extra})

    def execute(self, **extra):
        return self.request(remote_call.EXECUTE, "POST", {
            "profile": remote_call.PROFILE, "hermes_tool": remote_call.WRITE_ITEM, "args": {"text": "a"}, "values": {},
            "oauth_token_url": self.token_url, **extra})

    def assert_no_secret(self, logs, *answers):
        output = "\n".join(logs) + json.dumps(answers)
        for secret in (TOKEN, MARK, self.server_base):
            self.assertNotIn(secret, output, "로그나 응답에 %r 가 남았다" % secret)

    def test_verify_sends_the_passage_token_as_bearer(self):
        """확인 도구는 통로에서 받은 토큰을 `Authorization: Bearer` 로 보낸다. 통로는 한 번만 부른다."""
        with call_base.collected_logs() as logs:
            answer = self.call()
        self.assertEqual(answer, (200, {"ok": True, "result": {"authorization": "Bearer " + TOKEN}}))
        self.assertEqual(self.passage["hits"], 1)
        self.assert_no_secret(logs)

    def test_plugin_without_verify_has_no_tool_to_call(self):
        """확인 도구를 선언하지 않은 플러그인은 `call` 로 부를 도구가 없어 400 이고 원격 서버와 통로에 닿지 않는다."""
        self.rewrite_remote("assistant.json", lambda value: value.pop("verify"))
        status, _ = self.call()
        self.assertEqual(status, 400)
        self.assertEqual(self.passage["hits"], 0)

    def test_approved_write_sends_the_passage_token(self):
        """승인한 쓰기도 같은 자리에서 토큰을 받고, 받은 토큰은 profile 에 남지 않는다."""
        with call_base.collected_logs() as logs:
            status, body = self.execute()
        self.assertEqual((status, body), (200, {"ok": True, "result": {"authorization": "Bearer " + TOKEN, "text": "a"}}))
        files = "".join(path.read_text(encoding="utf-8") for path in (self.profile_root / remote_call.PROFILE).iterdir())
        self.assert_no_secret(logs)
        self.assertNotIn(TOKEN, files)
        self.assertNotIn(MARK, files)

    def test_missing_token_url_does_not_reach_the_server(self):
        """통로 주소 없이 부르면 서버에 닿지 않고 `unavailable` 이다."""
        body = {"tool": "list_items", "values": {}}
        self.assertEqual(self.request(remote_call.CALL, "POST", body), remote_call.UNAVAILABLE)
        self.assertEqual(self.execute(oauth_token_url=""), remote_call.UNAVAILABLE)
        self.assertEqual(self.received(), {"landing": 0, "write_item": 0})

    def test_status_401_is_rejected_before_the_result_body(self):
        """401 답의 본문이 도구 결과 모양이어도 `credential_rejected` 다. 다시 부르지 않는다."""
        self.point_to("/call-status/401")
        with call_base.collected_logs() as logs:
            answer = self.call()
        self.assertEqual(answer, REJECTED)
        self.assertEqual(self.received()["status_calls"], 1)
        self.assert_no_secret(logs, answer)

    def test_status_403_is_not_a_rejected_credential(self):
        """권한 부족, 꺼진 API, 한도 초과의 403 은 토큰이 거절된 것으로 답하지 않는다."""
        self.point_to("/call-status/403")
        self.assertEqual(self.call(), remote_call.UNAVAILABLE)
        self.assertEqual(self.received()["status_calls"], 1)

    def test_passage_answers_decide_the_failure(self):
        """통로가 다시 연결 필요(409)로 답하면 `credential_rejected`, 그 밖의 실패와 틀린 본문은 `unavailable` 이다."""
        cases = ((409, {}, REJECTED), (503, {}, remote_call.UNAVAILABLE), (302, {}, remote_call.UNAVAILABLE),
                 (200, {"access_token": "bad\r\nvalue"}, remote_call.UNAVAILABLE), (200, [], remote_call.UNAVAILABLE))
        for status, body, expected in cases:
            with self.subTest(status=status, body=body):
                self.passage.update(status=status, body=body)
                with call_base.collected_logs() as logs:
                    answer = self.call()
                self.assertEqual(answer, expected)
                self.assert_no_secret(logs, answer)
        self.assertEqual(self.received(), {"landing": 0, "write_item": 0})

    def test_approved_write_answers_unavailable_when_the_passage_asks_to_reconnect(self):
        """승인한 쓰기는 통로가 409 로 답하면 서버에 닿지 않고 `unavailable` 이다."""
        self.passage.update(status=409, body={})
        with call_base.collected_logs() as logs:
            answer = self.execute()
        self.assertEqual(answer, remote_call.UNAVAILABLE)
        self.assertEqual(self.received(), {"landing": 0, "write_item": 0})
        self.assert_no_secret(logs, answer)


if __name__ == "__main__":
    unittest.main()
