#!/usr/bin/env python3
"""backend의 고정 IP만 loopback CDP에 연결한다. HTTP와 WS의 내용을 읽지 않는다."""

import argparse
import socket
import threading


def relay(client, allowed, port):
    with client:
        if client.getpeername()[0] != allowed:
            return
        with socket.create_connection(("127.0.0.1", port), timeout=5) as upstream:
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
            thread.start()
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
            except RuntimeError:
                client.close()


if __name__ == "__main__":
    main()
