"""실제 stdio와 로컬 HTTP 대역으로 원문 전달과 금융 차단을 검증한다."""

import asyncio
import base64
import copy
import hashlib
import hmac
import http.server
import importlib
import json
import logging
import os
import pathlib
import shutil
import threading
import time
import types
import unittest
from unittest import mock

import launcher_support
import test_connector_execute as execute_base
import test_connector_manifest as base

REPO = pathlib.Path(__file__).resolve().parents[4]
PROFILE = execute_base.PROFILE
PREPARE = "/api/connectors/%s/prepare" % base.DEMO
EXECUTE = "/api/connectors/%s/execute" % base.DEMO


class ConnectorGuardCase(execute_base.ConnectorExecuteTest):
    # 기반의 기존 테스트를 새 fixture로 재실행하지 않는다.
    def setUp(self):
        super().setUp()
        self.guard_module = importlib.import_module(self.plugin.__name__ + ".connector.guard.core")
        self.validation = importlib.import_module(self.plugin.__name__ + ".connector_guard_validation")
        self.vector = json.loads((REPO / "test/resources/financial-transport-v1.json").read_text())
        self.ticket_vector = json.loads((REPO / "test/resources/financial-ticket-v1.json").read_text())
        self.cases = json.loads((REPO / "test/fixtures/financial-approval-v1.json").read_text())
        self.case = self.cases["cases"][0]
        self.rewrite("connector.json", lambda value: value.update(schema=2, tools={
            "list_scopes": {"risk": "READ"}, "prepare_order": {"risk": "READ"},
            "place_order": {"risk": "FINANCIAL", "identifiers": ["symbol"]}}, execution_guard={
                "protocol": "approval-claim-v2", "prepare_tool": "prepare_order",
                "scope_fields": [{"arg": "account_seq", "field": "scope"}], "operations": {"place_order": "CREATE"}}))
        shutil.copyfile(REPO / "hermes/plugins/dashboard-profile-api/tests/fixtures/financial-transport-server.py", self.connector_root / "server.py")
        (self.connector_root / "prepare-case.json").write_text(json.dumps(self.case))
        self.manifest = self.plugin._connector_manifest(base.DEMO)
        self.profile = self.profile_root / PROFILE
        (self.profile / ".env").write_text("DEMO_TOKEN=left_over_0123456789\nDEMO_SCOPE=000009\n")
        self.guard = {"v": 1, "protocol": "approval-claim-v2", "bindingId": "14", "connectionId": "13",
                      "connectionUpdatedAt": "2026-10-10T00:00:00.123456Z",
                      "manifestSha256": self.manifest["execution_guard_manifest_sha256"]}
        self.entry = {"server": self.manifest["server"], "allowlist_added": True, "mcp_server": "demo", "mode": "bind",
                      "vault": "c1", "skills": ["demo"], "guard": self.guard}
        self.write_state()
        self.supports, self.claims, self.trades = [], [], []
        self.mode = "ok"
        owner = self

        class Handler(http.server.BaseHTTPRequestHandler):
            def log_message(self, *args):
                pass

            def do_POST(self):
                body = json.loads(self.rfile.read(int(self.headers["Content-Length"])))
                status, answer = 200, {}
                if self.path.endswith("/support"):
                    owner.supports.append((body, self.headers.get("Authorization")))
                    answer = {key: value for key, value in body.items() if key not in {"profile", "connectorId"}}
                    if owner.mode == "missing":
                        status = 404
                    elif owner.mode == "replay":
                        answer = owner.replay
                    elif owner.mode == "nonce":
                        answer["nonce"] = "00000000-0000-4000-8000-000000000000"
                    elif owner.mode == "revision":
                        answer["connectionUpdatedAt"] = "2026-10-10T00:00:01Z"
                    elif owner.mode == "boolean":
                        answer["v"] = True
                    elif owner.mode == "revoke":
                        owner.write_state({})
                    elif owner.mode == "redirect":
                        status = 307
                    owner.replay = copy.deepcopy(answer)
                elif self.path.endswith("/claim"):
                    owner.claims.append(body)
                    answer = {"v": 1, "allowed": True}
                else:
                    owner.trades.append(body)
                    status = 404
                self.send_response(status)
                if status == 307:
                    self.send_header("Location", owner.url + "/trade")
                self.end_headers()
                self.wfile.write(json.dumps(answer).encode())

        server = http.server.ThreadingHTTPServer(("127.0.0.1", 0), Handler)
        thread = threading.Thread(target=server.serve_forever, daemon=True)
        thread.start()
        self.addCleanup(thread.join)
        self.addCleanup(server.server_close)
        self.addCleanup(server.shutdown)
        self.url = "http://127.0.0.1:%d" % server.server_port
        patch = mock.patch.dict(os.environ, {"FOS_CONNECTOR_EXECUTIONS_BASE_URL": self.url,
                                            "HERMES_DASHBOARD_PROFILE_API_SECRET": self.ticket_vector["token"]})
        patch.start()
        self.addCleanup(patch.stop)

    def write_state(self, state=None):
        (self.profile / self.plugin.CONNECTOR_STATE).write_text(json.dumps({base.DEMO: self.entry} if state is None else state))

    async def send(self, path, method, body=None, token="valid"):
        query = types.SimpleNamespace(getlist=lambda key: [PROFILE] if path == "/api/connectors" else [],
                                      keys=lambda: ["profile"] if path == "/api/connectors" else [])
        request = types.SimpleNamespace(url=types.SimpleNamespace(path=path), method=method, token=token,
                                        state=types.SimpleNamespace(), query_params=query)
        async def tree():
            return body
        async def raw():
            return getattr(self, "raw_body", json.dumps(body).encode())
        async def next_handler(current):
            return types.SimpleNamespace(status_code=401, body=b"null")
        request.json, request.body = tree, raw
        answer = await self.gate(request, next_handler)
        return answer.status_code, json.loads(answer.body)

    def body(self, execution=False):
        args = json.loads(self.vector["argsJson"]) if execution else json.loads(self.case["modelArgsJson"])
        body = {"profile": PROFILE, "hermes_tool": "mcp__demo__place_order", "args": args,
                "values": {"token": "demo_ok_0123456789", "scope": "000007"}}
        if execution:
            claims = json.loads(self.ticket_vector["payload"])
            claims["argsSha256"] = self.vector["argsSha256"]
            claims["scopeSha256"] = self.vector["scopeSha256"]
            claims["profile"], claims["connectorId"] = PROFILE, base.DEMO
            raw = base64.urlsafe_b64encode(json.dumps(claims, separators=(",", ":")).encode()).decode().rstrip("=")
            key = hmac.digest(self.ticket_vector["token"].encode(), b"fos-approval-signing-key-v1", "sha256")
            signature = base64.urlsafe_b64encode(hmac.digest(key, b"fos-approval-claim-v1" + raw.encode(), "sha256")).decode().rstrip("=")
            body["execution"] = {"v": 1, "protocol": "approval-claim-v2", "ticket": raw + "." + signature,
                                 "argsJson": self.vector["argsJson"], "argsSha256": self.vector["argsSha256"]}
        return body

    def body_without_values(self):
        return {key: value for key, value in self.body().items() if key != "values"}


# unittest의 기반 테스트 상속을 피하면서 setup과 환경 복구만 재사용한다.
for _name in list(vars(execute_base.ConnectorExecuteTest)):
    if _name.startswith("test_"):
        setattr(ConnectorGuardCase, _name, None)


class ConnectorGuardTransportTest(ConnectorGuardCase):
    def test_guard_time_is_taken_from_prepare_budget(self):
        """보호 확인에 쓴 시간을 준비 도구의 한도에서 빼 둘을 합쳐 한도 안에서 끝낸다"""
        run = importlib.import_module(self.plugin.__name__ + ".connector_run")
        guard = run._guard_operation

        async def slow_guard(*args, **kwargs):
            await asyncio.sleep(2)
            return await guard(*args, **kwargs)

        async def stuck_tool(*args, **kwargs):
            await asyncio.sleep(30)

        with mock.patch.object(run, "_guard_operation", slow_guard), \
                mock.patch.object(run, "_run_connector_prepare", stuck_tool), \
                mock.patch.object(run, "CONNECTOR_PREPARE_TIMEOUT_SECONDS", 3):
            started = time.monotonic()
            status, _ = self.request(PREPARE, "POST", self.body())
        self.assertEqual(status, 504)
        # 한도를 따로 재면 2초와 3초를 더해 5초가 걸린다.
        self.assertLess(time.monotonic() - started, 4.5)

    def test_actual_prepare_and_legacy_empty_call(self):
        status, answer = self.request(PREPARE, "POST", self.body())
        self.assertEqual(status, 200, answer)
        self.assertTrue(answer["ok"], answer)
        self.assertEqual(answer["result"]["executionArgs"], json.loads(self.vector["argsJson"]))
        self.assertEqual(self.request("/api/connectors/%s/call" % base.DEMO, "POST", {"tool": "list_scopes", "values": {}}),
                         (200, {"ok": True, "result": {"empty": True, "executionEnv": False}}))
        self.assertEqual(self.claims + self.trades, [])

    def test_actual_child_receives_original_hash_and_discards_execution_env(self):
        before = (self.profile / ".env").read_bytes(), (self.profile / self.plugin.CONNECTOR_STATE).read_bytes()
        body = self.body(execution=True)
        status, answer = self.request(EXECUTE, "POST", body)
        self.assertEqual(status, 200, answer)
        self.assertEqual(answer, {"ok": True, "result": {"argsMatched": True, "argsSha256": self.vector["argsSha256"],
                                                        "cleared": True, "claimed": True}})
        self.assertEqual(len(self.claims), 1)
        self.assertEqual(self.claims[0]["ticket"], body["execution"]["ticket"])
        self.assertEqual(self.trades, [])
        self.assertEqual(before, ((self.profile / ".env").read_bytes(), (self.profile / self.plugin.CONNECTOR_STATE).read_bytes()))
        self.assertNotIn(body["execution"]["ticket"], json.dumps(answer))

    def test_old_vault_definition_binding_stops_at_the_profile_stage(self):
        """옛 보관 파일 정의의 바인딩은 보관 파일을 읽지 않는다. 본문에 값이 없으면 profile 단계에서 멈추고 자식을 띄우지 않는다."""
        launcher_support.use_vault_root(self, self.base / "hermes")
        self.entry = launcher_support.vault_definition_entry(self, self.profile, base.DEMO, entry=self.entry)
        (self.profile / ".env").write_text("", encoding="utf-8")
        status, answer = self.request(PREPARE, "POST", self.body_without_values())
        self.assertEqual((status, answer), (200, {"ok": False, "error": "unavailable", "stage": "profile", "code": "-"}))
        self.assertEqual(self.claims, [])

    def test_relay_binding_prepares_and_executes_with_request_values(self):
        """중계 정의의 바인딩은 값을 본문 `values` 로만 받는다. 보관 파일 없이 scope 검사와 실행이 돌고, 본문이 없으면 멈춘다."""
        launcher_support.use_vault_root(self, self.base / "hermes")
        self.write_state()
        self.entry = launcher_support.relay_entry(self, self.profile, base.DEMO, "http://127.0.0.1:9/values")
        (self.profile / ".env").write_text("", encoding="utf-8")
        values = {"token": "demo_ok_0123456789", "scope": "000007"}
        status, answer = self.request(PREPARE, "POST", {**self.body(), "values": values})
        self.assertEqual(status, 200, answer)
        self.assertTrue(answer["ok"], answer)
        status, answer = self.request(EXECUTE, "POST", {**self.body(execution=True), "values": values})
        self.assertEqual(status, 200, answer)
        self.assertEqual(len(self.claims), 1)
        self.assertNotIn(values["token"], json.dumps(answer))
        # 비운 scope 칸은 scope 단계에서 거절한다.
        self.assertEqual(self.request(PREPARE, "POST", {**self.body(), "values": {**values, "scope": ""}})[0], 409)
        # 본문에 값이 없으면 Hermes 쪽에 읽을 자리가 없어 profile 단계에서 멈춘다.
        status, answer = self.request(PREPARE, "POST", self.body_without_values())
        self.assertEqual((status, answer), (200, {"ok": False, "error": "unavailable", "stage": "profile", "code": "-"}))
        self.assertEqual(len(self.claims), 1)

    def test_missing_support_and_legacy_financial_have_no_calls(self):
        self.mode = "missing"
        self.assertEqual(self.request(PREPARE, "POST", self.body())[0], 409)
        self.assertEqual(self.request(EXECUTE, "POST", self.body(execution=True))[0], 409)
        self.mode = "ok"
        self.assertEqual(self.request(EXECUTE, "POST", self.body())[0], 409)
        self.assertEqual(self.claims + self.trades, [])

    def test_prepare_requires_service_token_profile_and_target(self):
        for token in (None, "wrong"):
            self.assertEqual(self.request(PREPARE, "POST", self.body(), token=token)[0], 401)
        for name in ("list_scopes", "prepare_order", "write_note"):
            body = self.body()
            body["hermes_tool"] = "mcp__demo__" + name
            self.assertEqual(self.request(PREPARE, "POST", body)[0], 409)
        body = self.body()
        body["profile"] = "missing"
        self.assertEqual(self.request(PREPARE, "POST", body)[0], 404)
        self.assertEqual(self.request("/api/connectors/%s/call" % base.DEMO, "POST", {"tool": "prepare_order", "values": {}})[0], 400)

    def assert_stage(self, body, status, stage, code="-", recovery=None, details=None):
        # 기반 fixture 가 로그를 꺼 두므로 이 호출 동안만 켠다.
        logging.disable(logging.NOTSET)
        try:
            with self.assertLogs(self.plugin.logger, level="WARNING") as logs:
                actual, answer = self.request(PREPARE, "POST", body)
                self.assertEqual(actual, status)
        finally:
            logging.disable(logging.CRITICAL)
        text = "\n".join(logs.output)
        self.assertIn("stage=" + stage, text)
        if status == 200:
            self.assertIn("code=" + code, text)
            # Control Plane 이 로그에 남길 고정 코드만 응답에 싣는다. 플러그인 오류 문구와 값은 싣지 않는다.
            # 복구 어휘는 준비 도구가 선언된 코드로 거절했고 그 코드가 어휘를 선언했을 때만 싣는다.
            expected = {"ok": False, "error": "unavailable", "stage": stage, "code": code}
            if recovery is not None:
                expected["recovery"] = recovery
            if details is not None:
                expected["details"] = details
            self.assertEqual(answer, expected)
        # 계좌, 인자, 플러그인 오류 문구, profile 의 값은 남기지 않는다.
        for value in ("000007", "demo_ok_0123456789", "거절", json.dumps(body["args"])):
            self.assertNotIn(value, text)

    def test_prepare_rejections_log_fixed_stage_without_values(self):
        self.mode = "missing"
        self.assert_stage(self.body(), 409, "support")
        self.mode = "ok"
        body = self.body()
        body["hermes_tool"] = "mcp__demo__list_scopes"
        self.assert_stage(body, 409, "declaration")
        refused = self.connector_root / "prepare-error.json"
        refused.write_text(json.dumps({"code": "DEMO_FORBIDDEN"}))
        self.assert_stage(self.body(), 200, "prepare_tool", "DEMO_FORBIDDEN")
        # errors 표에 없는 코드는 남기지 않는다.
        refused.write_text(json.dumps({"code": "NOT_DECLARED"}))
        self.assert_stage(self.body(), 200, "prepare_tool", "-")
        # 핸들러 전에 SDK 입력 검증이 거절하면 고정 코드만 남기고 그 글은 남기지 않는다.
        refused.write_text(json.dumps({"code": None}))
        self.assert_stage(self.body(), 200, "prepare_tool", "sdk_invalid_params")
        refused.unlink()
        summary = json.loads(self.case["summaryJson"])
        summary["account"] = "12"
        (self.connector_root / "prepare-case.json").write_text(json.dumps(dict(self.case, summaryJson=json.dumps(summary))))
        self.assert_stage(self.body(), 200, "prepare_result")
        self.assertEqual(self.claims + self.trades, [])

    def test_prepare_rejection_carries_declared_recovery(self):
        # 복구 어휘를 선언한 코드를 더한다. 선언 해시가 바뀌므로 바인딩 guard 도 새 해시로 다시 쓴다.
        self.rewrite("connector.json", lambda value: value["errors"].update(
            DEMO_STALE={"category": "unavailable", "recovery": "workaround",
                        "details": ["viewport_width", "narrow_layout", "label"]}))
        self.manifest = self.plugin._connector_manifest(base.DEMO)
        self.guard["manifestSha256"] = self.manifest["execution_guard_manifest_sha256"]
        self.write_state()
        (self.connector_root / "prepare-error.json").write_text(json.dumps(
            {"code": "DEMO_STALE", "viewport_width": 780, "narrow_layout": True, "label": "화면 원문", "unknown": 4}))
        self.assert_stage(self.body(), 200, "prepare_tool", "DEMO_STALE", "workaround",
                          {"viewport_width": 780, "narrow_layout": True})
        self.assertEqual(self.claims + self.trades, [])

    def test_original_hash_strict_sdk_keys_and_types(self):
        body = self.body(execution=True)
        for label, change in (
                ("extra", lambda value: value["args"].update(extra=1)),
                ("number", lambda value: value["args"].update(quantity=2)),
                ("hash", lambda value: value["execution"].update(argsSha256="a" * 64)),
                ("boolean", lambda value: value["execution"].update(v=True)),
                ("raw", lambda value: value["execution"].update(argsJson="{} {}"))):
            with self.subTest(label=label):
                changed = copy.deepcopy(body)
                change(changed)
                self.assertEqual(self.request(EXECUTE, "POST", changed)[0], 409)
        self.assertEqual(self.claims + self.trades, [])

    def test_resume_tab_and_step_reach_the_child_env_only_in_the_exact_shape(self):
        # 사람 화면에서 멈춘 승인을 이어 갈 때 Control Plane 이 탭과 단계를 함께 보낸다(browser-cowork spec REQ8).
        body = self.body(execution=True)
        body["execution"]["resume"] = {"tab": "TAB1", "step": "product"}
        status, answer = self.request(EXECUTE, "POST", body)
        self.assertEqual(status, 200, answer)
        self.assertEqual(len(self.claims), 1)
        validation = importlib.import_module(self.plugin.__name__ + ".connector_guard_validation")
        env = validation._execution_env(body["execution"], body["args"])
        self.assertEqual(json.loads(env["FOS_APPROVAL_RESUME_JSON"]), {"tab": "TAB1", "step": "product"})
        self.assertNotIn("FOS_APPROVAL_RESUME_JSON", validation._execution_env(self.body(execution=True)["execution"], body["args"]))
        # 나눈 주문서 채우기의 첫 단계는 남긴 탭 없이 단계만 보낸다(purchase-flow 설계 「PR1 주문서 채우기를 둘로 나눈다」).
        start = copy.deepcopy(body)
        start["execution"]["resume"] = {"step": "start"}
        self.assertEqual(json.loads(validation._execution_env(start["execution"], body["args"])["FOS_APPROVAL_RESUME_JSON"]),
                         {"step": "start"})
        for label, resume in (("extra", {"tab": "TAB1", "step": "product", "x": 1}), ("tab", {"tab": "../a", "step": "product"}),
                              ("step", {"tab": "TAB1", "step": "Product"}), ("type", ["TAB1", "product"]),
                              ("only tab", {"tab": "TAB1"}), ("empty", {})):
            with self.subTest(label=label):
                changed = copy.deepcopy(body)
                changed["execution"]["resume"] = resume
                self.assertEqual(self.request(EXECUTE, "POST", changed)[0], 409)
        self.assertEqual(len(self.claims), 1)

    def test_shared_ticket_vector_and_independent_transport_hash(self):
        vector = self.ticket_vector
        key = hmac.digest(vector["token"].encode(), b"fos-approval-signing-key-v1", "sha256")
        actual = base64.urlsafe_b64encode(hmac.digest(key, b"fos-approval-claim-v1" + vector["payloadBase64Url"].encode(), "sha256")).decode().rstrip("=")
        self.assertEqual(actual, vector["signatureBase64Url"])
        self.assertEqual(hashlib.sha256(self.vector["argsJson"].encode()).hexdigest(), self.vector["argsSha256"])

    def test_duplicate_and_oversized_http_body_never_reach_child(self):
        for raw in (b'{"profile":"alice","hermes_tool":"mcp__demo__place_order","args":{},"args":{}}',
                    json.dumps(self.body()).encode() + b" {}", b" " * 32769):
            self.raw_body = raw
            self.assertEqual(self.request(PREPARE, "POST", self.body())[0], 400)
        del self.raw_body
        self.assertEqual(self.supports + self.claims + self.trades, [])

    def test_prepare_shared_valid_and_invalid_snapshot_vectors(self):
        for case in self.cases["cases"]:
            # scopeJson과 원문의 공백 크기는 DB snapshot의 입력이며 prepare 결과의 칸이 아니다.
            if case["name"].startswith("scope-") or "scopeJson" in case["name"] or "-bytes-" in case["name"]:
                continue
            with self.subTest(case=case["name"]):
                manifest = copy.deepcopy(self.manifest)
                manifest["execution_guard"]["operations"] = {case["tool"]: case["operation"]}
                manifest["execution_guard"]["scope_fields"] = self.cases["scopeFields"]
                manifest["fields"] = [{"key": "account", "env": "DEMO_SCOPE"}]
                def validate():
                    payload = {"v": 1, "executionArgs": self.guard_module._strict_json(case["executionArgsJson"]),
                               "summary": self.guard_module._strict_json(case["summaryJson"])}
                    return self.validation._prepare_result(payload, self.guard_module._strict_json(case["modelArgsJson"]), manifest, case["tool"], {"DEMO_SCOPE": "000007"})
                if case["valid"]:
                    validate()
                else:
                    with self.assertRaises((ValueError, TypeError, KeyError)):
                        validate()


if __name__ == "__main__":
    unittest.main()
