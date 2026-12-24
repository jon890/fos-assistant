"""Control Plane MCP 의 화면 사진이 기대는 Hermes 의 MCP 그림 처리가 그대로인지 실제 소스로 확인한다.

`browser_page_screenshot` 은 글 조각 뒤에 그림 조각(`image`)을 붙인다. 고정 버전은 그 조각을 미디어 캐시에 쓰고,
지금 모델이 도구 결과의 그림을 받으면 native 이미지로 붙인다(hermes/docs/contract/tool-hooks.md 「MCP 서버의 tools/call 결과 모양」).
Hermes 를 올릴 때 이 길이 사라지면 사진을 모델이 보지 못하므로 여기서 먼저 알린다.
"""

import ast
import os
import pathlib
import unittest

import shared_path  # noqa: F401
import hermes_contract as contract


SOURCE_ENV = "HERMES_SOURCE"
REQUIRED_ENV = "HERMES_CONTRACT_REQUIRED"


class McpImageResultContractTest(unittest.TestCase):
    def setUp(self):
        if not os.environ.get(SOURCE_ENV):
            if os.environ.get(REQUIRED_ENV):
                raise AssertionError("%s 가 없다" % SOURCE_ENV)
            raise unittest.SkipTest("%s 가 없어 실제 소스 계약 검사를 건너뛴다" % SOURCE_ENV)
        self.source = pathlib.Path(os.environ[SOURCE_ENV])

    def functions(self, relative):
        tree = ast.parse((self.source / relative).read_text())
        return {node.name: node for node in ast.walk(tree) if isinstance(node, ast.FunctionDef)}

    def test_declared_functions_exist(self):
        for relative, names in contract.MCP_NATIVE_IMAGE_FUNCTIONS.items():
            found = self.functions(relative)
            for name in names:
                with self.subTest(relative=relative, name=name):
                    self.assertIn(name, found)

    def test_registered_handler_attaches_cached_images_natively(self):
        handler = self.functions("tools/mcp/handlers.py")["_make_tool_handler"]
        called = {node.func.id for node in ast.walk(handler)
                  if isinstance(node, ast.Call) and isinstance(node.func, ast.Name)}
        self.assertIn("_mcp_result_with_native_images", called)
        native = self.functions("tools/mcp/schema.py")["_mcp_result_with_native_images"]
        keys = {key.value for node in ast.walk(native) if isinstance(node, ast.Dict)
                for key in node.keys if isinstance(key, ast.Constant)}
        self.assertIn("_multimodal", keys)
        self.assertIn("image_url", ast.unparse(self.functions("tools/mcp/schema.py")["_mcp_native_image_part"]))


if __name__ == "__main__":
    unittest.main()
