"""profile 이름과 reload 밖에 유지하는 프로세스별 FIFO 변환 감독기다."""
import collections
import contextlib
import importlib.util
import json
import os
from pathlib import Path
import selectors
import signal
import struct
import subprocess
import sys
import threading
import time

MAX_OUTPUT = 10 * 1024 * 1024 + 65540


def staged(error, stage):
    """예외에 멈춘 단계 코드를 붙인다. 원본 조회 도구가 예외 글 대신 이 코드를 실행 기록과 로그에 남긴다."""
    error.stage = stage
    return error


class Runtime:
    def __init__(self):
        self.condition = threading.Condition()
        self.queue = collections.deque()
        self.busy = False

    @contextlib.contextmanager
    def slot(self, deadline, validate):
        ticket = object()
        queue_deadline = min(deadline, time.monotonic() + 15)
        acquired = False
        with self.condition:
            self.queue.append(ticket)
        try:
            while not acquired:
                validate()
                with self.condition:
                    if time.monotonic() >= queue_deadline:
                        raise staged(TimeoutError("conversion queue timeout"), "inspect_queue_timeout")
                    if not self.busy and self.queue[0] is ticket:
                        self.busy = acquired = True
                        self.queue.popleft()
                    else:
                        self.condition.wait(min(.5, queue_deadline - time.monotonic()))
            yield
        finally:
            with self.condition:
                if acquired:
                    self.busy = False
                elif ticket in self.queue:
                    self.queue.remove(ticket)
                self.condition.notify_all()


runtime = Runtime()


def shared_runtime():
    # 완성된 객체만 setdefault로 게시한다. CPython의 원자적 dict 삽입을 사용한다.
    name = "_fos_owned_image_runtime_v1"
    existing = sys.modules.get(name)
    if existing is None:
        spec = importlib.util.spec_from_file_location(name, Path(__file__).resolve())
        candidate = importlib.util.module_from_spec(spec)
        spec.loader.exec_module(candidate)
        existing = sys.modules.setdefault(name, candidate)
    return existing.runtime


def stop(process):
    if process.poll() is None:
        try:
            os.killpg(process.pid, signal.SIGTERM)
        except ProcessLookupError:
            pass
        try:
            process.wait(timeout=.2)
        except subprocess.TimeoutExpired:
            try:
                os.killpg(process.pid, signal.SIGKILL)
            except ProcessLookupError:
                pass
    process.wait()


def check_status(url, token, args, deadline):
    remaining = deadline - time.monotonic()
    if remaining <= 0:
        raise staged(TimeoutError("image handler deadline"), "inspect_deadline")
    request = json.dumps({"url": url + "/validate", "token": token, "args": args,
                          "parent_pid": os.getpid(), "validate": True}).encode()
    if len(request) > 65536:
        raise staged(ValueError("request limit"), "inspect_request_limit")
    # DNS와 HTTP도 C decode와 같이 강제로 끝낼 수 있는 자식 안에서 수행한다.
    # stderr 는 버린다. traceback 에 원격 응답 글이 섞일 수 있어, 멈춘 단계는 helper 가 결과의 `stage` 로 알린다.
    process = subprocess.Popen([sys.executable, str(Path(__file__).with_name("image_helper.py"))],
                               stdin=subprocess.PIPE, stdout=subprocess.PIPE,
                               stderr=subprocess.DEVNULL, start_new_session=True)
    try:
        output, _ = process.communicate(request, timeout=min(1, remaining))
        if process.returncode or len(output) < 4 or len(output) > 65540:
            raise staged(ValueError("validation failed"), "inspect_validate_exit_%d" % process.returncode
                         if process.returncode else "inspect_validate_bad_output")
        length = struct.unpack("!I", output[:4])[0]
        answer = json.loads(output[4:]) if length == len(output) - 4 else None
        if isinstance(answer, dict) and answer.get("stage"):
            # helper 가 검증 요청의 멈춘 단계를 알렸다(취소면 HTTP 상태). 단계 코드만 넘긴다.
            raise staged(PermissionError("inspection revoked"), str(answer["stage"]))
        if answer != {"valid": True}:
            raise staged(PermissionError("inspection revoked"), "inspect_revoked")
        if time.monotonic() >= deadline:
            raise staged(TimeoutError("image handler deadline"), "inspect_deadline")
    finally:
        stop(process)
        for pipe in (process.stdin, process.stdout):
            if not pipe.closed:
                pipe.close()


def supervise(url, token, args, deadline, validate):
    request = json.dumps({"url": url, "token": token, "args": args, "parent_pid": os.getpid()}).encode()
    if len(request) > 65536:
        raise staged(ValueError("request limit"), "inspect_request_limit")
    needs_validation = bool(args.get("overview"))

    def check():
        if needs_validation:
            validate()

    # 기본 JPEG/PNG는 CP의 기존 decode 전후 검증을 유지해 옛 CP와 함께 동작한다.
    with shared_runtime().slot(deadline, check):
        process = subprocess.Popen([sys.executable, str(Path(__file__).with_name("image_helper.py"))],
                                   stdin=subprocess.PIPE, stdout=subprocess.PIPE,
                                   stderr=subprocess.DEVNULL, start_new_session=True)
        try:
            output = bytearray()
            offset, next_check, received = 0, 0, False
            os.set_blocking(process.stdin.fileno(), False)
            os.set_blocking(process.stdout.fileno(), False)
            with selectors.DefaultSelector() as selector:
                selector.register(process.stdin, selectors.EVENT_WRITE)
                selector.register(process.stdout, selectors.EVENT_READ)
                while selector.get_map():
                    now = time.monotonic()
                    if now >= deadline:
                        raise staged(TimeoutError("image handler timeout"), "inspect_deadline")
                    if now >= next_check:
                        check()
                        next_check = time.monotonic() + .5
                    for key, _ in selector.select(min(.1, max(0, deadline - time.monotonic()))):
                        if key.fileobj is process.stdin:
                            count = os.write(process.stdin.fileno(), request[offset:offset + 4096])
                            offset += count
                            if offset == len(request):
                                selector.unregister(process.stdin)
                                process.stdin.close()
                        else:
                            chunk = os.read(process.stdout.fileno(), 65536)
                            if not chunk:
                                selector.unregister(process.stdout)
                            elif len(output) + len(chunk) > MAX_OUTPUT:
                                raise staged(ValueError("helper output limit"), "inspect_helper_output_limit")
                            else:
                                output.extend(chunk)
                                if not received and len(output) >= 4:
                                    length = struct.unpack("!I", output[:4])[0]
                                    if length > 65536:
                                        raise staged(ValueError("helper metadata limit"), "inspect_helper_metadata_limit")
                                    if len(output) >= 4 + length:
                                        first = json.loads(output[4:4 + length])
                                        received = True
                                        if first.get("phase") == "received":
                                            needs_validation = bool(first["requires_validation"])
                                            del output[:4 + length]
                                            next_check = 0
            process.wait(timeout=max(.001, deadline - time.monotonic()))
            check()
            if time.monotonic() >= deadline:
                raise staged(TimeoutError("image handler deadline"), "inspect_deadline")
            if process.returncode or len(output) < 4:
                # stderr 는 버린다. 예외 글에 원격 응답이 섞일 수 있어 종료 코드만 단계로 남긴다.
                raise staged(ValueError("helper failed"), "inspect_helper_exit_%d" % process.returncode
                             if process.returncode else "inspect_helper_no_output")
            length = struct.unpack("!I", output[:4])[0]
            if length > 65536 or len(output) < 4 + length:
                raise staged(ValueError("helper metadata limit"), "inspect_helper_metadata_limit")
            metadata = json.loads(output[4:4 + length])
            body = bytes(output[4 + length:])
            if len(body) > 10 * 1024 * 1024:
                raise staged(ValueError("PNG limit"), "inspect_result_limit")
            return metadata, body
        finally:
            stop(process)
            for pipe in (process.stdin, process.stdout):
                if not pipe.closed:
                    pipe.close()
