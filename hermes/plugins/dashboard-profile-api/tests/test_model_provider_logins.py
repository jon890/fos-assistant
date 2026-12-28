"""단추로 연결하는 구독의 로그인 시작, 승인 확인, 갱신, 구독 확인 경로를 검사한다.

가짜 xAI 를 표준 라이브러리 HTTP 서버로 띄운다. Hermes 의 상수와 갱신 함수는 대역이고, 실제 함수로는
`hermes/tests/live/grok_subscription/run.py` 가 같은 경로를 돌린다. 시그니처는 Hermes 계약 검사가 본다.
"""

import http.server
import json
import pathlib
import sys
import threading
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
    """Hermes 의 `AuthError` 와 같은 칸을 갖는 대역이다."""

    def __init__(self, message, *, code=None, relogin_required=False):
        super().__init__(message)
        self.code, self.relogin_required = code, relogin_required


class FakeCompany:
    """경로마다 정해 둔 (상태 코드, 본문)을 답하고 받은 요청을 모은다. 본문이 bytes 면 그대로 보낸다."""

    def __init__(self):
        self.answers, self.requests = {}, []
        fake = self

        class Handler(http.server.BaseHTTPRequestHandler):
            def log_message(self, *args):
                pass

            def do_POST(self):
                raw = self.rfile.read(int(self.headers.get("Content-Length") or 0)).decode()
                fake.requests.append((self.path, raw, {name.lower(): value for name, value in self.headers.items()}))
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
        self.base = "http://127.0.0.1:%d" % self.server.server_address[1]
        threading.Thread(target=self.server.serve_forever, args=(0.02,), daemon=True).start()

    def close(self):
        self.server.shutdown()
        self.server.server_close()


class ModelProviderLoginsTest(support.ProfileApiRouteTest):
    def setUp(self):
        super().setUp()
        self.company = FakeCompany()
        self.addCleanup(self.company.close)
        self.refreshed = None
        constants = types.ModuleType("hermes_cli.auth_constants")
        constants.AuthError = AuthError
        constants.XAI_OAUTH_CLIENT_ID, constants.XAI_OAUTH_SCOPE = "fixture-client", "fixture scope"
        constants.XAI_OAUTH_DEVICE_CODE_URL = self.company.base + "/device"
        constants.DEVICE_CODE_GRANT_TYPE = "fixture-grant"
        constants.DEFAULT_XAI_OAUTH_BASE_URL = self.company.base + "/v1"
        auth = types.ModuleType("hermes_cli.auth_xai")
        auth._xai_resolve_token_endpoint = self.resolve
        auth._xai_jwt_exp = lambda token: None
        auth.xai_grok_proxy_headers_for = lambda base_url: {"X-Fixture-Proxy": "required"}
        auth.refresh_xai_oauth_pure = self.refresh_pure
        modules = {"hermes_cli.auth_constants": constants, "hermes_cli.auth_xai": auth}
        for patch in (mock.patch.dict(sys.modules, modules),
                      mock.patch.object(sys.modules[self.plugin.__name__ + ".model_provider_logins"], "DECLARATION_ROOT", DECLARATIONS)):
            patch.start()
            self.addCleanup(patch.stop)

    def resolve(self, token_endpoint, timeout_seconds):
        if token_endpoint and not token_endpoint.startswith(self.company.base):
            raise AuthError("다른 주소다", code="xai_discovery_invalid")
        return token_endpoint or self.company.base + "/token"

    def refresh_pure(self, access_token, refresh_token, *, token_endpoint="", timeout_seconds=20.0):
        if isinstance(self.refreshed, Exception):
            raise self.refreshed
        return self.refreshed

    def post(self, path, token="valid", **body):
        return self.request(path, "POST", token=token, full_response=True, body={"provider": GROK, **body})

    def login_value(self, endpoint=None):
        return json.dumps({"deviceCode": DEVICE, "tokenEndpoint": endpoint or self.company.base + "/token"})

    def poll(self, status, body):
        self.company.answers["/token"] = (status, body)
        return self.post(LOGIN + "/poll", login=self.login_value()).body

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
            "device_code": DEVICE, "user_code": "ABCD-1234", "verification_uri": "https://login.example/device",
            "verification_uri_complete": "https://login.example/device?user_code=ABCD-1234", "expires_in": 1800, "interval": 7})

        answer = self.post(LOGIN + "/start").body

        login = json.loads(answer.pop("login"))
        self.assertEqual(answer, {"outcome": "STARTED", "userCode": "ABCD-1234", "intervalSeconds": 7, "expiresInSeconds": 900,
                                  "verificationUrl": "https://login.example/device?user_code=ABCD-1234"})
        self.assertEqual(login, {"deviceCode": DEVICE, "tokenEndpoint": self.company.base + "/token"})

    def test_start_refuses_an_address_that_is_not_https(self):
        """사용자가 누를 주소가 https 가 아니면 코드를 내지 않는다"""
        self.company.answers["/device"] = (200, {"device_code": DEVICE, "user_code": "ABCD-1234",
                                                 "verification_uri": "javascript:alert(1)"})
        self.assertEqual(self.post(LOGIN + "/start").body, {"outcome": "FAILED"})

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
        self.refreshed = {"access_token": ACCESS, "refresh_token": REFRESH, "expires_in": 900}
        self.assertEqual(self.post(CREDENTIAL + "/refresh", refreshToken="old-refresh").body, {
            "outcome": "REFRESHED", "accessToken": ACCESS, "refreshToken": REFRESH, "expiresInSeconds": 900})
        for error, outcome in (
                (AuthError("fixture " + REFRESH, code="xai_refresh_failed", relogin_required=True), "RELOGIN"),
                (AuthError("fixture " + REFRESH, code="xai_oauth_tier_denied"), "UNSUPPORTED"),
                (AuthError("fixture " + REFRESH, code="xai_refresh_failed"), "UNAVAILABLE"),
                (ConnectionError("fixture " + REFRESH), "UNAVAILABLE")):
            self.refreshed = error
            self.assertEqual(self.post(CREDENTIAL + "/refresh", refreshToken="old-refresh").body, {"outcome": outcome})

    def test_verify_maps_each_answer(self):
        """구독 확인은 거절, 한도, 만료된 토큰, 모델 거절을 가리고 200 스트림 안의 오류도 본다"""
        quota = "You have run out of available resources or do not have an active Grok subscription."
        done = b'event: response.output_text.delta\ndata: {"type": "response.output_text.delta", "delta": "OK"}\n\n'
        inside = b"event: error\ndata: " + json.dumps({"type": "error", "message": quota}).encode() + b"\n\n"
        for status, body, outcome in (
                (200, done, "SUCCESS"), (200, inside, "UNSUPPORTED"), (200, b"", "UNAVAILABLE"), (401, {}, "AUTH"),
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
            for error in (AuthError(str(echo), code="xai_refresh_failed"), ConnectionError(str(echo)), KeyError(str(echo))):
                self.refreshed = error
                failures.append(self.post(CREDENTIAL + "/refresh", refreshToken=REFRESH).body)
            self.company.close()
            failures += [self.post(LOGIN + "/start").body, self.post(LOGIN + "/poll", login=self.login_value()).body]
        self.assertEqual(answers[0]["outcome"], "APPROVED")
        self.assertTrue(any("poll" in line for line in logs))
        for secret in (*SECRETS, "echo"):
            self.assertNotIn(secret, "\n".join(logs))
            self.assertNotIn(secret, json.dumps(failures))


if __name__ == "__main__":
    support.unittest.main()
