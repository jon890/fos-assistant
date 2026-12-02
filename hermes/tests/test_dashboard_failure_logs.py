"""대시보드 plugin 이 실패를 삼키던 자리에서 예외 종류와 자리를 로그에 남기는지 검사한다.

로그에는 `KeyError@product_page.py:271` 꼴의 종류와 자리만 남고 예외 메시지, 칸 값, 경로, 설정 줄은 남지 않아야 한다.
"""

import io
import json
import re
import sys
import urllib.error
from contextlib import redirect_stderr
from unittest import mock

from dashboard_profile_api_support import DEMO
from plugin_loading import patch_plugin
from test_connector_call import collected_logs
import test_connector_launcher as launcher_tests
from test_connector_oauth_launch import TOKEN_ENV, TOKEN_URL
from test_connector_vault_encryption import VaultKeyTest

# 예외 메시지에 넣는 값이다. 어느 로그에도 나오면 안 된다.
SECRET = "secret_value_0123"
GUARD = {"v": 1, "protocol": "approval-claim-v2", "bindingId": "14", "connectionId": "13",
         "connectionUpdatedAt": "2026-10-10T00:00:00.123456Z", "manifestSha256": "a" * 64}


class DashboardFailureLogTest(VaultKeyTest):
    env_dump_server = launcher_tests.ConnectorLauncherTest.env_dump_server
    run_definition = launcher_tests.ConnectorLauncherTest.run_definition

    def setUp(self):
        super().setUp()
        self.common = sys.modules[self.plugin.__name__ + ".common"]
        self.common._WARNED_ONCE.clear()
        self.addCleanup(self.common._WARNED_ONCE.clear)

    def module(self, name):
        return sys.modules[self.plugin.__name__ + "." + name]

    def assert_kind(self, lines, pattern):
        text = "\n".join(lines)
        self.assertRegex(text, pattern)
        self.assertNotIn(SECRET, text)
        return text

    def test_failure_kind_names_the_nearest_plugin_frame_without_the_message(self):
        try:
            self.common._atomic_private_write(self.root / SECRET / "file", b"")
        except FileNotFoundError as error:
            kind = self.common._failure_kind(error)
        self.assertRegex(kind, r"^FileNotFoundError@common\.py:\d+$")
        self.assertEqual(self.common._failure_kind(KeyError(SECRET)), "KeyError")
        try:
            raise ValueError(SECRET)
        except ValueError as error:
            # plugin 밖의 프레임만 있으면 가장 안쪽 프레임을 쓴다.
            self.assertRegex(self.common._failure_kind(error), r"^ValueError@test_dashboard_failure_logs\.py:\d+$")

    def test_status_probe_failure_warns_once_per_kind(self):
        status = self.module("connector_status")
        with collected_logs() as lines:
            for _ in range(3):
                self.assertFalse(status._bind_skills_installed(self.root, {}, {}, {}))
        warned = [line for line in lines if "bind_skills" in line]
        self.assertEqual(len(warned), 1, lines)
        self.assertRegex(warned[0], r"KeyError@connector_status\.py:\d+")

    def test_connector_probe_failure_warns_once_without_config_lines(self):
        self.bind_fixture()
        self.assertEqual(self.bind().status_code, 200)
        (self.root / "alice/config.yaml").write_text("mcp_servers: [%s\n" % SECRET, encoding="utf-8")
        with collected_logs() as lines:
            self.assertEqual(self.connector_probe(), 503)
            self.assertEqual(self.connector_probe(), 503)
        warned = [line for line in lines if "connector probe demo" in line]
        self.assertEqual(len(warned), 1, lines)
        self.assert_kind(warned, r"Error@connector_install\.py:\d+")

    def test_guard_support_failure_logs_status_or_kind(self):
        guard = self.module("connector_guard")
        manifest = {"id": DEMO, "execution_guard": {"protocol": "approval-claim-v2"}, "execution_guard_manifest_sha256": "a" * 64}
        entry = {"mode": "bind", "guard": GUARD}
        env = {"FOS_CONNECTOR_EXECUTIONS_BASE_URL": "http://control-plane.test",
               "HERMES_DASHBOARD_PROFILE_API_SECRET": SECRET}
        failures = [urllib.error.HTTPError("http://control-plane.test", 503, SECRET, {}, io.BytesIO(b"")),
                    urllib.error.URLError(ConnectionRefusedError(SECRET))]
        for failure, pattern in zip(failures, [r"금융 보호 지원.*http_503", r"URLError@connector_guard\.py:\d+"]):
            opener = mock.Mock()
            opener.open.side_effect = failure
            with mock.patch.dict("os.environ", env), \
                    mock.patch.object(guard.urllib.request, "build_opener", return_value=opener), \
                    collected_logs() as lines:
                self.assertEqual(guard._guard_support("alice", manifest, entry)["state"], "pending")
            self.assert_kind(lines, pattern)

    def test_unreadable_oauth_file_logs_in_dashboard_and_launcher(self):
        self.use_keys()
        demo, _ = self.bind_fixture()
        self.declare_oauth(demo)
        store = self.plugin.connector_oauth_store
        response = self.bind()
        self.assertEqual(response.status_code, 200, response.body)
        definition = self.alice_config()["mcp_servers"]["demo"]
        store._write_oauth("c1", DEMO, {"provider": "github", "refresh_token": SECRET, "granted_scopes": [],
                                        "token_url": TOKEN_URL})
        store._side_path("c1", store.OAUTH_SUFFIX).write_bytes(b"{" + SECRET.encode())

        # 대시보드 직접 실행은 빈 값으로 이어 가고 종류를 남긴다.
        with collected_logs() as lines:
            self.assertEqual(self.module("connector_launch")._oauth_token_url("c1", DEMO), "")
        self.assert_kind(lines, r"oauth_unreadable \w+@connector_\w+\.py:\d+")

        # 실행기는 서버를 그대로 띄우고 자식 로그가 옮기는 모양의 이유 낱말 한 줄을 쓴다.
        out = self.env_dump_server()
        finished = self.run_definition(definition)
        self.assertEqual(finished.returncode, 0, finished.stderr)
        child = dict(line.split("=", 1) for line in out.read_text(encoding="utf-8").splitlines() if "=" in line)
        self.assertEqual(child[TOKEN_ENV], "")
        launcher_lines = [line for line in finished.stderr.splitlines() if line.startswith("connector-launcher:")]
        self.assertEqual(len(launcher_lines), 1, finished.stderr)
        self.assertRegex(launcher_lines[0], r"^connector-launcher: oauth_unreadable_[A-Za-z_]+$")
        self.assertTrue(self.module("connector_child_log")._diagnostic_line(launcher_lines[0]))
        self.assertNotIn(SECRET, finished.stderr)

    def test_oauth_request_failure_logs_transport_kind(self):
        oauth = self.module("connector_oauth")
        with mock.patch.object(oauth.urllib.request, "urlopen",
                               side_effect=urllib.error.URLError(TimeoutError(SECRET))), collected_logs() as lines:
            self.assertEqual(oauth._http("POST", "https://token.test/" + SECRET), (None, None))
        self.assert_kind(lines, r"POST 요청이 닿지 않았다: URLError@connector_oauth\.py:\d+<-TimeoutError")

    def test_profile_checks_log_kind_and_place_instead_of_message(self):
        type(self).list_fails = True
        with collected_logs() as lines:
            self.assertIsNone(self.module("profiles")._profile_names())
        text = "\n".join(lines)
        self.assertRegex(text, r"profile 목록을 읽지 못했다: OSError@profiles\.py:\d+")
        self.assertNotIn("list failed", text)
        self.assertNotIn("Traceback", text)

        with mock.patch.object(self.profiles, "profile_exists", side_effect=OSError(SECRET)), \
                collected_logs() as lines:
            body = {"profile": "owner", "key": "API_SERVER_KEY", "value": "x"}
            self.assertEqual(self.request("/api/env", "PUT", token="valid", body=body), 500)
            self.assertEqual(self.session_provider().status_code, 503)
        self.assert_kind(lines, r"profile 을 확인하지 못했다: OSError@common\.py:\d+")
        self.assert_kind(lines, r"session 저장소를 읽지 못했다: OSError@common\.py:\d+")

    def test_skill_owner_failure_logs_kind(self):
        skill_list = self.module("skill_list")
        response = object()
        with mock.patch.object(skill_list, "_skill_owners", side_effect=ValueError(SECRET)), \
                collected_logs() as lines:
            import asyncio

            self.assertIs(asyncio.run(skill_list._with_skill_owners("owner", response)), response)
        self.assert_kind(lines, r"스킬 설치 출처를 읽지 못했다: ValueError@skill_list\.py:\d+")

    def test_config_check_and_write_failures_log_kind_without_yaml(self):
        body = self.file_body()
        with patch_plugin(self.plugin, "_bound_connectors", side_effect=RuntimeError(SECRET)), \
                collected_logs() as lines:
            self.assertEqual(self.request("/api/config", "PUT", token="valid", body=body), 500)
        self.assert_kind(lines, r"profile 설정을 검증하지 못했다: RuntimeError@toolconfig\.py:\d+")

        with patch_plugin(self.plugin, "_write_checked_config", side_effect=RuntimeError(SECRET)), \
                collected_logs() as lines:
            self.assertEqual(self.request("/api/config", "PUT", token="valid", body=body), 500)
        self.assert_kind(lines, r"검사한 profile 설정을 쓰지 못했다: RuntimeError@routes\.py:\d+")
        self.assertFalse(any(re.search(r"Traceback", line) for line in lines))
        self.assertNotIn(SECRET, json.dumps(body))
