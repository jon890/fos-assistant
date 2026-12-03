"""단추 연결의 대시보드 경로를 처음부터 끝까지 한 번에 돈다(사용자 비밀값 보관 스펙 REQ6 의 Hermes 쪽).

새 Control Plane(PR2)의 흐름이다. refresh token 은 요청과 응답으로만 오가고 대시보드는 OAuth 파일과 대기 파일을 쓰지 않는다
(docs/features/platform/user-secret-store/design.md 의 「PR2 단추 연결」). 가짜 GitHub 서버와 단추 선언을 더한 시험 플러그인을 쓴다.
"""

import types
import unittest
from unittest import mock

from plugin_loading import patch_plugin
from dashboard_profile_api_support import DEMO
import test_connector_oauth_routes as routes_tests
from test_connector_vault_encryption import VaultKeyTest

TOKEN_ENV = "DEMO_TOKEN_URL"
CALL_URL = "https://assistant.test/internal/connector-token/d1.1795000000.sig"
PENDING_URL = "https://assistant.test/internal/connector-token/p1.nonce.sig"
REDIRECT = "https://assistant.test/api/connections/oauth/callback"
APP = {"client_id": "Iv1.client", "client_secret": "client-secret-value"}


class ConnectorOAuthFlowTest(VaultKeyTest):
    def setUp(self):
        super().setUp()
        self.use_keys()
        self.demo, _ = self.bind_fixture()
        self.declare_oauth(self.demo)
        self.fake = routes_tests.FakeProvider()
        self.addCleanup(self.fake.close)
        patch = mock.patch.dict(self.plugin.connector_oauth_providers.PROVIDERS["github"], {
            "token_url": self.fake.base + "/github/token",
            "revoke_grant_url": self.fake.base + "/github/applications/{client_id}/grant"})
        patch.start()
        self.addCleanup(patch.stop)
        self.directory = self.hermes_root / "connector-vault"

    def oauth(self, action, **body):
        response = self.request("/api/connector-oauth/" + action, "POST", token="valid", full_response=True, body=body)
        self.assertEqual(response.status_code, 200, (action, response.body))
        return response.body

    def files(self, vault):
        return sorted(path.name for path in self.directory.glob(vault + "*")) if self.directory.exists() else []

    def call_env(self, values, token_url):
        """확인 도구를 본문 값과 통로 주소로 부르고 도구가 받은 env 를 돌려준다."""
        seen = []

        async def verify(manifest, name, env, timeout):
            seen.append(dict(env))
            return types.SimpleNamespace(structured_content={"scopes": []}, is_error=False, content=[])

        with patch_plugin(self.plugin, "_mcp_sdk_problem", return_value=None), \
                patch_plugin(self.plugin, "_run_connector_tool", verify):
            response = self.request("/api/connectors/%s/call" % DEMO, "POST", token="valid", full_response=True,
                                    body={"tool": "list_scopes", "values": values, "oauth_token_url": token_url})
        self.assertEqual(response.status_code, 200, response.body)
        return seen[0]

    def test_button_connection_keeps_no_file_on_the_hermes_side(self):
        """로그인 주소, 교환, 확인, 갱신, 취소를 도는 동안 그 연결의 파일이 Hermes 쪽에 생기지 않는다."""
        url = self.oauth("authorize-url", connector=DEMO, mode="authorize", client_id=APP["client_id"],
                         redirect_uri=REDIRECT, state="v1.state", code_challenge="challenge")["url"]
        self.assertIn("code_challenge=challenge", url)
        self.fake.responses[("POST", "/github/token")] = (200, {
            "access_token": "ghu_access", "refresh_token": "ghr_first", "expires_in": 28800})
        exchanged = self.oauth("exchange", vault="c5", connector=DEMO, nonce="nonce-from-control-plane", code="code-1",
                               code_verifier="verifier", redirect_uri=REDIRECT, token_url=PENDING_URL, stateless=True,
                               **APP)
        self.assertEqual((exchanged["outcome"], exchanged["refresh_token"]), ("ok", "ghr_first"))
        self.assertEqual(self.files("c5"), [])

        # 확인 도구는 Control Plane 이 본문에 넣은 칸 값과 대기 표식 주소를 받는다.
        verified = self.call_env({"scope": "a"}, PENDING_URL)
        self.assertEqual((verified[TOKEN_ENV], verified["DEMO_SCOPE"]), (PENDING_URL, "a"))
        self.assertNotIn("DEMO_TOKEN", verified)

        # 갱신은 Control Plane 이 넣은 refresh token 으로 돌고 바뀐 값을 응답으로만 준다.
        self.fake.responses[("POST", "/github/token")] = (200, {
            "access_token": "ghu_access_2", "refresh_token": "ghr_second", "expires_in": 28800})
        refreshed = self.oauth("refresh", vault="c5", connector=DEMO, refresh_token="ghr_first", **APP)
        self.assertEqual((refreshed["outcome"], refreshed["refresh_token"]), ("ok", "ghr_second"))

        # 해제의 취소도 본문의 refresh token 으로 돈다.
        self.fake.responses[("DELETE", "/github/applications/Iv1.client/grant")] = (204, {})
        self.assertEqual(self.oauth("revoke", vault="c5", connector=DEMO, refresh_token="ghr_second", **APP),
                         {"outcome": "ok"})
        self.assertEqual(self.files("c5"), [])


if __name__ == "__main__":
    unittest.main()
