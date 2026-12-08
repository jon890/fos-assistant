#!/usr/bin/env python3
"""backend의 고정 IP만 loopback CDP에 연결한다. HTTP와 WS의 내용을 읽지 않는다.

연결마다 스레드를 띄운다. 컨테이너가 프로세스 수 한도에 닿으면 스레드를 만들지 못해 연결을 곧바로 닫는다.
그때 닫은 까닭의 종류만 오류 출력에 남긴다. 주소와 내용은 남기지 않는다.
"""

import argparse
import socket
import sys
import threading
import time


# 같은 까닭은 이 간격에 한 줄로 묶는다. 한도에 닿으면 연결이 쏟아져 로그가 넘친다
CLOSE_LOG_SECONDS = 10.0
# 연결마다 띄우는 스레드를 만들지 못했다
THREAD_START_FAILED = "thread_start_failed"
# 컨테이너 안의 Chrome 에 붙지 못했다
CHROME_CONNECT_FAILED = "chrome_connect_failed"


class CloseLog:
    """중계가 연결을 닫은 까닭의 종류를 적는다. 까닭마다 처음 한 번은 바로, 그 뒤는 간격이 지난 다음 연결에서 그 사이 수와 함께 적는다."""

    def __init__(self, interval=CLOSE_LOG_SECONDS, clock=time.monotonic, out=None):
        self.interval = interval
        self.clock = clock
        self.out = out
        self.lock = threading.Lock()
        self.last = {}
        self.pending = {}

    def closed(self, reason, error=None):
        kind = type(error).__name__ if error is not None else "none"
        with self.lock:
            count = self.pending.get(reason, 0) + 1
            now = self.clock()
            last = self.last.get(reason)
            if last is not None and now - last < self.interval:
                self.pending[reason] = count
                return
            self.last[reason] = now
            self.pending[reason] = 0
        print(f"cdp relay closed connection reason={reason} kind={kind} count={count}",
              file=self.out or sys.stderr, flush=True)


CLOSES = CloseLog()


def relay(client, allowed, port, closes=CLOSES):
    with client:
        if client.getpeername()[0] != allowed:
            return
        try:
            upstream = socket.create_connection(("127.0.0.1", port), timeout=5)
        except OSError as error:
            closes.closed(CHROME_CONNECT_FAILED, error)
            return
        with upstream:
            upstream.settimeout(None)

            def copy(source, destination):
                try:
                    while True:
                        data = source.recv(65536)
                        if not data:
                            break
                        destination.sendall(data)
                except OSError:
                    pass
                finally:
                    try:
                        destination.shutdown(socket.SHUT_WR)
                    except OSError:
                        pass

            thread = threading.Thread(target=copy, args=(client, upstream), daemon=True)
            try:
                thread.start()
            except RuntimeError as error:
                closes.closed(THREAD_START_FAILED, error)
                return
            copy(upstream, client)
            thread.join(timeout=5)


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--allow", required=True)
    parser.add_argument("--port", required=True, type=int)
    args = parser.parse_args()
    with socket.socket() as server:
        server.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
        server.bind(("0.0.0.0", args.port))
        server.listen(32)
        while True:
            client, address = server.accept()
            if address[0] != args.allow:
                client.close()
                continue
            thread = threading.Thread(target=relay, args=(client, args.allow, args.port + 1), daemon=True)
            try:
                thread.start()
            except RuntimeError as error:
                CLOSES.closed(THREAD_START_FAILED, error)
                client.close()


if __name__ == "__main__":
    main()
