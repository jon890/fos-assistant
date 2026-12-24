"""저장소 플러그인의 버전과 변경 기록이 대시보드 plugin 의 실제 읽기 함수로 읽히는지 본다.

꼴을 검사기와 대시보드가 따로 구현하지 않기 위해 대시보드의 함수를 그대로 부른다
(docs/features/connectors/plugin-version/design.md 의 「상태 검사」).
"""

import json
import pathlib
import re
import shutil
import sys
import tempfile

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parents[3] / "hermes/plugins/dashboard-profile-api/tests"))
from test_connector_manifest import ConnectorGateCase

ROOT = pathlib.Path(__file__).resolve().parents[3] / "connectors"
REPO = ROOT.parent
CONNECTORS = REPO / "connectors"


def repository_plugins() -> list[pathlib.Path]:
    """`connectors/*` 의 플러그인과 `package.ts` 의 `EXTERNAL_SOURCES` 가 가리키는 플러그인이다."""
    roots = sorted(path.parent.parent for path in CONNECTORS.glob("*/.claude-plugin/plugin.json"))
    source = (CONNECTORS / "package.ts").read_text(encoding="utf-8")
    declared = re.search(r"EXTERNAL_SOURCES\s*=\s*\[([^\]]*)\]", source)
    for relative in re.findall(r'"([^"]+)"', declared.group(1) if declared else ""):
        roots.append((CONNECTORS / relative).resolve())
    return roots


class PluginVersionsTest(ConnectorGateCase):
    """대시보드 plugin 을 Hermes 없이 불러오는 준비만 `ConnectorGateCase` 에서 빌린다."""

    @classmethod
    def setUpClass(cls):
        super().setUpClass()
        plugin = cls.plugin
        cls.io = sys.modules[plugin.__name__ + ".connector_manifest_io"]
        cls.release = sys.modules[plugin.__name__ + ".connector_release"]
        cls.appearance = sys.modules[plugin.__name__ + ".connector_appearance"]

    def test_repository_plugins_are_found(self):
        """목록 읽기가 비어 아래 검사가 아무것도 보지 않고 통과하는 일을 막는다."""
        plugins = repository_plugins()
        self.assertTrue(plugins)
        self.assertNotIn((CONNECTORS / "naver-blog").resolve(), plugins)

    def test_every_plugin_has_a_0x_version_and_a_readable_changelog(self):
        for root in repository_plugins():
            with self.subTest(plugin=root.name):
                version = self.release._plugin_version(self.io._read_plugin_manifests(root))
                self.assertIsNotNone(version, "%s 의 정의 파일에 version 이 없다" % root.name)
                # 1.0.0 을 내는 PR 은 이 단언에 그 플러그인의 예외를 함께 고친다(스펙 DECISION12).
                self.assertTrue(version.startswith("0."), "%s 의 버전 %s 는 0.x.y 가 아니다" % (root.name, version))
                try:
                    changes = self.release._read_changes(root, version)
                except ValueError as error:
                    self.fail("%s 의 CHANGELOG.md 를 바뀐 점으로 읽지 못했다: %s" % (root.name, error))
                self.assertIsNotNone(changes, "%s 에 CHANGELOG.md 가 없다" % root.name)
                self.assertEqual(changes[0]["version"], version)

    def test_every_plugin_declares_a_changelog_link(self):
        for root in repository_plugins():
            with self.subTest(plugin=root.name):
                declared = json.loads((root / "assistant.json").read_text(encoding="utf-8"))
                self.assertIsNotNone(declared.get("changelog_url"), "%s 의 assistant.json 에 changelog_url 이 없다" % root.name)
                self.assertEqual(self.appearance._connector_link(declared["changelog_url"]), declared["changelog_url"])
                self.assertTrue(declared["changelog_url"].endswith(
                    "/" + root.relative_to(REPO).as_posix() + "/CHANGELOG.md"))

    def test_raising_the_version_without_an_entry_fails(self):
        """버전만 올리고 그 버전의 항목을 쓰지 않은 사본은 읽지 못한다(스펙 REQ3)."""
        with tempfile.TemporaryDirectory() as directory:
            copy = pathlib.Path(directory).resolve() / "plugin"
            source = repository_plugins()[0]
            copy.mkdir()
            shutil.copytree(source / ".claude-plugin", copy / ".claude-plugin")
            shutil.copy(source / "CHANGELOG.md", copy / "CHANGELOG.md")
            manifest_path = copy / ".claude-plugin/plugin.json"
            manifest = json.loads(manifest_path.read_text(encoding="utf-8"))
            major, minor, _ = manifest["version"].split(".")
            manifest["version"] = "%s.%d.0" % (major, int(minor) + 1)
            manifest_path.write_text(json.dumps(manifest), encoding="utf-8")
            version = self.release._plugin_version(self.io._read_plugin_manifests(copy))
            with self.assertRaises(ValueError):
                self.release._read_changes(copy, version)
