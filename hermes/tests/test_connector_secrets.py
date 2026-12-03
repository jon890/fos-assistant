"""연결 값 옮기기의 export 와 purge 경로를 검사한다(docs/features/platform/user-secret-store/design.md 의 「배포 때 옮기기」)."""

import contextlib
import json
import logging
import os
import pathlib
from unittest import mock

from dashboard_profile_api_support import (DEMO, DEMO_VALUE, OTHER, OTHER_VALUE, REMOTE, REMOTE_URL, REMOTE_VALUE,
                                           remote_connector)
import dashboard_profile_api_support as support

EXPORT = "/api/connector-secrets/export"
PURGE = "/api/connector-secrets/purge"
VALUES_URL = "http://127.0.0.1:9/internal/connector-values"
VALUES_URL_ENV = "FOS_ASSISTANT_CONNECTOR_VALUES_URL"


class SecretsFixture(support.ProfileApiRouteTest):
    """로컬 플러그인 둘(`c1`, `c2`)과 원격 플러그인 하나(`c3`, `.env` 사본 정의)를 붙인 profile 이다."""

    def setUp(self):
        super().setUp()
        self.bind_fixture()
        remote = remote_connector(self.root.parent / "remote-connector")
        roots = json.loads(os.environ["FOS_ASSISTANT_CONNECTOR_ROOTS"])
        roots[REMOTE] = {"root": str(remote), "url": REMOTE_URL}
        patch = mock.patch.dict(os.environ, {"FOS_ASSISTANT_CONNECTOR_ROOTS": json.dumps(roots)})
        patch.start()
        self.addCleanup(patch.stop)
        self.assertEqual(self.vault("PUT", vault="c3", connector=REMOTE, values={"token": REMOTE_VALUE}).status_code, 200)
        for plugin, vault in ((DEMO, "c1"), (OTHER, "c2"), (REMOTE, "c3")):
            self.assertEqual(self.bind(plugin, vault).status_code, 200)
        self.state_path = self.root / "alice" / self.plugin.CONNECTOR_STATE
        self.vault_dir = self.hermes_root / "connector-vault"

    def call(self, path, **body):
        response = self.request(path, "POST", token="valid", full_response=True, body=body)
        return response.status_code, response.body

    def export(self, vault="c1", connector=DEMO, profiles=("alice",)):
        return self.call(EXPORT, vault=vault, connector=connector, profiles=list(profiles))

    def purge(self, vault="c1", connector=DEMO, profiles=("alice",)):
        return self.call(PURGE, vault=vault, connector=connector, values_url=VALUES_URL, profiles=list(profiles))

    def make_legacy(self, plugin, lines, profile="alice"):
        """그 바인딩을 옛 정의(`${이름}` 참조)로 되돌리고 `.env` 에 사본 줄을 둔다."""
        state_path = self.root / profile / self.plugin.CONNECTOR_STATE
        state = json.loads(state_path.read_text(encoding="utf-8"))
        legacy = self.plugin.connector_launch._launcher_inner(state[plugin]["server"])
        state[plugin]["server"] = legacy
        state_path.write_text(json.dumps(state), encoding="utf-8")
        config = self.load_config(profile)
        config["mcp_servers"][state[plugin]["mcp_server"]] = legacy
        self.write_config(profile, config)
        env = self.root / profile / ".env"
        env.write_text(self.env_text(profile) + "".join(line + "\n" for line in lines), encoding="utf-8")

    def load_config(self, profile):
        import yaml
        return yaml.safe_load((self.root / profile / "config.yaml").read_text(encoding="utf-8"))

    def second_profile(self):
        """bob 에 같은 연결(c1)을 붙인다."""
        self.make_profile("bob")
        self.plugin._apply_template("bob")
        config = self.load_config("bob")
        config["platform_toolsets"]["api_server"] = ["delegation", "fos-assistant", "terminal"]
        self.write_config("bob", config)
        self.assertEqual(self.bind(DEMO, "c1", profile="bob").status_code, 200)

    @contextlib.contextmanager
    def logs(self):
        records = []

        class Collect(logging.Handler):
            def emit(self, record):
                records.append(record.getMessage())

        handler = Collect()
        logging.disable(logging.NOTSET)
        logging.getLogger().addHandler(handler)
        previous = logging.getLogger().level
        logging.getLogger().setLevel(logging.DEBUG)
        try:
            yield records
        finally:
            logging.getLogger().removeHandler(handler)
            logging.getLogger().setLevel(previous)
            logging.disable(logging.CRITICAL)

    def all_text(self):
        texts = []
        for base in (self.root / "alice", self.vault_dir):
            for path in sorted(base.rglob("*")):
                if path.is_file() and not path.is_symlink():
                    texts.append(path.read_text(encoding="utf-8", errors="replace"))
        return "\n".join(texts)

    def write_oauth(self, vault="c1", connector=DEMO, refresh="ghr_export_value"):
        """그 연결의 본 자리 OAuth 파일을 둔다(PR1 이 칸 값만 옮긴 단추 연결)."""
        self.plugin.connector_oauth_store._write_oauth(vault, connector, {
            "provider": "github", "refresh_token": refresh, "granted_scopes": ["repo"],
            "token_url": "https://assistant.test/internal/connector-token/k1.sig"})


class ConnectorSecretsTest(SecretsFixture):
    def test_export_gives_vault_values(self):
        """보관 파일이 있으면 그 값을 준다. 다른 플러그인의 파일과 풀 수 없는 파일은 `unreadable` 이다."""
        self.assertEqual(self.export(), (200, {"source": "vault", "values": {"token": DEMO_VALUE}}))
        self.assertEqual(self.export("c2", DEMO), (200, {"source": "unreadable"}))
        (self.vault_dir / "c1.json").write_text("{", encoding="utf-8")
        self.assertEqual(self.export(), (200, {"source": "unreadable"}))

    def test_export_reads_legacy_copies_only_of_the_same_connection(self):
        """보관 파일이 없으면 옛 정의 바인딩의 `.env` 사본을 준다. 다른 연결 번호의 바인딩은 읽지 않는다."""
        self.make_legacy(OTHER, ["OTHER_TOKEN=" + OTHER_VALUE, "OTHER_SCOPE=a"])
        (self.vault_dir / "c2.json").unlink()
        self.assertEqual(self.export("c2", OTHER), (200, {"source": "env", "values": {"token": OTHER_VALUE, "scope": "a"}}))
        self.assertEqual(self.export("c9", OTHER), (200, {"source": "none"}))
        self.assertEqual(self.export("c2", OTHER, profiles=()), (200, {"source": "none"}))

    def test_export_refuses_to_choose_between_copies_or_take_partial_ones(self):
        """profile 마다 사본이 다르거나 필수 칸이 빠졌으면 `unreadable` 이다."""
        self.second_profile()
        self.make_legacy(DEMO, ["DEMO_TOKEN=" + DEMO_VALUE])
        self.make_legacy(DEMO, ["DEMO_TOKEN=demo_ok_9999999999"], profile="bob")
        (self.vault_dir / "c1.json").unlink()
        self.assertEqual(self.export(profiles=("alice", "bob")), (200, {"source": "unreadable"}))
        self.assertEqual(self.export(profiles=("alice",)), (200, {"source": "env", "values": {"token": DEMO_VALUE}}))
        (self.root / "alice/.env").write_text("DEMO_SCOPE=a\n", encoding="utf-8")
        self.assertEqual(self.export(profiles=("alice",)), (200, {"source": "unreadable"}))

    def test_export_with_unavailable_key_is_503(self):
        """보관 파일 key 를 쓸 수 없으면 503 이다. Control Plane 은 이번 주기에 그 연결을 건너뛴다."""
        with mock.patch.object(self.plugin.connector_secrets, "_read_vault",
                               side_effect=self.plugin.connector_vault_key.VaultKeyUnavailable()):
            self.assertEqual(self.export()[0], 503)

    def test_export_gives_the_oauth_file_with_or_without_the_vault(self):
        """단추 연결은 OAuth 파일의 refresh token 을 `oauth` 로 준다. 보관 파일이 없어 `none` 이어도 준다."""
        self.declare_oauth(self.root.parent / "demo-connector")
        self.write_oauth()
        oauth = {"provider": "github", "refresh_token": "ghr_export_value", "granted_scopes": ["repo"]}
        self.assertEqual(self.export(), (200, {"source": "vault", "values": {"token": DEMO_VALUE}, "oauth": oauth}))
        (self.vault_dir / "c1.json").unlink()
        self.assertEqual(self.export(), (200, {"source": "none", "oauth": oauth}))
        # 다른 플러그인의 OAuth 파일이나 풀 수 없는 파일은 `unreadable` 이다.
        self.write_oauth(connector=OTHER)
        self.assertEqual(self.export(), (200, {"source": "unreadable"}))
        (self.vault_dir / "c1.oauth").write_text("{", encoding="utf-8")
        self.assertEqual(self.export(), (200, {"source": "unreadable"}))

    def test_purge_removes_oauth_files_only_when_control_plane_moved_them(self):
        """`oauth_moved` 가 없는 purge(PR1b)는 OAuth 파일을 두고, 있으면 OAuth 파일과 대기 OAuth 파일을 지운다."""
        self.declare_oauth(self.root.parent / "demo-connector")
        self.write_oauth()
        self.assertEqual(self.bind(DEMO, "c1").status_code, 200)
        (self.vault_dir / "c1.oauth.pending").write_text("{}", encoding="utf-8")
        status, body = self.purge()
        self.assertEqual(status, 200, body)
        self.assertTrue((self.vault_dir / "c1.oauth").exists())
        self.assertTrue((self.vault_dir / "c1.oauth.pending").exists())
        status, body = self.call(PURGE, vault="c1", connector=DEMO, values_url=VALUES_URL, profiles=["alice"],
                                 oauth_moved=True)
        self.assertEqual(status, 200, body)
        self.assertEqual(sorted(path.name for path in self.vault_dir.glob("c1*")), [])
        # 정의는 이미 중계 정의라 OAuth 파일만 지운 purge 는 재시작을 알리지 않는다.
        self.assertEqual(body["profiles"], [{"profile": "alice", "restart_required": False}])
        self.assertEqual(self.call(PURGE, vault="c1", connector=DEMO, values_url=VALUES_URL, profiles=[],
                                   oauth_moved=False)[0], 400)

    def test_purge_switches_to_relay_and_removes_hermes_side_values(self):
        """purge 는 정의를 중계 정의로 바꾸고 `.env` 칸 줄, 보관 파일, 대기 보관 파일을 지운다. 다시 보내면 바뀌는 것이 없다."""
        self.make_legacy(DEMO, ["DEMO_TOKEN=" + DEMO_VALUE, "OPERATOR_NOTE=keep"])
        (self.vault_dir / "c1.pending").write_text("{}", encoding="utf-8")
        with self.logs() as logs:
            status, body = self.purge()
        self.assertEqual((status, body), (200, {"ok": True, "profiles": [{"profile": "alice", "restart_required": True}]}))
        definition = self.alice_config()["mcp_servers"]["demo"]
        self.assertEqual(definition["env"][VALUES_URL_ENV], VALUES_URL)
        self.assertIs(self.tool_map()["servers"]["demo"]["credential"], True)
        self.assertNotIn("DEMO_TOKEN", self.env_text())
        self.assertIn("OPERATOR_NOTE=keep", self.env_text())
        self.assertFalse((self.vault_dir / "c1.json").exists())
        self.assertFalse((self.vault_dir / "c1.pending").exists())
        self.assertTrue(any((self.root / "alice/connector-backups").rglob("config.yaml")))
        self.assertNotIn(DEMO_VALUE, self.all_text())
        text = "\n".join(logs)
        for secret in (DEMO_VALUE, "alice", str(self.root)):
            self.assertNotIn(secret, text)

        before = self.tree("alice")
        self.assertEqual(self.purge(), (200, {"ok": True, "profiles": [{"profile": "alice", "restart_required": False}]}))
        self.assertEqual(self.tree("alice"), before)

    def test_purge_after_a_stop_before_deleting_reports_restart_again(self):
        """정의만 바뀌고 보관 파일이 남은 상태에서 다시 보내면 이미 중계 정의인 바인딩도 재시작이 필요하다고 답한다."""
        state = json.loads(self.state_path.read_text(encoding="utf-8"))
        self.plugin.connector_binding_migration._migrate_binding(self.root / "alice", DEMO, state[DEMO], VALUES_URL)
        self.assertTrue((self.vault_dir / "c1.json").exists())
        self.assertEqual(self.purge(), (200, {"ok": True, "profiles": [{"profile": "alice", "restart_required": True}]}))
        self.assertFalse((self.vault_dir / "c1.json").exists())

    def test_purge_restores_tool_map_left_behind_by_a_stop(self):
        """정의와 소유 기록만 바뀌고 이름 대응을 쓰기 전에 멈췄으면 다음 purge 가 이름 대응의 `credential` 을 다시 쓴다."""
        tool_map_path = self.root / "alice" / self.plugin.CONNECTOR_TOOL_MAP
        before = tool_map_path.read_bytes()
        state = json.loads(self.state_path.read_text(encoding="utf-8"))
        self.plugin.connector_binding_migration._migrate_binding(self.root / "alice", DEMO, state[DEMO], VALUES_URL)
        tool_map_path.write_bytes(before)
        self.assertNotIn("credential", self.tool_map()["servers"]["demo"])
        self.assertEqual(self.purge(), (200, {"ok": True, "profiles": [{"profile": "alice", "restart_required": True}]}))
        self.assertIs(self.tool_map()["servers"]["demo"]["credential"], True)

    def test_purge_writes_nothing_when_any_binding_is_blocked(self):
        """운영자가 바꾼 정의가 섞이면 409 이고 어느 profile 의 정의도 바뀌지 않으며 보관 파일이 남는다."""
        self.second_profile()
        config = self.load_config("bob")
        config["mcp_servers"]["demo"] = {**config["mcp_servers"]["demo"], "cwd": "/operator"}
        self.write_config("bob", config)
        before = self.tree("alice")
        self.assertEqual(self.purge(profiles=("alice", "bob"))[0], 409)
        self.assertEqual(self.tree("alice"), before)
        self.assertTrue((self.vault_dir / "c1.json").exists())

    def test_purge_skips_other_connections_and_remote_bindings(self):
        """소유 기록의 연결 번호가 다른 바인딩은 바꾸지 않고, 원격 바인딩은 정의와 사본을 그대로 둔다."""
        other_before = self.alice_config()["mcp_servers"]["other"]
        self.assertEqual(self.purge("c9", OTHER), (200, {"ok": True, "profiles": []}))
        self.assertEqual(self.alice_config()["mcp_servers"]["other"], other_before)
        self.assertTrue((self.vault_dir / "c2.json").exists())
        self.assertEqual(self.purge("c3", REMOTE)[0], 400)
        self.assertIn("REMOTE_TOKEN=" + REMOTE_VALUE, self.env_text().splitlines())

    def test_shapes_and_service_token(self):
        """본문 모양이 틀리면 400, 모르는 플러그인은 404, 서비스 토큰이 없으면 401 이다."""
        self.assertEqual(self.call(EXPORT, vault="c1", connector=DEMO)[0], 400)
        self.assertEqual(self.call(EXPORT, vault="c1", connector=DEMO, profiles=["alice", "alice"])[0], 400)
        self.assertEqual(self.call(EXPORT, vault="c1", connector=DEMO, profiles=["default"])[0], 400)
        self.assertEqual(self.call(PURGE, vault="c1", connector=DEMO, values_url="file:///x", profiles=[])[0], 400)
        self.assertEqual(self.call(EXPORT, vault="c1", connector="nope", profiles=[])[0], 404)
        response = self.request(EXPORT, "POST", token="wrong", full_response=True,
                                body={"vault": "c1", "connector": DEMO, "profiles": []})
        self.assertEqual(response.status_code, 401)


RELAY_URL = "http://127.0.0.1:9/internal/connector-relay/r7.c2lnbmF0dXJlX3NpZ25hdHVyZQ"
RELAY_TOKEN = "r7.c2lnbmF0dXJlX3NpZ25hdHVyZQ"
OTHER_RELAY_URL = "http://127.0.0.1:9/internal/connector-relay/r8.b3RoZXJfc2lnbmF0dXJl"


class RemoteSecretsTest(SecretsFixture):
    """원격 사본의 export 와 purge 다(docs/features/platform/user-secret-store/design.md 의 「PR3 원격 중계」).

    setUp 이 원격 플러그인을 옛 보관 파일 설치로 붙여, 원격 바인딩은 `.env` 사본 정의다.
    """

    def remote_purge(self, relay_urls=None, profiles=("alice",), **extra):
        relay_urls = relay_urls if relay_urls is not None else {"alice": RELAY_URL}
        return self.call(PURGE, vault="c3", connector=REMOTE, relay_urls=relay_urls, profiles=list(profiles), **extra)

    def remote_definition(self, profile="alice"):
        return self.load_config(profile)["mcp_servers"]["remote"]

    def test_export_gives_the_remote_copy_when_the_vault_is_gone(self):
        """보관 파일이 없으면 원격 사본 정의 바인딩의 `.env` 칸 값을 준다. 지금 운영 중인 Control Plane 의 옮기기도 같은 답을 받는다."""
        (self.vault_dir / "c3.json").unlink()
        self.assertEqual(self.export("c3", REMOTE), (200, {"source": "env", "values": {"token": REMOTE_VALUE}}))
        self.assertEqual(self.export("c3", REMOTE, profiles=()), (200, {"source": "none"}))

    def test_remote_purge_switches_to_relay_and_removes_the_copy(self):
        """원격 purge 는 정의를 중계 정의로 바꾸고 `.env` 사본과 남은 보관 파일을 지운다. 다시 보내면 바뀌는 것이 없다."""
        with self.logs() as logs:
            status, body = self.remote_purge(oauth_moved=True)
        self.assertEqual((status, body), (200, {"ok": True, "profiles": [{"profile": "alice", "restart_required": True}]}))
        self.assertEqual(self.remote_definition(), {"url": RELAY_URL, "headers": {}, "strict_redirect_headers": True,
                                                    "enabled": True, "tools": {"exclude": ["purge"]}})
        self.assertIs(self.tool_map()["servers"]["remote"]["credential"], True)
        self.assertNotIn("REMOTE_TOKEN", self.env_text())
        self.assertFalse((self.vault_dir / "c3.json").exists())
        # 로컬 바인딩은 건드리지 않는다.
        self.assertTrue((self.vault_dir / "c1.json").exists())
        self.assertNotIn(REMOTE_VALUE, self.all_text())
        for text in ("\n".join(logs), json.dumps(body), self.env_text(), json.dumps(self.tool_map())):
            self.assertNotIn(REMOTE_VALUE, text)
            self.assertNotIn(RELAY_TOKEN, text)

        before = self.tree("alice")
        self.assertEqual(self.remote_purge(), (200, {"ok": True, "profiles": [{"profile": "alice", "restart_required": False}]}))
        self.assertEqual(self.tree("alice"), before)

    def test_remote_purge_finishes_a_stop_before_the_env(self):
        """정의만 바뀌고 `.env` 사본이 남은 바인딩은 다시 보내면 사본을 지우고 재시작이 필요하다고 답한다."""
        state = json.loads(self.state_path.read_text(encoding="utf-8"))
        migration = self.plugin.connector_binding_migration
        env_before = self.env_text()
        migration._migrate_binding(self.root / "alice", REMOTE, state[REMOTE], relay_url=RELAY_URL)
        (self.root / "alice/.env").write_text(env_before, encoding="utf-8")
        self.assertIn("REMOTE_TOKEN=" + REMOTE_VALUE, self.env_text().splitlines())
        self.assertEqual(self.remote_purge(), (200, {"ok": True, "profiles": [{"profile": "alice", "restart_required": True}]}))
        self.assertNotIn("REMOTE_TOKEN", self.env_text())

    def test_remote_purge_restores_the_tool_map_after_a_stop(self):
        """이름 대응을 쓰기 전에 멈췄으면 다음 purge 가 `credential` 을 다시 쓴다."""
        tool_map_path = self.root / "alice" / self.plugin.CONNECTOR_TOOL_MAP
        before = tool_map_path.read_bytes()
        state = json.loads(self.state_path.read_text(encoding="utf-8"))
        self.plugin.connector_binding_migration._migrate_binding(self.root / "alice", REMOTE, state[REMOTE],
                                                                 relay_url=RELAY_URL)
        tool_map_path.write_bytes(before)
        self.assertNotIn("credential", self.tool_map()["servers"]["remote"])
        self.assertEqual(self.remote_purge()[0], 200)
        self.assertIs(self.tool_map()["servers"]["remote"]["credential"], True)

    def test_remote_purge_rewrites_a_relay_definition_with_another_address(self):
        """다른 중계 주소로 바뀐 정의는 새 주소로 다시 쓰고 재시작이 필요하다고 답한다."""
        self.assertEqual(self.remote_purge({"alice": OTHER_RELAY_URL})[0], 200)
        self.assertEqual(self.remote_purge(), (200, {"ok": True, "profiles": [{"profile": "alice", "restart_required": True}]}))
        self.assertEqual(self.remote_definition()["url"], RELAY_URL)

    def test_remote_purge_writes_nothing_when_any_binding_is_blocked(self):
        """운영자가 바꾼 원격 정의가 섞이면 409 이고 어느 profile 도 바뀌지 않는다."""
        self.make_profile("bob")
        self.plugin._apply_template("bob")
        config = self.load_config("bob")
        config["platform_toolsets"]["api_server"] = ["delegation", "fos-assistant", "terminal"]
        self.write_config("bob", config)
        self.assertEqual(self.bind(REMOTE, "c3", profile="bob").status_code, 200)
        config = self.load_config("bob")
        config["mcp_servers"]["remote"] = {**config["mcp_servers"]["remote"], "timeout": 5}
        self.write_config("bob", config)
        before = self.tree("alice")
        status, _ = self.remote_purge({"alice": RELAY_URL, "bob": OTHER_RELAY_URL}, profiles=("alice", "bob"))
        self.assertEqual(status, 409)
        self.assertEqual(self.tree("alice"), before)
        self.assertTrue((self.vault_dir / "c3.json").exists())

    def test_remote_purge_shapes(self):
        """본문과 플러그인 방식이 맞지 않거나 중계 주소가 틀리면 400 이다. 아무것도 쓰지 않는다."""
        before = self.tree("alice")
        for status, _ in (
                self.call(PURGE, vault="c3", connector=REMOTE, values_url=VALUES_URL, profiles=["alice"]),
                self.call(PURGE, vault="c1", connector=DEMO, relay_urls={"alice": RELAY_URL}, profiles=["alice"]),
                self.remote_purge({}),
                self.remote_purge({"alice": RELAY_URL, "bob": OTHER_RELAY_URL}),
                self.remote_purge({"alice": RELAY_URL, "bob": RELAY_URL}, profiles=("alice", "bob")),
                self.remote_purge({"alice": "http://127.0.0.1:9/internal/connector-values"}),
                self.remote_purge({"alice": RELAY_URL + "#x"}),
                self.call(PURGE, vault="c3", connector=REMOTE, relay_urls={"alice": RELAY_URL}, values_url=VALUES_URL,
                          profiles=["alice"])):
            self.assertEqual(status, 400)
        self.assertEqual(self.tree("alice"), before)

    def test_fieldless_remote_plugin_is_not_relayed(self):
        """칸이 없는 원격 플러그인은 지킬 값이 없어 purge 로 중계 정의로 바꾸지 않는다."""
        root = pathlib.Path(json.loads(os.environ["FOS_ASSISTANT_CONNECTOR_ROOTS"])[REMOTE]["root"])
        declared = json.loads((root / "assistant.json").read_text(encoding="utf-8"))
        declared["fields"] = []
        (root / "assistant.json").write_text(json.dumps(declared), encoding="utf-8")
        mcp = json.loads((root / ".mcp.json").read_text(encoding="utf-8"))
        mcp["mcpServers"]["remote"].pop("headers")
        (root / ".mcp.json").write_text(json.dumps(mcp), encoding="utf-8")
        self.assertEqual(self.plugin._connector_manifest(REMOTE)["fields"], [])
        self.assertEqual(self.remote_purge()[0], 400)

    def test_export_refuses_to_choose_between_remote_copies(self):
        """원격 사본이 profile 마다 다르면 어느 것도 고르지 않고 `unreadable` 이다(스펙 DECISION20)."""
        self.make_profile("bob")
        self.plugin._apply_template("bob")
        config = self.load_config("bob")
        config["platform_toolsets"]["api_server"] = ["delegation", "fos-assistant", "terminal"]
        self.write_config("bob", config)
        self.assertEqual(self.bind(REMOTE, "c3", profile="bob").status_code, 200)
        bob_env = self.root / "bob/.env"
        bob_env.write_text(bob_env.read_text(encoding="utf-8").replace(REMOTE_VALUE, "remote_9876"), encoding="utf-8")
        (self.vault_dir / "c3.json").unlink()
        self.assertEqual(self.export("c3", REMOTE, profiles=("alice", "bob")), (200, {"source": "unreadable"}))
