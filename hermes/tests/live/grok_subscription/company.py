"""회사 서버를 대신하는 HTTPS 프록시다. 어느 주소로 가는 요청이든 여기서 끝나고, 받은 주소와 토큰을 센다.

Hermes 는 회사 주소를 코드에 갖고 있어 주소를 바꿀 수 없다. 그래서 프록시로 들어온 `CONNECT` 를 이 자리에서 만든 인증서로 받는다.
"""

import base64
from compression import zstd
import contextlib
import datetime
import http.server
import json
import ssl
import sys
import threading
import time
from typing import NamedTuple
import urllib.parse

from cryptography import x509
from cryptography.hazmat.primitives import hashes, serialization
from cryptography.hazmat.primitives.asymmetric import ec
from cryptography.x509.oid import NameOID

GROK = "cli-chat-proxy.grok.com"
CHATGPT = "chatgpt.com"
LOGIN = "auth.x.ai"
REPLY = "fixture reply"
QUOTA_TEXT = "You have run out of available resources or do not have an active Grok subscription."
# Hermes 의 테스트가 옮겨 둔 xAI 의 만료 글이다.
EXPIRED_TEXT = "The OAuth2 access token could not be validated. [WKE=unauthenticated:bad-credentials]"
DEVICE_CODE = "fixture-device-code"
SLOW_SECONDS = 2
# 회사가 답하는 실패다. 이름마다 (상태 코드, 오류 본문)이다. `stream-` 은 200 스트림 안의 오류이고, `drop` 은 연결을
# 끊고, `slow` 는 답하지 않고 기다리게 한다.
FAILURES = {
    "400": (400, {"error": {"message": "Error"}}),
    "401": (401, {"error": {"message": "fixture unauthorized", "code": "unauthorized"}}),
    "402": (402, {"error": {"message": "fixture payment required"}}),
    "403": (403, {"error": {"message": "fixture forbidden"}}),
    "403-quota": (403, {"error": QUOTA_TEXT}),
    "403-spending": (403, {"code": "personal-team-blocked:spending-limit", "error": "fixture spending limit"}),
    "403-expired": (403, {"code": "unauthenticated:bad-credentials", "error": EXPIRED_TEXT}),
    "404": (404, {"error": {"message": "The model does not exist", "code": "model_not_found"}}),
    "429": (429, {"error": {"message": "fixture rate limited", "code": "rate_limit_exceeded"}}),
    "stream-quota": (200, {"type": "error", "message": QUOTA_TEXT}),
    "stream-401": (200, {"type": "error", "code": "unauthorized", "message": "fixture unauthorized"}),
    "stream-expired": (200, {"type": "error", "code": "unauthenticated:bad-credentials", "message": EXPIRED_TEXT}),
    "stream-404": (200, {"type": "error", "code": "model_not_found", "message": "The model does not exist"}),
    "stream-429": (200, {"type": "error", "code": "rate_limit_exceeded", "message": "fixture rate limited"}),
    # 플러그인이 모르는 글이다. Hermes 가 스스로 나눠도 공용으로 넘어가지 않는지 본다.
    "stream-billing": (200, {"type": "error", "code": "insufficient_quota", "message": "fixture insufficient credits"}),
    "drop": (None, None),
    "slow": (None, None),
    "500": (500, {"error": {"message": "fixture server error"}}),
}


class Call(NamedTuple):
    host: str
    path: str
    token: str
    body: str


def jwt(name, lifetime=864000):
    """서명 없는 가짜 접근 토큰이다. `name` 은 토큰을 서로 다르게 한다."""
    def part(value):
        return base64.urlsafe_b64encode(json.dumps(value).encode()).decode().rstrip("=")
    claims = {"sub": name, "exp": int(time.time()) + lifetime,
              "https://api.openai.com/auth": {"chatgpt_account_id": "fixture"}}
    return ".".join((part({"alg": "none"}), part(claims), "fixture"))


def owner(token):
    """`jwt` 가 만든 토큰의 이름이다. 결과 표에 토큰 대신 적는다."""
    part = token.split(".")[1] if token.count(".") == 2 else ""
    return json.loads(base64.urlsafe_b64decode(part + "=" * (-len(part) % 4)))["sub"] if part else token


# 공용 로그인을 갱신하면 받는 접근 토큰이다.
RENEWED_SHARED = jwt("shared-renewed")


def _certificate(directory):
    """모든 회사 주소에 쓰는 자기 서명 인증서와 key 를 만들어 (인증서, key) 경로를 답한다."""
    key = ec.generate_private_key(ec.SECP256R1())
    now = datetime.datetime.now(datetime.timezone.utc)
    hosts = [GROK, CHATGPT, LOGIN, "x.ai", "*.x.ai", "*.grok.com", "*.openai.com", "openrouter.ai", "*.nousresearch.com", "models.dev"]
    name = x509.Name([x509.NameAttribute(NameOID.COMMON_NAME, "fixture company")])
    certificate = (
        x509.CertificateBuilder().subject_name(name).issuer_name(name).public_key(key.public_key())
        .serial_number(x509.random_serial_number())
        .not_valid_before(now - datetime.timedelta(days=1)).not_valid_after(now + datetime.timedelta(days=1))
        .add_extension(x509.SubjectAlternativeName([x509.DNSName(host) for host in hosts]), critical=False)
        .add_extension(x509.BasicConstraints(ca=True, path_length=0), critical=True)
        .add_extension(x509.SubjectKeyIdentifier.from_public_key(key.public_key()), critical=False)
        .sign(key, hashes.SHA256())
    )
    paths = directory / "company.pem", directory / "company.key"
    paths[0].write_bytes(certificate.public_bytes(serialization.Encoding.PEM))
    paths[1].write_bytes(key.private_bytes(serialization.Encoding.PEM, serialization.PrivateFormat.PKCS8,
                                           serialization.NoEncryption()))
    return paths


def _stream(model):
    """Responses API 의 스트림이다. 도구를 부르지 않고 글 하나로 답한다."""
    item = {"id": "msg_1", "type": "message", "role": "assistant", "status": "completed",
            "content": [{"type": "output_text", "text": REPLY, "annotations": []}]}
    response = {"id": "resp_1", "object": "response", "created_at": 1, "model": model, "status": "completed", "output": [item],
                "usage": {"input_tokens": 10, "output_tokens": 3, "total_tokens": 13,
                          "input_tokens_details": {"cached_tokens": 0}, "output_tokens_details": {"reasoning_tokens": 0}}}
    events = [
        {"type": "response.created", "response": {**response, "status": "in_progress", "output": []}},
        {"type": "response.output_item.added", "output_index": 0, "item": {**item, "status": "in_progress", "content": []}},
        {"type": "response.output_text.delta", "output_index": 0, "content_index": 0, "item_id": "msg_1", "delta": REPLY},
        {"type": "response.output_item.done", "output_index": 0, "item": item},
        {"type": "response.completed", "response": response},
    ]
    return "".join(f"event: {event['type']}\ndata: {json.dumps(event)}\n\n" for event in events).encode()


class Handler(http.server.BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"
    host = ""

    def log_message(self, *args):
        pass

    def do_CONNECT(self):
        self.send_response(200)
        self.end_headers()
        self.host = self.path.partition(":")[0]
        try:
            self.connection = self.server.tls.wrap_socket(self.connection, server_side=True)
        except (ssl.SSLError, OSError):
            self.close_connection = True
            return
        self.rfile, self.wfile = self.connection.makefile("rb"), self.connection.makefile("wb", 0)
        self.close_connection = False

    def _answer(self, status, raw, kind="application/json"):
        self.send_response(status)
        self.send_header("Content-Type", kind)
        self.send_header("Content-Length", str(len(raw)))
        self.end_headers()
        self.wfile.write(raw)

    def _request(self):
        raw = self.rfile.read(int(self.headers.get("Content-Length") or 0))
        if self.headers.get("Content-Encoding") == "zstd":
            raw = zstd.decompress(raw)
        call = Call(self.host, self.path, (self.headers.get("Authorization") or "").removeprefix("Bearer "),
                    raw.decode("utf-8", "replace"))
        self.server.calls.append(call)
        self.server.headers.append({name.lower(): value for name, value in self.headers.items()})
        if call.host == LOGIN and call.path.endswith("/openid-configuration"):
            return self._answer(200, json.dumps({
                "issuer": f"https://{LOGIN}", "authorization_endpoint": f"https://{LOGIN}/oauth2/authorize",
                "token_endpoint": f"https://{LOGIN}/oauth2/token"}).encode())
        if call.host == LOGIN and "device" in call.path:
            return self._answer(200, json.dumps({
                "device_code": DEVICE_CODE, "user_code": "ABCD-1234", "verification_uri": f"https://{LOGIN}/device",
                "verification_uri_complete": f"https://{LOGIN}/device?user_code=ABCD-1234", "expires_in": 1800,
                "interval": 5}).encode())
        if call.host == LOGIN and call.path == "/oauth2/token":
            sent = {name: values[0] for name, values in urllib.parse.parse_qs(call.body).items()}
            planned = self.server.logins.get(sent.get("device_code") or sent.get("refresh_token"))
            if planned:
                status, body = planned.pop(0)
                return self._answer(status, json.dumps(body).encode())
            # 갱신을 막지 않는다. 막으면 공용 로그인으로 넘어가는 길이 여기서 끊겨 검사가 놓친다.
            return self._answer(200, json.dumps({
                "access_token": RENEWED_SHARED, "refresh_token": "shared-refresh-renewed", "expires_in": 3600,
                "token_type": "Bearer"}).encode())
        if not call.path.endswith("/responses"):
            return self._answer(404, b'{"error": {"message": "fixture not found"}}')
        for hook in list(self.server.hooks):
            hook(call)
        failure = self.server.failing.get(call.token)
        if failure:
            status, body = FAILURES[failure]
            if failure == "slow":
                time.sleep(SLOW_SECONDS)
            if status is None:
                # 답하지 않고 연결을 끊는다.
                self.close_connection = True
                return
            if failure.startswith("stream-"):
                return self._answer(status, f"event: error\ndata: {json.dumps(body)}\n\n".encode(), "text/event-stream")
            return self._answer(status, json.dumps(body).encode())
        self._answer(200, _stream(json.loads(raw).get("model")), "text/event-stream")

    do_GET = do_POST = _request


class Server(http.server.ThreadingHTTPServer):
    daemon_threads = True

    def handle_error(self, request, client_address):
        # Hermes 가 연결을 먼저 닫은 것이다. 받은 요청은 이미 셌다.
        if not isinstance(sys.exception(), (ConnectionError, ssl.SSLError)):
            super().handle_error(request, client_address)


@contextlib.contextmanager
def company(directory):
    """가짜 회사 서버를 띄운다. `failing` 에 토큰과 실패 이름을 넣으면 그 토큰을 거절한다."""
    certificate, key = _certificate(directory)
    with Server(("127.0.0.1", 0), Handler) as server:
        server.tls = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
        server.tls.load_cert_chain(certificate, key)
        server.calls, server.headers, server.failing, server.hooks = [], [], {}, []
        # 기기 코드나 갱신 토큰마다 차례로 낼 로그인 서버의 답이다.
        server.logins = {}
        server.certificate = certificate
        thread = threading.Thread(target=server.serve_forever)
        thread.start()
        try:
            yield server
        finally:
            server.shutdown()
            thread.join()
