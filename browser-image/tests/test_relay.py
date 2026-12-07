#!/usr/bin/env python3
"""실제 TCP에서 CDP 중계의 source-IP 검사와 양방향 전달을 확인한다."""

import importlib.util
from pathlib import Path
import socket
import threading
import unittest


IMAGE = Path(__file__).resolve().parents[1]
spec = importlib.util.spec_from_file_location("cdp_relay", IMAGE / "cdp-relay.py")
relay = importlib.util.module_from_spec(spec)
spec.loader.exec_module(relay)


class RelayTest(unittest.TestCase):
    def connect(self, allowed, port):
        listener = socket.socket()
        listener.bind(("127.0.0.1", 0))
        listener.listen()
        client = socket.create_connection(listener.getsockname(), timeout=2)
        accepted, _ = listener.accept()
        listener.close()
        thread = threading.Thread(target=relay.relay, args=(accepted, allowed, port), daemon=True)
        thread.start()
        return client, thread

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


if __name__ == "__main__":
    unittest.main(verbosity=2)
