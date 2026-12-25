"""지원 제공자의 완료를 가정하지 않고 소비자의 fresh 확인과 금융 숨김을 검증한다."""

import copy
import importlib
import logging
import json
import uuid
import yaml
from unittest import mock

from test_connector_guard_transport import ConnectorGuardCase, PROFILE, PREPARE, EXECUTE
import test_connector_manifest as base


class ConnectorGuardBindingTest(ConnectorGuardCase):
    def support(self):
        return self.guard_module._guard_support(PROFILE, self.manifest, self.entry)

    def test_binding_stores_only_context_and_keeps_financial_hidden(self):
        config = {"mcp_servers": {"demo": self.entry["server"]},
                  "platform_toolsets": {"api_server": ["fos-assistant", "demo"]}}
        (self.profile / "config.yaml").write_text(yaml.safe_dump(config))
        directory = self.base / "vault"
        directory.mkdir()
        (directory / "c1.json").write_text(json.dumps({"v": 1, "connector": base.DEMO,
                                                      "values": {"token": "demo_ok_0123456789", "scope": "000007"}}))
        vault = importlib.import_module(self.plugin.__name__ + ".connector_vault")
        with mock.patch.object(vault, "_vault_dir", return_value=directory):
            status, answer = self.request("/api/connectors", "PUT", {
                "profile": PROFILE, "plugin": base.DEMO, "enabled": True,
                "bind": {"vault": "c1", "values_url": "http://127.0.0.1:9/internal/connector-values", "guard": self.guard}})
        self.assertEqual(status, 200, answer)
        self.assertEqual(answer["execution_guard"]["state"], "pending")
        installed = json.loads((self.profile / self.plugin.CONNECTOR_STATE).read_text())[base.DEMO]
        self.assertEqual(installed["guard"], self.guard)
        self.assertEqual(installed["server"]["tools"]["exclude"], ["place_order"])
        self.assertNotIn("nonce", json.dumps(installed))
        self.assertNotIn("FOS_APPROVAL_", (self.profile / ".env").read_text())
        self.assertEqual(len(self.supports), 1)
        self.assertEqual(self.claims + self.trades, [])

    def test_unsupported_pending_and_verified_need_actual_http_response(self):
        # 이 기대값은 Node의 재귀 키 정렬·UTF-8 SHA-256으로 독립 계산했다.
        self.assertEqual(self.manifest["execution_guard_manifest_sha256"], self.vector["manifestSha256"])
        old = copy.deepcopy(self.entry)
        old.pop("guard")
        self.assertEqual(self.guard_module._guard_support(PROFILE, self.manifest, old)["state"], "unsupported")
        self.assertEqual(self.supports, [])
        self.mode = "missing"
        self.assertEqual(self.support()["state"], "pending")
        self.mode = "ok"
        self.assertEqual(self.support()["state"], "verified")
        self.assertEqual(len(self.supports), 2)
        self.assertEqual(self.supports[-1][1], "Bearer " + self.ticket_vector["token"])
        self.assertEqual(self.claims + self.trades, [])

    def test_support_timeout_is_three_seconds_without_retry(self):
        """지원 확인이 3초 안에 답을 받지 못하면 다시 묻지 않고 확인하지 못한 상태로 둔다"""
        opener = mock.Mock()
        opener.open.side_effect = TimeoutError()
        with mock.patch.object(self.guard_module.urllib.request, "build_opener", return_value=opener):
            self.assertEqual(self.support()["state"], "pending")
        opener.open.assert_called_once_with(mock.ANY, timeout=3)
        self.assertEqual(self.support()["state"], "verified")
        self.assertEqual(self.claims + self.trades, [])

    def test_nonce_revision_types_redirect_and_replay_never_verify(self):
        for mode in ("nonce", "revision", "boolean", "redirect"):
            with self.subTest(mode=mode):
                self.mode = mode
                self.assertEqual(self.support()["state"], "pending")
        self.mode = "ok"
        self.assertEqual(self.support()["state"], "verified")
        self.mode = "replay"
        self.assertEqual(self.support()["state"], "pending")
        nonces = [body["nonce"] for body, auth in self.supports]
        self.assertEqual(len(nonces), len(set(nonces)))
        for nonce in nonces:
            self.assertEqual(str(uuid.UUID(nonce)), nonce)
        self.assertEqual(self.trades, [])

    def test_restart_and_manifest_only_change_keep_financial_excluded(self):
        self.assertEqual(self.support()["state"], "verified")
        self.guard_module = importlib.reload(self.guard_module)
        self.mode = "missing"
        self.assertEqual(self.support()["state"], "pending")
        self.rewrite("connector.json", lambda value: value.update(title="변경한 선언"))
        changed = self.plugin._connector_manifest(base.DEMO)
        # 기반 fixture 가 로그를 꺼 두므로 이 호출 동안만 켠다. 해시가 다른 바인딩은 고정 이유를 경고로 남긴다.
        logging.disable(logging.NOTSET)
        try:
            with self.assertLogs(self.plugin.logger, level="WARNING") as logs:
                self.assertEqual(self.guard_module._guard_support(PROFILE, changed, self.entry)["state"], "pending")
        finally:
            logging.disable(logging.CRITICAL)
        self.assertIn("manifest_changed", "\n".join(logs.output))
        self.assertEqual(changed["server"]["tools"]["exclude"], ["place_order"])
        self.assertNotIn("nonce", json.dumps(self.entry))
        self.assertEqual(self.claims + self.trades, [])

    def test_link_metadata_changes_hash_without_changing_policy_and_blocks_old_ticket(self):
        original = (self.connector_root / "connector.json").read_text()
        for key, value in (("link", "https://example.test/service"),
                           ("readme_url", "https://example.test/README.md"), ("link_kind", "project")):
            with self.subTest(field=key):
                (self.connector_root / "connector.json").write_text(original)
                self.rewrite("connector.json", lambda declared: declared.update({key: value}))
                changed = self.plugin._connector_manifest(base.DEMO)
                self.assertEqual(changed[key], value)
                self.assertEqual(changed["tools"], self.manifest["tools"])
                self.assertEqual(changed["fields"], self.manifest["fields"])
                self.assertEqual(changed["execution_guard"], self.manifest["execution_guard"])
                self.assertNotEqual(changed["execution_guard_manifest_sha256"], self.guard["manifestSha256"])
                self.assertEqual(self.guard_module._guard_support(PROFILE, changed, self.entry)["state"], "pending")
                self.assertEqual(self.request(EXECUTE, "POST", self.body(execution=True))[0], 409)
                self.assertEqual(changed["server"]["tools"]["exclude"], ["place_order"])
        self.assertEqual(self.supports + self.claims + self.trades, [])

    def test_tool_description_changes_whole_hash_and_blocks_old_ticket(self):
        original = (self.connector_root / "connector.json").read_text()
        for value in ("새 설명", "", 42, "설명\u202e"):
            with self.subTest(description=value):
                (self.connector_root / "connector.json").write_text(original)
                self.rewrite("connector.json", lambda declared: declared["tools"]["place_order"].update(description=value))
                changed = self.plugin._connector_manifest(base.DEMO)
                self.assertEqual(changed["tools"], self.manifest["tools"])
                self.assertEqual(changed["execution_guard"], self.manifest["execution_guard"])
                self.assertNotEqual(changed["execution_guard_manifest_sha256"], self.guard["manifestSha256"])
                self.assertEqual(self.guard_module._guard_support(PROFILE, changed, self.entry)["state"], "pending")
                self.assertEqual(self.request(EXECUTE, "POST", self.body(execution=True))[0], 409)
                self.assertEqual(changed["server"]["tools"]["exclude"], ["place_order"])
        self.assertEqual(self.supports + self.claims + self.trades, [])

    def test_unserializable_description_does_not_rescue_financial_manifest(self):
        self.rewrite("connector.json", lambda declared: declared["tools"]["place_order"].update(description="\ud800"))
        self.assertIsNone(self.plugin._connector_manifest(base.DEMO))
        self.assertEqual(self.request(EXECUTE, "POST", self.body(execution=True))[0], 404)
        self.assertEqual(self.supports + self.claims + self.trades, [])

    def test_argument_labels_change_whole_hash_and_block_old_ticket(self):
        self.rewrite("connector.json", lambda declared: declared["tools"]["list_scopes"].update(
            arg_labels={"scope": "범위"}))
        changed = self.plugin._connector_manifest(base.DEMO)
        self.assertEqual(changed["tools"], self.manifest["tools"])
        self.assertEqual(changed["server"], self.manifest["server"])
        self.assertEqual(changed["execution_guard"], self.manifest["execution_guard"])
        self.assertNotEqual(changed["execution_guard_manifest_sha256"], self.guard["manifestSha256"])
        self.assertEqual(self.guard_module._guard_support(PROFILE, changed, self.entry)["state"], "pending")
        self.assertEqual(self.request(EXECUTE, "POST", self.body(execution=True))[0], 409)
        self.assertEqual(self.supports + self.claims + self.trades, [])

    def test_revocation_during_callback_blocks_prepare_and_execution(self):
        for route, body in ((PREPARE, self.body()), (EXECUTE, self.body(execution=True))):
            self.write_state()
            self.mode = "revoke"
            self.assertEqual(self.request(route, "POST", body)[0], 409)
        self.assertEqual(self.claims + self.trades, [])

    def test_missing_guard_reinstallation_and_changed_revision_fail_closed(self):
        self.entry.pop("guard")
        self.write_state()
        self.assertEqual(self.request(PREPARE, "POST", self.body())[0], 409)
        self.entry["guard"] = {**self.guard, "connectionUpdatedAt": "2026-10-10T00:00:01Z"}
        self.write_state()
        self.mode = "revision"
        # 대역은 이전 revision을 응답한다.
        self.entry["guard"]["connectionUpdatedAt"] = "2026-10-10T00:00:02Z"
        self.write_state()
        self.assertEqual(self.request(EXECUTE, "POST", self.body(execution=True))[0], 409)
        self.assertEqual(self.claims + self.trades, [])

    def test_guard_metadata_parser_never_accepts_nonce_or_ticket(self):
        for name in ("nonce", "ticket", "allowed"):
            changed = {**self.guard, name: "not-persisted"}
            with self.assertRaises(ValueError):
                self.guard_module._binding_guard(changed)
        for value in (1, "0", "01", "9223372036854775808"):
            with self.assertRaises(ValueError):
                self.guard_module._binding_guard({**self.guard, "bindingId": value})

    def test_status_uses_fresh_support_and_never_removes_financial_exclude(self):
        config = {"mcp_servers": {"demo": self.manifest["server"]}, "platform_toolsets": {"api_server": ["demo"]}}
        (self.profile / "config.yaml").write_text(yaml.safe_dump(config))
        for mode in ("ok", "missing", "nonce"):
            self.mode = mode
            status, answer = self.request("/api/connectors", "GET")
            self.assertEqual(status, 200, answer)
            self.assertEqual(answer["connectors"][0]["execution_guard"]["state"], "pending")
            self.assertIn("place_order", yaml.safe_load((self.profile / "config.yaml").read_text())["mcp_servers"]["demo"]["tools"]["exclude"])
        self.assertEqual(len(self.supports), 3)
        self.assertEqual(self.claims + self.trades, [])

    def test_old_install_definition_is_hidden_again_without_changing_read_tools(self):
        self.entry["server"]["tools"]["exclude"] = ["list_scopes"]
        self.write_state()
        config = {"mcp_servers": {"demo": self.entry["server"]}, "platform_toolsets": {"api_server": ["demo"]}}
        (self.profile / "config.yaml").write_text(yaml.safe_dump(config))
        self.mode = "missing"
        status, answer = self.request("/api/connectors", "GET")
        self.assertEqual(status, 200, answer)
        self.assertFalse(answer["connectors"][0]["configured"])
        server = yaml.safe_load((self.profile / "config.yaml").read_text())["mcp_servers"]["demo"]
        self.assertEqual(server["tools"]["exclude"], ["list_scopes", "place_order"])
        self.assertEqual(self.claims + self.trades, [])

    def test_checkout_guard_takes_purchase_create_tool_without_scope(self):
        original = json.loads((self.connector_root / "connector.json").read_text())
        accepted = copy.deepcopy(original)
        accepted["tools"]["place_order"] = {"risk": "PURCHASE"}
        accepted["execution_guard"].update(kinds={"place_order": "CHECKOUT"}, scope_fields=[])
        (self.connector_root / "connector.json").write_text(json.dumps(accepted))
        self.assertEqual(self.plugin._connector_manifest(base.DEMO)["execution_guard"]["kinds"], {"place_order": "CHECKOUT"})
        for change in (lambda value: value["execution_guard"].update(scope_fields=original["execution_guard"]["scope_fields"]),
                       lambda value: value["tools"].update(place_order={"risk": "FINANCIAL"}),
                       lambda value: value["execution_guard"]["operations"].update(place_order="CANCEL"),
                       lambda value: value["execution_guard"].update(kinds={"place_order": "ORDER"})):
            modified = copy.deepcopy(accepted)
            change(modified)
            (self.connector_root / "connector.json").write_text(json.dumps(modified))
            self.assertIsNone(self.plugin._connector_manifest(base.DEMO))
        # 금융 선언은 빈 scope 를 받지 않는다.
        modified = copy.deepcopy(original)
        modified["execution_guard"]["scope_fields"] = []
        (self.connector_root / "connector.json").write_text(json.dumps(modified))
        self.assertIsNone(self.plugin._connector_manifest(base.DEMO))
        (self.connector_root / "connector.json").write_text(json.dumps(original))

    def test_manifest_guard_is_strict_and_execution_env_cannot_be_installed(self):
        original = json.loads((self.connector_root / "connector.json").read_text())
        for change in (lambda value: value["execution_guard"].update(extra=True),
                       lambda value: value["execution_guard"].update(prepare_tool="place_order"),
                       lambda value: value["execution_guard"]["scope_fields"][0].update(arg="clientOrderId"),
                       lambda value: value["execution_guard"]["scope_fields"][0].update(field="token"),
                       lambda value: value["execution_guard"].update(kinds={}),
                       lambda value: value["execution_guard"].update(kinds={"list_scopes": "ORDER"}),
                       lambda value: value["execution_guard"].update(kinds={"place_order": "TRADE"})):
            modified = copy.deepcopy(original)
            change(modified)
            (self.connector_root / "connector.json").write_text(json.dumps(modified))
            self.assertIsNone(self.plugin._connector_manifest(base.DEMO))
        modified = copy.deepcopy(original)
        modified["execution_guard"]["kinds"] = {"place_order": "CONDITIONAL"}
        (self.connector_root / "connector.json").write_text(json.dumps(modified))
        self.assertEqual(self.plugin._connector_manifest(base.DEMO)["execution_guard"]["kinds"], {"place_order": "CONDITIONAL"})
        (self.connector_root / "connector.json").write_text(json.dumps(original))
        modified = copy.deepcopy(self.manifest)
        modified["server"]["env"]["FOS_APPROVAL_TICKET"] = "${FOS_APPROVAL_TICKET}"
        with self.assertRaises(ValueError):
            self.guard_module._guard_manifest(modified, original)
