"""Java loopback에 현재 Python producer와 합성 원고 계약 자료을 전달한다."""

import hashlib
import json
import pathlib
import sys

root = pathlib.Path(__file__).resolve().parents[5]
sys.path.insert(0, str(root / "hermes/plugins/dashboard-profile-api/tests"))
import test_connector_snapshot as fixture
from mcp.types import CallToolResult, TextContent

case = fixture.ConnectorSnapshotTest("test_real_sdk_compile_and_catalog_use_the_same_declaration")
try:
    case.setUpClass()
    case.setUp()
    case.enable_jobs()
    expected = case.golden["snapshot"]
    serialized = case.module._json_bytes(expected).decode("utf-8")
    snapshot = case.module._snapshot_tool_result(CallToolResult(
        content=[TextContent(type="text", text=serialized)], structuredContent=expected,
    ))
    payload = snapshot["payload"]
    payload_tuple = [payload["title"], payload["category"], payload["tags"], payload["body"], payload.get("photo_dir")]
    payload_bytes = case.module._json_bytes(payload_tuple)
    if hashlib.sha256(payload_bytes).hexdigest() != snapshot["payloadFingerprint"]:
        raise RuntimeError("Python payload 해시가 다릅니다.")
    catalog = json.loads(case.plugin._connector_catalog_response().body)
    sys.stdout.buffer.write(case.module._json_bytes({
        "catalog": catalog,
        "answer": {"ok": True, "result": snapshot, "capabilities": {"compile": True, "start": True, "status": True}},
        "payloadHex": payload_bytes.hex(),
    }))
finally:
    case.doCleanups()
    case.tearDownClass()
