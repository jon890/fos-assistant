"""단추로 연결하는 구독의 로그인 시작, 승인 확인, 갱신, 구독 확인 경로를 검사한다.

가짜 xAI 를 표준 라이브러리 HTTP 서버로 띄운다. Hermes 의 상수와 주소 검사는 대역이고, 실제 함수로는
`hermes/tests/live/grok_subscription/run.py` 가 같은 경로를 돌린다. 시그니처는 Hermes 계약 검사가 본다.
"""

import http.server
import json
import logging
import pathlib
import sys
import threading
import time
import types
from unittest import mock

import dashboard_profile_api_support as support
from test_connector_call import collected_logs

DECLARATIONS = pathlib.Path(__file__).resolve().parents[3] / "model-providers"
GROK = "grok-subscription"
LOGIN = "/api/model-provider-logins"
CREDENTIAL = "/api/model-provider-credentials"
ACCESS = "fixture-access-token-0123456789"
REFRESH = "fixture-refresh-token-0123456789"
DEVICE = "fixture-device-code-0123456789"
SECRETS = (ACCESS, REFRESH, DEVICE)
MODEL = "grok-4.6"


class AuthError(RuntimeError):
    """Hermes 의 `AuthError` 대역이다."""


def forever(piece, every=0.0, status=200):
    """머리 뒤에 `piece` 를 끊길 때까지 보내는 답이다. 받는 쪽이 끊으면 `stopped` 가 켜진다."""
    def send(handler):
        handler.send_response(status)
        handler.end_headers()
        drip(handler, piece, every)
    return send


def compressed(status, body):
    """본문은 그대로 두고 압축했다고 알리는 답이다. 압축을 보지 않으면 그대로 읽힌다."""
    def send(handler):
        handler.send_response(status)
        handler.send_header("Content-Encoding", "gzip")
        handler.end_headers()
        handler.wfile.write(json.dumps(body).encode())
    return send


def drip(handler, piece, every):
    until = time.monotonic() + 10
    try:
        while time.monotonic() < until:
            handler.wfile.write(piece)
            time.sleep(every)
    except OSError:
        handler.server.stopped.set()


def slow_headers(handler):
    """머리를 한 줄씩 천천히 보내 본문까지 가지 않는다."""
    handler.wfile.write(b"HTTP/1.1 200 OK\r\n")
    drip(handler, b"X-Fixture: slow\r\n", 0.05)


class FakeCompany:
    """경로마다 정해 둔 (상태 코드, 본문)을 답하고 받은 요청을 모은다. 본문이 bytes 면 그대로 보낸다.

    답이 함수면 답하는 일을 그 함수에 맡긴다."""

    def __init__(self):
        self.answers, self.requests = {}, []
        fake = self

        class Handler(http.server.BaseHTTPRequestHandler):
            def log_message(self, *args):
                pass

            def do_POST(self):
                raw = self.rfile.read(int(self.headers.get("Content-Length") or 0)).decode()
                fake.requests.append((self.path, raw, {name.lower(): value for name, value in self.headers.items()}))
                if callable(fake.answers[self.path]):
                    self.close_connection = True
                    return fake.answers[self.path](self)
                status, body = fake.answers[self.path]
                data = body if isinstance(body, bytes) else json.dumps(body).encode()
                self.send_response(status)
                if status in (302, 307):
                    self.send_header("Location", fake.base + "/elsewhere")
                self.send_header("Content-Length", str(len(data)))
                self.end_headers()
                self.wfile.write(data)

            do_GET = do_POST

        self.server = http.server.ThreadingHTTPServer(("127.0.0.1", 0), Handler)
        self.server.stopped = self.stopped = threading.Event()
        # 받는 쪽이 먼저 끊는 것은 이 검사가 바라는 일이라 알리지 않는다.
        self.server.handle_error = lambda *args: None
        self.base = "http://127.0.0.1:%d" % self.server.server_address[1]
        self.answers["/discovery"] = (200, {"token_endpoint": self.base + "/token"})
        threading.Thread(target=self.server.serve_forever, args=(0.02,), daemon=True).start()

    def close(self):
        self.server.shutdown()
        self.server.server_close()


class ModelProviderLoginsTest(support.ProfileApiRouteTest):
    def setUp(self):
        super().setUp()
        self.company = FakeCompany()
        self.addCleanup(self.company.close)
        constants = types.ModuleType("hermes_cli.auth_constants")
        constants.AuthError = AuthError
        constants.XAI_OAUTH_CLIENT_ID, constants.XAI_OAUTH_SCOPE = "fixture-client", "fixture scope"
        constants.XAI_OAUTH_DISCOVERY_URL = self.company.base + "/discovery"
        constants.XAI_OAUTH_DEVICE_CODE_URL = self.company.base + "/device"
        constants.DEVICE_CODE_GRANT_TYPE = "fixture-grant"
        constants.DEFAULT_XAI_OAUTH_BASE_URL = self.company.base + "/v1"
        auth = types.ModuleType("hermes_cli.auth_xai")
        auth._xai_validate_oauth_endpoint = self.validate
        auth._xai_jwt_exp = lambda token: None
        auth.xai_grok_proxy_headers_for = lambda base_url: {"X-Fixture-Proxy": "required"}
        modules = {"hermes_cli.auth_constants": constants, "hermes_cli.auth_xai": auth}
        for patch in (mock.patch.dict(sys.modules, modules),
                      mock.patch.object(sys.modules[self.plugin.__name__ + ".model_provider_logins"], "DECLARATION_ROOT", DECLARATIONS)):
            patch.start()
            self.addCleanup(patch.stop)

    def validate(self, url, *, field):
        if not url.startswith(self.company.base):
            raise AuthError("다른 주소다")
        return url

    def limit(self, **values):
        login = sys.modules[self.plugin.__name__ + ".xai_login"]
        return mock.patch.multiple(login, **values)

    def post(self, path, token="valid", **body):
        return self.request(path, "POST", token=token, full_response=True, body={"provider": GROK, **body})

    def login_value(self, endpoint=None):
        return json.dumps({"deviceCode": DEVICE, "tokenEndpoint": endpoint or self.company.base + "/token"})

    def poll(self, status, body):
        self.company.answers["/token"] = (status, body)
        return self.post(LOGIN + "/poll", login=self.login_value()).body

    def refresh(self, status, body):
        self.company.answers["/token"] = (status, body)
        return self.post(CREDENTIAL + "/refresh", refreshToken=REFRESH).body

    def verify(self, status, body):
        self.company.answers["/v1/responses"] = (status, body)
        return self.post(CREDENTIAL + "/verify", value=ACCESS, model=MODEL).body["outcome"]

    def test_requires_control_plane_token(self):
        """네 경로 모두 Control Plane 토큰이 없으면 회사에 묻지 않고 거절한다"""
        for path in (LOGIN + "/start", LOGIN + "/poll", CREDENTIAL + "/refresh", CREDENTIAL + "/verify"):
            self.assertEqual(self.post(path, token="invalid").status_code, 401, path)
            self.assertEqual(self.request(path, "POST", cookie=True, body={"provider": GROK}), 401, path)
        self.assertEqual(self.company.requests, [])

    def test_start_answers_the_code_and_caps_the_wait(self):
        """코드와 주소를 답하고, 회사가 더 길게 줘도 15분에 끝낸다"""
        self.company.answers["/device"] = (200, {
            "device_code": DEVICE, "user_code": "ABCD-1234", "verification_uri": self.company.base + "/device-page",
            "verification_uri_complete": self.company.base + "/device-page?user_code=ABCD-1234", "expires_in": 1800, "interval": 7})

        answer = self.post(LOGIN + "/start").body

        login = json.loads(answer.pop("login"))
        self.assertEqual(answer, {"outcome": "STARTED", "userCode": "ABCD-1234", "intervalSeconds": 7, "expiresInSeconds": 900,
                                  "verificationUrl": self.company.base + "/device-page?user_code=ABCD-1234"})
        self.assertEqual(login, {"deviceCode": DEVICE, "tokenEndpoint": self.company.base + "/token"})

    def test_start_refuses_an_address_outside_the_company(self):
        """사용자가 열 주소가 회사의 것이 아니면 코드를 내지 않고, 로그에는 호스트만 남긴다"""
        # 준비가 로그를 꺼 둔다. 경고를 읽는 동안만 켠다.
        logging.disable(logging.NOTSET)
        self.addCleanup(logging.disable, logging.CRITICAL)
        for address, host in (("https://other.example/device?user_code=ABCD-1234", "other.example"), ("javascript:alert(1)", ""),
                              ("https://[broken/device", "")):
            self.company.answers["/device"] = (200, {"device_code": DEVICE, "user_code": "ABCD-1234",
                                                     "verification_uri": address})
            with self.assertLogs(self.plugin.logger, level="WARNING") as logs:
                self.assertEqual(self.post(LOGIN + "/start").body, {"outcome": "FAILED"}, address)
            written = "\n".join(logs.output)
            self.assertIn(repr(host), written)
            self.assertNotIn("ABCD-1234", written)
            self.assertNotIn(DEVICE, written)

    def test_start_tells_an_outage_from_a_refusal(self):
        """회사 장애는 다시 해 볼 수 있는 답으로, 거절은 실패로 답한다"""
        for status, outcome in ((503, "UNAVAILABLE"), (429, "UNAVAILABLE"), (400, "FAILED")):
            self.company.answers["/device"] = (status, {"error": "fixture " + DEVICE})
            self.assertEqual(self.post(LOGIN + "/start").body, {"outcome": outcome}, status)

    def test_poll_maps_each_company_answer(self):
        """승인 확인은 회사의 답을 정한 낱말 하나로 바꾸고 회사의 글을 옮기지 않는다"""
        for error, outcome in (("authorization_pending", "PENDING"), ("slow_down", "SLOW_DOWN"), ("access_denied", "DENIED"),
                               ("expired_token", "EXPIRED"), ("invalid_grant", "FAILED")):
            answer = self.poll(400, {"error": error, "error_description": "fixture " + DEVICE})
            self.assertEqual(answer, {"outcome": outcome}, error)
        self.assertEqual(self.poll(503, b"<html>"), {"outcome": "UNAVAILABLE"})
        self.assertEqual(self.poll(200, {"access_token": ACCESS}), {"outcome": "FAILED"})

    def test_poll_answers_the_tokens_once_approved(self):
        """승인되면 두 토큰과 수명을 답하고, 답을 중간에서 저장하지 않게 한다"""
        self.company.answers["/token"] = (200, {"access_token": ACCESS, "refresh_token": REFRESH, "expires_in": 900})

        response = self.post(LOGIN + "/poll", login=self.login_value())

        self.assertEqual(response.body, {"outcome": "APPROVED", "accessToken": ACCESS, "refreshToken": REFRESH,
                                         "expiresInSeconds": 900})
        self.assertEqual(response.headers["Cache-Control"], "no-store")

    def test_poll_refuses_a_foreign_token_address(self):
        """저장해 둔 내부 값의 주소가 회사의 것이 아니면 코드를 보내지 않는다"""
        for login in (self.login_value("https://elsewhere.example/token"), "not json", "[]", "{}"):
            self.assertEqual(self.post(LOGIN + "/poll", login=login).status_code, 400, login)
        self.assertEqual(self.company.requests, [])

    def test_refresh_maps_each_result(self):
        """갱신은 새 토큰이나, 다시 로그인, 쓸 수 없는 계정, 잠깐의 실패 가운데 하나로 답한다"""
        renewed = {"access_token": ACCESS, "refresh_token": "fixture-rotated", "expires_in": 900}
        answer = {"outcome": "REFRESHED", "accessToken": ACCESS, "refreshToken": "fixture-rotated", "expiresInSeconds": 900}
        self.assertEqual(self.refresh(200, renewed), answer)
        sent = self.company.requests[-1][1]
        self.assertIn("grant_type=refresh_token", sent)
        self.assertIn("refresh_token=" + REFRESH, sent)
        # 갱신 토큰을 바꾸지 않은 답이면 보낸 것을 계속 쓴다.
        del renewed["refresh_token"]
        self.assertEqual(self.refresh(200, renewed), {**answer, "refreshToken": REFRESH})
        for status, outcome in ((400, "RELOGIN"), (401, "RELOGIN"), (403, "UNSUPPORTED"), (429, "UNAVAILABLE"),
                                (503, "UNAVAILABLE"), (302, "UNAVAILABLE"), (200, "UNAVAILABLE")):
            self.assertEqual(self.refresh(status, {"error": "fixture " + REFRESH}), {"outcome": outcome}, status)

    def test_refresh_keeps_the_token_from_a_foreign_address(self):
        """주소 조회가 다른 곳을 가리키거나 실패하면 갱신 토큰을 보내지 않는다"""
        for answer in ((200, {"token_endpoint": "https://elsewhere.example/token"}), (200, {}), (503, {})):
            self.company.answers["/discovery"] = answer
            self.assertEqual(self.refresh(200, {}), {"outcome": "UNAVAILABLE"}, answer)
        self.assertEqual({path for path, _, _ in self.company.requests}, {"/discovery"})

    def test_slow_answers_end_at_one_deadline(self):
        """읽을 것이 조금씩 계속 와도 경로마다 하나의 마감에 끝나고 회사와의 연결을 끊는다"""
        paths = {"/discovery": (LOGIN + "/start", {}), "/device": (LOGIN + "/start", {}),
                 "/token": (CREDENTIAL + "/refresh", {"refreshToken": REFRESH}),
                 "/v1/responses": (CREDENTIAL + "/verify", {"value": ACCESS, "model": MODEL})}
        normal = dict(self.company.answers)
        for slow in (slow_headers, forever(b" ", 0.05)):
            for address, (path, body) in paths.items():
                self.company.answers = {**normal, address: slow}
                self.company.stopped.clear()
                with self.subTest(address), self.limit(TIMEOUT_SECONDS=0.4, VERIFY_SECONDS=0.4):
                    began = time.monotonic()
                    self.assertEqual(self.post(path, **body).body, {"outcome": "UNAVAILABLE"})
                    self.assertLess(time.monotonic() - began, 2)
                    self.assertTrue(self.company.stopped.wait(2))

    def test_refresh_shares_one_deadline_between_two_requests(self):
        """갱신은 주소 조회와 토큰 요청을 합쳐 하나의 마감을 쓴다"""
        def late(answer):
            def send(handler):
                time.sleep(0.5)
                handler.send_response(200)
                handler.end_headers()
                handler.wfile.write(json.dumps(answer).encode())
            return send
        self.company.answers["/discovery"] = late({"token_endpoint": self.company.base + "/token"})
        self.company.answers["/token"] = late({"access_token": ACCESS, "refresh_token": REFRESH})
        for seconds, outcome in ((0.8, "UNAVAILABLE"), (5, "REFRESHED")):
            with self.limit(TIMEOUT_SECONDS=seconds):
                self.assertEqual(self.post(CREDENTIAL + "/refresh", refreshToken=REFRESH).body["outcome"], outcome, seconds)

    def test_large_answers_are_cut(self):
        """상한보다 큰 답과 압축한 답은 끝까지 읽지 않고 끊는다"""
        endless = forever(b"x" * 65536)
        for address, path, body in (("/device", LOGIN + "/start", {}), ("/token", LOGIN + "/poll", {"login": self.login_value()}),
                                    ("/token", CREDENTIAL + "/refresh", {"refreshToken": REFRESH}),
                                    ("/v1/responses", CREDENTIAL + "/verify", {"value": ACCESS, "model": MODEL})):
            self.company.answers[address] = endless
            self.company.stopped.clear()
            self.assertEqual(self.post(path, **body).body, {"outcome": "UNAVAILABLE"}, path)
            self.assertTrue(self.company.stopped.wait(2), path)
        self.company.answers["/token"] = compressed(200, {"access_token": ACCESS, "refresh_token": REFRESH})
        self.assertEqual(self.post(LOGIN + "/poll", login=self.login_value()).body, {"outcome": "UNAVAILABLE"})

    def test_refusals_stand_when_the_body_cannot_be_read(self):
        """거절의 본문이 압축됐거나 너무 크거나 끝나지 않아도 장애가 아니라 거절로 답한다"""
        broken = (lambda status: compressed(status, {}), lambda status: forever(b"x" * 65536, status=status),
                  lambda status: forever(b" ", 0.05, status))
        with self.limit(REFUSAL_SECONDS=0.3):
            for answer in broken:
                for status, outcome in ((401, "AUTH"), (402, "UNSUPPORTED"), (403, "UNSUPPORTED"), (500, "UNAVAILABLE")):
                    self.company.answers["/v1/responses"] = answer(status)
                    self.assertEqual(self.post(CREDENTIAL + "/verify", value=ACCESS, model=MODEL).body, {"outcome": outcome}, status)
                for status, outcome in ((400, "RELOGIN"), (401, "RELOGIN"), (403, "UNSUPPORTED")):
                    self.company.answers["/token"] = answer(status)
                    self.assertEqual(self.post(CREDENTIAL + "/refresh", refreshToken=REFRESH).body, {"outcome": outcome}, status)

    def test_verify_maps_each_answer(self):
        """구독 확인은 거절, 한도, 만료된 토큰, 모델 거절을 가리고 200 스트림 안의 오류도 본다"""
        quota = "You have run out of available resources or do not have an active Grok subscription."
        done = b'event: response.output_text.delta\ndata: {"type": "response.output_text.delta", "delta": "OK"}\n\n'
        inside = b"event: error\ndata: " + json.dumps({"type": "error", "message": quota}).encode() + b"\n\n"
        refused = b'data: {"type": "error", "code": "unauthorized", "message": "fixture"}\n\n'
        limited, missing, unpaid = (refused.replace(b"unauthorized", code)
                                    for code in (b"rate_limit_exceeded", b"model_not_found", b"insufficient_quota"))
        for status, body, outcome in (
                (200, done, "SUCCESS"), (200, inside, "UNSUPPORTED"), (200, refused, "AUTH"),
                (200, limited, "QUOTA"), (200, missing, "MODEL_REJECTED"),
                (200, unpaid, "UNSUPPORTED"), (200, refused.replace(b"unauthorized", b"other"), "UNAVAILABLE"),
                (200, b"", "UNAVAILABLE"), (401, {}, "AUTH"),
                (402, {}, "UNSUPPORTED"), (403, {"error": quota}, "UNSUPPORTED"),
                (403, {"code": "unauthenticated:bad-credentials"}, "AUTH"), (404, {}, "MODEL_REJECTED"), (429, {}, "QUOTA"),
                (500, {}, "UNAVAILABLE")):
            self.assertEqual(self.verify(status, body), outcome, (status, body))
        path, body, headers = self.company.requests[0]
        self.assertEqual(json.loads(body)["model"], MODEL)
        self.assertEqual((headers["authorization"], headers["x-fixture-proxy"]), ("Bearer " + ACCESS, "required"))

    def test_tokens_do_not_follow_a_redirect(self):
        """회사가 다른 주소로 돌려보내도 토큰을 실은 요청이 따라가지 않는다"""
        for status in (302, 307):
            self.assertEqual(self.verify(status, b""), "UNAVAILABLE")
            self.assertEqual(self.poll(status, b""), {"outcome": "FAILED"})
        self.assertNotIn("/elsewhere", [path for path, _, _ in self.company.requests])

    def test_refuses_bodies_and_providers_it_does_not_know(self):
        """모르는 칸, 형식이 다른 토큰, 없는 선언, 토큰을 붙여 넣는 선언을 거절한다"""
        verify = CREDENTIAL + "/verify"
        self.assertEqual(self.post(LOGIN + "/start", extra="1").status_code, 400)
        self.assertEqual(self.post(verify, value="short", model=MODEL).status_code, 400)
        self.assertEqual(self.post(verify, value=ACCESS + "\n", model=MODEL).status_code, 400)
        self.assertEqual(self.post(verify, value=ACCESS, model="").status_code, 400)
        self.assertEqual(self.post(CREDENTIAL + "/refresh", refreshToken=["x"]).status_code, 400)
        for provider in ("missing", "claude-subscription", None):
            self.assertEqual(self.post(LOGIN + "/start", provider=provider).status_code, 404, provider)
        self.assertEqual(self.company.requests, [])

    def test_logs_never_carry_a_secret(self):
        """성공과 실패 모두 로그에 토큰, 기기 코드, 회사의 글이 없고, 실패한 답에도 없다"""
        echo = {"error": "echo " + " ".join(SECRETS)}
        with collected_logs() as logs:
            answers = [self.poll(200, {"access_token": ACCESS, "refresh_token": REFRESH})]
            failures = [self.poll(status, echo) for status in (400, 500)]
            self.company.answers["/device"] = (500, echo)
            failures.append(self.post(LOGIN + "/start").body)
            failures += [self.verify(status, echo) for status in (401, 403, 500)]
            failures += [self.refresh(status, echo) for status in (200, 400, 403, 500)]
            with mock.patch.object(sys.modules["hermes_cli.auth_xai"], "_xai_validate_oauth_endpoint", side_effect=KeyError(str(echo))):
                failures.append(self.refresh(200, {}))
            self.company.close()
            failures += [self.post(LOGIN + "/start").body, self.post(LOGIN + "/poll", login=self.login_value()).body]
        self.assertEqual(answers[0]["outcome"], "APPROVED")
        self.assertTrue(any("poll" in line for line in logs))
        for secret in (*SECRETS, "echo"):
            self.assertNotIn(secret, "\n".join(logs))
            self.assertNotIn(secret, json.dumps(failures))


if __name__ == "__main__":
    support.unittest.main()
