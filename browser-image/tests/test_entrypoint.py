#!/usr/bin/env python3
"""브라우저 entrypoint 가 프로필 잠금을 다루고, 가상 디스플레이 위에 Chromium 을 headless 없이 띄우는지 확인한다."""

import contextlib
import importlib.util
import io
import os
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest
from unittest import mock


IMAGE = Path(__file__).resolve().parents[1]
spec = importlib.util.spec_from_file_location("browser_entrypoint", IMAGE / "entrypoint.py")
entrypoint = importlib.util.module_from_spec(spec)
spec.loader.exec_module(entrypoint)


class SingletonCleanupTest(unittest.TestCase):
    def test_removes_leftover_locks_without_following_links(self):
        """다른 호스트 이름의 잠금 링크를 지우고 링크가 가리키는 파일과 다른 프로필 파일은 남긴다."""
        with tempfile.TemporaryDirectory() as directory:
            profile = Path(directory, "profile")
            profile.mkdir()
            target = Path(directory, "outside")
            target.write_text("fixture")
            os.symlink("previous-container-21", profile / "SingletonLock")
            os.symlink(target, profile / "SingletonSocket")
            os.symlink("1234567890", profile / "SingletonCookie")
            (profile / "Local State").write_text("{}")

            entrypoint.clear_singletons(str(profile))

            self.assertEqual(["Local State"], sorted(os.listdir(profile)))
            self.assertEqual("fixture", target.read_text())

    def test_unremovable_lock_is_reported_and_skipped(self):
        """지울 수 없는 잠금 자리는 이름만 알리고 나머지 잠금은 계속 지운다."""
        with tempfile.TemporaryDirectory() as directory:
            profile = Path(directory)
            (profile / "SingletonLock").mkdir()
            os.symlink("1234567890", profile / "SingletonCookie")

            with contextlib.redirect_stderr(io.StringIO()):
                entrypoint.clear_singletons(str(profile))

            self.assertEqual(["SingletonLock"], sorted(os.listdir(profile)))

    def test_fresh_profile_is_left_alone(self):
        """잠금이 없는 새 프로필은 그대로 둔다."""
        with tempfile.TemporaryDirectory() as profile:
            entrypoint.clear_singletons(profile)
            self.assertEqual([], os.listdir(profile))


class ProfileLockTest(unittest.TestCase):
    def test_second_holder_is_refused_until_first_exits(self):
        """다른 프로세스가 프로필 잠금을 쥐고 있으면 거절되고, 그 프로세스가 끝나면 잡힌다."""
        with tempfile.TemporaryDirectory() as profile:
            holder = subprocess.Popen(
                [sys.executable, "-c", "import importlib.util,sys,time\n"
                 "spec=importlib.util.spec_from_file_location('e', sys.argv[1]); e=importlib.util.module_from_spec(spec)\n"
                 "spec.loader.exec_module(e); assert e.hold_profile(sys.argv[2]) is not None\n"
                 "print('held', flush=True); time.sleep(30)",
                 str(IMAGE / "entrypoint.py"), profile],
                stdout=subprocess.PIPE, text=True)
            try:
                self.assertEqual("held", holder.stdout.readline().strip())
                self.assertIsNone(entrypoint.hold_profile(profile))
            finally:
                holder.kill()
                holder.wait()
                holder.stdout.close()
            fd = entrypoint.hold_profile(profile)
            self.assertIsNotNone(fd)
            os.close(fd)


class DisplayReadyTest(unittest.TestCase):
    def fake_xvfb(self, script):
        """디스플레이 번호를 받은 fd 에 적는 Xvfb 대역을 띄우고 (자식, 읽는 fd)를 돌려준다."""
        read_fd, write_fd = os.pipe()
        child = subprocess.Popen([sys.executable, "-c", script, str(write_fd)], pass_fds=(write_fd,))
        os.close(write_fd)
        self.addCleanup(os.close, read_fd)
        self.addCleanup(child.wait)
        self.addCleanup(child.kill)
        return child, read_fd

    def test_reads_display_number_written_when_ready(self):
        """Xvfb 가 준비되며 적은 번호를 `:<번호>` 로 돌려준다. 번호를 나눠 적어도 줄 끝까지 읽는다."""
        child, read_fd = self.fake_xvfb(
            "import os,sys,time; fd=int(sys.argv[1]); os.write(fd,b'4'); time.sleep(.1); os.write(fd,b'2\\n'); time.sleep(5)")
        self.assertEqual(":42", entrypoint.wait_display(read_fd, child, 5))

    def test_exited_display_is_not_ready(self):
        """번호를 적기 전에 Xvfb 가 끝나면 준비되지 않은 것으로 본다."""
        child, read_fd = self.fake_xvfb("raise SystemExit(1)")
        self.assertIsNone(entrypoint.wait_display(read_fd, child, 5))

    def test_silent_display_times_out(self):
        """번호를 적지 않고 시간이 지나면 준비되지 않은 것으로 본다."""
        child, read_fd = self.fake_xvfb("import time; time.sleep(5)")
        self.assertIsNone(entrypoint.wait_display(read_fd, child, 0.3))

    def test_display_screen_matches_window_size(self):
        """가상 디스플레이의 화면 크기가 Chromium 창 크기와 같고 TCP 로 받지 않는다."""
        command = entrypoint.xvfb_command(7)
        self.assertEqual(["-displayfd", "7"], command[1:3])
        self.assertIn(f"{entrypoint.SCREEN_WIDTH}x{entrypoint.SCREEN_HEIGHT}x24", command)
        self.assertEqual(entrypoint.WINDOW_SIZE, f"{entrypoint.SCREEN_WIDTH},{entrypoint.SCREEN_HEIGHT}")
        self.assertIn("tcp", command[command.index("-nolisten") + 1:])


class FakeChild:
    """자식 프로세스 대역이다. 끝난 순서를 함께 기록한다."""

    def __init__(self, name, log, returncode=None):
        self.name = name
        self.log = log
        self.returncode = returncode

    def poll(self):
        return self.returncode

    def terminate(self):
        self.log.append(self.name)
        self.returncode = -15

    def wait(self, timeout=None):
        return self.returncode

    def kill(self):
        self.returncode = -9


class MainTest(unittest.TestCase):
    def run_main(self, display=":5", chromium_exit=0, signal_during_display=False):
        """entrypoint 를 대역 자식들로 실행해 (종료 코드, 시작한 명령, Chromium env, 끈 순서)를 돌려준다."""
        started, environments, stopped, handlers = [], [], [], {}

        def start_display():
            if signal_during_display:
                handlers[entrypoint.signal.SIGTERM]()
            return FakeChild("xvfb", stopped), display

        def popen(args, **kwargs):
            started.append(args)
            name = "chromium" if args[0] == "chromium" else "cdp-relay"
            if name == "chromium":
                environments.append(kwargs.get("env"))
            return FakeChild(name, stopped, chromium_exit if name == "chromium" else None)

        umask = os.umask(0o022)
        os.umask(umask)
        with tempfile.TemporaryDirectory() as profile, \
                mock.patch.dict(os.environ, {"BROWSER_PROFILE_DIR": profile, "BROWSER_CDP_PORT": "40000",
                                             "BROWSER_BACKEND_ADDRESS": "127.0.0.1"}), \
                mock.patch.object(entrypoint, "start_display", side_effect=start_display), \
                mock.patch.object(entrypoint.subprocess, "Popen", side_effect=popen), \
                mock.patch.object(entrypoint.signal, "signal", side_effect=lambda number, handler: handlers.__setitem__(number, handler)), \
                contextlib.redirect_stderr(io.StringIO()):
            try:
                code = entrypoint.main()
            finally:
                os.umask(umask)
        return code, started, environments, stopped

    def test_chromium_runs_headful_on_virtual_display(self):
        """Chromium 이 headless 와 User-Agent 덮어쓰기 없이 정한 창 크기로 가상 디스플레이에 뜬다."""
        code, started, environments, _ = self.run_main(chromium_exit=0)

        self.assertEqual(0, code)
        chrome = [args for args in started if args[0] == "chromium"]
        self.assertEqual(1, len(chrome))
        self.assertIn(f"--window-size={entrypoint.WINDOW_SIZE}", chrome[0])
        self.assertFalse([arg for arg in chrome[0] if arg.startswith(("--headless", "--user-agent"))])
        self.assertEqual("--remote-debugging-port=40001", next(arg for arg in chrome[0] if arg.startswith("--remote-debugging-port")))
        self.assertEqual(":5", environments[0]["DISPLAY"])
        self.assertTrue(any(arg.startswith("--user-data-dir=") and arg != "--user-data-dir=" for arg in chrome[0]))
        self.assertIn("--enable-unsafe-swiftshader", chrome[0])

    def test_chromium_caps_renderer_processes(self):
        """복원된 탭이 많아도 렌더러 수가 상한을 넘지 않게 Chromium 에 렌더러 상한을 준다(프로세스 수 한도 512 대비)."""
        _, started, _, _ = self.run_main(chromium_exit=0)

        chrome = next(args for args in started if args[0] == "chromium")
        limits = [arg for arg in chrome if arg.startswith("--renderer-process-limit=")]
        self.assertEqual([f"--renderer-process-limit={entrypoint.RENDERER_PROCESS_LIMIT}"], limits)
        self.assertTrue(1 <= entrypoint.RENDERER_PROCESS_LIMIT <= 17)

    def test_relay_errors_reach_container_log(self):
        """CDP 중계의 오류 출력을 버리지 않아 연결을 닫은 까닭이 컨테이너 로그에 남는다."""
        kwargs_by_name = {}

        def popen(args, **kwargs):
            name = "chromium" if args[0] == "chromium" else "cdp-relay"
            kwargs_by_name[name] = kwargs
            return FakeChild(name, [], 0 if name == "chromium" else None)

        with tempfile.TemporaryDirectory() as profile, \
                mock.patch.dict(os.environ, {"BROWSER_PROFILE_DIR": profile, "BROWSER_CDP_PORT": "40000",
                                             "BROWSER_BACKEND_ADDRESS": "127.0.0.1"}), \
                mock.patch.object(entrypoint, "start_display", return_value=(FakeChild("xvfb", []), ":5")), \
                mock.patch.object(entrypoint.subprocess, "Popen", side_effect=popen), \
                mock.patch.object(entrypoint.signal, "signal"), \
                contextlib.redirect_stderr(io.StringIO()):
            entrypoint.main()

        self.assertNotIn("stderr", kwargs_by_name["cdp-relay"])
        self.assertEqual(entrypoint.subprocess.DEVNULL, kwargs_by_name["chromium"]["stderr"])

    def test_display_failure_stops_before_chromium(self):
        """가상 디스플레이가 준비되지 않으면 Chromium 을 띄우지 않고 실패 코드로 끝난다."""
        code, started, _, stopped = self.run_main(display=None)

        self.assertEqual(entrypoint.DISPLAY_FAILED, code)
        self.assertEqual([], started)
        self.assertEqual(["xvfb"], stopped)

    def test_stop_signal_while_waiting_for_display_skips_chromium(self):
        """가상 디스플레이를 기다리는 동안 종료 신호가 오면 Chromium 을 띄우지 않고 정상 종료한다."""
        code, started, _, stopped = self.run_main(signal_during_display=True)

        self.assertEqual(0, code)
        self.assertEqual([], started)
        self.assertEqual(["xvfb"], stopped)

    def test_crashed_chromium_stops_relay_then_display(self):
        """Chromium 이 끝나면 그 종료 코드로 끝나고 남은 중계와 가상 디스플레이를 끈다."""
        code, _, _, stopped = self.run_main(chromium_exit=21)

        self.assertEqual(21, code)
        self.assertEqual(["xvfb", "cdp-relay"], stopped)

    def test_stop_order_puts_chromium_before_display(self):
        """끌 때 Chromium 을 먼저 끄고 가상 디스플레이를 나중에 끈다."""
        stopped = []
        named = [("xvfb", FakeChild("xvfb", stopped)), ("chromium", FakeChild("chromium", stopped)),
                 ("cdp-relay", FakeChild("cdp-relay", stopped))]

        entrypoint.stop_children(named)

        self.assertEqual(["chromium", "xvfb", "cdp-relay"], stopped)


if __name__ == "__main__":
    unittest.main(verbosity=2)
