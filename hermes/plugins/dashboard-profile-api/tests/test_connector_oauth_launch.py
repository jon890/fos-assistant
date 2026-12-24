"""단추 연결 플러그인의 프로세스가 `token_env` 로 토큰 통로 주소를 받는지 검사한다.

docs/features/connectors/connector-oauth/design.md 의 「실행기와 직접 실행」 이 근거다. 실행기는 실제 자식 프로세스로 띄우고,
실제 서버 대신 받은 env 를 파일로 내는 스크립트를 둔다(`test_connector_launcher.py` 와 같은 방식).
"""

import json
import types

import shared_path  # noqa: F401
from plugin_loading import patch_plugin
from dashboard_profile_api_support import DEMO, DEMO_BASE, DEMO_VALUE, ProfileApiRouteTest

TOKEN_ENV = "DEMO_TOKEN_URL"
TOKEN_URL = "https://assistant.test/internal/connector-token/k1.sig"
PENDING_URL = "https://assistant.test/internal/connector-token/p1.nonce.sig"


class ConnectorOAuthLaunchTest(ProfileApiRouteTest):
    def bound(self, declare=True, oauth=None):
        """단추 선언을 더한 시험 플러그인을 값 받기 주소로 붙인다. 서버 정의를 돌려준다."""
        self.demo, _ = self.bind_fixture()
        if declare:
            self.declare_oauth(self.demo, oauth=oauth)
        response = self.bind()
        self.assertEqual(response.status_code, 200, response.body)
        return self.alice_config()["mcp_servers"]["demo"]

    def child_env(self, definition):
        """중계 정의가 값을 받은 뒤의 자식 env 다. 실행기가 하는 일을 도우미로 다시 한다(`launched`)."""
        self.assertEqual(self.alice_config()["mcp_servers"]["demo"], definition)
        code, child = self.launched()
        self.assertEqual(code, 0)
        return child["env"]

    def call_with(self, **body):
        """`call` 을 부르고 확인 도구에 넘긴 env 와 응답을 돌려준다."""
        seen = []

        async def verify(manifest, name, env, timeout):
            seen.append(env)
            return types.SimpleNamespace(structured_content={"scopes": []}, is_error=False, content=[])

        with patch_plugin(self.plugin, "_mcp_sdk_problem", return_value=None), \
                patch_plugin(self.plugin, "_run_connector_tool", verify):
            response = self.request("/api/connectors/%s/call" % DEMO, "POST", token="valid", full_response=True,
                                    body={"tool": "list_scopes", **body})
        return response, (seen[0] if seen else None)

    def test_definition_has_the_oauth_argument_and_an_empty_token_env(self):
        """정의 인자에 `@oauth=` 가 있고 정의 env 의 통로 주소 값은 빈 값이다. `config.yaml` 과 소유 기록에 주소가 없다."""
        definition = self.bound()
        args = definition["args"]
        self.assertIn("@oauth=" + TOKEN_ENV, args[:args.index("--")])
        self.assertEqual(definition["env"][TOKEN_ENV], "")
        self.assertEqual(self.bind().status_code, 200)
        state = (self.root / "alice" / self.plugin.CONNECTOR_STATE).read_text(encoding="utf-8")
        config = (self.root / "alice/config.yaml").read_text(encoding="utf-8")
        self.assertNotIn(TOKEN_URL, state + config + self.env_text())

    def test_definition_with_the_oauth_argument_is_current(self):
        """`@oauth` 인자가 있는 정의를 낡았다고 보지 않고, 인자가 빠지거나 두 번이면 맞지 않다고 본다."""
        definition = self.bound()
        manifest = self.plugin._connector_manifest(DEMO)
        self.assertTrue(self.plugin._server_matches(manifest, definition))
        args = list(definition["args"])
        without = [arg for arg in args if not arg.startswith("@oauth=")]
        self.assertFalse(self.plugin._server_matches(manifest, {**definition, "args": without}))
        twice = [*args[:4], "@oauth=" + TOKEN_ENV, *args[4:]]
        self.assertFalse(self.plugin._server_matches(manifest, {**definition, "args": twice}))

    def test_wrong_declaration_still_empties_the_token_env(self):
        """`oauth` 선언이 틀려 null 인 플러그인도 정의 env 의 `token_env` 는 빈 값이고 `@oauth` 인자가 없다."""
        definition = self.bound(oauth={"provider": "gitlab", "fields": ["token"], "token_env": TOKEN_ENV})
        self.assertEqual(definition["env"][TOKEN_ENV], "")
        self.assertFalse(any(arg.startswith("@oauth=") for arg in definition["args"]))

    def test_token_env_taken_by_operator_env_keeps_the_operator_value(self):
        """`token_env` 가 운영자 env 와 겹치는 틀린 선언은 그 운영자 값을 비우지 않는다. 정의와 확인 도구 env 모두 그대로다."""
        definition = self.bound(oauth={"provider": "github", "fields": ["token"], "token_env": "DEMO_BASE"})
        self.assertEqual(definition["env"]["DEMO_BASE"], DEMO_BASE)
        self.assertFalse(any(arg.startswith("@oauth=") for arg in definition["args"]))
        _, env = self.call_with(values={"token": DEMO_VALUE})
        self.assertEqual(env["DEMO_BASE"], DEMO_BASE)
        self.assertEqual(self.child_env(definition)["DEMO_BASE"], DEMO_BASE)

    def test_call_rejects_the_old_vault_and_oauth_bodies(self):
        """보관 파일과 OAuth 파일을 읽던 `vault` 본문과 `oauth` 는 400 이다(설계 「PR3c 구현 개정」)."""
        self.bound()
        for body in ({"vault": "c1"}, {"vault": "c1", "oauth": "current"}, {"values": {"token": DEMO_VALUE}, "oauth": "current"}):
            with self.subTest(body=body):
                self.assertEqual(self.call_with(**body)[0].status_code, 400)

    def test_call_takes_the_token_url_with_request_values(self):
        """새 Control Plane 은 값과 통로 주소를 본문으로 보낸다. 대기 중 확인은 exchange 에 보낸 대기 표식 주소다. 파일을 읽지 않는다."""
        self.bound()
        response, env = self.call_with(values={"scope": "a"}, oauth_token_url=PENDING_URL)
        self.assertEqual(response.status_code, 200, response.body)
        self.assertEqual((env[TOKEN_ENV], env["DEMO_SCOPE"]), (PENDING_URL, "a"))
        self.assertNotIn("DEMO_TOKEN", env)
        for body in ({"vault": "c1", "oauth_token_url": TOKEN_URL},
                     {"values": {}, "oauth_token_url": "file:///x"},
                     {"values": {}, "oauth_token_url": TOKEN_URL, "oauth": "current"}):
            with self.subTest(body=body):
                self.assertEqual(self.call_with(**body)[0].status_code, 400)

    def test_tools_listing_takes_request_values(self):
        """표준 플러그인 확인(`tools`)도 본문 값과 통로 주소 모양을 같이 받는다. 단추 선언이 없는 플러그인은 통로 주소를 받지 않는다."""
        self.bound(declare=False)
        response, _ = self.call_with(values={}, oauth_token_url=TOKEN_URL)
        self.assertEqual(response.status_code, 400)

    def test_binding_env_prefers_request_values_and_relay_needs_them(self):
        """본문 `values` 가 있으면 그 값과 통로 주소를 쓴다. 중계 정의 바인딩은 본문 없이 값을 읽지 않는다."""
        import launcher_support

        self.bound()
        manifest = self.plugin._connector_manifest(DEMO)
        launch = self.plugin.connector_launch
        state = json.loads((self.root / "alice" / self.plugin.CONNECTOR_STATE).read_text(encoding="utf-8"))
        env = launch._binding_env(self.root / "alice", manifest, state[DEMO],
                                  {"values": {"token": "demo_ok_9999999999", "gone": "x"}, "oauth_token_url": PENDING_URL})
        self.assertEqual(env, {"DEMO_TOKEN": "demo_ok_9999999999", "DEMO_SCOPE": "", TOKEN_ENV: PENDING_URL})
        self.assertEqual(launch._binding_env(self.root / "alice", manifest, state[DEMO], {"values": {}})[TOKEN_ENV], "")
        for body in ({"values": {"token": 1}}, {"values": {"token": "a\rb"}}, {"oauth_token_url": TOKEN_URL},
                     {"values": [], "oauth_token_url": TOKEN_URL}):
            with self.subTest(body=body), self.assertRaises(ValueError):
                launch._binding_env(self.root / "alice", manifest, state[DEMO], body)
        entry = launcher_support.relay_entry(self, self.root / "alice", DEMO, "http://127.0.0.1:9/values")
        with self.assertRaises(ValueError):
            launch._binding_env(self.root / "alice", manifest, entry)
        self.assertEqual(launch._binding_env(self.root / "alice", manifest, entry, {"values": {"token": "t"}})["DEMO_TOKEN"], "t")
