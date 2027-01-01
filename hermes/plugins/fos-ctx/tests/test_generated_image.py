"""fos-ctx 가 `image_generate` 의 그림을 Control Plane 에 올리고 모델에게 가는 결과에서 경로를 빼는지 본다.

계약은 fos-assistant `docs/adr/ADR-20261119-generated-image.md` 와 `hermes/plugins/fos-ctx/README.md` 의 「만든 그림을 올린다」 다.
가짜 Control Plane 이 받은 multipart 를 표준 라이브러리의 `email` 로 풀어 조각과 서명을 본다. Hermes 의 실제 결과 모양과 캐시 폴더는
`test_generated_image_contract.py` 가 Hermes 소스에서 본다.
"""

import email
import email.policy
import hashlib
import http.server
import json
import os
import pathlib
import sys
import threading
import time
from concurrent.futures import ThreadPoolExecutor
from unittest.mock import patch

import test_fos_ctx as base


# 그림 올리기의 서명 확인 값이다. 정책 확인 값의 key, 루트, session, 호출 id 와 그림 `image-bytes`, 제목 `수채화 고양이`,
# 지시문 `창가에 앉은 고양이` 다. 서버 쪽 `backend/app/src/test/java/com/bifos/assistant/mcp/GeneratedImageEndpointTest.java` 와 같은 값이어야 한다.
VECTOR_SIG = "d5c850a5926fcf396a1e87367d88573994150da200a6ce78a4270388394d69ee"
# 위 값에 참고한 링크 두 개의 여덟째 줄을 더한 확인 값이다. 서버 쪽 `VECTOR_LINKS_SIG` 와 같아야 한다.
VECTOR_LINKS_SIG = "83a6e8ece6d9e2216497754042c3bd80e85792e7136c95ee91ea4bfa44cefd9d"
LINKS = ["https://shop.example.com/goods/1", "https://img.example.com/p.png"]
# 위 링크 가운데 둘째를 비서가 찾은 주소로 아홉째 줄에 더한 확인 값이다. 서버 쪽 `VECTOR_FOUND_SIG` 와 같아야 한다.
VECTOR_FOUND_SIG = "17c5d8291617836751c5f1a4491fda52a7e186e9138809060ba56fa802e5f9fd"
FOUND = [LINKS[1]]
PNG = b"\x89PNG\r\n\x1a\n" + b"\x01" * 64
PROMPT = "창가에 앉은 고양이를 수채화로, 부드러운 오후 햇살, 배경은 흐리게"


def parse_multipart(content_type, raw):
    """받은 본문을 `{조각 이름: 바이트}` 로 푼다."""
    message = email.message_from_bytes(
        b"Content-Type: " + content_type.encode("ascii") + b"\r\n\r\n" + raw, policy=email.policy.HTTP)
    return {part.get_param("name", header="content-disposition"): part.get_payload(decode=True)
            for part in message.iter_parts()}


class GeneratedImageFixture(base.PluginFixture):
    """가짜 Control Plane 의 판정 경로와 올리기 경로를 띄운다. 검사는 두지 않는다."""

    def setUp(self):
        super().setUp()
        self.uploads = []
        self.guard_answer = (200, b'{"decision": "allow"}')
        self.upload_answer = (200, json.dumps({"title": "수채화 고양이"}).encode("utf-8"))
        test = self

        class Handler(http.server.BaseHTTPRequestHandler):
            def log_message(self, *args):
                pass

            def do_POST(self):
                raw = self.rfile.read(int(self.headers.get("Content-Length") or 0))
                if self.path.endswith("/generated-image"):
                    test.uploads.append({"headers": dict(self.headers),
                                         "parts": parse_multipart(self.headers["Content-Type"], raw)})
                    status, payload = test.upload_answer
                else:
                    status, payload = test.guard_answer
                self.send_response(status)
                self.send_header("Content-Type", "application/json")
                self.send_header("Content-Length", str(len(payload)))
                self.end_headers()
                self.wfile.write(payload)

        self.server = http.server.ThreadingHTTPServer(("127.0.0.1", 0), Handler)
        threading.Thread(target=self.server.serve_forever, daemon=True).start()
        self.saved_env = os.environ.get("FOS_CTX_POLICY_URL")
        os.environ["FOS_CTX_POLICY_URL"] = (
            "http://127.0.0.1:%d/internal/hermes/connector-policy" % self.server.server_address[1])
        self.cache = pathlib.Path(self.tmp.name) / "cache" / "generated" / "images"
        self.cache.mkdir(parents=True)

    def tearDown(self):
        self.server.shutdown()
        self.server.server_close()
        if self.saved_env is None:
            os.environ.pop("FOS_CTX_POLICY_URL", None)
        else:
            os.environ["FOS_CTX_POLICY_URL"] = self.saved_env
        super().tearDown()

    def image(self, name="openai_codex_medium_1.png", body=PNG):
        path = self.cache / name
        path.write_bytes(body)
        return path

    def result(self, path):
        return json.dumps({"success": True, "image": str(path), "modality": "text"})

    def transform(self, result, prompt=PROMPT, call="call_1", session=None, source=None):
        args = {"prompt": prompt}
        if source is not None:
            args["image_url"] = source
        return self.plugin.transform_tool_result(
            tool_name="image_generate", result=result, args=args,
            session_id=base.VECTOR_SESSION if session is None else session, tool_call_id=call)

    def remember_sources(self, links, found=(), previews=()):
        sources = sys.modules[self.plugin.__name__ + ".image_source"]
        folder = sources._copy_dir()
        folder.mkdir(parents=True, exist_ok=True)
        path = sources._write_copy(folder, PNG, "image/png")
        sources._remember(base.VECTOR_SESSION, "call_1", [path], links, found, previews, image=True)
        return path


class TitleLineTest(GeneratedImageFixture):
    """`pre_tool_call` 이 판정을 통과한 그림 만들기의 제목 줄을 떼는지 본다."""

    def call(self, prompt, tool="image_generate"):
        return self.plugin.pre_tool_call(
            tool_name=tool, args={"prompt": prompt, "aspect_ratio": "square"},
            session_id=base.VECTOR_SESSION, tool_call_id="call_1")

    def test_strips_title_line_from_prompt(self):
        """제목 줄은 이미지 서비스로 가지 않는다. 나머지 인자는 건드리지 않는다."""
        self.assertEqual(self.call("제목: 수채화 고양이\n" + PROMPT),
                         {"action": "modify", "args": {"prompt": PROMPT}})
        self.assertEqual(self.call("  제목:   수채화 고양이  \n\n" + PROMPT)["args"], {"prompt": PROMPT})

    def test_prompt_without_title_is_untouched(self):
        """제목 줄이 없거나 제목 줄뿐이면 고치지 않는다."""
        self.assertIsNone(self.call(PROMPT))
        self.assertIsNone(self.call("제목: 수채화 고양이"))
        self.assertIsNone(self.call("제목: 수채화 고양이\n  "))

    def test_blocked_call_is_not_modified(self):
        """판정이 막으면 그 결과를 그대로 돌려준다. 제목 줄을 떼지 않는다."""
        self.guard_answer = (200, json.dumps({"decision": "block", "message": "사람이 없는 실행이다"}).encode("utf-8"))
        self.assertEqual(self.call("제목: 수채화 고양이\n" + PROMPT),
                         {"action": "block", "message": "사람이 없는 실행이다"})

    def test_other_tools_are_untouched(self):
        self.assertIsNone(self.call("제목: 수채화 고양이\n" + PROMPT, tool="web_search"))

    def test_split_title(self):
        self.assertEqual(self.plugin.split_title("제목: 가\n나"), ("가", "나"))
        self.assertEqual(self.plugin.split_title("나"), ("", "나"))
        self.assertEqual(self.plugin.split_title(None), ("", ""))


class PublishTest(GeneratedImageFixture):
    """`transform_tool_result` 가 그림을 올리고 결과를 경로 없는 글로 바꾸는지 본다."""

    def test_uploads_image_and_hides_path(self):
        """성공한 그림은 `meta` 와 `image` 두 조각으로 올라가고, 모델은 경로 없는 결과를 받는다."""
        self.plugin.pre_tool_call(tool_name="image_generate", args={"prompt": "제목: 수채화 고양이\n" + PROMPT},
                                  session_id=base.VECTOR_SESSION, tool_call_id="call_1")
        path = self.image()

        replaced = self.transform(self.result(path))

        answer = json.loads(replaced)
        self.assertEqual(answer["success"], True)
        self.assertEqual(answer["title"], "수채화 고양이")
        self.assertNotIn(str(self.cache), replaced)
        self.assertNotIn("MEDIA:/", replaced)
        self.assertFalse(path.exists(), "올린 뒤 캐시의 원본을 지운다")
        upload = self.uploads[0]
        self.assertEqual(upload["headers"]["Authorization"], "Bearer " + base.FAKE_MCP_CREDENTIAL)
        self.assertEqual(upload["parts"]["image"], PNG)
        meta = json.loads(upload["parts"]["meta"])
        self.assertEqual((meta["v"], meta["root_session_id"], meta["session_id"], meta["tool_call_id"]),
                         (1, base.VECTOR_ROOT, base.VECTOR_SESSION, "call_1"))
        self.assertEqual((meta["title"], meta["prompt"]), ("수채화 고양이", PROMPT))
        self.assertEqual(meta["sig"], self.plugin.sign_generated_image(
            self.plugin.signing_key(base.FAKE_MCP_CREDENTIAL), base.VECTOR_ROOT, base.VECTOR_SESSION, "call_1",
            hashlib.sha256(PNG).hexdigest(), "수채화 고양이", PROMPT))

    def test_title_line_left_in_args_is_used(self):
        """hook 이 고치기 전의 인자를 받아도 제목 줄을 제목으로 쓰고 지시문에서 뗀다."""
        self.transform(self.result(self.image()), prompt="제목: 강아지\n" + PROMPT)
        meta = json.loads(self.uploads[0]["parts"]["meta"])
        self.assertEqual((meta["title"], meta["prompt"]), ("강아지", PROMPT))

    def test_long_title_and_prompt_are_cut(self):
        """Control Plane 의 길이 상한을 넘는 제목과 지시문은 잘라 보낸다. 넘겨 보내면 그림까지 거절된다."""
        self.transform(self.result(self.image()), prompt="제목: " + "가" * 600 + "\n" + "나" * 40000)
        meta = json.loads(self.uploads[0]["parts"]["meta"])
        self.assertEqual((len(meta["title"]), len(meta["prompt"])), (200, 30000))

    def test_failed_or_remote_result_is_untouched(self):
        """실패한 결과와 원격 주소, 캐시 폴더 밖 경로는 건드리지 않고 올리지 않는다."""
        outside = pathlib.Path(self.tmp.name) / "state.db"
        for result in (json.dumps({"success": False, "image": None, "error": "rate limit"}),
                       json.dumps({"success": True, "image": "https://example.com/a.png"}),
                       self.result(outside), self.result(self.cache / "missing.png"), "not json"):
            self.assertIsNone(self.transform(result))
        self.assertEqual(self.uploads, [])
        self.assertTrue(outside.exists(), "캐시 폴더 밖 파일은 지우지 않는다")

    def test_symlink_out_of_cache_is_untouched(self):
        """캐시 폴더 안의 링크가 밖을 가리키면 읽지 않는다."""
        link = self.cache / "link.png"
        link.symlink_to(pathlib.Path(self.tmp.name) / "state.db")
        self.assertIsNone(self.transform(self.result(link)))
        self.assertEqual(self.uploads, [])

    def test_retry_upload(self):
        """시간 초과와 서버 오류는 서명과 그림을 그대로 한 번 더 보내고 성공한 뒤에만 지운다."""
        for first in (TimeoutError("secret"), (503, None)):
            path = self.image()
            with patch(self.plugin.__name__ + ".generated_image._post", side_effect=[first, (200, {})]) as post:
                self.assertTrue(json.loads(self.transform(self.result(path)))["saved"])
                self.assertEqual(post.call_count, 2)
                self.assertEqual(*post.call_args_list)
                self.assertFalse(path.exists())

    def test_lost_upload_response(self):
        """서버가 저장한 뒤 첫 응답만 잃어도 같은 호출과 그림을 보내 저장 결과가 하나다."""
        module = sys.modules[self.plugin.__name__ + ".generated_image"]
        send = module._post

        def lose_first_response(*args):
            response = send(*args)
            if len(self.uploads) == 1:
                raise TimeoutError("응답 유실")
            return response

        path = self.image()
        with patch.object(module, "_post", side_effect=lose_first_response):
            result = json.loads(self.transform(self.result(path)))
        self.assertTrue(result["saved"])
        self.assertEqual(len(self.uploads), 2)
        # 서버의 repeatedUploadIsOneRow 검사가 같은 요청을 한 행으로 저장하는지 확인한다.
        self.assertEqual(self.uploads[0]["parts"], self.uploads[1]["parts"])
        self.assertFalse(path.exists())

    def test_upload_failure_becomes_pathless_error(self):
        """올리기가 실패하면 경로 없는 오류 글로 바꾼다. 그림 파일은 남긴다."""
        path = self.image()
        for status in (403, 400, 404, 500):
            self.uploads.clear()
            self.upload_answer = (status, b'{"code": "X"}')
            replaced = self.transform(self.result(path))
            self.assertEqual(json.loads(replaced)["success"], False)
            self.assertEqual(len(self.uploads), 2 if status == 500 else 1)
            self.assertEqual(json.loads(replaced)["remaining_attempts"], 0)
            self.assertNotIn(str(self.cache), replaced)
        self.assertTrue(path.exists())

    def test_missing_call_id_or_token_becomes_error(self):
        """호출 번호나 토큰이 없으면 올리지 않고 오류 글로 바꾼다."""
        path = self.image()
        self.assertEqual(json.loads(self.transform(self.result(path), call=""))["success"], False)
        self.token = None
        self.assertEqual(json.loads(self.transform(self.result(path)))["success"], False)
        self.assertEqual(self.uploads, [])

    def test_unexpected_error_becomes_pathless_error(self):
        """hook 안의 예외는 경로가 든 원래 결과로 넘어가지 않고 오류 글이 된다."""
        self.secret_error = RuntimeError("boom")
        replaced = self.transform(self.result(self.image()))
        self.assertEqual(json.loads(replaced)["success"], False)

    def test_too_large_image_is_not_sent(self):
        self.plugin.generated_image.MAX_BYTES = 8
        self.addCleanup(setattr, self.plugin.generated_image, "MAX_BYTES", 20 * 1024 * 1024)
        self.assertEqual(json.loads(self.transform(self.result(self.image())))["success"], False)
        self.assertEqual(self.uploads, [])

    def test_signature_vector(self):
        """서명 확인 값이다. 서버 쪽 `GeneratedImageEndpointTest` 의 값과 같아야 한다."""
        self.assertEqual(
            self.plugin.sign_generated_image(
                base.POLICY_VECTOR_KEY, base.POLICY_VECTOR_ROOT, base.POLICY_VECTOR_SESSION, base.POLICY_VECTOR_CALL,
                hashlib.sha256(b"image-bytes").hexdigest(), "수채화 고양이", "창가에 앉은 고양이"),
            VECTOR_SIG)
        self.assertEqual(
            self.plugin.sign_generated_image(
                base.POLICY_VECTOR_KEY, base.POLICY_VECTOR_ROOT, base.POLICY_VECTOR_SESSION, base.POLICY_VECTOR_CALL,
                hashlib.sha256(b"image-bytes").hexdigest(), "수채화 고양이", "창가에 앉은 고양이", LINKS),
            VECTOR_LINKS_SIG)
        self.assertEqual(
            self.plugin.sign_generated_image(
                base.POLICY_VECTOR_KEY, base.POLICY_VECTOR_ROOT, base.POLICY_VECTOR_SESSION, base.POLICY_VECTOR_CALL,
                hashlib.sha256(b"image-bytes").hexdigest(), "수채화 고양이", "창가에 앉은 고양이", LINKS, FOUND),
            VECTOR_FOUND_SIG)

    def test_remembered_links_are_uploaded_with_eighth_signature_line(self):
        """링크를 받아 둔 호출의 결과 hook 은 사본을 지우기 전에 링크를 읽어 `source_links` 와 여덟째 서명 줄로 올린다."""
        sources = sys.modules[self.plugin.__name__ + ".image_source"]
        source = self.remember_sources(LINKS)

        result = json.loads(self.transform(self.result(self.image()), prompt="제목: 양말 신은 아이\n" + PROMPT, source=source))

        meta = json.loads(self.uploads[0]["parts"]["meta"])
        self.assertEqual(meta["source_links"], LINKS)
        self.assertEqual(result["source_sites"], ["shop.example.com", "img.example.com"])
        self.assertNotIn("source_links", result)
        self.assertIn("정확한 링크는 그림 지시문 보기의 참고한 링크로 안내한다", result["message"])
        self.assertEqual(meta["sig"], self.plugin.sign_generated_image(
            self.plugin.signing_key(base.FAKE_MCP_CREDENTIAL), base.VECTOR_ROOT, base.VECTOR_SESSION, "call_1",
            hashlib.sha256(PNG).hexdigest(), "양말 신은 아이", PROMPT, LINKS))
        self.assertEqual(sources.links_for(base.VECTOR_SESSION, "call_1"), [], "올린 뒤에는 잊는다")

    def test_source_sites_do_not_echo_url_credentials_or_path_query_fragment(self):
        links = [
            "https://synthetic-user:synthetic-password@example.com/private-path?sig=test-query#test-fragment",
            "https://example.com/another",
        ]
        source = self.remember_sources(links)
        result = json.loads(self.transform(self.result(self.image()), source=source))
        meta = json.loads(self.uploads[0]["parts"]["meta"])
        self.assertEqual(meta["source_links"], links)
        self.assertEqual(result["source_sites"], ["example.com"])
        self.assertNotIn("source_links", result)
        for value in ("synthetic-user", "synthetic-password", "private-path", "test-query", "test-fragment"):
            self.assertNotIn(value, json.dumps(result))

    def test_overlapping_same_key_result_keeps_newer_source_receipt(self):
        """앞 그림 결과가 늦게 오면 같은 키로 받은 뒤 그림의 링크와 사본을 가져가지 않는다."""
        sources = sys.modules[self.plugin.__name__ + ".image_source"]
        first_link, second_link = LINKS

        def fetched(_url, _token, _ctx, source, _deadline):
            link = source.removeprefix("link:")
            return PNG, "image/png", None, link, link == second_link, "json-ld" if link == second_link else None

        with patch.object(sources, "_fetch", side_effect=fetched):
            def prepare(link):
                args = {"prompt": PROMPT, "image_url": "link:" + link}
                decision = self.plugin.pre_tool_call(tool_name="image_generate", args=args,
                        session_id=base.VECTOR_SESSION, tool_call_id="call_1")
                self.assertEqual(decision["action"], "modify")
                return {**args, **decision["args"]}

            first, second = prepare(first_link), prepare(second_link)
        second_copy = pathlib.Path(second["image_url"])
        self.assertNotEqual(first["image_url"], second["image_url"])
        late = json.loads(self.plugin.transform_tool_result(tool_name="image_generate", args=first,
                  result=self.result(self.image("late.png")), session_id=base.VECTOR_SESSION, tool_call_id="call_1"))
        first_meta = json.loads(self.uploads[0]["parts"]["meta"])
        self.assertEqual(first_meta["source_links"], [first_link])
        self.assertNotIn("found_links", first_meta)
        self.assertEqual(late["source_sites"], ["shop.example.com"])
        self.assertTrue(second_copy.exists())
        latest = json.loads(self.plugin.transform_tool_result(tool_name="image_generate", args=second,
                    result=self.result(self.image("latest.png")), session_id=base.VECTOR_SESSION, tool_call_id="call_1"))
        meta = json.loads(self.uploads[1]["parts"]["meta"])
        self.assertEqual(meta["source_links"], [second_link])
        self.assertEqual(meta["found_links"], [second_link])
        self.assertEqual(latest["source_sites"], ["img.example.com"])
        self.assertIn("상품 정보의 사진", latest["message"])
        self.assertFalse(second_copy.exists())

    def test_overlapping_prepare_completions_do_not_mix_source_metadata(self):
        sources = sys.modules[self.plugin.__name__ + ".image_source"]
        entered, resume = threading.Event(), threading.Event()

        def fetch(_url, _token, _ctx, source, _deadline):
            link = source.removeprefix("link:")
            if link == LINKS[0]:
                entered.set()
                self.assertTrue(resume.wait(timeout=5))
            return PNG, "image/png", None, link, link == LINKS[1], "json-ld" if link == LINKS[1] else None

        def prepare(link):
            args = {"prompt": PROMPT, "image_url": "link:" + link}
            decision = self.plugin.pre_tool_call(tool_name="image_generate", args=args,
                        session_id=base.VECTOR_SESSION, tool_call_id="call_1")
            self.assertEqual(decision["action"], "modify")
            return {**args, **decision["args"]}

        with patch.object(sources, "_fetch", side_effect=fetch), ThreadPoolExecutor(1) as pool:
            future = pool.submit(prepare, LINKS[0])
            try:
                self.assertTrue(entered.wait(timeout=5))
                second = prepare(LINKS[1])
            finally:
                resume.set()
            first = future.result(timeout=5)
        for args, name in ((second, "second.png"), (first, "first.png")):
            self.plugin.transform_tool_result(tool_name="image_generate", args=args,
                        result=self.result(self.image(name)), session_id=base.VECTOR_SESSION, tool_call_id="call_1")
        metas = [json.loads(upload["parts"]["meta"]) for upload in self.uploads]
        self.assertEqual(metas[0]["source_links"], [LINKS[1]])
        self.assertEqual(metas[0]["found_links"], [LINKS[1]])
        self.assertEqual(metas[1]["source_links"], [LINKS[0]])
        self.assertNotIn("found_links", metas[1])

    def test_older_failed_prepare_does_not_release_newer_receipt(self):
        sources = sys.modules[self.plugin.__name__ + ".image_source"]
        entered, resume = threading.Event(), threading.Event()

        def fetch(_url, _token, _ctx, source, _deadline):
            if source == "attachment:11":
                return PNG, "image/png", None, None, False, None
            link = source.removeprefix("link:")
            if link == LINKS[0]:
                entered.set()
                self.assertTrue(resume.wait(timeout=5))
                raise RuntimeError("synthetic old fetch failure")
            return PNG, "image/png", None, link, True, "json-ld"

        def prepare(link):
            args = {"prompt": PROMPT, "image_url": "link:" + link}
            if link == LINKS[0]:
                args.update(image_url="attachment:11", reference_image_urls=["link:" + link])
            decision = self.plugin.pre_tool_call(tool_name="image_generate", args=args,
                        session_id=base.VECTOR_SESSION, tool_call_id="call_1")
            return args, decision

        with patch.object(sources, "_fetch", side_effect=fetch), ThreadPoolExecutor(1) as pool:
            old = pool.submit(prepare, LINKS[0])
            try:
                self.assertTrue(entered.wait(timeout=5))
                old_copies = list(sources._copy_dir().iterdir())
                self.assertEqual(len(old_copies), 1)
                args, decision = prepare(LINKS[1])
                self.assertEqual(decision["action"], "modify")
                args.update(decision["args"])
                self.assertTrue(pathlib.Path(args["image_url"]).exists())
            finally:
                resume.set()
            self.assertEqual(old.result(timeout=5)[1]["action"], "block")
        self.assertFalse(old_copies[0].exists())
        self.assertTrue(pathlib.Path(args["image_url"]).exists())
        self.assertEqual(sources.links_for(base.VECTOR_SESSION, "call_1"), [LINKS[1]])
        result = json.loads(self.plugin.transform_tool_result(tool_name="image_generate", args=args,
                     result=self.result(self.image()), session_id=base.VECTOR_SESSION, tool_call_id="call_1"))
        meta = json.loads(self.uploads[0]["parts"]["meta"])
        self.assertEqual(meta["source_links"], [LINKS[1]])
        self.assertEqual(meta["found_links"], [LINKS[1]])
        self.assertIn("상품 정보의 사진", result["message"])
        self.assertFalse(pathlib.Path(args["image_url"]).exists())

    def test_older_blocked_guard_does_not_release_newer_receipt(self):
        hooks = sys.modules[self.plugin.__name__ + ".hooks"]
        sources = sys.modules[self.plugin.__name__ + ".image_source"]
        guard = hooks._pre_tool_call
        entered, resume = threading.Event(), threading.Event()

        def delayed_guard(tool_name, args, session_id, tool_call_id, task_id):
            if args.get("image_url") == "link:" + LINKS[0]:
                entered.set()
                self.assertTrue(resume.wait(timeout=5))
                return {"action": "block", "message": "synthetic old guard"}
            return guard(tool_name, args, session_id, tool_call_id, task_id)

        def prepare(link):
            args = {"prompt": PROMPT, "image_url": "link:" + link}
            decision = self.plugin.pre_tool_call(tool_name="image_generate", args=args,
                        session_id=base.VECTOR_SESSION, tool_call_id="call_1")
            return args, decision

        with patch.object(hooks, "_pre_tool_call", side_effect=delayed_guard), \
             patch.object(sources, "_fetch", return_value=(PNG, "image/png", None, LINKS[1], True, "json-ld")), \
             ThreadPoolExecutor(1) as pool:
            old = pool.submit(prepare, LINKS[0])
            try:
                self.assertTrue(entered.wait(timeout=5))
                args, result = prepare(LINKS[1])
                args.update(result["args"])
            finally:
                resume.set()
            self.assertEqual(old.result(timeout=5)[1]["action"], "block")
        self.assertTrue(pathlib.Path(args["image_url"]).exists())
        self.plugin.transform_tool_result(tool_name="image_generate", args=args, result=self.result(self.image()),
                                         session_id=base.VECTOR_SESSION, tool_call_id="call_1")
        self.assertEqual(json.loads(self.uploads[0]["parts"]["meta"])["source_links"], [LINKS[1]])
        self.assertFalse(pathlib.Path(args["image_url"]).exists())

    def test_old_or_missing_args_error_does_not_consume_new_receipt(self):
        sources = sys.modules[self.plugin.__name__ + ".image_source"]
        with patch.object(sources, "_fetch", side_effect=lambda _u, _t, _c, source, _d:
                          (PNG, "image/png", None, source.removeprefix("link:"), True, "json-ld")):
            def prepare(link):
                args = {"prompt": PROMPT, "image_url": "link:" + link}
                result = self.plugin.pre_tool_call(tool_name="image_generate", args=args,
                         session_id=base.VECTOR_SESSION, tool_call_id="call_1")
                return {**args, **result["args"]}
            first, second = prepare(LINKS[0]), prepare(LINKS[1])
        path = pathlib.Path(second["image_url"])
        error = json.dumps({"success": False, "error": "rate limit"})
        for args in (first, None, {"prompt": PROMPT}):
            self.assertIsNone(self.plugin.transform_tool_result(tool_name="image_generate", args=args,
                      result=error, session_id=base.VECTOR_SESSION, tool_call_id="call_1"))
            self.assertTrue(path.exists())
            self.assertEqual(sources.links_for(base.VECTOR_SESSION, "call_1"), [LINKS[1]])
        self.assertIsNone(self.plugin.transform_tool_result(tool_name="image_generate", args=second,
                  result=error, session_id=base.VECTOR_SESSION, tool_call_id="call_1"))
        self.assertFalse(path.exists())
        self.assertEqual(sources.links_for(base.VECTOR_SESSION, "call_1"), [])
        self.assertEqual(self.uploads, [])

    def test_simultaneous_result_callbacks_consume_receipt_once(self):
        sources = sys.modules[self.plugin.__name__ + ".image_source"]
        args = {"prompt": PROMPT, "image_url": "link:" + LINKS[1]}
        with patch.object(sources, "_fetch", return_value=(PNG, "image/png", None, LINKS[1], True, "json-ld")):
            decision = self.plugin.pre_tool_call(tool_name="image_generate", args=args,
                         session_id=base.VECTOR_SESSION, tool_call_id="call_1")
        args.update(decision["args"])
        barrier = threading.Barrier(2)
        paths = [self.image("first.png"), self.image("second.png")]

        def finished(path):
            barrier.wait(timeout=5)
            return json.loads(self.plugin.transform_tool_result(tool_name="image_generate", args=args,
                     result=self.result(path), session_id=base.VECTOR_SESSION, tool_call_id="call_1"))

        with ThreadPoolExecutor(2) as pool:
            results = list(pool.map(finished, paths))
        self.assertTrue(all(result["success"] for result in results))
        metas = [json.loads(upload["parts"]["meta"]) for upload in self.uploads]
        self.assertEqual(sum(meta.get("source_links") == [LINKS[1]] for meta in metas), 1)
        self.assertEqual(sum(meta.get("found_links") == [LINKS[1]] for meta in metas), 1)
        self.assertEqual(sum("상품 정보의 사진" in result["message"] for result in results), 1)
        self.assertFalse(pathlib.Path(args["image_url"]).exists())

    def test_evicted_receipt_keeps_own_copy_until_existing_sweep(self):
        sources = sys.modules[self.plugin.__name__ + ".image_source"]
        with patch.object(sources, "MAX_CALLS", 1), patch.object(sources, "_fetch", side_effect=lambda _u, _t, _c, source, _d:
                          (PNG, "image/png", None, source.removeprefix("link:"), False, None)):
            def prepare(link):
                args = {"prompt": PROMPT, "image_url": "link:" + link}
                decision = self.plugin.pre_tool_call(tool_name="image_generate", args=args,
                             session_id=base.VECTOR_SESSION, tool_call_id="call_1")
                return {**args, **decision["args"]}
            first, second = prepare(LINKS[0]), prepare(LINKS[1])
        prior = pathlib.Path(first["image_url"])
        self.assertTrue(prior.exists(), "상한에서 영수증을 잊더라도 진행 중인 사본은 지우지 않는다")
        self.plugin.transform_tool_result(tool_name="image_generate", args=first, result=self.result(self.image("old.png")),
                                          session_id=base.VECTOR_SESSION, tool_call_id="call_1")
        self.assertNotIn("source_links", json.loads(self.uploads[0]["parts"]["meta"]))
        self.assertTrue(pathlib.Path(second["image_url"]).exists())
        expired = time.time() - sources.STALE_SECONDS - 1
        os.utime(prior, (expired, expired))
        sources._sweep(sources._copy_dir())
        self.assertFalse(prior.exists())
        self.plugin.transform_tool_result(tool_name="image_generate", args=second, result=self.result(self.image("new.png")),
                                          session_id=base.VECTOR_SESSION, tool_call_id="call_1")
        self.assertEqual(json.loads(self.uploads[1]["parts"]["meta"])["source_links"], [LINKS[1]])
        self.assertFalse(pathlib.Path(second["image_url"]).exists())

    def test_receipt_without_live_copy_identity_is_not_provenance(self):
        sources = sys.modules[self.plugin.__name__ + ".image_source"]
        sources._remember(base.VECTOR_SESSION, "call_1", [], LINKS, FOUND, ["json-ld"])
        result = json.loads(self.transform(self.result(self.image())))
        self.assertNotIn("source_sites", result)
        self.assertNotIn("source_links", json.loads(self.uploads[0]["parts"]["meta"]))

    def test_reused_call_without_reference_has_no_stale_provenance(self):
        sources = sys.modules[self.plugin.__name__ + ".image_source"]
        sources._remember(base.VECTOR_SESSION, "call_1", [], LINKS, FOUND, ["json-ld"])
        sources._remember(base.VECTOR_SESSION, "other-call", [], LINKS)
        sources._remember("other-session", "call_1", [], LINKS)
        self.plugin.pre_tool_call(tool_name="image_generate", args={"prompt": PROMPT},
                                  session_id=base.VECTOR_SESSION, tool_call_id="call_1")
        result = json.loads(self.transform(self.result(self.image())))
        self.assertNotIn("source_sites", result)
        self.assertNotIn("source_links", json.loads(self.uploads[0]["parts"]["meta"]))
        self.assertEqual(sources.links_for(base.VECTOR_SESSION, "other-call"), LINKS)
        self.assertEqual(sources.links_for("other-session", "call_1"), LINKS)

    def test_reused_call_blocked_by_guard_discards_receipt(self):
        sources = sys.modules[self.plugin.__name__ + ".image_source"]
        sources._remember(base.VECTOR_SESSION, "call_1", [], LINKS, FOUND, ["json-ld"])
        self.guard_answer = (200, b'{"decision": "block", "message": "blocked"}')
        self.assertEqual(self.plugin.pre_tool_call(tool_name="image_generate", args={"prompt": PROMPT},
                        session_id=base.VECTOR_SESSION, tool_call_id="call_1")["action"], "block")
        self.assertEqual(sources.links_for(base.VECTOR_SESSION, "call_1"), [])
        self.assertEqual(sources.found_links_for(base.VECTOR_SESSION, "call_1"), [])
        self.assertEqual(sources.preview_note_for(base.VECTOR_SESSION, "call_1"), "")

    def test_found_links_are_uploaded_with_ninth_signature_line(self):
        """찾은 주소로 받은 링크는 `found_links` 와 아홉째 서명 줄로 함께 올린다(스펙 agent-found-image REQ5)."""
        sources = sys.modules[self.plugin.__name__ + ".image_source"]
        source = self.remember_sources(LINKS, FOUND)

        self.transform(self.result(self.image()), prompt="제목: 양말 신은 아이\n" + PROMPT, source=source)

        meta = json.loads(self.uploads[0]["parts"]["meta"])
        self.assertEqual((meta["source_links"], meta["found_links"]), (LINKS, FOUND))
        self.assertEqual(meta["sig"], self.plugin.sign_generated_image(
            self.plugin.signing_key(base.FAKE_MCP_CREDENTIAL), base.VECTOR_ROOT, base.VECTOR_SESSION, "call_1",
            hashlib.sha256(PNG).hexdigest(), "양말 신은 아이", PROMPT, LINKS, FOUND))
        self.assertEqual(sources.found_links_for(base.VECTOR_SESSION, "call_1"), [], "올린 뒤에는 잊는다")

    def test_links_without_found_have_no_found_links(self):
        """사용자가 보낸 링크만 쓴 그림은 `found_links` 없이 여덟 줄 서명이다. 옛 Control Plane 과 같은 모양이다."""
        source = self.remember_sources(LINKS)

        self.transform(self.result(self.image()), prompt="제목: 양말 신은 아이\n" + PROMPT, source=source)

        self.assertNotIn("found_links", json.loads(self.uploads[0]["parts"]["meta"]))

    def test_other_candidate_adds_one_line_to_the_result(self):
        """대표 사진이 아닌 후보를 쓴 그림은 결과 글 끝에 한 줄이 붙는다. 결과는 여전히 JSON 이다(스펙 tool-fallback REQ5)."""
        saved = sys.modules[self.plugin.__name__ + ".generated_image"].SAVED_MESSAGE
        source = self.remember_sources(LINKS, (), ["json-ld"])

        noted = json.loads(self.transform(self.result(self.image()), source=source))
        plain = json.loads(self.transform(self.result(self.image()), call="call_2"))

        self.assertEqual(noted["message"],
                         saved + " 페이지의 대표 사진을 쓰지 못해 다른 사진(상품 정보의 사진)을 썼다. 답에 한 줄 알린다."
                         " 실제 참고 사진의 사이트는 source_sites 를 알리고 정확한 링크는 그림 지시문 보기의 참고한 링크로 안내한다. 주소를 답에 옮기거나 만들어 쓰지 않는다.")
        self.assertEqual(plain["message"], saved)

    def test_upload_without_links_has_no_source_links(self):
        """링크가 없는 그림은 `source_links` 없이 지금 일곱 줄 서명으로 올린다."""
        result = json.loads(self.transform(self.result(self.image()), prompt="제목: 수채화 고양이\n" + PROMPT))
        self.assertNotIn("source_links", json.loads(self.uploads[0]["parts"]["meta"]))
        self.assertNotIn("source_links", result)
        self.assertNotIn("source_sites", result)
