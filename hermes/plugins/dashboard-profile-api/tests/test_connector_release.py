"""플러그인의 버전과 바뀐 점, 기록 주소를 카탈로그에 내는 규칙을 본다(docs/features/connectors/plugin-version/design.md)."""

import json
import os
import sys

from test_connector_manifest import ConnectorGateCase
from test_connector_standard_plugin import LOCAL, REMOTE as STANDARD_REMOTE, StandardPluginCase

LINK = "https://example.com/demo/CHANGELOG.md"


def entry(version, date, *items):
    return "## %s - %s\n\n%s\n" % (version, date, "\n".join("- " + item for item in items))


FOUR = "# 바뀐 점\n\n" + "\n".join([
    entry("0.4.0", "2026-12-04", "넷째"),
    entry("0.3.0", "2026-12-03", "셋째 하나", "셋째 둘"),
    entry("0.2.0", "2026-12-02", "**굵게** 둘째"),
    entry("0.1.0", "2026-12-01", "버전 기록을 시작했어요"),
])


class ConnectorReleaseTest(ConnectorGateCase):

    def setUp(self):
        super().setUp()
        self.reader = sys.modules[self.plugin.__name__ + ".connector_release"]

    def version(self, value, relative=".claude-plugin/plugin.json"):
        path = self.connector_root / relative
        path.parent.mkdir(exist_ok=True)
        manifest = json.loads((self.connector_root / ".claude-plugin/plugin.json").read_text(encoding="utf-8"))
        if os.path.exists(path):
            manifest = json.loads(path.read_text(encoding="utf-8"))
        if value is None:
            manifest.pop("version", None)
        else:
            manifest["version"] = value
        path.write_text(json.dumps(manifest), encoding="utf-8")

    def changelog(self, text):
        (self.connector_root / "CHANGELOG.md").write_text(text, encoding="utf-8")

    def entry(self):
        body = self.catalog()
        self.assertEqual(len(body), 1, "플러그인이 카탈로그에서 빠지면 안 된다")
        return body[0]

    def test_version_changes_and_link_reach_the_catalog(self):
        """버전, 앞 3개 항목, 기록 주소가 카탈로그에 나온다. 글자는 서식을 풀지 않는다."""
        self.version("0.4.0")
        self.changelog(FOUR)
        self.rewrite("connector.json", lambda value: value.update(changelog_url=LINK))
        found = self.entry()
        self.assertEqual(found["version"], "0.4.0")
        self.assertEqual(found["changelog_url"], LINK)
        self.assertEqual(found["changes"], [
            {"version": "0.4.0", "date": "2026-12-04", "items": ["넷째"]},
            {"version": "0.3.0", "date": "2026-12-03", "items": ["셋째 하나", "셋째 둘"]},
            {"version": "0.2.0", "date": "2026-12-02", "items": ["**굵게** 둘째"]},
        ])

    def test_keep_a_changelog_heading_and_broken_older_entries_are_accepted(self):
        """대괄호 꼴 제목을 받고, 넷째 항목부터는 꼴이 틀려도 읽지 않는다."""
        self.version("0.3.0")
        self.changelog("# Changelog\n\n## [0.3.0] - 2026-12-03\n- 셋\n\n## [0.2.0] - 2026-12-02\n- 둘\n\n"
                       "## [0.1.0] - 2026-12-01\n- 하나\n\n## 옛 기록\n\n### Added\n그냥 글\n")
        self.assertEqual([change["version"] for change in self.entry()["changes"]], ["0.3.0", "0.2.0", "0.1.0"])

    def test_no_version_means_no_version_and_no_changes(self):
        """버전이 없으면 변경 기록이 있어도 두 칸 모두 없다. 시험 플러그인의 지금 모양이다."""
        self.changelog(FOUR)
        found = self.entry()
        self.assertNotIn("version", found)
        self.assertNotIn("changes", found)
        self.assertNotIn("changelog_url", found)

    def test_missing_changelog_drops_only_changes(self):
        """변경 기록 파일이 없으면 바뀐 점만 없다."""
        self.version("0.2.0")
        found = self.entry()
        self.assertEqual(found["version"], "0.2.0")
        self.assertNotIn("changes", found)

    def test_version_follows_manifest_order(self):
        """Claude Code 정의에 version 이 없으면 이식형 정의의 값을 쓰고, 앞 정의의 값이 틀리면 뒤로 넘어가지 않는다."""
        self.version("0.3.0", "plugin.json")
        self.assertEqual(self.entry()["version"], "0.3.0")
        for bad in ("1.0", "01.0.0", "0.1.0-beta", 1, None):
            with self.subTest(bad=bad):
                manifest = json.loads((self.connector_root / ".claude-plugin/plugin.json").read_text(encoding="utf-8"))
                manifest["version"] = bad
                (self.connector_root / ".claude-plugin/plugin.json").write_text(json.dumps(manifest), encoding="utf-8")
                self.assertNotIn("version", self.entry())

    def test_portable_root_manifest_alone_shows_its_version(self):
        """이식형 root 정의 하나만 있는 플러그인도 그 version 칸이 보인다."""
        claude = self.connector_root / ".claude-plugin/plugin.json"
        manifest = json.loads(claude.read_text(encoding="utf-8"))
        claude.unlink()
        claude.parent.rmdir()
        manifest["version"] = "0.2.0"
        (self.connector_root / "plugin.json").write_text(json.dumps(manifest), encoding="utf-8")
        self.assertEqual(self.entry()["version"], "0.2.0")

    def test_broken_changelog_drops_only_changes(self):
        """읽은 범위에서 꼴을 하나라도 어기면 바뀐 점만 빠지고 플러그인과 버전은 남는다."""
        self.version("0.2.0")
        good_head = "# 바뀐 점\n\n"
        broken = {
            "머리에 다른 글": "# 바뀐 점\n\n소개 글\n\n" + entry("0.2.0", "2026-12-02", "둘"),
            "제목 두 줄": "# 하나\n# 둘\n\n" + entry("0.2.0", "2026-12-02", "둘"),
            "없는 날짜": good_head + entry("0.2.0", "2026-02-30", "둘"),
            "날짜 꼴": good_head + "## 0.2.0 - 2026-12-2\n- 둘\n",
            "구분자 없음": good_head + "## 0.2.0 2026-12-02\n- 둘\n",
            "소제목": good_head + "## 0.2.0 - 2026-12-02\n### Added\n- 둘\n",
            "이어 쓴 줄": good_head + "## 0.2.0 - 2026-12-02\n- 둘\n  이어서\n",
            "빈 항목": good_head + "## 0.2.0 - 2026-12-02\n\n" + entry("0.1.0", "2026-12-01", "하나"),
            "빈 줄 글": good_head + "## 0.2.0 - 2026-12-02\n-  \n",
            "11줄": good_head + entry("0.2.0", "2026-12-02", *["줄"] * 11),
            "301자": good_head + entry("0.2.0", "2026-12-02", "가" * 301),
            "제어 문자": good_head + entry("0.2.0", "2026-12-02", "탭\t있음"),
            "줄 구분 문자": good_head + entry("0.2.0", "2026-12-02", "줄\u2028구분"),
            "순서 뒤집힘": good_head + entry("0.2.0", "2026-12-02", "둘") + entry("0.3.0", "2026-12-03", "셋"),
            "같은 버전": good_head + entry("0.2.0", "2026-12-02", "둘") + entry("0.2.0", "2026-12-01", "다시"),
            "첫 항목 불일치": good_head + entry("0.1.0", "2026-12-01", "하나"),
            "항목 없음": good_head,
            "버전 꼴": good_head + entry("0.2", "2026-12-02", "둘"),
        }
        for name, text in broken.items():
            with self.subTest(name=name):
                self.changelog(text)
                found = self.entry()
                self.assertEqual(found["version"], "0.2.0")
                self.assertNotIn("changes", found)

    def test_unsafe_changelog_file_drops_only_changes(self):
        """64 KiB 를 넘거나, 링크이거나, UTF-8 이 아니면 바뀐 점만 빠진다."""
        self.version("0.2.0")
        path = self.connector_root / "CHANGELOG.md"
        valid = "# 바뀐 점\n\n" + entry("0.2.0", "2026-12-02", "둘")
        self.changelog(valid + "\n" * (64 * 1024))
        self.assertNotIn("changes", self.entry())
        path.write_bytes(b"# \xff\n\n## 0.2.0 - 2026-12-02\n- x\n")
        self.assertNotIn("changes", self.entry())
        path.unlink()
        target = self.base / "outside.md"
        target.write_text(valid, encoding="utf-8")
        os.symlink(target, path)
        self.assertNotIn("changes", self.entry())

    def test_crlf_and_boundaries_are_accepted(self):
        """CRLF 줄 끝, 한 줄 300자, 항목 10줄은 받는다."""
        self.version("0.2.0")
        text = "# 바뀐 점\r\n\r\n" + entry("0.2.0", "2026-12-02", "가" * 300, *["줄"] * 9).replace("\n", "\r\n")
        self.changelog(text)
        changes = self.entry()["changes"]
        self.assertEqual(len(changes[0]["items"]), 10)
        self.assertEqual(changes[0]["items"][0], "가" * 300)

    def test_bad_changelog_url_drops_only_that_field(self):
        """기록 주소가 https 링크가 아니면 그 칸만 빠진다."""
        self.version("0.2.0")
        self.changelog("# 바뀐 점\n\n" + entry("0.2.0", "2026-12-02", "둘"))
        for bad in ("http://example.com/CHANGELOG.md", "javascript:alert(1)", 3):
            with self.subTest(bad=bad):
                self.rewrite("connector.json", lambda value: value.update(changelog_url=bad))
                found = self.entry()
                self.assertNotIn("changelog_url", found)
                self.assertEqual(found["changes"][0]["version"], "0.2.0")

    def test_reader_rejects_and_accepts_directly(self):
        """읽기 함수를 직접 불러도 버전 없음은 None, 꼴 위반은 예외다."""
        self.assertIsNone(self.reader._read_changes(self.connector_root, None))
        self.assertIsNone(self.reader._plugin_version([{"name": "x"}]))
        with self.assertRaises(ValueError):
            self.reader._parse_changes("# x\n\n" + entry("0.2.0", "2026-12-02", "둘"), "0.3.0")


class StandardPluginReleaseTest(StandardPluginCase):

    def test_standard_plugin_shows_version_without_changelog_link(self):
        """assistant.json 이 없는 표준 플러그인도 버전과 바뀐 점은 보이고, 기록 주소를 선언할 곳이 없어 그 칸은 없다."""
        root = self.local_root
        manifests = [path for path in (root / ".claude-plugin/plugin.json", root / "plugin.json",
                                       root / ".codex-plugin/plugin.json") if path.exists()]
        manifest = json.loads(manifests[0].read_text(encoding="utf-8"))
        manifest["version"] = "0.2.0"
        manifests[0].write_text(json.dumps(manifest), encoding="utf-8")
        (root / "CHANGELOG.md").write_text("# 바뀐 점\n\n" + entry("0.2.0", "2026-12-02", "둘"), encoding="utf-8")
        found = self.standard_catalog()[LOCAL]
        self.assertEqual(found["version"], "0.2.0")
        self.assertEqual(found["changes"], [{"version": "0.2.0", "date": "2026-12-02", "items": ["둘"]}])
        self.assertNotIn("changelog_url", found)
        # Codex 정의만 있는 원격 fixture 는 그 정의의 version 을 쓰고, 변경 기록이 없어 바뀐 점은 없다.
        remote = self.standard_catalog()[STANDARD_REMOTE]
        self.assertEqual(remote["version"], "0.1.0")
        self.assertNotIn("changes", remote)
