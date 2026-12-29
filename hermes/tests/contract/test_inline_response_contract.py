# 코드 규칙: rule-63. 까닭과 예외는 docs/code-rules/INDEX.md를 본다.
"""대시보드 plugin 의 뒤처리가 Hermes 의 실제 `InlineHTTPMiddleware` 를 거쳐도 응답을 보내기 전에 도는지 본다.

이 미들웨어의 `call_next` 는 응답을 이미 보낸 뒤 속성이 없는 객체를 돌려준다. 그 값을 응답으로 읽으면 뒤처리가 돌지 않고,
새 profile 이 안전한 설정 틀 없이 남는데도 부른 쪽은 200 을 받는다.

미들웨어는 `HERMES_SOURCE` 의 파일을 그대로 불러오고 요청과 응답은 실제 Starlette 를 쓴다. profile 저장소와 안쪽 처리기는 대역이다.
`HERMES_SOURCE` 를 줄 때만 돈다. `node scripts/checks/hermes/check-hermes-contract.ts` 가 이 값을 준다.
"""

import asyncio
import contextlib
import importlib.util
import json
import os
import pathlib
import sys
import types
import unittest
from unittest import mock

import yaml
import starlette.responses as real_responses
from starlette.requests import Request

import shared_path  # noqa: F401
import hermes_contract as contract

sys.path.append(str(pathlib.Path(__file__).resolve().parents[2] / "plugins/dashboard-profile-api/tests"))
import dashboard_profile_api_support as support  # noqa: E402


SOURCE_ENV = "HERMES_SOURCE"
REQUIRED_ENV = "HERMES_CONTRACT_REQUIRED"
COOKIES = [(b"set-cookie", b"first=1; Path=/"), (b"set-cookie", b"second=2; Path=/")]


class InlineResponseContractTest(support.ProfileApiRouteTest):
    """요청 하나를 실제 미들웨어 두 겹(plugin 이 감싼 토큰 판정과 그 안쪽 검사)에 통과시키고 밖으로 나간 메시지를 본다."""

    @classmethod
    def setUpClass(cls):
        if not os.environ.get(SOURCE_ENV):
            if os.environ.get(REQUIRED_ENV):
                raise AssertionError("%s 가 없다" % SOURCE_ENV)
            raise unittest.SkipTest("%s 가 없어 Hermes 미들웨어로 뒤처리를 확인하지 않는다" % SOURCE_ENV)
        super().setUpClass()

    @contextlib.contextmanager
    def real_middleware(self):
        """준비 도우미가 쓰는 대역 대신 실제 미들웨어와 Starlette 응답을 plugin 에 준다. 끝나면 대역으로 되돌린다."""
        name = "hermes_cli.inline_http_middleware"
        path = pathlib.Path(os.environ[SOURCE_ENV]).resolve() / contract.INLINE_NEXT[0]
        spec = importlib.util.spec_from_file_location(name, path)
        inline = importlib.util.module_from_spec(spec)
        previous = {key: sys.modules[key] for key in (name, "starlette.responses")}
        sys.modules.update({name: inline, "starlette.responses": real_responses})
        seam = sys.modules["hermes_cli.dashboard_auth.token_auth"]

        def authenticate(request):
            valid = request.headers.get("authorization") == "Bearer valid"
            return (types.SimpleNamespace(provider="fos-profile-api") if valid else None), None

        try:
            spec.loader.exec_module(inline)
            with mock.patch.object(seam, "authenticate_token", authenticate):
                yield getattr(inline, contract.INLINE_MIDDLEWARE[2])
        finally:
            sys.modules.update(previous)

    def serve(self, handler, method, path, body=None, query="", on_start=None):
        """요청 하나를 보내고 밖으로 나간 ASGI 메시지를 돌려준다. `on_start` 는 응답이 나가기 시작하는 순간에 부른다."""
        sent = []
        incoming = [{"type": "http.request", "body": json.dumps(body).encode() if body is not None else b"",
                     "more_body": False}]

        async def receive():
            return incoming.pop(0) if incoming else {"type": "http.disconnect"}

        async def send(message):
            if message["type"] == "http.response.start" and on_start is not None:
                on_start()
            sent.append(message)

        async def app(scope, receive, send):
            answer = await handler(Request(scope, receive))
            await answer(scope, receive, send)

        async def inner_gate(request, call_next):
            return await call_next(request)

        scope = {"type": "http", "method": method, "path": path, "query_string": query.encode(),
                 "headers": [(b"authorization", b"Bearer valid"), (b"content-type", b"application/json")]}
        with self.real_middleware() as middleware:
            asyncio.run(middleware(middleware(app, inner_gate), self.gate)(scope, receive, send))
        self.assertEqual(1, sum(message["type"] == "http.response.start" for message in sent), "응답이 한 번만 나가야 한다")
        return sent

    @staticmethod
    def status(sent):
        return sent[0]["status"]

    @staticmethod
    def payload(sent):
        return json.loads(b"".join(message.get("body", b"") for message in sent[1:]))

    def assert_length_matches(self, sent):
        length = dict(sent[0]["headers"])[b"content-length"]
        self.assertEqual(sum(len(message.get("body", b"")) for message in sent[1:]), int(length))

    async def create_profile(self, request):
        """Hermes 의 만들기 처리기 대역이다. 읽은 본문을 남기고 모델 설정만 있는 profile 을 만든다."""
        self.received = await request.json()
        self.make_profile("alice")
        answer = real_responses.JSONResponse({"ok": True, "name": "alice"})
        answer.raw_headers.extend(COOKIES)
        return answer

    def test_create_writes_template_before_the_response_is_sent(self):
        """새 profile 만들기는 안전한 설정 틀을 쓴 뒤에 200 을 보낸다. 안쪽 응답의 본문과 여러 set-cookie 는 그대로다."""
        marker = self.root / "alice/.fos-assistant-managed"
        written = []
        sent = self.serve(self.create_profile, "POST", "/api/profiles", {"name": "alice", "no_skills": True},
                          on_start=lambda: written.append(marker.exists()))
        self.assertEqual(200, self.status(sent))
        self.assertEqual([True], written, "틀을 쓰기 전에 응답이 나갔다")
        config = yaml.safe_load((self.root / "alice/config.yaml").read_text(encoding="utf-8"))
        self.assertIn("api_server", config["platform_toolsets"])
        self.assertEqual({"ok": True, "name": "alice"}, self.payload(sent))
        self.assertEqual(COOKIES, [header for header in sent[0]["headers"] if header[0] == b"set-cookie"])
        self.assert_length_matches(sent)
        # plugin 이 읽고 고친 본문을 안쪽 처리기가 다시 읽는다.
        self.assertEqual({"name": "alice", "no_skills": True, "mirror_credentials": False}, self.received)

    def test_create_removes_profile_and_answers_500_when_template_fails(self):
        """설정 틀을 쓰지 못하면 새 profile 을 지우고 500 을 보낸다. 처리기의 200 은 밖으로 나가지 않는다."""
        del self.tools._get_platform_tools
        sent = self.serve(self.create_profile, "POST", "/api/profiles", {"name": "alice", "no_skills": True})
        self.assert_rolled_back(self.status(sent))
        self.assertNotIn(b"set-cookie", dict(sent[0]["headers"]))

    def test_config_is_restored_when_the_handler_answers_an_error(self):
        """plugin 이 먼저 쓴 설정은 안쪽 처리기가 400 이상으로 답하면 원래대로 되돌린 뒤 그 오류를 보낸다."""
        path = self.disable_code_execution()
        original = path.read_bytes()
        seen = []

        async def refuse(request):
            seen.append(path.read_bytes())
            return real_responses.JSONResponse({"detail": "거절"}, status_code=422)

        restored = []
        sent = self.serve(refuse, "PUT", "/api/config", self.code_execution_body(),
                          on_start=lambda: restored.append(path.read_bytes()))
        self.assertEqual(422, self.status(sent))
        self.assertEqual({"detail": "거절"}, self.payload(sent))
        self.assertNotEqual([original], seen, "처리기보다 먼저 쓴 설정이 없어 되돌리기를 확인하지 못했다")
        self.assertEqual([original], restored)

    def test_config_is_restored_when_the_handler_raises(self):
        """안쪽 처리기가 예외로 끝나도 plugin 이 먼저 쓴 설정을 되돌리고 성공으로 답하지 않는다."""
        path = self.disable_code_execution()
        original = path.read_bytes()

        async def crash(request):
            raise OSError("handler crashed")

        with self.assertRaisesRegex(OSError, "handler crashed"):
            self.serve(crash, "PUT", "/api/config", self.code_execution_body())
        self.assertEqual(original, path.read_bytes())

    def test_corrected_toolsets_are_kept_after_the_handler_saves(self):
        """처리기가 요청 목록을 그대로 저장해도, plugin 이 보정한 API 도구 목록으로 바꿔 쓴 뒤에 200 을 보낸다."""
        path = self.root / "owner/config.yaml"
        body = self.toolset_body()
        # 웹 검색 없이 상품 페이지만 켜 달라는 목록이다. plugin 은 상품 페이지를 뺀다.
        body["config"]["platform_toolsets"]["api_server"] = ["delegation", "fos-assistant", "fos-product-page"]

        async def save(request):
            saved = yaml.safe_load(path.read_text(encoding="utf-8"))
            saved["platform_toolsets"].update((await request.json())["config"]["platform_toolsets"])
            path.write_text(yaml.safe_dump(saved), encoding="utf-8")
            return real_responses.JSONResponse({"ok": True})

        listed = []
        sent = self.serve(save, "PUT", "/api/config", body, on_start=lambda: listed.append(
            yaml.safe_load(path.read_text(encoding="utf-8"))["platform_toolsets"]["api_server"]))
        self.assertEqual(200, self.status(sent))
        self.assertEqual([["delegation", "fos-assistant"]], listed)

    def test_skill_list_carries_the_owning_plugin(self):
        """스킬 목록 응답에 그 스킬을 설치한 플러그인의 id 와 제목이 붙고 본문 길이 헤더도 맞는다."""
        self.agent_skill_fixture()
        self.set_shell(terminal=False, docker=False)
        self.assertEqual(200, self.bind().status_code)

        async def skills(request):
            answer = real_responses.JSONResponse([{"name": "demo-report", "enabled": True}, {"name": "직접 만든 스킬"}])
            answer.raw_headers.extend(COOKIES)
            return answer

        sent = self.serve(skills, "GET", "/api/skills", query="profile=alice")
        self.assertEqual(200, self.status(sent))
        self.assertEqual([{"name": "demo-report", "enabled": True, "connector_id": support.DEMO,
                           "connector_title": "검사용 메모"}, {"name": "직접 만든 스킬"}], self.payload(sent))
        self.assertEqual(COOKIES, [header for header in sent[0]["headers"] if header[0] == b"set-cookie"])
        self.assert_length_matches(sent)

    def test_route_without_follow_up_streams_through(self):
        """뒤처리가 없는 경로는 응답을 모으지 않는다. 처리기가 나눠 보낸 조각이 그대로 바로 나간다."""
        async def names(request):
            async def chunks():
                yield b'{"profiles":'
                yield b" []}"

            return real_responses.StreamingResponse(chunks(), media_type="application/json")

        sent = self.serve(names, "GET", "/api/profiles")
        self.assertEqual(200, self.status(sent))
        self.assertEqual([b'{"profiles":', b" []}", b""], [message["body"] for message in sent[1:]])


if __name__ == "__main__":
    unittest.main()
