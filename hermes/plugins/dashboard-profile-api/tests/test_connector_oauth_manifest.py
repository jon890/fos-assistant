"""`assistant.json` 의 `oauth` 선언을 카탈로그에 내는 규칙을 검사한다(docs/features/connectors/connector-oauth/spec.md REQ1)."""

import json
import logging
import pathlib
import sys
import unittest

from test_connector_manifest import ConnectorGateCase
from dashboard_profile_api_support import remote_connector, remote_oauth_connector, REMOTE, REMOTE_OAUTH

TOKEN_URL_ENV = "DEMO_TOKEN_URL"
GITHUB = {"provider": "github", "fields": ["token"], "token_env": TOKEN_URL_ENV}


class ConnectorOAuthManifestTest(ConnectorGateCase):
    def declare(self, oauth, env=True):
        """시험 플러그인에 `oauth` 를 선언하고, `env` 가 참이면 `.mcp.json` 에 `token_env` 참조를 더한다."""
        self.rewrite("connector.json", lambda value: value.update(oauth=oauth))
        if env:
            name = oauth.get("token_env") if isinstance(oauth, dict) else None
            self.rewrite(".mcp.json", lambda value: value["mcpServers"]["demo"]["env"].update({name: "${%s}" % name}))

    def warnings(self):
        """카탈로그를 읽고 그때 남은 경고 로그 글을 함께 돌려준다."""
        logging.disable(logging.NOTSET)
        self.addCleanup(logging.disable, logging.CRITICAL)
        with self.assertLogs(self.plugin.logger, level="WARNING") as logs:
            body = self.catalog()
        return body, "\n".join(logs.output)

    def test_github_declaration_is_normalized_in_the_catalog(self):
        """맞는 GitHub 선언이 앱 단위와 설정 화면 주소를 더한 `oauth` 로 나온다."""
        self.declare(GITHUB)
        entry = self.catalog()[0]
        self.assertEqual(entry["oauth"], {
            "provider": "github", "scopes": [], "fields": ["token"], "token_env": TOKEN_URL_ENV,
            "app_scope": "plugin", "settings_url": "https://github.com/settings/apps/authorizations",
            "install_settings_url": "https://github.com/settings/installations"})

    def test_google_declaration_keeps_its_scopes(self):
        """Google 선언은 scope 목록을 그대로 내고 앱 단위가 공유다."""
        scopes = ["https://www.googleapis.com/auth/gmail.modify"]
        self.declare({"provider": "google", "scopes": scopes, "fields": ["token"], "token_env": TOKEN_URL_ENV})
        oauth = self.catalog()[0]["oauth"]
        self.assertEqual((oauth["scopes"], oauth["app_scope"], oauth["install_settings_url"]),
                         (scopes, "shared", None))

    def test_non_secret_field_can_be_replaced_by_the_button(self):
        """공유 Google 앱의 client ID 처럼 비밀 아닌 칸도 단추가 대신할 수 있다."""
        self.declare({**GITHUB, "fields": ["token", "scope"]})
        self.assertEqual(self.catalog()[0]["oauth"]["fields"], ["token", "scope"])

    def test_bundled_gmail_declares_google_with_both_scopes(self):
        """저장소의 Gmail 플러그인은 Google 단추로 세 칸을 대신하고 두 scope 를 요청한다(스펙 REQ10)."""
        root = pathlib.Path(__file__).resolve().parents[4] / "connectors" / "gmail"
        loaded = self.plugin._load_connector("gmail", {"root": root, "command": sys.executable, "env": {}})
        oauth = loaded["oauth"]
        self.assertEqual((oauth["provider"], oauth["token_env"]), ("google", "GMAIL_OAUTH_TOKEN_URL"))
        self.assertEqual(oauth["scopes"], ["https://www.googleapis.com/auth/gmail.modify",
                                           "https://www.googleapis.com/auth/gmail.settings.basic"])
        self.assertEqual(oauth["fields"], ["client_id", "client_secret", "refresh_token"])
        # 해제할 때 직접 입력한 연결의 앱을 이 칸으로 견준다.
        self.assertEqual(self.plugin.connector_oauth_providers._catalog_oauth(oauth, loaded["fields"])["client_id_field"], "client_id")

    def test_wrong_declaration_drops_only_oauth(self):
        """틀린 선언은 플러그인을 남기고 `oauth` 칸만 빼며 경고 로그를 남긴다."""
        cases = (
            ("unknown provider", {**GITHUB, "provider": "gitlab"}),
            ("google without scopes", {"provider": "google", "scopes": [], "fields": ["token"],
                                       "token_env": TOKEN_URL_ENV}),
            ("github with scopes", {**GITHUB, "scopes": ["repo"]}),
            ("undeclared field", {**GITHUB, "fields": ["missing"]}),
            ("empty fields", {**GITHUB, "fields": []}),
            ("unknown key", {**GITHUB, "authorize_url": "https://example.test"}),
        )
        for name, oauth in cases:
            with self.subTest(name):
                self.declare(oauth)
                body, logs = self.warnings()
                self.assertEqual(len(body), 1)
                self.assertNotIn("oauth", body[0])
                self.assertIn("oauth 선언을 쓰지 않는다", logs)

    def test_token_env_taken_by_a_field_drops_only_oauth(self):
        """`token_env` 가 칸 env 와 겹치면 env 합은 맞지만 `oauth` 만 빠진다."""
        self.declare({**GITHUB, "token_env": "DEMO_TOKEN"}, env=False)
        body, logs = self.warnings()
        self.assertEqual(len(body), 1)
        self.assertNotIn("oauth", body[0])
        self.assertIn("oauth 선언을 쓰지 않는다", logs)

    def test_token_env_missing_from_the_server_env_drops_the_plugin(self):
        """`token_env` 가 `.mcp.json` 서버 env 에 없으면 지금처럼 플러그인이 빠진다."""
        self.declare(GITHUB, env=False)
        self.assertEqual(self.catalog(), [])

    def list_remote(self, root):
        self.operator_list({REMOTE: {"root": str(root), "url": "https://mcp.remote.test/mcp", "env": {}}})

    def test_remote_plugin_declares_provider_and_scopes_only(self):
        """원격 플러그인은 칸과 헤더 없이 제공자와 권한만으로 단추를 연다. `fields` 는 비고 `token_env` 는 없다."""
        self.list_remote(remote_oauth_connector(self.base))
        entry = self.catalog()[0]
        self.assertEqual((entry["id"], entry["fields"], entry["remote"]["headers"]), (REMOTE, [], []))
        self.assertEqual({key: entry["oauth"][key] for key in ("provider", "scopes", "fields", "token_env", "app_scope")}, {
            **REMOTE_OAUTH, "fields": [], "token_env": None, "app_scope": "shared"})
        self.assertNotIn("client_id_field", entry["oauth"])

    def test_remote_plugin_with_local_keys_drops_only_oauth(self):
        """원격 플러그인이 `fields` 나 `token_env` 를 적으면 단추만 빠진다."""
        for extra in ({"fields": []}, {"token_env": TOKEN_URL_ENV}):
            with self.subTest(extra):
                self.list_remote(remote_oauth_connector(self.base / next(iter(extra)), {**REMOTE_OAUTH, **extra}))
                body, logs = self.warnings()
                self.assertEqual([entry["id"] for entry in body], [REMOTE])
                self.assertNotIn("oauth", body[0])
                self.assertIn("원격 MCP", logs)

    def test_remote_plugin_with_authorization_header_drops_only_oauth(self):
        """`Authorization` 을 칸 값으로 채우는 원격 플러그인은 토큰 자리가 겹쳐 단추만 빠진다."""
        root = remote_connector(self.base)
        path = root / "assistant.json"
        value = json.loads(path.read_text(encoding="utf-8"))
        value["oauth"] = REMOTE_OAUTH
        path.write_text(json.dumps(value), encoding="utf-8")
        self.list_remote(root)
        body, logs = self.warnings()
        self.assertEqual([entry["id"] for entry in body], [REMOTE])
        self.assertNotIn("oauth", body[0])
        self.assertIn("Authorization", logs)

    def test_dedicated_google_app_shares_addresses_but_not_the_name(self):
        """`google-agent` 는 `google` 과 같은 주소와 규칙을 쓰고, 카탈로그에는 자기 이름과 공유 앱으로 나온다."""
        providers = self.plugin.connector_oauth_providers.PROVIDERS
        self.assertEqual(providers["google-agent"], providers["google"])
        self.list_remote(remote_oauth_connector(self.base, {**REMOTE_OAUTH, "provider": "google-agent"}))
        oauth = self.catalog()[0]["oauth"]
        self.assertEqual((oauth["provider"], oauth["app_scope"], oauth["scopes"]),
                         ("google-agent", "shared", REMOTE_OAUTH["scopes"]))

    def without_verify(self, root, drop=(), **changes):
        """확인 도구 선언과 `drop` 의 칸을 뺀 플러그인 디렉터리다."""
        path = root / "assistant.json"
        value = json.loads(path.read_text(encoding="utf-8"))
        for key in ("verify", *drop):
            value.pop(key, None)
        value.update(changes)
        path.write_text(json.dumps(value), encoding="utf-8")
        return root

    def test_remote_plugin_may_omit_the_verify_tool(self):
        """단추나 칸으로 연결하는 원격 플러그인은 `verify` 를 적지 않아도 되고 카탈로그의 `verify` 가 null 이다."""
        for name, build in (("button", remote_oauth_connector), ("fields", remote_connector)):
            with self.subTest(name):
                self.list_remote(self.without_verify(build(self.base / name)))
                entry = self.catalog()[0]
                self.assertEqual((entry["id"], entry["verify"]), (REMOTE, None))
                self.assertIn("list_items", entry["tools"])
                self.assertEqual("oauth" in entry, name == "button")

    def test_remote_plugin_without_login_may_omit_the_verify_tool(self):
        """로그인 없는 서버라고 적은 원격 플러그인은 `verify` 없이 카탈로그에 오른다. 서버의 도구 목록으로 연결을 확인한다."""
        self.list_remote(self.without_verify(remote_oauth_connector(self.base / "open"), drop=("oauth",), login="none"))
        entry = self.catalog()[0]
        self.assertEqual((entry["id"], entry["verify"], entry["fields"], entry["remote"]),
                         (REMOTE, None, [], {"url": "https://mcp.remote.test/mcp", "headers": [], "login": "none"}))

    def test_wrong_or_unneeded_omission_still_drops_the_plugin(self):
        """원격이어도 `verify` 를 틀리게 적거나 연결할 칸과 쓸 수 있는 단추, `login` 이 모두 없거나 `login` 이 틀리면 빠지고, 로컬은 `verify` 가 언제나 있어야 한다."""
        for name, changes in (("null", {"verify": None}), ("no tool", {"verify": {}}), ("bad name", {"verify": {"tool": "a b"}}),
                              ("nothing to connect with", {"oauth": None}), ("oauth left out", {"drop": ("oauth",)}),
                              ("wrong provider", {"oauth": {**REMOTE_OAUTH, "provider": "nobody"}}),
                              ("login beside a button", {"login": "none"}),
                              ("login beside a wrong button", {"login": "none", "oauth": None}),
                              ("unknown login", {"drop": ("oauth",), "login": "open"}),
                              ("login without tools", {"drop": ("oauth", "tools", "default_tool_policy"), "schema": 1, "login": "none"})):
            with self.subTest(name):
                self.list_remote(self.without_verify(remote_oauth_connector(self.base / name.replace(" ", "-")), **changes))
                self.assertEqual(self.catalog(), [])

    def test_local_plugin_with_a_button_still_needs_the_verify_tool(self):
        """단추가 있어도 로컬 플러그인이 `verify` 를 빼면 카탈로그에서 빠진다."""
        self.declare(GITHUB)
        self.assertEqual(len(self.catalog()), 1)
        self.rewrite("connector.json", lambda value: value.pop("verify"))
        self.assertEqual(self.catalog(), [])

    def test_plugin_without_oauth_has_no_oauth_entry(self):
        """`oauth` 를 선언하지 않은 플러그인의 카탈로그 항목에는 `oauth` 칸이 없다."""
        self.assertNotIn("oauth", self.catalog()[0])


if __name__ == "__main__":
    unittest.main()
