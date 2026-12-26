"""로컬 플러그인 서버의 실행기 정의를 검사한다(docs/features/platform/user-secret-store/design.md 의 「실행기」).

실행기는 실제 자식 프로세스로 띄운다. Hermes 처럼 몇 기본 env 에 서버 정의의 `env` 만 얹어 넘긴다.
옛 보관 파일 정의는 PR2 부터 띄우지 않는다. 중계 동작은 `test_connector_launcher_relay.py` 가 본다.
"""

import json
import pathlib
import subprocess

import launcher_support
from dashboard_profile_api_support import DEMO, DEMO_VALUE, ProfileApiRouteTest


class ConnectorLauncherTest(ProfileApiRouteTest):
    def bound(self):
        """시험 플러그인을 값 받기 주소로 붙인다. 서버 정의를 돌려준다."""
        self.bind_fixture()
        response = self.bind()
        self.assertEqual(response.status_code, 200, response.body)
        return self.alice_config()["mcp_servers"]["demo"]

    def env_dump_server(self):
        """실제 서버 자리의 실행 파일을 받은 env 를 파일로 내는 스크립트로 바꾼다. 그 파일 경로를 돌려준다."""
        out = self.root.parent / "child-env.txt"
        pathlib.Path(self.connector_command).write_text("#!/bin/sh\n/usr/bin/env > '%s'\n" % out, encoding="utf-8")
        return out

    def run_definition(self, definition, environ=None):
        """Hermes 가 하듯 기본 env 에 정의의 `env` 만 얹어 정의의 command 와 args 로 띄운다."""
        env = {"PATH": "/usr/bin:/bin", "HOME": str(self.root.parent), **(environ or {}), **definition["env"]}
        return subprocess.run([definition["command"], *definition["args"]], env=env, capture_output=True,
                              text=True, timeout=30)

    def assert_no_secret(self, text):
        self.assertNotIn(DEMO_VALUE, text)
        self.assertNotIn(str(self.root.parent), text)

    def test_installed_relay_definition_keeps_no_value(self):
        """설치한 정의는 값 받기 주소를 둔 중계 정의다. 정의와 `.env` 에 값이 없고 옛 보관 파일 env 도 없다."""
        definition = self.bound()
        config_text = (self.root / "alice/config.yaml").read_text(encoding="utf-8")
        self.assert_no_secret(self.env_text())
        self.assertNotIn(DEMO_VALUE, config_text)
        self.assertEqual(definition["args"][0], "-I")
        self.assertEqual(definition["env"]["DEMO_TOKEN"], "")
        self.assertEqual(definition["env"]["FOS_ASSISTANT_CONNECTOR_VALUES_URL"], self.launcher_env()[
            "FOS_ASSISTANT_CONNECTOR_VALUES_URL"])
        self.assertFalse([name for name in definition["env"] if name.startswith("FOS_ASSISTANT_CONNECTOR_VAULT_")])

    def test_old_vault_definition_does_not_start_and_leaks_nothing(self):
        """남은 옛 보관 파일 정의는 띄우지 않고 `vault_definition` 하나로 끝난다(PR2)."""
        self.bound()
        entry = launcher_support.vault_definition_entry(self, self.root / "alice", DEMO)
        out = self.env_dump_server()
        finished = self.run_definition(entry["server"])
        self.assertEqual((finished.returncode, finished.stderr), (78, "connector-launcher: vault_definition\n"))
        self.assert_no_secret(finished.stderr + finished.stdout)
        self.assertFalse(out.exists())

    def test_relay_definition_failures_exit_without_values_or_paths(self):
        """중계 정의의 인자가 틀리면 78 로 끝나고 stderr 에 이유 단어만 남는다."""
        definition = self.bound()
        args = definition["args"]
        for broken in (args[:args.index("--")], [*args[:4], "token=BAD-NAME", *args[args.index("--"):]]):
            finished = self.run_definition({**definition, "args": broken})
            self.assertEqual((finished.returncode, finished.stderr), (78, "connector-launcher: arguments\n"))
            self.assert_no_secret(finished.stderr + finished.stdout)

    def test_definition_comparison_knows_relay_and_legacy_definitions(self):
        """중계 정의와 옛 정의를 맞다고 보고, 경로나 칸이 바뀐 정의와 옛 보관 파일 정의는 맞지 않다고 본다."""
        definition = self.bound()
        manifest = self.plugin._connector_manifest(DEMO)
        matches = lambda server: self.plugin._server_matches(manifest, server)
        legacy = self.plugin._connector_server(manifest)
        legacy["env"]["DEMO_SCOPE"] = ""
        self.assertTrue(matches(definition))
        self.assertTrue(matches(legacy))
        moved = lambda **env: {**definition, "env": {**definition["env"], **env}}
        self.assertFalse(matches({**definition, "command": "/elsewhere/python"}))
        self.assertFalse(matches(moved(FOS_ASSISTANT_CONNECTOR_VAULT_DIR="/elsewhere/vault")))
        self.assertFalse(matches(moved(FOS_ASSISTANT_CONNECTOR_VALUES_URL="not a url")))
        self.assertFalse(matches(moved(DEMO_TOKEN="literal")))
        self.assertFalse(matches(moved(FOS_ASSISTANT_CONNECTOR_ATTACH_MARK="운영자 값")))
        args = list(definition["args"])
        args[args.index("token=DEMO_TOKEN")] = "token=DEMO_OTHER"
        self.assertFalse(matches({**definition, "args": args}))
        old = launcher_support.vault_definition_entry(self, self.root / "alice", DEMO)
        self.assertFalse(matches(old["server"]))
        # 다른 연결 id 를 여는 실행기 정의는 소유 기록으로 받지 않는다.
        state_path = self.root / "alice" / self.plugin.CONNECTOR_STATE
        state = json.loads(state_path.read_text(encoding="utf-8"))
        args = list(definition["args"])
        args[2] = "c2"
        state[DEMO]["server"] = {**definition, "args": args}
        with self.assertRaises(ValueError):
            self.plugin._connector_state(state)

    def test_same_definition_after_a_value_change_needs_no_restart(self):
        """값을 바꿔도 정의는 그대로라 다시 설치가 재시작 대기를 답하지 않는다(설계 DECISION13)."""
        self.bound()
        self.store_values("c1", DEMO, {"token": "demo_ok_1111111111"})
        repeated = self.bind()
        self.assertEqual({key: repeated.body[key] for key in ("changed", "restart_required")},
                         {"changed": False, "restart_required": False})
        self.assertEqual(self.launched()[1]["env"]["DEMO_TOKEN"], "demo_ok_1111111111")
        self.assertIs(self.status_of()["connectors"][0]["configured"], True)
