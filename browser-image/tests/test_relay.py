#!/usr/bin/env python3
"""실제 TCP에서 CDP 중계의 source-IP 검사와 양방향 전달을 확인한다."""

import importlib.util
import io
from pathlib import Path
from unittest import mock
import socket
import threading
import unittest


IMAGE = Path(__file__).resolve().parents[1]
spec = importlib.util.spec_from_file_location("cdp_relay", IMAGE / "cdp-relay.py")
relay = importlib.util.module_from_spec(spec)
spec.loader.exec_module(relay)


class RelayTest(unittest.TestCase):
    def connect(self, allowed, port, closes=None, start_failure=None):
        listener = socket.socket()
        listener.bind(("127.0.0.1", 0))
        listener.listen()
        client = socket.create_connection(listener.getsockname(), timeout=2)
        accepted, _ = listener.accept()
        listener.close()
        thread = threading.Thread(target=self.run_relay, args=(accepted, allowed, port, closes or relay.CloseLog(out=io.StringIO()), start_failure), daemon=True)
        thread.start()
        return client, thread

    @staticmethod
    def run_relay(accepted, allowed, port, closes, start_failure):
        """중계 하나를 돌린다. start_failure 가 있으면 중계 안의 스레드 시작이 그 예외로 실패한다."""
        if start_failure is None:
            relay.relay(accepted, allowed, port, closes)
            return
        with mock.patch.object(relay.threading.Thread, "start", side_effect=start_failure):
            relay.relay(accepted, allowed, port, closes)

    def test_allowed_backend_preserves_http_upgrade_and_duplex_data(self):
        """허용 IP의 HTTP Upgrade와 뒤따르는 양방향 데이터를 내용을 바꾸지 않고 잇는다."""
        with socket.socket() as upstream:
            upstream.bind(("127.0.0.1", 0))
            upstream.listen()
            upstream.settimeout(2)
            client, thread = self.connect("127.0.0.1", upstream.getsockname()[1])
            with client, upstream.accept()[0] as chrome:
                request = b"GET /devtools/page/fixture HTTP/1.1\r\nHost: localhost\r\nUpgrade: websocket\r\n\r\n"
                client.sendall(request)
                self.assertEqual(request, chrome.recv(4096))
                response = b"HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\n\r\nfixture-frame"
                chrome.sendall(response)
                self.assertEqual(response, client.recv(4096))
                client.sendall(b"fixture-input")
                self.assertEqual(b"fixture-input", chrome.recv(4096))
                client.shutdown(socket.SHUT_WR)
                self.assertEqual(b"", chrome.recv(4096))
                chrome.shutdown(socket.SHUT_WR)
                self.assertEqual(b"", client.recv(4096))
            thread.join(timeout=2)
            self.assertFalse(thread.is_alive())

    def test_other_source_closes_before_contacting_chrome(self):
        """backend IP와 다른 source는 중계를 닫고 Chrome으로 연결하지 않는다."""
        with socket.socket() as upstream:
            upstream.bind(("127.0.0.1", 0))
            upstream.listen()
            upstream.settimeout(.2)
            client, thread = self.connect("127.0.0.2", upstream.getsockname()[1])
            with client:
                self.assertEqual(b"", client.recv(4096))
            with self.assertRaises(TimeoutError):
                upstream.accept()
            thread.join(timeout=2)
            self.assertFalse(thread.is_alive())

    def test_chrome_connect_failure_is_logged_by_kind(self):
        """Chrome 에 붙지 못하면 연결을 닫고 그 까닭의 종류만 남긴다. 주소는 남기지 않는다."""
        with socket.socket() as closed_port:
            closed_port.bind(("127.0.0.1", 0))
            port = closed_port.getsockname()[1]
        out = io.StringIO()
        closes = relay.CloseLog(out=out)
        listener = socket.socket()
        listener.bind(("127.0.0.1", 0))
        listener.listen()
        client = socket.create_connection(listener.getsockname(), timeout=2)
        accepted, _ = listener.accept()
        listener.close()
        thread = threading.Thread(target=relay.relay, args=(accepted, "127.0.0.1", port, closes), daemon=True)
        thread.start()
        with client:
            self.assertEqual(b"", client.recv(4096))
        thread.join(timeout=2)
        line = out.getvalue()
        self.assertIn("reason=chrome_connect_failed", line)
        self.assertIn("kind=ConnectionRefusedError", line)
        self.assertNotIn("127.0.0.1", line)

    def test_thread_start_failure_closes_and_logs(self):
        """연결마다 띄우는 스레드를 만들지 못하면(프로세스 수 한도) 연결을 곧바로 닫고 그 까닭을 남긴다."""
        out = io.StringIO()
        closes = relay.CloseLog(out=out)
        with socket.socket() as upstream:
            upstream.bind(("127.0.0.1", 0))
            upstream.listen()
            client, thread = self.connect("127.0.0.1", upstream.getsockname()[1], closes,
                                          start_failure=RuntimeError("can't start new thread"))
            with client:
                self.assertEqual(b"", client.recv(4096))
            thread.join(timeout=2)
        self.assertIn("reason=thread_start_failed kind=RuntimeError count=1", out.getvalue())

    def test_repeated_closes_are_grouped_per_interval(self):
        """같은 까닭이 간격 안에 되풀이되면 한 줄로 묶고, 간격이 지나면 그 사이 수와 함께 한 줄을 남긴다."""
        now = [0.0]
        out = io.StringIO()
        closes = relay.CloseLog(interval=10, clock=lambda: now[0], out=out)

        closes.closed(relay.THREAD_START_FAILED, RuntimeError())
        now[0] = 1
        closes.closed(relay.THREAD_START_FAILED, RuntimeError())
        closes.closed(relay.THREAD_START_FAILED, RuntimeError())
        now[0] = 11
        closes.closed(relay.THREAD_START_FAILED, RuntimeError())

        lines = out.getvalue().splitlines()
        self.assertEqual(2, len(lines))
        self.assertTrue(lines[0].endswith("count=1"))
        self.assertTrue(lines[1].endswith("count=3"))


if __name__ == "__main__":
    unittest.main(verbosity=2)
