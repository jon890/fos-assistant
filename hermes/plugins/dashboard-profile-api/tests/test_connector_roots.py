"""dashboard-profile-api 가 플러그인 경로와 실행 파일을 환경 변수에서 읽는 규칙을 검사한다."""

import json
import logging
import os
import pathlib
import shutil
import sys
import tempfile
import types
import unittest
from unittest import mock

import shared_path  # noqa: F401
from plugin_loading import load_plugin


ROOT = pathlib.Path(__file__).resolve().parents[3]
PLUGIN = ROOT / "plugins/dashboard-profile-api/__init__.py"
ROOTS_ENV = "FOS_ASSISTANT_CONNECTOR_ROOTS"
COMMAND_ENV = "FOS_ASSISTANT_CONNECTOR_COMMAND"
AGENT_ROOT_ENV = "FOS_ASSISTANT_CONNECTOR_AGENT_ROOT"


class ConnectorEnvironmentTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        # plugin 은 모듈 머리에서 Hermes 모듈을 import 한다. 가짜를 끼운 뒤 불러오고 끝나면 되돌린다.
        auth = types.ModuleType("hermes_cli.dashboard_auth")
        for name in ("DashboardAuthProvider", "LoginStart", "Session", "TokenPrincipal"):
            setattr(auth, name, object)
        hermes = types.ModuleType("hermes_cli")
        hermes.dashboard_auth = auth
        modules = {
            "hermes_cli": hermes,
            "hermes_cli.dashboard_auth": auth,
            "starlette.responses": types.ModuleType("starlette.responses"),
        }
        previous = {name: sys.modules.get(name) for name in modules}

        def restore():
            for name, module in previous.items():
                if module is None:
                    sys.modules.pop(name, None)
                else:
                    sys.modules[name] = module

        cls.addClassCleanup(restore)
        sys.modules.update(modules)
        # 틀린 값은 경고 로그를 남긴다. 검사 출력에는 결과만 둔다.
        logging.disable(logging.CRITICAL)
        cls.addClassCleanup(logging.disable, logging.NOTSET)
        cls.plugin = load_plugin("connector_environment_test", PLUGIN, cls.addClassCleanup)

    def environment(self, **values):
        """세 환경 변수를 지운 뒤 준 값만 넣는다. 검사가 끝나면 되돌린다."""
        patch = mock.patch.dict(os.environ, values)
        patch.start()
        self.addCleanup(patch.stop)
        for name in (ROOTS_ENV, COMMAND_ENV, AGENT_ROOT_ENV):
            if name not in values:
                os.environ.pop(name, None)

    def entry(self, root, command=None, env=None, url=None):
        """읽은 운영 목록 항목 하나의 모양이다."""
        return {"root": pathlib.Path(root), "command": command, "env": env or {}, "url": url}

    def test_roots_reads_string_entries_as_plugin_directories(self):
        """문자열 값은 plugin 디렉터리로 읽는다. 실행 파일과 운영자 env 는 없다."""
        self.environment(**{ROOTS_ENV: json.dumps({"demo-notes": "/abs/path"})})
        self.assertEqual(self.plugin._connector_roots(), {"demo-notes": self.entry("/abs/path")})

    def test_roots_reads_object_entries(self):
        """object 값은 plugin 디렉터리와 실행 파일과 운영자 env 를 함께 준다. 두 모양을 섞어도 된다."""
        self.environment(**{ROOTS_ENV: json.dumps({
            "demo-notes": {"root": "/abs/demo", "command": "/abs/bin/runner", "env": {"DEMO_BASE": "value"}},
            "root-only": {"root": "/abs/only"},
            "plain": "/abs/plain",
        })})
        self.assertEqual(self.plugin._connector_roots(), {
            "demo-notes": self.entry("/abs/demo", "/abs/bin/runner", {"DEMO_BASE": "value"}),
            "root-only": self.entry("/abs/only"),
            "plain": self.entry("/abs/plain"),
        })

    def test_roots_is_empty_when_missing_or_malformed(self):
        """없거나 읽지 못하는 값은 플러그인이 없는 것으로 본다. 예외를 던지지 않는다."""
        self.environment()
        self.assertEqual(self.plugin._connector_roots(), {})
        for raw in ("", "   ", "not json", "[]", "null", '"text"', '{"x": 1}', '{"x": null}', '{"x": ["/abs"]}'):
            with self.subTest(raw=raw):
                self.environment(**{ROOTS_ENV: raw})
                self.assertEqual(self.plugin._connector_roots(), {})

    def test_roots_rejects_duplicate_keys_and_non_json_numbers(self):
        for raw in ('{"x":"/abs/a","x":"/abs/b"}',
                    '{"x":{"root":"/abs/a","env":{"DEMO_BASE":"a","DEMO_BASE":"b"}}}',
                    '{"x":{"root":"/abs/a","extra":NaN}}'):
            with self.subTest(raw=raw):
                self.environment(**{ROOTS_ENV: raw})
                self.assertEqual(self.plugin._connector_roots(), {})

    def test_roots_drops_only_relative_entries(self):
        """상대 경로 항목은 버리고 절대 경로 항목은 남긴다."""
        self.environment(**{ROOTS_ENV: json.dumps({"x": "relative"})})
        self.assertEqual(self.plugin._connector_roots(), {})
        self.environment(**{ROOTS_ENV: json.dumps({
            "x": "relative", "y": "/abs/y", "z": {"root": "/abs/z", "command": "runner"}})})
        self.assertEqual(self.plugin._connector_roots(), {"y": self.entry("/abs/y")})

    def test_roots_drops_only_malformed_object_entries(self):
        """모양이 틀린 object 항목만 버린다. 모르는 칸, 문자열이 아닌 값, root 없는 항목이 여기 해당한다."""
        for label, entry in (
            ("no root", {"command": "/abs/bin/runner"}),
            ("root type", {"root": 1}),
            ("command type", {"root": "/abs/x", "command": 1}),
            ("env type", {"root": "/abs/x", "env": ["DEMO_BASE"]}),
            ("env value type", {"root": "/abs/x", "env": {"DEMO_BASE": 1}}),
            ("unknown key", {"root": "/abs/x", "args": ["-c"]}),
        ):
            with self.subTest(label):
                self.environment(**{ROOTS_ENV: json.dumps({"x": entry, "y": "/abs/y"})})
                self.assertEqual(self.plugin._connector_roots(), {"y": self.entry("/abs/y")})

    def test_roots_reads_the_remote_url(self):
        """원격 MCP 플러그인의 항목은 `url` 을 갖는다. 실행 파일과 운영자 env 는 없다."""
        self.environment(**{ROOTS_ENV: json.dumps({
            "remote-notes": {"root": "/abs/remote", "url": "http://mcp.internal.test/mcp"},
            "plain": "/abs/plain",
        })})
        self.assertEqual(self.plugin._connector_roots(), {
            "remote-notes": self.entry("/abs/remote", url="http://mcp.internal.test/mcp"),
            "plain": self.entry("/abs/plain"),
        })

    def test_roots_drops_only_the_entry_whose_url_is_not_a_string(self):
        """`url` 이 문자열이 아니면 그 항목만 버린다. 주소의 모양은 원격 서버 정의를 읽을 때 본다."""
        for url in (1, ["https://mcp.test/mcp"], {"href": "https://mcp.test/mcp"}, True):
            with self.subTest(url=url):
                self.environment(**{ROOTS_ENV: json.dumps({"x": {"root": "/abs/x", "url": url}, "y": "/abs/y"})})
                self.assertEqual(self.plugin._connector_roots(), {"y": self.entry("/abs/y")})

    def test_command_reads_absolute_path(self):
        """절대 경로를 주면 그 값을 그대로 돌려준다."""
        self.environment(**{COMMAND_ENV: "/abs/bin/runner"})
        self.assertEqual(self.plugin._connector_command(), "/abs/bin/runner")

    def test_command_is_none_when_missing_empty_or_relative(self):
        """없거나 비었거나 상대 경로면 None 이다. 예외를 던지지 않는다."""
        self.environment()
        self.assertIsNone(self.plugin._connector_command())
        for raw in ("", "   ", "runner", "bin/runner", "./runner"):
            with self.subTest(raw=raw):
                self.environment(**{COMMAND_ENV: raw})
                self.assertIsNone(self.plugin._connector_command())

    def bundle(self, *names):
        """플러그인 묶음 루트를 만들고 이름마다 manifest 만 있는 디렉터리를 둔다."""
        temporary = tempfile.TemporaryDirectory()
        self.addCleanup(temporary.cleanup)
        root = pathlib.Path(temporary.name).resolve() / "bundle"
        root.mkdir()
        for name in names:
            self.manifest(root / name, {"name": name})
        return root

    def manifest(self, directory, value):
        path = directory / ".claude-plugin/plugin.json"
        path.parent.mkdir(parents=True)
        path.write_text(value if isinstance(value, str) else json.dumps(value), encoding="utf-8")

    def test_bundled_directories_are_listed_without_the_environment_list(self):
        """묶음 루트 바로 아래의 플러그인은 환경 변수 목록이 없어도 든다. 실행 파일은 기본값이고 env 와 url 은 없다."""
        root = self.bundle("demo-notes", "plain")
        self.environment(**{AGENT_ROOT_ENV: str(root), COMMAND_ENV: "/abs/bin/runner"})
        self.assertEqual(self.plugin._connector_roots(), {
            name: self.entry(root / name, "/abs/bin/runner") for name in ("demo-notes", "plain")})

    def test_bundled_directories_follow_the_deployment(self):
        """더한 디렉터리는 다시 띄우지 않아도 들고, 지운 디렉터리는 빠진다."""
        root = self.bundle("demo-notes")
        self.environment(**{AGENT_ROOT_ENV: str(root)})
        self.assertEqual(set(self.plugin._connector_roots()), {"demo-notes"})
        self.manifest(root / "plain", {"name": "plain"})
        self.assertEqual(set(self.plugin._connector_roots()), {"demo-notes", "plain"})
        shutil.rmtree(root / "demo-notes")
        self.assertEqual(set(self.plugin._connector_roots()), {"plain"})

    def test_environment_entry_wins_over_the_bundled_directory(self):
        """같은 이름은 환경 변수의 항목을 통째로 쓴다. 두 항목의 칸을 섞지 않는다."""
        root = self.bundle("demo-notes", "plain")
        listed = {"root": "/abs/demo", "env": {"DEMO_BASE": "value"}}
        self.environment(**{AGENT_ROOT_ENV: str(root), COMMAND_ENV: "/abs/bin/runner",
                            ROOTS_ENV: json.dumps({"demo-notes": listed, "outside": "/abs/outside"})})
        self.assertEqual(self.plugin._connector_roots(), {
            "demo-notes": self.entry("/abs/demo", env={"DEMO_BASE": "value"}),
            "outside": self.entry("/abs/outside"),
            "plain": self.entry(root / "plain", "/abs/bin/runner"),
        })

    def test_broken_environment_entry_is_not_replaced_by_the_bundled_directory(self):
        """환경 변수의 항목이 틀리면 그 이름은 빠진 채로 둔다. 목록 전체를 읽지 못하면 묶음도 싣지 않는다."""
        root = self.bundle("demo-notes", "plain")
        self.environment(**{AGENT_ROOT_ENV: str(root), ROOTS_ENV: json.dumps({"demo-notes": "relative"})})
        self.assertEqual(set(self.plugin._connector_roots()), {"plain"})
        self.environment(**{AGENT_ROOT_ENV: str(root), ROOTS_ENV: "not json"})
        self.assertEqual(self.plugin._connector_roots(), {})

    def test_bundled_directories_need_a_usable_root(self):
        """묶음 루트가 없거나 비었거나 상대 경로거나 디렉터리가 아니면 환경 변수 목록만 쓴다."""
        root = self.bundle("demo-notes")
        listed = {ROOTS_ENV: json.dumps({"y": "/abs/y"})}
        self.environment(**listed)
        self.assertEqual(self.plugin._connector_roots(), {"y": self.entry("/abs/y")})
        for raw in ("", "   ", "relative", str(root / "missing"), str(root / "demo-notes/.claude-plugin/plugin.json")):
            with self.subTest(raw=raw):
                self.environment(**listed, **{AGENT_ROOT_ENV: raw})
                self.assertEqual(self.plugin._connector_roots(), {"y": self.entry("/abs/y")})

    def test_linked_directories_are_not_listed(self):
        """링크인 플러그인 디렉터리, 링크인 manifest, 링크를 거친 묶음 루트는 싣지 않는다."""
        root = self.bundle("demo-notes")
        outside = root.with_name("outside")
        self.manifest(outside / "linked", {"name": "linked"})
        (root / "linked").symlink_to(outside / "linked", target_is_directory=True)
        (root / "linked-manifest/.claude-plugin").mkdir(parents=True)
        self.manifest(outside / "linked-manifest", {"name": "linked-manifest"})
        (root / "linked-manifest/.claude-plugin/plugin.json").symlink_to(
            outside / "linked-manifest/.claude-plugin/plugin.json")
        self.environment(**{AGENT_ROOT_ENV: str(root)})
        self.assertEqual(set(self.plugin._connector_roots()), {"demo-notes"})
        # 끊어진 링크와 순환 링크도 그 항목만 뺀다.
        (root / "dangling").symlink_to(outside / "gone", target_is_directory=True)
        (root / "looping").symlink_to(root / "looping", target_is_directory=True)
        self.assertEqual(set(self.plugin._connector_roots()), {"demo-notes"})
        alias = root.with_name("alias")
        alias.symlink_to(root, target_is_directory=True)
        self.environment(**{AGENT_ROOT_ENV: str(alias)})
        self.assertEqual(self.plugin._connector_roots(), {})

    def test_absent_root_and_missing_manifest_are_distinct(self):
        """등록한 폴더가 없으면 한 번만 경고하고, 폴더가 생긴 뒤 명세가 없으면 매번 오류를 남긴다."""
        root = self.bundle() / "demo-absent"
        self.environment(**{ROOTS_ENV: json.dumps({root.name: str(root)})})
        logging.disable(logging.NOTSET)
        self.addCleanup(logging.disable, logging.CRITICAL)
        with self.assertLogs(level="WARNING") as logs:
            for _ in range(2):
                self.assertEqual(self.plugin._connector_catalog(), {})
        self.assertEqual(len(logs.output), 1)
        self.assertIn("설치 디렉터리 부재", logs.output[0])
        self.assertNotIn(str(root), logs.output[0])

        root.mkdir()
        with self.assertLogs(level="WARNING") as logs:
            for _ in range(2):
                self.assertEqual(self.plugin._connector_catalog(), {})
        self.assertEqual(len(logs.output), 2)
        for line in logs.output:
            self.assertIn("플러그인 manifest 가 없다", line)
            self.assertNotIn(str(root), line)

        self.manifest(root, "{")
        with self.assertLogs(level="WARNING") as logs:
            for _ in range(2):
                self.assertEqual(self.plugin._connector_catalog(), {})
        self.assertEqual(len(logs.output), 2)
        for line in logs.output:
            self.assertIn("JSONDecodeError", line)
            self.assertNotIn(str(root), line)

    def test_broken_root_link_is_not_an_absent_directory(self):
        """끊어진 링크는 미설치로 분류하지 않고 경로 검증 오류로 남긴다."""
        root = self.bundle() / "demo-link"
        root.symlink_to(root.with_name("missing"), target_is_directory=True)
        self.environment(**{ROOTS_ENV: json.dumps({root.name: str(root)})})
        logging.disable(logging.NOTSET)
        self.addCleanup(logging.disable, logging.CRITICAL)
        with self.assertLogs(level="WARNING") as logs:
            self.assertEqual(self.plugin._connector_catalog(), {})
        self.assertIn("심볼릭 링크", logs.output[0])
        self.assertNotIn(str(root), logs.output[0])

    def test_directories_with_a_wrong_manifest_are_skipped_without_paths_in_the_log(self):
        """manifest 가 없거나 틀리거나 이름이 다른 디렉터리만 뺀다. 같은 실패는 한 번만, 경로 없이 남긴다."""
        root = self.bundle("demo-notes")
        (root / "no-manifest").mkdir()
        (root / "file").write_text("", encoding="utf-8")
        for name, value in (("broken", "{"), ("not-object", "[]"), ("other-name", {"name": "another"}),
                            ("no-name", {}), ("Bad_Name", {"name": "Bad_Name"})):
            self.manifest(root / name, value)
        self.environment(**{AGENT_ROOT_ENV: str(root)})
        logging.disable(logging.NOTSET)
        self.addCleanup(logging.disable, logging.CRITICAL)
        with self.assertLogs(level="WARNING") as logs:
            for _ in range(2):
                self.assertEqual(set(self.plugin._connector_roots()), {"demo-notes"})
        self.assertEqual(len(logs.output), 5, logs.output)
        self.assertNotIn(str(root), "\n".join(logs.output))


if __name__ == "__main__":
    unittest.main()
