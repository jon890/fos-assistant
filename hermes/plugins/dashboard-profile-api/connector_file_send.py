"""사용자의 파일 하나를 연결한 계정 자신에게 보내는 요청(`POST /api/connectors/<id>/send-file`)을 처리한다.

Control Plane 이 주인을 확인한 파일만 온다. 부를 도구는 요청이 아니라 `file_send` 선언이 정하고, 받는 사람 칸은 없다.
파일 이름과 내용, 주소, 칸 값, 도구 결과를 로그에 남기지 않는다.
"""

from __future__ import annotations

import asyncio
import os

from . import connector_run
from .common import _json_object, _rejected, logger
from .connector.binding.launch import REQUEST_VALUE_KEYS, _binding_env
from .connector.transport.mcp import (_connector_execute_answer, _leaf_error_types, _mcp_sdk_problem, _mcp_sdk_version,
                                      _open_connector_session)
from .connector_manifest import _connector_manifest
from .connector_schema import CONNECTOR_ID_RE, OUTCOME_UNKNOWN

# address 는 Control Plane 이 보내기 직전에 읽은 본인 주소다. 도구가 대조할 때만 쓰고 받는 사람으로 쓰지 않는다.
FILE_KEYS = {"name", "type", "content_base64", "address"}
# 파일 이름과 연결 값에 쓰는 몫이다. 파일은 base64 로 3분의 4가 된다.
BODY_ROOM_BYTES = 64 * 1024


def _encoded_size(size: int) -> int:
    return (size + 2) // 3 * 4


async def _connector_file_send_request(request, connector_id: str):
    """선언한 도구를 한 번 불러 `{"ok": true, "result"}` 나 `{"ok": false, "error"}` 로 답한다. 보낸 뒤의 실패는 504 다.

    본문은 `file` 과 그 연결의 `values`, `oauth_token_url` 뿐이다. 도구 이름이나 받는 사람을 받지 않는다.
    """
    from starlette.responses import JSONResponse

    def failed(word):
        return JSONResponse({"ok": False, "error": word}, status_code=200)

    manifest = _connector_manifest(connector_id) if CONNECTOR_ID_RE.match(connector_id) else None
    declared = None if manifest is None else manifest.get("file_send")
    if declared is None:
        return _rejected("파일 보내기를 선언한 connector 가 아니다", 404)
    limit = _encoded_size(declared["max_bytes"])
    length = getattr(request, "headers", {}).get("content-length", "")
    if length.isdigit() and int(length) > limit + BODY_ROOM_BYTES:
        return _rejected("파일이 크기 상한을 넘는다", 413)
    body = await _json_object(request)
    if (body is None or "values" not in body or set(body) - REQUEST_VALUE_KEYS != {"file"}
            or not isinstance(body["file"], dict) or set(body["file"]) != FILE_KEYS
            or any(not isinstance(value, str) or not value for value in body["file"].values())):
        return _rejected("file 과 values 만 필요하다")
    if len(body["file"]["content_base64"]) > limit:
        return _rejected("파일이 크기 상한을 넘는다", 413)
    try:
        env = dict(_binding_env(manifest, body))
    except Exception as error:
        logger.warning("dashboard-profile-api: 플러그인 %s 의 파일 보내기 값을 읽지 못했다: %s", connector_id, type(error).__name__)
        return failed("unavailable")
    server = manifest["server"]
    env.update({name: server["env"][name] for name in manifest["operator_env"]})
    # 파일은 인자로만 준다. 사용자 첨부와 출력 디렉터리, 브라우저에는 닿지 않는다.
    for key in ("owner_attachments_env", "owner_output_env", "owner_browser_env"):
        if manifest[key] is not None:
            env[manifest[key]] = ""
    env["PATH"] = os.path.dirname(server["command"])
    problem = _mcp_sdk_problem()
    if problem is not None:
        logger.warning("dashboard-profile-api: mcp SDK %s 로는 플러그인 도구를 부르지 않는다: %s", _mcp_sdk_version(), problem)
        return failed("unavailable")
    if connector_run._connector_calls >= connector_run.CONNECTOR_CALL_LIMIT:
        return failed("unavailable")
    connector_run._connector_calls += 1
    progress = {"sent": False}
    try:
        answer = await asyncio.wait_for(_send(manifest, declared["tool"], body["file"], env, progress),
                                        connector_run.CONNECTOR_EXECUTE_TIMEOUT_SECONDS)
    except Exception as error:
        # 예외 본문에는 자식의 출력이 섞일 수 있다. 종류만 남긴다.
        logger.warning("dashboard-profile-api: 플러그인 %s 의 파일 보내기가 실패했다: %s sent=%s (mcp SDK %s)", connector_id,
                       ", ".join(sorted(set(_leaf_error_types(error)))), progress["sent"], _mcp_sdk_version())
        return _rejected("도구 호출 뒤에 실패해 실행 결과를 모른다", 504) if progress["sent"] else failed("unavailable")
    finally:
        connector_run._connector_calls -= 1
    if answer.get("error") == OUTCOME_UNKNOWN:
        return JSONResponse({"detail": "도구가 실행 결과를 모른다고 답했다", "code": answer["code"]}, status_code=504)
    return JSONResponse(answer, status_code=200)


async def _send(manifest: dict, tool: str, file: dict, env: dict, progress: dict) -> dict:
    """한 번 붙어 선언한 도구만 부른다. 서버가 그 도구를 내지 않으면 부르지 않는다."""
    async with _open_connector_session(manifest, env, connector_run.CONNECTOR_EXECUTE_TIMEOUT_SECONDS) as session:
        listed = await session.list_tools()
        if sum(item.name == tool for item in listed.tools) != 1:
            return {"ok": False, "error": "unavailable"}
        progress["sent"] = True
        return _connector_execute_answer(manifest, await session.call_tool(tool, file))
