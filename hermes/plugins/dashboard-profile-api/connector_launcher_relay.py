"""실행기의 중계 동작이다(docs/features/platform/user-secret-store/design.md 의 「실행기」).

정의 env 에 값 받기 주소(`FOS_ASSISTANT_CONNECTOR_VALUES_URL`)가 있으면 실행기는 실제 서버가 되지 않고 그 앞의 stdio MCP 중계로 남는다.
자식은 칸 값 없이 띄운다. `tools/call` 의 인자 `_fos_credential`(fos-ctx 가 넣은 일회용 값 표식)을 떼고, 그 표식으로 Control Plane 에서
그 연결의 값을 받아 값의 지문이 바뀌었으면 자식을 그 값으로 다시 띄운 뒤 호출을 넘긴다.

`connector_launcher.py` 가 빈 패키지로 읽는다. 표준 라이브러리만 쓴다. 보관 파일과 key 를 읽지 않는다.
값, 표식, 주소는 표준 오류와 도구 결과에 쓰지 않는다. 실패는 까닭 낱말 하나로만 알린다.
"""

from __future__ import annotations

import collections
import hashlib
import json
import os
import re
import signal
import subprocess
import sys
import threading
import time

from .connector_launcher_values import FetchError, failure_text, fetch_values, open_schemas

VALUES_URL_ENV = "FOS_ASSISTANT_CONNECTOR_VALUES_URL"
# 실행기가 받는 env 의 앞머리다. 자식 env 에서 이 앞머리의 이름을 모두 뺀다.
RELAY_ENV_PREFIX = "FOS_ASSISTANT_CONNECTOR_"
# fos-ctx 가 넣는 값 표식 인자다(hermes/plugins/fos-ctx/connector_policy.py 의 `CREDENTIAL_ARG`).
CREDENTIAL_ARG = "_fos_credential"
# 다시 띄우기 전에 자식에 넘긴 요청이 끝나기를 기다리는 시간이다. 넘으면 그 호출에 `busy` 로 답한다.
DRAIN_TIMEOUT_SECONDS = 30
STOP_GRACE_SECONDS = 5
INITIALIZE_TIMEOUT_SECONDS = 30
OWN_ID_PREFIX = "fos-launcher-"


def _key(value) -> str:
    return json.dumps(value, sort_keys=True)


def _encode(message: dict) -> bytes:
    return json.dumps(message, ensure_ascii=False, separators=(",", ":")).encode("utf-8") + b"\n"


def _parse(line: bytes):
    try:
        message = json.loads(line.decode("utf-8"))
    except Exception:
        return None
    return message if isinstance(message, dict) else None


def _is_response(message: dict) -> bool:
    return "id" in message and "method" not in message


class Relay:
    """자식 하나 앞의 중계다. 메인 스레드가 Hermes 입력을 읽고, 처리 스레드 하나가 줄의 메시지를 차례로 처리한다."""

    def __init__(self, connection: str, connector: str, fields: dict, oauth_env, command: list, environ: dict,
                 url: str, inp=None, out=None):
        self.connection, self.connector, self.fields, self.oauth_env = connection, connector, fields, oauth_env
        self.command, self.url = command, url
        self.inp = inp if inp is not None else sys.stdin.buffer
        self.out = out if out is not None else sys.stdout.buffer
        self.base_env = {name: value for name, value in environ.items() if not name.startswith(RELAY_ENV_PREFIX)}
        self.needs_values = bool(fields) or oauth_env is not None
        self.cond = threading.Condition()
        self.out_lock = threading.Lock()
        self.send_lock = threading.Lock()
        self.inbox = collections.deque()
        self.closed = False
        self.child = None
        self.generation = 0
        self.fingerprint = None
        # 자식에 넘겨 답을 기다리는 Hermes 요청이다. `{id key: method}`.
        self.pending = {}
        # 자식이 Hermes 에 보낸 요청이다. `{id key: 자식 세대}`. 옛 세대의 요청에 온 답은 버린다.
        self.child_requests = {}
        # 실행기가 자식에 보낸 `initialize` 다. `{id key: 답 또는 None}`.
        self.own = {}
        self.own_count = 0
        self.initialize = None
        self.stopping = set()
        # 처리 스레드가 큐에서 꺼내 값 받기나 다시 띄우기를 하는 중인 요청과, 그동안 온 취소다. 취소된 요청은 자식에 넘기지 않는다.
        self.handling = None
        self.cancelled = False

    # 자식

    def child_env(self, values: dict, token_url: str) -> dict:
        env = dict(self.base_env)
        for key, name in self.fields.items():
            env[name] = values.get(key, "")
        if self.oauth_env is not None:
            env[self.oauth_env] = token_url
        # Hermes 가 정의의 command 에 하는 것처럼 실제 command 의 디렉터리를 PATH 앞에 둔다.
        command_dir = os.path.dirname(self.command[0])
        if command_dir:
            rest = [item for item in env.get("PATH", "").split(os.pathsep) if item and item != command_dir]
            env["PATH"] = os.pathsep.join([command_dir, *rest])
        return env

    def fingerprint_of(self, env: dict) -> str:
        names = sorted({*self.fields.values(), *([self.oauth_env] if self.oauth_env else [])})
        return hashlib.sha256(json.dumps([[name, env.get(name, "")] for name in names]).encode("utf-8")).hexdigest()

    def start_child(self, env: dict) -> None:
        child = subprocess.Popen(self.command, stdin=subprocess.PIPE, stdout=subprocess.PIPE, env=env,
                                 start_new_session=True)
        with self.cond:
            self.child = child
            generation = self.generation
        threading.Thread(target=self.read_child, args=(child, generation), daemon=True).start()

    def stop_child(self, child) -> None:
        """표준 입력을 닫고 기다린 뒤 process group 에 SIGTERM, 남으면 SIGKILL 을 보낸다. 손자 프로세스도 함께 끝난다."""
        with self.cond:
            self.stopping.add(child)
        try:
            child.stdin.close()
        except OSError:
            pass
        for sig in (None, signal.SIGTERM, signal.SIGKILL):
            if sig is not None:
                try:
                    os.killpg(child.pid, sig)
                except (ProcessLookupError, PermissionError):
                    return
            if _group_ended(child, STOP_GRACE_SECONDS):
                return

    def read_child(self, child, generation: int) -> None:
        for line in child.stdout:
            message = _parse(line)
            if message is None:
                self.write_raw(line)
                continue
            if _is_response(message):
                key = _key(message["id"])
                with self.cond:
                    if generation != self.generation:
                        continue
                    if key in self.own:
                        self.own[key] = message
                        self.cond.notify_all()
                        continue
                    method = self.pending.pop(key, None)
                    self.cond.notify_all()
                if method == "tools/list" and open_schemas(message):
                    self.write_raw(_encode(message))
                    continue
            elif "id" in message:
                with self.cond:
                    self.child_requests[_key(message["id"])] = generation
            self.write_raw(line)
        child.wait()
        with self.cond:
            intentional = child in self.stopping
            self.stopping.discard(child)
        if not intentional:
            # Hermes 가 다시 띄운다. 자식과 같은 종료 코드로 끝난다.
            code = child.returncode
            self.out.flush()
            os._exit(code if code >= 0 else 128 - code)

    # 보내기

    def write_raw(self, data: bytes) -> None:
        if not data.endswith(b"\n"):
            data += b"\n"
        with self.out_lock:
            self.out.write(data)
            self.out.flush()

    def send(self, data: bytes, child=None) -> None:
        with self.cond:
            target = child or self.child
        if not data.endswith(b"\n"):
            data += b"\n"
        with self.send_lock:
            try:
                target.stdin.write(data)
                target.stdin.flush()
            except (OSError, ValueError):
                # 자식이 끝났다. 읽는 스레드가 실행기를 끝낸다.
                pass

    def reply_error(self, message_id, reason: str) -> None:
        self.write_raw(_encode({"jsonrpc": "2.0", "id": message_id, "result": {
            "content": [{"type": "text", "text": failure_text(reason)}], "isError": True}}))

    # Hermes 입력

    def read_hermes(self) -> None:
        for line in self.inp:
            message = _parse(line)
            if message is not None and _is_response(message):
                key = _key(message["id"])
                with self.cond:
                    generation = self.child_requests.pop(key, None)
                    stale = generation is not None and generation != self.generation
                if not stale:
                    self.send(line)
                continue
            if message is not None and message.get("method") == "notifications/cancelled":
                params = message.get("params")
                target = params.get("requestId") if isinstance(params, dict) else None
                with self.cond:
                    queued = [item for item in self.inbox if item[0] is not None and _is_request(item[0])
                              and _key(item[0]["id"]) == _key(target)]
                    for item in queued:
                        self.inbox.remove(item)
                    if not queued and self.handling is not None and self.handling == _key(target):
                        # 아직 자식에 넘기지 않은 처리 중 요청이다. 자식은 모르는 요청이라 취소를 보내지 않는다.
                        self.cancelled = True
                        continue
                    if not queued:
                        # 자식에 넘긴 요청의 취소다. MCP 서버는 취소한 요청에 답하지 않으므로 기다리는 목록에서 뺀다.
                        # 남기면 다음 다시 띄우기가 오지 않을 답을 기다리다 `busy` 로 끝난다.
                        self.pending.pop(_key(target), None)
                        self.cond.notify_all()
                if queued:
                    continue
                self.send(line)
                continue
            with self.cond:
                self.inbox.append((message, line))
                self.cond.notify_all()
        with self.cond:
            self.closed = True
            self.cond.notify_all()

    def dispatch_loop(self) -> None:
        while True:
            with self.cond:
                while not self.inbox and not self.closed:
                    self.cond.wait()
                if not self.inbox:
                    return
                message, line = self.inbox.popleft()
                self.handling = _key(message["id"]) if message is not None and _is_request(message) else None
                self.cancelled = False
            try:
                self.handle(message, line)
            except Exception as error:
                sys.stderr.write("connector-launcher: relay_%s\n" % re.sub(r"[^A-Za-z_]", "", type(error).__name__))
                if message is not None and _is_request(message):
                    self.reply_error(message["id"], "relay_failed")
            finally:
                with self.cond:
                    self.handling = None

    def handle(self, message, line: bytes) -> None:
        if message is None:
            self.send(line)
            return
        method = message.get("method")
        if method == "initialize" and "id" in message:
            self.initialize = message.get("params")
        if method == "tools/call" and "id" in message:
            params = message.get("params")
            arguments = params.get("arguments") if isinstance(params, dict) else None
            ticket = None
            if isinstance(arguments, dict) and CREDENTIAL_ARG in arguments:
                ticket = arguments.pop(CREDENTIAL_ARG)
                line = _encode(message)
            if self.needs_values:
                if not isinstance(ticket, str) or not ticket:
                    self.reply_error(message["id"], "ticket_missing")
                    return
                try:
                    values, token_url = fetch_values(self.url, ticket, self.connection, self.connector, self.fields)
                except FetchError as error:
                    self.reply_error(message["id"], str(error))
                    return
                env = self.child_env(values, token_url)
                fingerprint = self.fingerprint_of(env)
                failure = self.restart(env, fingerprint) if fingerprint != self.fingerprint else None
                if failure is not None:
                    self.reply_error(message["id"], failure)
                    return
        if "id" in message and method is not None:
            with self.cond:
                if self.cancelled:
                    # 값 받기나 다시 띄우기를 기다리는 동안 취소됐다. 취소한 요청에는 답하지 않는다.
                    self.handling = None
                    return
                self.pending[_key(message["id"])] = method
                self.handling = None
        self.send(line)

    def restart(self, env: dict, fingerprint: str) -> str | None:
        """진행 중 요청이 끝나기를 기다려 자식을 새 env 로 다시 띄운다. 성공이면 None, 실패면 까닭 낱말이다.

        기다림이 넘치면 `busy` 이고 자식은 그대로다. 새 자식이 `initialize` 에 성공으로 답하지 않으면 `restart_failed` 이고,
        지문을 비워 다음 호출이 다시 띄우게 한다.
        """
        deadline = time.monotonic() + DRAIN_TIMEOUT_SECONDS
        with self.cond:
            while self.pending:
                remaining = deadline - time.monotonic()
                if remaining <= 0:
                    return "busy"
                self.cond.wait(remaining)
            old = self.child
            self.generation += 1
            self.pending.clear()
        self.stop_child(old)
        try:
            self.start_child(env)
        except (OSError, ValueError):
            # 새 자식을 띄우지 못했다. 끝난 옛 자식에 계속 보내지 않게 실행기를 끝내 Hermes 가 다시 띄우게 한다.
            sys.stderr.write("connector-launcher: exec_failed\n")
            sys.stderr.flush()
            os._exit(78)
        self.fingerprint = None
        if self.initialize is not None:
            with self.cond:
                self.own_count += 1
                own_id = "%s%d" % (OWN_ID_PREFIX, self.own_count)
                key = _key(own_id)
                self.own[key] = None
            self.send(_encode({"jsonrpc": "2.0", "id": own_id, "method": "initialize", "params": self.initialize}))
            deadline = time.monotonic() + INITIALIZE_TIMEOUT_SECONDS
            with self.cond:
                while self.own.get(key) is None and time.monotonic() < deadline:
                    self.cond.wait(deadline - time.monotonic())
                answer = self.own.pop(key, None)
            if not isinstance(answer, dict) or not isinstance(answer.get("result"), dict):
                return "restart_failed"
            self.send(_encode({"jsonrpc": "2.0", "method": "notifications/initialized"}))
        self.fingerprint = fingerprint
        return None

    def run(self) -> int:
        self.start_child(self.child_env({}, ""))
        threading.Thread(target=self.dispatch_loop, daemon=True).start()
        self.read_hermes()
        with self.cond:
            child = self.child
        self.stop_child(child)
        return 0


def _group_ended(child, timeout: float) -> bool:
    """자식이 끝나고 그 process group 이 비기를 기다린다. 시간 안에 비면 참이다."""
    deadline = time.monotonic() + timeout
    while time.monotonic() < deadline:
        try:
            child.wait(0.05)
            os.killpg(child.pid, 0)
        except subprocess.TimeoutExpired:
            continue
        except (ProcessLookupError, PermissionError):
            return True
        time.sleep(0.05)
    return False


def _is_request(message: dict) -> bool:
    return "id" in message and "method" in message


def relay(connection: str, connector: str, fields: dict, oauth_env, command: list, environ: dict) -> int:
    """중계를 돌린다. Hermes 표준 입력이 닫히면 자식을 끝내고 0 을 돌려준다."""
    return Relay(connection, connector, fields, oauth_env, command, environ, environ[VALUES_URL_ENV]).run()
