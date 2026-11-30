"""인증 정보는 익명 pipe로만 받고 한도가 있는 원본 수신·변환 결과만 보낸다."""
import ctypes
import json
import os
import resource
import signal
import struct
import sys
import urllib.request
import urllib.error

MAX_REQUEST = 65536
MAX_BYTES = 20 * 1024 * 1024


class Stage(ValueError):
    """helper 가 멈춘 단계다. 부모에게 `stage` 로 넘겨 실행 기록과 로그에 남긴다. 응답 본문이나 주소는 넣지 않는다."""

    def __init__(self, stage):
        super().__init__(stage)
        self.stage = stage


class NoRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, *args):
        raise Stage("inspect_helper_redirect")


def configure_limits(parent_pid):
    if sys.platform != "linux":
        raise Stage("inspect_helper_limit_unavailable")
    # 부모가 SIGKILL로 끝나도 helper는 남지 않는다. 등록 전 종료 경쟁도 검사한다.
    libc = ctypes.CDLL(None, use_errno=True)
    if libc.prctl(1, signal.SIGKILL, 0, 0, 0) != 0 or os.getppid() != parent_pid:
        raise Stage("inspect_helper_parent_boundary")
    cap = 1536 * 1024 * 1024
    resource.setrlimit(resource.RLIMIT_AS, (cap, cap))
    if resource.getrlimit(resource.RLIMIT_AS) != (cap, cap):
        raise Stage("inspect_helper_limit_unavailable")
    resource.setrlimit(resource.RLIMIT_CORE, (0, 0))


def emit(metadata, body=b""):
    encoded = json.dumps(metadata).encode()
    sys.stdout.buffer.write(struct.pack("!I", len(encoded)) + encoded + body)
    sys.stdout.buffer.flush()


def main():
    incoming = sys.stdin.buffer.read(MAX_REQUEST + 1)
    if len(incoming) > MAX_REQUEST:
        raise Stage("inspect_helper_request_limit")
    request = json.loads(incoming)
    if sys.platform == "linux":
        configure_limits(request["parent_pid"])
    headers = {"Content-Type": "application/json", "Authorization": "Bearer " + request["token"]}
    http = urllib.request.Request(request["url"], data=json.dumps(request["args"]).encode(),
                                  headers=headers, method="POST")
    with urllib.request.build_opener(NoRedirect()).open(http, timeout=25) as response:
        if request.get("validate"):
            if response.status != 204:
                raise Stage("inspect_helper_validate_%d" % response.status)
            emit({"valid": True})
            return
        mime = response.headers.get("Content-Type", "").split(";")[0]
        limit = MAX_BYTES if mime in {"image/gif", "image/webp"} or request["args"].get("overview") else 10 * 1024 * 1024
        length = int(response.headers.get("Content-Length", "0"))
        if mime not in {"image/gif", "image/webp", "image/jpeg", "image/png"}:
            raise Stage("inspect_helper_bad_mime")
        if not 0 < length <= limit:
            raise Stage("inspect_helper_bad_length")
        emit({"phase": "received", "requires_validation": mime in {"image/gif", "image/webp"}
              or bool(request["args"].get("overview"))})
        raw = response.read(limit + 1)
        if len(raw) != length:
            raise Stage("inspect_helper_length_mismatch")
    if mime in {"image/gif", "image/webp"} or request["args"].get("overview"):
        configure_limits(request["parent_pid"])
        from image_conversion import convert, ResultLimit
        try:
            details = {}
            body = convert(raw, mime, request["args"].get("region"), request["args"].get("overview", False), details)
        except ResultLimit as exc:
            emit({"code": "region_required", "display_width": exc.width, "display_height": exc.height,
                  "orientation_applied": True, "frame_index": 0})
            return
        emit({"mime": "image/png", "first_frame": mime in {"image/gif", "image/webp"}, **details}, body)
    else:
        if (mime == "image/png" and not raw.startswith(b"\x89PNG\r\n\x1a\n")) \
                or (mime == "image/jpeg" and not raw.startswith(b"\xff\xd8")):
            raise Stage("inspect_helper_bad_magic")
        emit({"mime": mime, "first_frame": False}, raw)


def failure_stage(exc):
    """예외를 멈춘 단계 코드로 바꾼다. 예외 글에는 원격 응답이나 주소가 섞일 수 있어 종류만 쓴다."""
    if isinstance(exc, Stage):
        return exc.stage
    if isinstance(exc, urllib.error.HTTPError):
        return "inspect_helper_http_%d" % exc.code
    if isinstance(exc, urllib.error.URLError):
        return "inspect_helper_url_" + type(exc.reason).__name__
    return "inspect_helper_" + type(exc).__name__


if __name__ == "__main__":
    try:
        main()
    except urllib.error.HTTPError as exc:
        try:
            error = json.loads(exc.read(16384))
        except (ValueError, OSError):
            error = {}
        finally:
            exc.close()
        limited = exc.code == 422 and isinstance(error, dict) and error.get("code") == "ATTACHMENT_INSPECTION_LIMIT"
        emit({"code": "region_required"} if limited else {"code": "original_unavailable", "stage": failure_stage(exc)})
    except Exception as exc:
        emit({"code": "original_unavailable", "stage": failure_stage(exc)})
