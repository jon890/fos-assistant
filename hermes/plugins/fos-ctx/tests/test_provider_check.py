"""gateway 안의 fos-ctx 가 provider 등록 여부를 묻는 요청 파일에 답하는지 검사한다."""

import json
import os
import pathlib
import stat
import tempfile
import unittest
from unittest import mock

import shared_path  # noqa: F401
from plugin_loading import load_plugin

ROOT = pathlib.Path(__file__).resolve().parents[3]
PROVIDER = "demo-provider"
NUMBER = "a" * 32


class ProviderCheckTest(unittest.TestCase):
    def setUp(self):
        self.check = load_plugin("fos_ctx_provider_check", ROOT / "plugins/fos-ctx/provider_check.py", self.addCleanup)
        directory = tempfile.TemporaryDirectory()
        self.addCleanup(directory.cleanup)
        self.home = pathlib.Path(directory.name)
        self.watcher = self.check.Watcher(self.home)
        self.reads = []
        self.states = ["a"]
        self.gateway = True
        for name, value in {"SETTLE_SECONDS": 0.001, "STABLE_SECONDS": 0.004, "_is_gateway": lambda: self.gateway,
                            "_registration": self.registration}.items():
            patch = mock.patch.object(self.check, name, value)
            patch.start()
            self.addCleanup(patch.stop)

    def registration(self, home, provider, rescan=False):
        self.assertEqual((home, provider), (self.home, PROVIDER))
        self.reads.append(rescan)
        return self.states.pop(0) if len(self.states) > 1 else self.states[0]

    def ask(self, number=NUMBER, provider=PROVIDER, changed=False):
        path = self.home / self.check.REQUEST_FILE
        path.unlink(missing_ok=True)
        path.write_text(json.dumps({"id": number, "provider": provider, "changed": changed}), encoding="utf-8")

    def answer(self):
        path = self.home / self.check.ANSWER_FILE
        return json.loads(path.read_text(encoding="utf-8")) if path.exists() else None

    def test_answers_registered_provider_at_once(self):
        """바뀐 것이 없고 등록돼 있으면 폴더를 다시 훑지 않고 한 번만 읽어 답한다"""
        self.ask()
        self.watcher.poll()
        self.assertEqual(self.answer(), {"id": NUMBER, "registered": True})
        self.assertEqual(self.reads, [False])
        mode = (self.home / self.check.ANSWER_FILE).stat().st_mode
        self.assertEqual(stat.S_IMODE(mode), 0o600)

    def test_momentary_gap_is_not_lost(self):
        """다른 스레드가 읽는 도중이라 잠깐 빈 등록은 잃은 것으로 답하지 않는다"""
        self.states = [None, "a"]
        self.ask()
        self.watcher.poll()
        self.assertIs(self.answer()["registered"], True)

    def test_registration_lost_after_a_change_is_reported(self):
        """갓 바꾼 플러그인이 등록됐다가 곧 지워지면 잃었다고 답한다"""
        self.states = ["a", "a", None, None]
        with mock.patch.object(self.check, "STABLE_SECONDS", 5):
            self.ask(changed=True)
            self.watcher.poll()
        self.assertIs(self.answer()["registered"], False)
        self.assertEqual(self.reads, [True, False, False, False])

    def test_registration_replaced_while_watching_starts_over(self):
        """보는 동안 등록이 지워졌다 다시 생기거나 새 등록으로 바뀌면, 앞서 본 시간을 버리고 처음부터 다시 본다"""
        for change in (["b"], [None, "b"]):
            with self.subTest(change=change):
                clock = [0.0]
                self.reads, self.states = [], ["a", "a", *change, "b"]
                self.watcher.seen = None
                with mock.patch.object(self.check, "STABLE_SECONDS", 3), \
                        mock.patch.object(self.check, "time", mock.Mock(monotonic=lambda: clock[0])), \
                        mock.patch.object(self.watcher.stopped, "wait",
                                          lambda seconds: clock.__setitem__(0, clock[0] + 1)):
                    self.ask(changed=True)
                    self.watcher.poll()
                self.assertIs(self.answer()["registered"], True)
                # 처음 등록을 본 뒤 3초가 아니라, 마지막으로 바뀐 때부터 3초를 더 본다.
                self.assertEqual(clock[0], 1 + len(change) + 3)

    def test_same_request_is_answered_once(self):
        """남아 있는 요청 파일에 되풀이해 답하지 않고, 새 번호의 요청에는 다시 답한다"""
        self.ask()
        self.watcher.poll()
        self.watcher.poll()
        self.assertEqual(len(self.reads), 1)
        self.ask(number="b" * 32)
        os.utime(self.home / self.check.REQUEST_FILE, (1, 1))
        self.watcher.poll()
        self.assertEqual(self.answer()["id"], "b" * 32)

    def test_other_process_does_not_answer(self):
        """gateway 가 아닌 프로세스(CLI, 대시보드)는 답하지 않고, gateway 가 된 뒤의 요청에는 답한다"""
        self.gateway = False
        self.ask()
        self.watcher.poll()
        self.assertIsNone(self.answer())
        self.gateway = True
        self.ask(number="b" * 32)
        os.utime(self.home / self.check.REQUEST_FILE, (1, 1))
        self.watcher.poll()
        self.assertEqual(self.answer(), {"id": "b" * 32, "registered": True})

    def test_abandoned_request_leaves_no_answer(self):
        """대시보드가 기다리기를 그만두고 요청을 지웠으면 판정을 쓰지 않는다"""
        self.ask()

        def give_up(home, provider, rescan=False):
            (self.home / self.check.REQUEST_FILE).unlink()
            return True

        with mock.patch.object(self.check, "_registration", give_up):
            self.watcher.poll()
        self.assertIsNone(self.answer()["registered"])

    def test_watching_stops_when_the_request_is_gone(self):
        """등록이 자리 잡는지 보는 도중 요청이 사라지면 더 보지 않고 답도 남기지 않는다"""
        def give_up(home, provider, rescan=False):
            self.reads.append(rescan)
            (self.home / self.check.REQUEST_FILE).unlink(missing_ok=True)
            return "a"

        with mock.patch.object(self.check, "_registration", give_up), \
                mock.patch.object(self.check, "STABLE_SECONDS", 0.2):
            self.ask(changed=True)
            self.watcher.poll()
        self.assertEqual(self.reads, [True])
        self.assertIsNone(self.answer()["registered"])

    def test_bad_requests_are_ignored(self):
        """모양이 다른 요청에는 답하지 않는다"""
        for values in ({"number": "../x"}, {"provider": "../x"}, {"changed": "yes"}):
            with self.subTest(values=values):
                self.ask(**values)
                self.watcher.poll()
                self.assertIsNone(self.answer())
        self.assertEqual(self.reads, [])

    def test_thread_stops_on_unload(self):
        """plugin 을 내리면 살피는 스레드가 끝나, 다시 올려도 둘이 되지 않는다"""
        import sys
        import threading
        import types
        constants = types.ModuleType("hermes_constants")
        constants.get_hermes_home = lambda: self.home
        unload = []
        before = set(threading.enumerate())
        with mock.patch.dict(sys.modules, {"hermes_constants": constants}):
            self.check.watch(types.SimpleNamespace(on_unload=unload.append))
        [thread] = set(threading.enumerate()) - before
        self.assertTrue(thread.daemon)
        unload[0]()
        thread.join(5)
        self.assertFalse(thread.is_alive())

    def test_thread_stops_when_the_profile_is_gone(self):
        """요청이 없을 때는 계속 살피고, profile 폴더가 지워지면 살피기를 끝낸다"""
        self.watcher.poll()
        self.assertFalse(self.watcher.stopped.is_set())
        self.watcher.home = self.home / "gone"
        self.watcher.path = str(self.watcher.home / self.check.REQUEST_FILE)
        self.watcher.poll()
        self.assertTrue(self.watcher.stopped.is_set())

    def test_start_failure_does_not_break_the_plugin(self):
        """살피기를 시작하지 못해도 예외를 내지 않아 도구 검사 등록이 이어진다"""
        with self.assertLogs(self.check.logger, "WARNING"):
            self.check.watch(object())


if __name__ == "__main__":
    unittest.main()
