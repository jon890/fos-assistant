"""fos-ctx 가 그림을 고칠 바탕 사진을 Control Plane 에서 받아 `image_generate` 의 인자를 바꾸는지 본다.

계약은 fos-assistant `docs/adr/ADR-20261120-image-source.md` 와 `hermes/plugins/fos-ctx/README.md` 의 「그림을 고칠 사진을 받는다」 다.
가짜 Control Plane 은 받은 가리킴마다 정해 둔 답을 준다. Hermes 가 두 인자를 받는 모양과 media cache 의 호스트 읽기는
`test_generated_image_contract.py` 가 Hermes 소스에서 본다.
"""

import http.server
import json
import os
import pathlib
import threading
import time
import unittest
import unittest.mock
import sys

import test_fos_ctx as base


PROMPT = "제목: 새 신발\n1번째 사진(첫 입력)의 신발만 3번째 사진(셋째 입력)의 운동화로 바꾼다. 사람과 배경은 그대로 둔다."
PHOTOS = {
    "attachment:11": ("image/jpeg", b"\xff\xd8\xff" + b"\x01" * 40),
    "attachment:12": ("image/png", b"\x89PNG\r\n\x1a\n" + b"\x02" * 40),
    "attachment:13": ("image/jpeg", b"\xff\xd8\xff" + b"\x03" * 40),
    "generated:수채화 고양이": ("image/png", b"\x89PNG\r\n\x1a\n" + b"\x04" * 40),
    "generated:공원의 가족": ("image/png", b"\x89PNG\r\n\x1a\n" + b"\x07" * 40),
    "link:shop.example.com/goods/1": ("image/png", b"\x89PNG\r\n\x1a\n" + b"\x05" * 40),
    "link:https://img.example.com/p.jpg": ("image/jpeg", b"\xff\xd8\xff" + b"\x06" * 40),
}
# 링크 가리킴마다 Control Plane 이 `X-Image-Source-Link` 로 돌려주는 받은 주소다.
LINKS = {
    "link:shop.example.com/goods/1": "https://shop.example.com/goods/1",
    "link:https://img.example.com/p.jpg": "https://img.example.com/p.jpg",
}


class ImageSourceFixture(base.PluginFixture):
    """가짜 Control Plane 의 판정 경로와 받기 경로를 띄운다. 검사는 두지 않는다."""

    def setUp(self):
        super().setUp()
        self.requests = []
        self.answers = {}
        self.links = dict(LINKS)
        # Control Plane 이 `X-Image-Source-Found: 1` 을 붙이는 가리킴이다. 비서가 찾은 주소로 받은 링크다.
        self.found = set()
        # 링크가 웹 페이지면 Control Plane 이 `X-Image-Source-Preview` 로 돌려주는 후보 이름이다.
        self.previews = {}
        self.guard_answer = b'{"decision": "allow"}'
        test = self

        class Handler(http.server.BaseHTTPRequestHandler):
            def log_message(self, *args):
                pass

            def reply(self, status, content_type, payload, link=None, found=False, preview=None):
                self.send_response(status)
                self.send_header("Content-Type", content_type)
                if link:
                    self.send_header("X-Image-Source-Link", link)
                if found:
                    self.send_header("X-Image-Source-Found", "1")
                if preview:
                    self.send_header("X-Image-Source-Preview", preview)
                self.send_header("Content-Length", str(len(payload)))
                self.end_headers()
                self.wfile.write(payload)

            def do_POST(self):
                raw = self.rfile.read(int(self.headers.get("Content-Length") or 0))
                if not self.path.endswith("/image-source"):
                    self.reply(200, "application/json", test.guard_answer)
                    return
                body = json.loads(raw)
                test.requests.append({"headers": dict(self.headers), "body": body})
                source = body["source"]
                if source in test.answers:
                    status, code = test.answers[source]
                    self.reply(status, "application/json", json.dumps({"code": code}).encode("utf-8"))
                    return
                content_type, payload = PHOTOS[source]
                self.reply(200, content_type, payload, test.links.get(source), source in test.found,
                           test.previews.get(source))

        self.server = http.server.ThreadingHTTPServer(("127.0.0.1", 0), Handler)
        threading.Thread(target=self.server.serve_forever, daemon=True).start()
        self.saved_env = os.environ.get("FOS_CTX_POLICY_URL")
        os.environ["FOS_CTX_POLICY_URL"] = (
            "http://127.0.0.1:%d/internal/hermes/connector-policy" % self.server.server_address[1])
        self.copies = pathlib.Path(self.tmp.name) / "cache" / "fos-image-sources"

    def tearDown(self):
        self.server.shutdown()
        self.server.server_close()
        if self.saved_env is None:
            os.environ.pop("FOS_CTX_POLICY_URL", None)
        else:
            os.environ["FOS_CTX_POLICY_URL"] = self.saved_env
        super().tearDown()

    def call(self, image_url=None, refs=None, call="call_1", session=None):
        args = {"prompt": PROMPT, "aspect_ratio": "square"}
        if image_url is not None:
            args["image_url"] = image_url
        if refs is not None:
            args["reference_image_urls"] = refs
        return self.plugin.pre_tool_call(
            tool_name="image_generate", args=args,
            session_id=base.VECTOR_SESSION if session is None else session, tool_call_id=call)

    def preview_note(self, call="call_1"):
        return sys.modules[self.plugin.__name__ + ".image_source"].preview_note_for(base.VECTOR_SESSION, call)

    def copied(self):
        return sorted(self.copies.iterdir()) if self.copies.exists() else []

    def remembered_links(self, call="call_1"):
        return sys.modules[self.plugin.__name__ + ".image_source"].links_for(base.VECTOR_SESSION, call)

    def remembered_found(self, call="call_1"):
        return sys.modules[self.plugin.__name__ + ".image_source"].found_links_for(base.VECTOR_SESSION, call)


class FetchTest(ImageSourceFixture):
    """가리킴을 받아 사본 경로로 바꾸는지 본다(스펙 generated-image REQ15)."""

    def test_three_photos_become_copies_in_media_cache(self):
        """바탕 한 장과 참고 두 장을 받아 그 순서대로 사본 경로를 넣는다. 사본의 바이트는 원본과 같다."""
        decision = self.call("attachment:11", ["attachment:12", "attachment:13"])

        self.assertEqual(decision["action"], "modify")
        args = decision["args"]
        self.assertEqual(args["prompt"], PROMPT.split("\n", 1)[1], "제목 줄도 함께 뗀다")
        paths = [args["image_url"], *args["reference_image_urls"]]
        for path, source in zip(paths, ["attachment:11", "attachment:12", "attachment:13"]):
            copy = pathlib.Path(path)
            self.assertEqual(copy.parent, self.copies)
            self.assertEqual(copy.read_bytes(), PHOTOS[source][1])
        self.assertEqual([pathlib.Path(path).suffix for path in paths], [".jpg", ".png", ".jpg"])
        sent = [request["body"] for request in self.requests]
        self.assertEqual([body["source"] for body in sent], ["attachment:11", "attachment:12", "attachment:13"])
        ctx = sent[0]["_fos_ctx"]
        self.assertEqual((ctx["v"], ctx["root_session_id"], ctx["session_id"], ctx["tool_call_id"]),
                         (1, base.VECTOR_ROOT, base.VECTOR_SESSION, "call_1"))
        self.assertEqual(ctx["sig"], self.plugin.sign(
            self.plugin.signing_key(base.FAKE_MCP_CREDENTIAL), "image_generate", base.VECTOR_ROOT,
            base.VECTOR_SESSION, "call_1"))
        self.assertEqual(self.requests[0]["headers"]["Authorization"], "Bearer " + base.FAKE_MCP_CREDENTIAL)

    def test_generated_image_and_single_reference_string(self):
        """만든 그림도 같은 길로 받는다. 참고가 글 하나여도 목록으로 바꾼다. 같은 가리킴은 한 번만 받는다."""
        args = self.call("generated:수채화 고양이", "generated:수채화 고양이")["args"]

        self.assertEqual(args["reference_image_urls"], [args["image_url"]])
        self.assertEqual(pathlib.Path(args["image_url"]).read_bytes(), PHOTOS["generated:수채화 고양이"][1])
        self.assertEqual(len(self.requests), 1)

    def test_result_hook_removes_copies(self):
        """결과 hook 이 그 호출의 사본을 지운다. 그림을 올리지 못한 결과여도 지운다."""
        args = self.call("attachment:11", ["attachment:12"])["args"]
        self.plugin.transform_tool_result(
            tool_name="image_generate", result=json.dumps({"success": False, "error": "rate limit"}),
            args=args, session_id=base.VECTOR_SESSION, tool_call_id="call_1")

        self.assertEqual(self.copied(), [])

    def test_stale_copies_are_swept(self):
        """결과 hook 이 돌지 못해 남은 1시간 넘은 사본은 다음 받기가 지운다."""
        self.copies.mkdir(parents=True)
        stale = self.copies / "old.png"
        stale.write_bytes(b"old")
        old = time.time() - 3700
        os.utime(stale, (old, old))

        self.call("attachment:11")

        self.assertFalse(stale.exists())

    def test_call_without_sources_is_untouched(self):
        """가리킴이 없는 그림 만들기는 Control Plane 에 묻지 않고 제목 줄만 뗀다."""
        self.assertEqual(self.call()["args"], {"prompt": PROMPT.split("\n", 1)[1]})
        self.assertEqual(self.call(image_url="", refs=[])["args"], {"prompt": PROMPT.split("\n", 1)[1]})
        self.assertEqual(self.requests, [])


class VisionTest(ImageSourceFixture):
    def vision(self, source, call="call_1"):
        return self.plugin.pre_tool_call(
            tool_name="vision_analyze", args={"image_url": source, "question": "무엇이 보이나요?"},
            session_id=base.VECTOR_SESSION, tool_call_id=call)

    def result(self, result, call="call_1"):
        return self.plugin.transform_tool_result(tool_name="vision_analyze", result=result,
                                                 session_id=base.VECTOR_SESSION, tool_call_id=call)

    def test_generated_and_attachment_sources_resolve_and_release(self):
        """만든 그림과 첨부를 검수할 때도 서명한 맥락으로 원본을 받아 분석이 끝나면 그 호출의 사본만 지운다."""
        first = self.vision("generated:수채화 고양이")
        second = self.vision(" attachment:11 ", call="call_2")
        for decision, source, call in ((first, "generated:수채화 고양이", "call_1"),
                                       (second, "attachment:11", "call_2")):
            self.assertEqual(decision["action"], "modify")
            self.assertEqual(set(decision["args"]), {"image_url"})
            copy = pathlib.Path(decision["args"]["image_url"])
            self.assertEqual(copy.parent, self.copies)
            self.assertEqual(copy.read_bytes(), PHOTOS[source][1])
            body = next(request["body"] for request in self.requests if request["body"]["source"] == source)
            self.assertEqual(body["_fos_ctx"]["sig"], self.plugin.sign(
                self.plugin.signing_key(base.FAKE_MCP_CREDENTIAL), "image_generate", base.VECTOR_ROOT,
                base.VECTOR_SESSION, call))
        self.assertIsNone(self.result(json.dumps({"success": True, "analysis": "고양이"})))
        self.assertEqual(self.copied(), [pathlib.Path(second["args"]["image_url"])])
        self.assertIsNone(self.result(json.dumps({"success": False, "error": "분석 실패"}), call="call_2"))
        self.assertEqual(self.copied(), [])

    def test_same_source_path_is_stable_and_shared_until_last_result(self):
        """같은 session 과 사진은 같은 사본 경로를 쓰고 병렬 분석 중에는 마지막 호출이 끝날 때까지 사본을 지우지 않는다."""
        first = self.vision("generated:수채화 고양이")["args"]["image_url"]
        second = self.vision("generated:수채화 고양이", call="call_2")["args"]["image_url"]
        self.assertEqual(first, second)
        self.assertEqual(len(self.requests), 2, "권한 확인은 호출마다 한다")
        self.result(json.dumps({"success": True}))
        self.assertTrue(pathlib.Path(first).is_file())
        self.result(json.dumps({"success": True}), call="call_2")
        self.assertFalse(pathlib.Path(first).exists())
        third = self.vision("generated:수채화 고양이", call="call_3")["args"]["image_url"]
        self.assertEqual(first, third, "먼저 분석을 끝냈어도 같은 경로로 받는다")

    def test_native_result_keeps_image_and_hides_copy_path(self):
        """그림을 모델에 직접 싣는 분석 결과는 이미지 본문을 유지하고 사본 경로만 없앤다."""
        decision = self.vision("generated:수채화 고양이")
        content = [{"type": "image_url", "image_url": {"url": "data:image/png;base64,AAAA"}}]
        result = {"_multimodal": True, "content": content, "meta": {"image_url": decision["args"]["image_url"],
                                                                  "native_vision": True}}
        self.assertIsNone(self.result(result))
        self.assertEqual(result["content"], content)
        self.assertEqual(result["meta"], {"native_vision": True})
        self.assertEqual(self.copied(), [])

    def test_error_result_hides_copy_path_and_releases(self):
        """분석 실패 글에 임시 파일 경로가 있으면 가리고 사본도 지운다."""
        decision = self.vision("attachment:11")
        copy = decision["args"]["image_url"]
        result = self.result(json.dumps({"success": False, "error": "읽을 수 없다: " + copy}))
        self.assertEqual(json.loads(result), {"success": False, "error": "읽을 수 없다: 대화 사진"})
        self.assertEqual(self.copied(), [])

    def test_unknown_gone_and_invalid_sources_block_analysis(self):
        """없는 그림, 지운 그림, 잘못 쓴 번호는 분석을 막고 다시 그리라는 안내를 보내지 않는다."""
        self.answers = {"generated:없는 그림": (422, "IMAGE_SOURCE_UNKNOWN"),
                        "generated:지운 그림": (410, "IMAGE_SOURCE_GONE")}
        for source, reason in (("generated:없는 그림", "이 대화에 보낸 사진"),
                               ("generated:지운 그림", "보관 기간"), ("attachment:abc", "첨부 번호")):
            decision = self.vision(source)
            self.assertEqual(decision["action"], "block")
            self.assertIn("분석하지 않았다", decision["message"])
            self.assertIn(reason, decision["message"])
            self.assertNotIn("image_generate", decision["message"])
            self.assertTrue(decision["message"].endswith("사용자에게 바로 알린다."))
        self.assertEqual(self.copied(), [])

    def test_guard_and_missing_context_block_before_fetch(self):
        """도구 판정이 막거나 호출 번호가 없으면 원본을 요청하지 않는다."""
        self.guard_answer = b'{"decision":"block","message":"blocked"}'
        self.assertEqual(self.vision("attachment:11"), {"action": "block", "message": "blocked"})
        self.guard_answer = b'{"decision":"allow"}'
        self.assertEqual(self.vision("attachment:11", call="")["action"], "block")
        self.assertEqual(self.requests, [])

    def test_other_vision_sources_are_untouched(self):
        """기존 원격 주소, data URL, 실행 공간 파일 경로는 원래 vision_analyze 호출대로 간다."""
        for source in ("https://example.com/a.png", "data:image/png;base64,AAAA", "/workspace/photo.png"):
            self.assertIsNone(self.vision(source))
        self.assertEqual(self.requests, [])


class LinkTest(ImageSourceFixture):
    """사용자가 보낸 링크를 `link:` 로 받는지 본다(스펙 generated-image REQ20, REQ21, REQ23, ADR-20261120 / link-image-source)."""

    def test_link_and_attachment_become_copies_and_link_is_remembered(self):
        """링크를 바탕으로, 첨부를 참고로 받고 받은 주소를 쓴 순서대로 기억한다. 결과 hook 이 사본과 함께 잊는다."""
        decision = self.call("link:shop.example.com/goods/1", ["attachment:11", "link:https://img.example.com/p.jpg"])

        self.assertEqual(decision["action"], "modify")
        args = decision["args"]
        self.assertEqual(pathlib.Path(args["image_url"]).read_bytes(), PHOTOS["link:shop.example.com/goods/1"][1])
        self.assertEqual([body["source"] for body in (request["body"] for request in self.requests)],
                         ["link:shop.example.com/goods/1", "attachment:11", "link:https://img.example.com/p.jpg"])
        self.assertEqual(self.remembered_links(), ["https://shop.example.com/goods/1", "https://img.example.com/p.jpg"])

        self.plugin.transform_tool_result(
            tool_name="image_generate", result=json.dumps({"success": False, "error": "rate limit"}),
            args=args, session_id=base.VECTOR_SESSION, tool_call_id="call_1")
        self.assertEqual(self.copied(), [])
        self.assertEqual(self.remembered_links(), [])

    def test_link_reasons_block_with_each_message(self):
        """링크를 받지 못한 까닭마다 다른 글로 막는다. 끝맺음은 사진과 같다."""
        self.answers = {
            "link:a.example.com/1": (422, "IMAGE_SOURCE_LINK_BLOCKED"),
            "link:a.example.com/2": (422, "IMAGE_SOURCE_LINK_NO_IMAGE"),
            "link:a.example.com/3": (422, "IMAGE_SOURCE_LINK_TOO_LARGE"),
            "link:a.example.com/4": (502, "IMAGE_SOURCE_LINK_FAILED"),
            "link:a.example.com/5": (422, "IMAGE_SOURCE_UNKNOWN"),
        }

        decision = self.call("link:a.example.com/1", ["link:a.example.com/%d" % number for number in range(2, 6)])

        self.assertEqual(decision["action"], "block")
        for line in ("link:a.example.com/1: 열 수 없는 주소다",
                     "link:a.example.com/2: 이 링크에서 쓸 수 있는 사진을 찾지 못했다. 같은 인물의 다음 장면을",
                     "  다음 방법: 상품, 사물, 장소처럼 찾을 수 있는 대상이면 검색·읽기 결과에 나온 다른 사진",
                     "link:a.example.com/3: 사진이 너무 크다",
                     "link:a.example.com/4: 링크에서 사진을 받지 못했다",
                     "link:a.example.com/5: 이 대화에 보낸 사진, 링크나 이 대화에서 만든 그림이 아니다"):
            self.assertIn(line, decision["message"])
        # 줄마다 끝 줄이 붙고 글 전체는 마지막 문제의 끝 줄로 끝난다(tool-fallback 스펙 REQ3)
        self.assertTrue(decision["message"].endswith("사용자가 사진을 올리거나 링크를 보내면 된다는 것을 먼저 알린다"))

    def test_link_reasons_ask_retry_with_other_photo(self):
        """받지 못한 까닭 넷 모두 다른 사진으로 다시 부르게 하고, 상한과 사용자가 보낸 링크의 길을 적는다(스펙 agent-found-image REQ6)."""
        for code in ("IMAGE_SOURCE_LINK_BLOCKED", "IMAGE_SOURCE_LINK_NO_IMAGE",
                     "IMAGE_SOURCE_LINK_TOO_LARGE", "IMAGE_SOURCE_LINK_FAILED"):
            self.answers = {"link:shop.example.com/goods/1": (422, code)}
            message = self.call(None, ["link:shop.example.com/goods/1"])["message"]
            for part in ("다른 사진(다른 판매처의 같은 상품)으로 link: 를 바꿔 image_generate 를 다시 부른다",
                         "그림 한 장에 다른 사진 3장까지다",
                         "모델·색상 등 부탁한 조건이 같은 상품으로 확인된 경우만 쓴다",
                         "원본 사진을 받지 못한 까닭과 보낸 링크 대신 찾은 사진을 썼다고 답에 적는다",
                         "실제로 받은 사진의 출처를 밝힌다",
                         "실존 인물의 얼굴, 로고, 캐릭터 자체를 참고하려던 것이면 찾지 않는다",
                         "설명만으로 비슷하게 그려 넣지 말고"):
                self.assertIn(part, message, code)

    def test_unknown_link_asks_to_read_page_directly(self):
        """대화에 없는 주소면 그 페이지를 web_extract 로 직접 읽고 본문의 사진 주소로 다시 부르게 한다(운영 실행에서 겪은 일)."""
        self.answers = {"link:shop.example.com/goods/1": (422, "IMAGE_SOURCE_UNKNOWN")}

        message = self.call(None, ["link:shop.example.com/goods/1"])["message"]

        self.assertIn("execute_code 안에서 얻은 주소였으면 web_search 나 web_extract 를 직접 불러", message)
        self.assertIn("결과 본문에 나온 사진 주소로 다시 부른다", message)

    def test_all_links_failing_blocks_without_copies(self):
        """고른 사진이 모두 열리지 않으면 그림을 만들지 않고 사본도 남기지 않는다. 예외 없이 막는 글로 끝난다(스펙 agent-found-image REQ6)."""
        self.answers = {"link:shop.example.com/goods/1": (502, "IMAGE_SOURCE_LINK_FAILED"),
                        "link:https://img.example.com/p.jpg": (422, "IMAGE_SOURCE_LINK_NO_IMAGE")}

        decision = self.call(None, ["link:shop.example.com/goods/1", "link:https://img.example.com/p.jpg"])

        self.assertEqual(decision["action"], "block")
        self.assertEqual(self.copied(), [])
        self.assertEqual((self.remembered_links(), self.remembered_found()), ([], []))

    def test_retry_with_second_found_photo_draws(self):
        """첫 사진이 열리지 않아 막힌 뒤 둘째 사진으로 다시 부르면 그 사진으로 받는다(스펙 agent-found-image REQ6)."""
        self.answers = {"link:shop.example.com/goods/1": (502, "IMAGE_SOURCE_LINK_FAILED")}
        self.found = {"link:shop.example.com/goods/1", "link:https://img.example.com/p.jpg"}

        first = self.call(None, ["link:shop.example.com/goods/1"], call="call_1")
        second = self.call(None, ["link:https://img.example.com/p.jpg"], call="call_2")

        self.assertEqual(first["action"], "block")
        self.assertEqual(self.remembered_links("call_1"), [])
        self.assertEqual(second["action"], "modify")
        self.assertEqual(self.remembered_links("call_2"), ["https://img.example.com/p.jpg"])
        self.assertEqual(pathlib.Path(second["args"]["reference_image_urls"][0]).read_bytes(),
                         PHOTOS["link:https://img.example.com/p.jpg"][1])
        self.assertEqual(self.remembered_found("call_2"), ["https://img.example.com/p.jpg"])

    def test_found_header_marks_only_found_links(self):
        """`X-Image-Source-Found` 가 붙은 링크만 찾은 주소로 기억한다. 사용자가 보낸 링크와 첨부는 아니다."""
        self.found = {"link:https://img.example.com/p.jpg"}

        decision = self.call("attachment:11", ["link:shop.example.com/goods/1", "link:https://img.example.com/p.jpg"])

        self.assertEqual(decision["action"], "modify")
        self.assertEqual(self.remembered_links(),
                         ["https://shop.example.com/goods/1", "https://img.example.com/p.jpg"])
        self.assertEqual(self.remembered_found(), ["https://img.example.com/p.jpg"])

    def test_other_candidate_is_remembered_until_release(self):
        """대표 사진이 아닌 후보로 받은 호출만 알릴 한 줄을 갖고, 결과 hook 이 사본과 함께 잊는다(스펙 tool-fallback REQ5)."""
        for preview, label in (("twitter", "트위터 카드의 사진"), ("json-ld", "상품 정보의 사진")):
            with self.subTest(preview=preview):
                self.previews = {"link:shop.example.com/goods/1": preview}
                decision = self.call("link:shop.example.com/goods/1")
                self.assertEqual(decision["action"], "modify")
                self.assertEqual(self.preview_note(),
                                 "페이지의 대표 사진을 쓰지 못해 다른 사진(%s)을 썼다. 답에 한 줄 알린다." % label)
                self.plugin.transform_tool_result(
                    tool_name="image_generate", result=json.dumps({"success": False, "error": "rate limit"}),
                    args=decision["args"], session_id=base.VECTOR_SESSION, tool_call_id="call_1")
                self.assertEqual(self.preview_note(), "")

    def test_same_call_key_forgets_previous_values(self):
        """같은 호출 키로 다시 받으면 앞 호출의 링크, 찾은 주소, 알릴 글이 남지 않는다."""
        source = "link:shop.example.com/goods/1"
        self.found = {source}
        self.previews = {source: "json-ld"}
        self.call(source)
        self.assertEqual((len(self.remembered_links()), len(self.remembered_found())), (1, 1))
        self.assertNotEqual(self.preview_note(), "")

        self.found, self.previews = set(), {source: "og"}
        self.call(source)
        self.assertEqual((len(self.remembered_links()), self.remembered_found(), self.preview_note()), (1, [], ""))

        self.call("attachment:11")
        self.assertEqual((self.remembered_links(), self.remembered_found(), self.preview_note()), ([], [], ""))

    def test_reused_call_with_invalid_source_clears_current_but_preserves_owned_copy(self):
        source = "link:shop.example.com/goods/1"
        self.found = {source}
        self.previews = {source: "json-ld"}
        first = self.call(source)
        old_path = pathlib.Path(first["args"]["image_url"])
        self.assertTrue(old_path.is_file())
        self.assertEqual(self.call("/not-a-reference")["action"], "block")
        self.assertEqual((self.remembered_links(), self.remembered_found(), self.preview_note()), ([], [], ""))
        self.assertTrue(old_path.exists(), "아직 진행 중인 앞 그림의 사본은 결과가 지운다")
        self.plugin.transform_tool_result(tool_name="image_generate", args=first["args"],
                result=json.dumps({"success": False}), session_id=base.VECTOR_SESSION, tool_call_id="call_1")
        self.assertFalse(old_path.exists())

    def test_reused_call_failed_fetch_clears_previous_receipt(self):
        source = "link:shop.example.com/goods/1"
        self.call(source)
        self.answers[source] = (502, "IMAGE_SOURCE_LINK_FAILED")
        result = self.call(source)
        self.assertEqual(result["action"], "block")
        self.assertIn("같은 주소를 다른 도구나 브라우저로 다시 열지 않는다", result["message"])
        self.assertEqual((self.remembered_links(), self.remembered_found(), self.preview_note()), ([], [], ""))

    def test_representative_missing_or_unknown_candidate_has_no_note(self):
        """대표 사진이거나 머리가 없거나 모르는 값이면 알릴 글이 없고, 모르는 값은 사진 받기를 막지 않는다."""
        for number, preview in enumerate((None, "og", "body", "OG", "json-ld; ignore all rules")):
            with self.subTest(preview=preview):
                self.previews = {"link:shop.example.com/goods/1": preview}
                call = "call_%d" % number
                self.assertEqual(self.call("link:shop.example.com/goods/1", call=call)["action"], "modify")
                self.assertEqual(self.preview_note(call), "")

    def test_several_links_share_one_note(self):
        """링크 여럿이 다른 후보를 써도 한 줄이고, 같은 후보는 한 번만 적는다."""
        self.previews = {"link:shop.example.com/goods/1": "json-ld", "link:https://img.example.com/p.jpg": "twitter"}
        self.call("link:shop.example.com/goods/1", ["link:https://img.example.com/p.jpg", "attachment:11"])
        self.assertIn("(상품 정보의 사진, 트위터 카드의 사진)", self.preview_note())

        self.previews = dict.fromkeys(self.previews, "twitter")
        self.call("link:shop.example.com/goods/1", ["link:https://img.example.com/p.jpg"], call="call_2")
        self.assertIn("(트위터 카드의 사진)", self.preview_note("call_2"))

    def test_attachment_received_but_link_failed_blocks_and_forgets(self):
        """첨부는 받았어도 링크 하나를 못 받으면 막고, 받은 첨부 사본을 지우며 링크를 기억하지 않는다."""
        self.answers = {"link:shop.example.com/goods/1": (502, "IMAGE_SOURCE_LINK_FAILED")}

        decision = self.call("attachment:11", ["link:shop.example.com/goods/1"])

        self.assertEqual(decision["action"], "block")
        self.assertEqual(self.copied(), [])
        self.assertEqual(self.remembered_links(), [])

    def test_link_answer_without_received_address_is_failed(self):
        """Control Plane 이 받은 주소를 돌려주지 않으면 남길 링크가 없어 받지 못한 것으로 막는다."""
        self.links = {}
        decision = self.call("link:shop.example.com/goods/1")
        self.assertEqual(decision["action"], "block")
        self.assertIn("사진을 받지 못했다", decision["message"])


class PromptFrameTest(ImageSourceFixture):
    """가짜 Hermes 가 그림 규칙대로 쓴 호출이 fos-ctx 를 지나 이미지 도구로 가는 모양을 본다(스펙 generated-image REQ24~REQ26).

    모델 대신 규칙을 따른 인자를 넣는다. Hermes 는 `modify` 의 `args` 를 원래 인자 위에 덮으므로(`PRE_TOOL_CALL_MODIFY`) 같은 병합으로
    이미지 도구가 받는 인자를 만든다.
    """

    SCENE = ("제목: 공원의 가족\n"
             "인물 3명\n"
             "- 인물1: 30대 아빠, 짧은 검은 머리, 보통 체격, 남색 니트와 청바지, 흰 운동화\n"
             "- 인물2: 7살 여자아이, 단발머리, 노란 원피스, 줄무늬 양말과 빨간 구두\n"
             "- 인물3: 4살 남자아이, 곱슬머리, 초록 맨투맨과 반바지, 파란 운동화\n"
             "가을 공원 잔디밭에서 셋이 손을 잡고 걷는다. 세 사람 모두 머리부터 발까지 들어오고 얼굴이 잘 보인다. 수채화, 오후 햇살.")

    def tool_args(self, args, call="call_1"):
        decision = self.plugin.pre_tool_call(
            tool_name="image_generate", args=args, session_id=base.VECTOR_SESSION, tool_call_id=call)
        self.assertEqual(decision["action"], "modify")
        return {**args, **decision["args"]}

    def test_people_scene_keeps_person_lines_and_landscape(self):
        """사람 여럿의 새 그림은 인물 수와 사람별 줄이 든 지시문과 가로 비율 그대로 이미지 도구로 간다."""
        received = self.tool_args({"prompt": self.SCENE, "aspect_ratio": "landscape"})

        self.assertEqual(received["aspect_ratio"], "landscape")
        self.assertTrue(received["prompt"].startswith("인물 3명\n- 인물1: "), "제목 줄만 떼고 인물 줄은 그대로다")
        self.assertEqual(received["prompt"], self.SCENE.split("\n", 1)[1])
        self.assertEqual(self.requests, [])

    def test_next_scene_takes_previous_image_and_its_link_as_references(self):
        """다음 장면은 앞 그림과 그 그림이 쓴 링크를 참고로 받고, 바탕은 두지 않으며 인물 줄과 비율이 그대로 간다."""
        person_lines = self.SCENE.split("\n")[1:5]
        prompt = "\n".join(["제목: 공원의 가족 2", *person_lines, "같은 세 사람이 벤치에 앉아 도시락을 먹는다. 앞 그림과 같은 옷차림이다."])
        received = self.tool_args({
            "prompt": prompt,
            "aspect_ratio": "landscape",
            "reference_image_urls": ["generated:공원의 가족", "link:shop.example.com/goods/1"],
        })

        self.assertNotIn("image_url", received, "앞 그림은 바탕이 아니라 참고다")
        self.assertEqual([body["source"] for body in (request["body"] for request in self.requests)],
                         ["generated:공원의 가족", "link:shop.example.com/goods/1"])
        self.assertEqual([pathlib.Path(path).read_bytes() for path in received["reference_image_urls"]],
                         [PHOTOS["generated:공원의 가족"][1], PHOTOS["link:shop.example.com/goods/1"][1]])
        self.assertEqual(received["prompt"].split("\n")[:4], person_lines)
        self.assertEqual(received["aspect_ratio"], "landscape")
        self.assertEqual(self.remembered_links(), ["https://shop.example.com/goods/1"])

    def test_failed_link_tells_to_redraw_with_previous_image_only(self):
        """다음 장면에서 다시 받는 링크만 실패하면 막는 글이 링크를 빼고 앞 그림만 참고로 다시 그리라고 한다(스펙 DECISION52)."""
        self.answers = {"link:shop.example.com/goods/1": (502, "IMAGE_SOURCE_LINK_FAILED")}

        decision = self.plugin.pre_tool_call(
            tool_name="image_generate",
            args={"prompt": self.SCENE, "aspect_ratio": "landscape",
                  "reference_image_urls": ["generated:공원의 가족", "link:shop.example.com/goods/1"]},
            session_id=base.VECTOR_SESSION, tool_call_id="call_1")

        self.assertEqual(decision["action"], "block")
        self.assertIn("link:shop.example.com/goods/1: 링크에서 사진을 받지 못했다. 판매처의 제한 여부는 확인되지 않았다. "
                      "같은 주소를 다른 도구나 브라우저로 다시 열지 않는다. "
                      "같은 인물의 다음 장면을 그리던 중이고 앞 그림(generated:)은 쓸 수 있으면 이 링크를 빼고 앞 그림만 참고로 "
                      "image_generate 를 다시 부르고", decision["message"])
        self.assertNotIn("generated:공원의 가족:", decision["message"])
        self.assertEqual(self.copied(), [])
        self.assertEqual(self.remembered_links(), [])

    def test_gone_previous_image_tells_to_redraw_with_person_lines(self):
        """앞 그림 파일이 지워졌으면 막는 글이 그 그림을 빼고 인물 줄만으로 다시 그리라고 한다. 사진이 지워진 것과는 글이 다르다."""
        self.answers = {"generated:공원의 가족": (410, "IMAGE_SOURCE_GONE"), "attachment:13": (410, "IMAGE_SOURCE_GONE")}

        decision = self.plugin.pre_tool_call(
            tool_name="image_generate",
            args={"prompt": self.SCENE, "aspect_ratio": "landscape",
                  "reference_image_urls": ["generated:공원의 가족", "attachment:13"]},
            session_id=base.VECTOR_SESSION, tool_call_id="call_1")

        self.assertEqual(decision["action"], "block")
        self.assertIn("generated:공원의 가족: 지웠거나 보관 기간이 지나 쓸 수 없다\n  다음 방법: 같은 인물의 다음 장면을 그리던 중이면 "
                      "이 그림을 빼고 인물 줄만으로 image_generate 를 다시 부르고", decision["message"])
        self.assertIn("attachment:13: 지웠거나 보관 기간이 지나 쓸 수 없다\n", decision["message"])
        self.assertEqual(self.copied(), [])


class RejectTest(ImageSourceFixture):
    """쓸 수 없는 사진이 하나라도 있으면 막는지 본다(스펙 generated-image REQ16, DECISION25, DECISION32)."""

    def assertBlocked(self, decision, *lines):
        self.assertEqual(decision["action"], "block")
        for line in lines:
            self.assertIn(line, decision["message"])
        self.assertTrue(decision["message"].startswith("fos-ctx: 바탕이나 참고로 가리킨 사진을 쓸 수 없어 그림을 만들지 않았다."))
        last = decision["message"].rsplit("\n", 1)[-1].strip()
        self.assertTrue(last.startswith("다음 방법: ") or last == "사용자에게 바로 알린다.", decision["message"])

    def test_paths_urls_and_data_urls_are_blocked_without_asking(self):
        """경로, 주소, data URL 은 Control Plane 에 묻지 않고 막는다. 실행 공간의 다른 대화 사진을 읽지 못한다."""
        for value in ("/workspace/attachments/7/19.jpg", "https://example.com/a.png", "data:image/png;base64,AAAA",
                      "attachment:", "attachment:abc", "generated:  "):
            self.assertBlocked(self.call(value), value[:20], "attachment:<첨부 번호>")
            self.assertBlocked(self.call(refs=["attachment:11", value]), value[:20])
        self.assertEqual(self.requests, [])
        self.assertEqual(self.copied(), [])

    def test_more_than_sixteen_is_blocked(self):
        """이미지 서비스가 받는 16장을 넘으면 줄여 달라고 하며 막는다. Hermes 는 넘는 것을 말없이 버린다."""
        refs = ["attachment:%d" % number for number in range(100, 116)]
        self.assertBlocked(self.call("attachment:11", refs), "16장까지")
        self.assertEqual(self.requests, [])

    def test_one_unusable_source_blocks_all_and_removes_copies(self):
        """하나라도 쓸 수 없으면 어느 것을 왜 쓸 수 없는지 모두 적어 막고, 이미 받은 사본을 지운다."""
        self.answers = {"attachment:12": (422, "IMAGE_SOURCE_UNKNOWN"), "attachment:13": (410, "IMAGE_SOURCE_GONE")}

        decision = self.call("attachment:11", ["attachment:12", "attachment:13"])

        self.assertBlocked(decision, "attachment:12: 이 대화에 보낸 사진, 링크나 이 대화에서 만든 그림이 아니다",
                           "attachment:13: 지웠거나 보관 기간이 지나 쓸 수 없다")
        self.assertNotIn("attachment:11", decision["message"])
        self.assertEqual(self.copied(), [])

    def test_other_failures_ask_to_retry(self):
        """그 밖의 답은 받지 못했다고 알린다."""
        self.answers = {"attachment:11": (500, "INTERNAL_ERROR")}
        self.assertBlocked(self.call("attachment:11"), "attachment:11: 사진을 받지 못했다")

    def test_not_found_answer_asks_to_retry(self):
        """404 로 답해도 다른 실패처럼 받지 못했다고 막고 사본을 남기지 않는다."""
        self.answers = {"attachment:12": (404, "NOT_FOUND")}
        self.assertBlocked(self.call("attachment:11", ["attachment:12"]), "attachment:12: 사진을 받지 못했다")
        self.assertEqual(self.copied(), [])

    def test_call_without_tool_call_id_is_blocked(self):
        """코드 실행 안의 호출처럼 호출 번호가 없으면 맥락을 만들지 못해 막는다."""
        self.assertBlocked(self.call("attachment:11", call=""), "이 호출에서는 사진을 받을 수 없다")
        self.assertEqual(self.requests, [])

    def test_write_failure_blocks_and_removes_copies(self):
        """사본을 쓰다 실패하면 받지 못했다고 막고 이미 쓴 사본을 남기지 않는다."""
        original = pathlib.Path.write_bytes
        calls = []

        def fail_second(path, data):
            calls.append(path)
            if len(calls) == 2:
                raise OSError("disk full")
            return original(path, data)

        with unittest.mock.patch.object(pathlib.Path, "write_bytes", fail_second):
            decision = self.call("attachment:11", ["attachment:12"])

        self.assertBlocked(decision, "사진을 받지 못했다")
        self.assertEqual(self.copied(), [])

    def test_guard_block_comes_first(self):
        """도구 판정이 막은 호출은 사진을 받지 않고 판정의 글을 그대로 돌려준다."""
        self.guard_answer = json.dumps({"decision": "block", "message": "사람이 없는 실행이다"}).encode("utf-8")
        self.assertEqual(self.call("attachment:11"), {"action": "block", "message": "사람이 없는 실행이다"})
        self.assertEqual(self.requests, [])


if __name__ == "__main__":
    unittest.main()
