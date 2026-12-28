"""dashboard-profile-api 가 설치된 Claude Code 에서 모델 목록을 읽는 부분을 검사한다.

가짜 `claude` 를 실제 프로세스로 띄운다. 답의 모양은 2.1.357 을 로그인 없이 돌려 녹화한 것이다.
실제 Claude Code 는 `hermes/tests/live/claude_subscription/models.py` 가 CI 에서 확인한다.
"""

import json
import os
import pathlib
import sys
import tempfile
import threading
import unittest
from unittest import mock

import dashboard_profile_api_support as support

REPO_DECLARATION = (pathlib.Path(__file__).resolve().parents[3]
                    / "model-providers" / "claude-subscription" / "provider.json")
PATTERN = json.loads(REPO_DECLARATION.read_text(encoding="utf-8"))["modelIdPattern"]
ALL_EFFORTS = ["low", "medium", "high", "xhigh", "max"]
ROWS = [
    {"value": "default", "resolvedModel": "claude-opus-5-6", "displayName": "Default (recommended)",
     "supportsEffort": True, "supportedEffortLevels": ALL_EFFORTS},
    {"value": "opus", "resolvedModel": "claude-opus-5-6", "displayName": "Opus", "supportedEffortLevels": ALL_EFFORTS},
    {"value": "sonnet", "resolvedModel": "claude-sonnet-5-6", "displayName": "Sonnet",
     "supportedEffortLevels": ALL_EFFORTS},
]

# 받은 인자, 환경, 입력을 옆에 적고, 옆 파일의 답을 그대로 낸다.
FAKE_CLAUDE = """#!%s
import json, os, pathlib, sys
here = pathlib.Path(os.path.realpath(__file__)).parent
with (here / "calls.jsonl").open("a") as log:
    log.write(json.dumps({"args": sys.argv[1:], "env": dict(os.environ), "input": sys.stdin.read()}) + "\\n")
sys.stdout.write((here / "answer").read_text())
sys.exit(int((here / "exit").read_text()))
""" % sys.executable


def answer(rows, **extra):
    body = {"models": rows, "claude_code_version": "2.1.357", **extra}
    return json.dumps({"type": "control_response",
                       "response": {"subtype": "success", "request_id": "models", "response": body}}) + "\n"


class ClaudeCodeModelsTest(support.ProfileApiRouteTest):
    def setUp(self):
        super().setUp()
        self.module = sys.modules[self.plugin.__name__ + ".claude_code_models"]
        self.reader = self.module.Reader()
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.bin = pathlib.Path(folder.name).resolve()
        env = mock.patch.dict(os.environ, {
            "PATH": "%s%s%s" % (self.bin, os.pathsep, os.environ.get("PATH", os.defpath)),
            "CLAUDE_CODE_OAUTH_TOKEN": "synthetic-token", "ANTHROPIC_BASE_URL": "https://example.invalid"})
        env.start()
        self.addCleanup(env.stop)

    def install(self, output, code=0):
        (self.bin / "answer").write_text(output, encoding="utf-8")
        (self.bin / "exit").write_text(str(code), encoding="utf-8")
        executable = self.bin / "claude"
        executable.write_text(FAKE_CLAUDE, encoding="utf-8")
        executable.chmod(0o755)

    def calls(self):
        log = self.bin / "calls.jsonl"
        return [json.loads(line) for line in log.read_text(encoding="utf-8").splitlines()] if log.exists() else []

    def catalog(self):
        return self.reader.catalog(PATTERN, 20)

    def test_reads_models_efforts_and_version(self):
        """설치된 Claude Code 의 모델과 강도, 버전을 읽고 default 행과 겹친 모델은 하나로 합친다"""
        self.install(answer(ROWS))

        catalog = self.catalog()

        self.assertEqual([model["id"] for model in catalog.models], ["claude-opus-5-6", "claude-sonnet-5-6"])
        self.assertEqual(catalog.models[0]["efforts"], ALL_EFFORTS)
        self.assertEqual((catalog.version, catalog.read), ("2.1.357", True))

    def test_sends_only_the_handshake_without_any_login(self):
        """모델 요청이 될 메시지를 보내지 않고, 대시보드 환경의 토큰과 API 주소를 넘기지 않는다"""
        self.install(answer(ROWS))
        self.catalog()

        call, = self.calls()
        frame = json.loads(call["input"])
        self.assertEqual((frame["type"], frame["request"]), ("control_request", {"subtype": "initialize"}))
        self.assertNotIn("CLAUDE_CODE_OAUTH_TOKEN", call["env"])
        self.assertNotIn("ANTHROPIC_BASE_URL", call["env"])
        self.assertFalse(os.path.exists(call["env"]["CLAUDE_CONFIG_DIR"]), "임시 설정 폴더가 남았다")

    def test_reads_once_until_the_executable_changes(self):
        """같은 실행 파일이면 다시 띄우지 않고, Claude Code 를 바꾸면 새 목록을 읽는다"""
        self.install(answer(ROWS))
        self.catalog()
        self.catalog()
        self.assertEqual(len(self.calls()), 1)

        self.install(answer([{"value": "sonnet", "resolvedModel": "claude-sonnet-5-7"}]))
        os.utime(self.bin / "claude", ns=(1, 1))

        self.assertEqual([model["id"] for model in self.catalog().models], ["claude-sonnet-5-7"])

    def test_effort_shapes(self):
        """모르는 강도는 빼고, 강도 칸이 없는 모델은 빈 목록으로 두고, 긴 맥락 표시는 뗀다"""
        rows = [{"value": "a", "resolvedModel": "claude-opus-5-6[1m]", "supportedEffortLevels": ["low", "turbo", {}]},
                {"value": "b", "resolvedModel": "claude-opus-5-6", "supportedEffortLevels": ["max"]},
                {"value": "c", "resolvedModel": "claude-haiku-4-5-20251001"}]

        models, _ = self.module.parse(answer(rows), PATTERN)

        self.assertEqual([(model["id"], model["efforts"]) for model in models],
                         [("claude-opus-5-6", ["low"]), ("claude-haiku-4-5-20251001", [])])

    def test_unexpected_answers_are_failures(self):
        """답이 비었거나 모양이 다르면 일부만 쓰지 않고 읽기 실패로 본다"""
        shapes = {
            "답 없음": "",
            "모델 없음": answer([]),
            "default 만 있음": answer(ROWS[:1]),
            "목록이 아님": answer({"opus": 1}),
            "id 칸이 없음": answer([ROWS[1], {"value": "sonnet"}]),
            "id 형식이 다름": answer([ROWS[1], {"value": "x", "resolvedModel": "Opus 5.6"}]),
            "강도가 목록이 아님": answer([{**ROWS[1], "supportedEffortLevels": "high"}]),
        }
        for name, output in shapes.items():
            with self.subTest(name), self.assertRaises(self.module.UnexpectedAnswer):
                self.module.parse(output, PATTERN)

    def test_failure_keeps_the_last_list_and_retries_after_a_minute(self):
        """읽지 못하면 마지막 목록을 읽지 못했다는 표시와 함께 내고, 1분 뒤 요청부터 다시 읽는다"""
        self.install(answer(ROWS))
        self.catalog()
        self.install("", code=1)
        os.utime(self.bin / "claude", ns=(1, 1))

        failed = self.catalog()
        self.catalog()

        self.assertFalse(failed.read)
        self.assertEqual([model["id"] for model in failed.models], ["claude-opus-5-6", "claude-sonnet-5-6"])
        self.assertEqual(len(self.calls()), 2, "1분 안에는 다시 띄우지 않는다")
        (self.bin / "answer").write_text(answer(ROWS), encoding="utf-8")
        (self.bin / "exit").write_text("0", encoding="utf-8")
        self.reader._retry_at = 0
        self.assertTrue(self.catalog().read)

    def test_missing_executable_and_timeout(self):
        """Claude Code 가 없거나 제한 시간을 넘기면 빈 목록과 읽지 못했다는 표시를 낸다"""
        with mock.patch.object(self.module.shutil, "which", return_value=None):
            self.assertEqual(self.catalog(), ([], None, False, ()))
        self.install(answer(ROWS))
        expired = self.module.subprocess.TimeoutExpired("claude", 10)
        with mock.patch.object(self.module.subprocess, "run", side_effect=expired):
            self.assertEqual(self.catalog(), ([], None, False, ()))

    def test_requests_share_one_read_and_do_not_wait_past_the_limit(self):
        """읽는 동안 온 요청은 새로 띄우지 않고, 기다릴 시간이 지나면 지금 가진 목록으로 답한다"""
        self.install(answer(ROWS))
        release, started = threading.Event(), []

        def slow(*_):
            started.append(1)
            release.wait(20)
            return [{"id": "claude-opus-5-6", "label": "claude-opus-5-6", "efforts": []}], "2.1.357"

        with mock.patch.object(self.module, "read", slow):
            self.assertFalse(self.reader.catalog(PATTERN, 0.05).read)
            self.assertFalse(self.reader.catalog(PATTERN, 0).read)
            release.set()
            self.assertTrue(self.catalog().read)
        self.assertEqual(len(started), 1)


if __name__ == "__main__":
    unittest.main()
