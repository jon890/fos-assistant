"""dashboard-profile-api 의 파일 보내기(`/send-file`)와 `file_send` 선언을 검사한다."""

import base64
import os
import sys
import unittest
from unittest import mock

import shared_path  # noqa: F401
import test_connector_call as call_base
import test_connector_manifest as base

SEND = "/api/connectors/%s/send-file" % base.DEMO
SEND_FILE = '''

@server.tool(annotations=ToolAnnotations(read_only_hint=False), structured_output=False)
async def send_note(name: str = "", type: str = "", content_base64: str = "", address: str = "") -> CallToolResult:
    """파일 보내기 검사용 도구다. 받은 것의 크기와 토큰 앞 4자만 낸다."""
    token = os.environ.get("DEMO_TOKEN", "")
    if token == "demo_lost_0123456789":
        return failure("DEMO_UNKNOWN")
    if token == "demo_bad_0123456789":
        return failure("DEMO_UNAUTHORIZED")
    if token == "demo_odd_0123456789":
        os._exit(3)
    return CallToolResult(content=[TextContent(type="text", text=json.dumps(
        {"name": name, "type": type, "length": len(content_base64), "address": address, "token": token[:4]}, ensure_ascii=False))])
'''
DECLARED = {"tool": "send_note", "label": "내 메모로 보내기", "max_bytes": 90_000, "address": "email"}
CONTENT = base64.b64encode(os.urandom(90_000)).decode()


class ConnectorFileSendTest(call_base.ConnectorCallTest):
    def setUp(self):
        super().setUp()
        server = self.connector_root / "server.py"
        marker = '\n\nif __name__ == "__main__":'
        server.write_text(server.read_text(encoding="utf-8").replace(marker, SEND_FILE + marker), encoding="utf-8")
        self.declare(DECLARED)

    def declare(self, sending, **policy):
        def change(value):
            value.update(schema=2, tools={"list_scopes": {"risk": "READ"}, "write_note": {"risk": "WRITE", "outbound": False},
                                          "send_note": {"risk": "WRITE", "grant": False, "outbound": True, "control_plane_only": True, **policy}})
            value.pop("file_send", None)
            if sending is not None:
                value["file_send"] = sending
        self.rewrite("connector.json", change)

    def send_file(self, token=call_base.OK_TOKEN, body=None, auth="valid", **file):
        sent = {"name": "확인서.pdf", "type": "application/pdf", "content_base64": CONTENT, "address": "me@example.com", **file}
        return self.request(SEND, "POST", body if body is not None else {"values": {"token": token}, "file": sent}, auth)

    def test_sends_large_file_to_the_declared_tool(self):
        """32KiB 를 넘는 파일도 선언한 도구에 그대로 넘기고 도구의 답을 돌려준다. 파일 이름은 로그에 남지 않는다."""
        with call_base.collected_logs() as logs:
            status, body = self.send_file()
        self.assertEqual((status, body), (200, {"ok": True, "result": {
            "name": "확인서.pdf", "type": "application/pdf", "length": len(CONTENT), "address": "me@example.com", "token": "demo"}}))
        self.assertNotIn("확인서", "\n".join(logs))

    def test_refuses_other_tools_recipients_and_shapes_before_starting(self):
        """토큰이 없거나, 도구 이름이나 받는 사람을 더 넣거나, 상한을 넘으면 플러그인을 띄우지 않는다."""
        file = {"name": "a.pdf", "type": "application/pdf", "content_base64": "AAAA", "address": "me@example.com"}
        values = {"token": call_base.OK_TOKEN}
        with mock.patch.object(sys.modules[self.plugin.__name__ + ".connector_file_send"], "_send") as sender:
            for label, body, expected in (
                ("tool", {"values": values, "file": file, "tool": "write_note"}, 400),
                ("recipient", {"values": values, "file": {**file, "to": "other@example.com"}}, 400),
                ("no address", {"values": values, "file": {**file, "address": ""}}, 400),
                ("no values", {"file": file}, 400),
                ("empty file", {"values": values, "file": {**file, "content_base64": ""}}, 400),
                ("too large", {"values": values, "file": {**file, "content_base64": CONTENT + "AAAA"}}, 413),
            ):
                with self.subTest(label):
                    self.assertEqual(self.send_file(body=body)[0], expected)
            self.assertEqual(self.send_file(auth=None)[0], 401)
            self.declare(None)
            self.assertEqual(self.send_file()[0], 404)
            sender.assert_not_called()

    def test_unknown_outcome_is_not_a_failure(self):
        """도구가 결과를 모른다고 하거나 보낸 뒤 끊기면 504 이고, 보내지 않은 실패는 공통 어휘로 답한다."""
        status, body = self.send_file(call_base.LOST_TOKEN)
        self.assertEqual((status, body["code"]), (504, "DEMO_UNKNOWN"))
        self.assertEqual(self.send_file(call_base.ODD_TOKEN)[0], 504)
        self.assertEqual(self.send_file(call_base.BAD_TOKEN)[1]["error"], "credential_rejected")

    def test_execute_route_still_refuses_the_tool(self):
        """비서의 승인 실행 경로는 이 도구를 부르지 못하고, 에이전트의 서버 정의에서도 빠진다."""
        manifest = self.plugin._connector_manifest(base.DEMO)
        self.assertIn("send_note", manifest["server"]["tools"]["exclude"])
        self.assertNotIn("send_note", manifest["call_tools"])

    def test_declaration_is_checked(self):
        """모델에게 보이는 도구, 읽기 도구, 틀린 상한을 선언하면 플러그인을 카탈로그에서 뺀다."""
        self.assertEqual(self.catalog()[0]["file_send"], {"label": "내 메모로 보내기", "max_bytes": 90_000, "address": "email"})
        for label, sending, policy in (
            ("visible", DECLARED, {"control_plane_only": False}),
            ("read tool", {**DECLARED, "tool": "list_scopes"}, {}),
            ("missing tool", {**DECLARED, "tool": "nothing"}, {}),
            ("too big", {**DECLARED, "max_bytes": 26 * 1024 * 1024}, {}),
            ("address value", {**DECLARED, "address": "me@example.com"}, {}),
            ("recipient", {**DECLARED, "to": "x"}, {}),
        ):
            with self.subTest(label):
                self.declare(sending, **policy)
                self.assertEqual(self.catalog(), [])


# 앞 검사 클래스의 메서드를 다시 돌리지 않는다.
for _name in [name for name in dir(call_base.ConnectorCallTest) if name.startswith("test_")]:
    setattr(ConnectorFileSendTest, _name, None)


if __name__ == "__main__":
    unittest.main()
