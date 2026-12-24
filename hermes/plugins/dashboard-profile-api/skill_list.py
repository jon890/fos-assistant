"""Hermes 스킬 목록에 profile 이 기록한 플러그인 설치 출처를 더한다."""

import asyncio
import json

from .common import _failure_kind, logger
from .connector.guard.core import _strict_json
from .connector_manifest import _connector_manifest
from .connector_schema import CONNECTOR_STATE
from .connector_state import PROFILE_SKILLS_DIR, _connector_state


def _skill_owners(profile):
    from hermes_cli.profiles import get_profile_dir

    directory = get_profile_dir(profile)
    try:
        state = _connector_state(_strict_json((directory / CONNECTOR_STATE).read_bytes()))
    except FileNotFoundError:
        return {}

    owners = {}
    for plugin, entry in state.items():
        owned = [name for name in entry["skills"]
                 if (directory / PROFILE_SKILLS_DIR / name / "SKILL.md").is_file()]
        if owned:
            manifest = _connector_manifest(plugin)
            title = manifest["title"] if manifest else plugin
            owners.update((name, (plugin, title)) for name in owned)
    return owners


async def _with_skill_owners(profile, response):
    from starlette.responses import JSONResponse

    try:
        owners = await asyncio.to_thread(_skill_owners, profile)
    except Exception as error:
        logger.warning("dashboard-profile-api: 스킬 설치 출처를 읽지 못했다: %s", _failure_kind(error))
        return response
    if not owners:
        return response

    raw = b"".join([chunk async for chunk in response.body_iterator])
    try:
        payload = json.loads(raw)
        if isinstance(payload, list):
            for skill in payload:
                name = skill.get("name") if isinstance(skill, dict) else None
                if isinstance(name, str) and name in owners:
                    skill["connector_id"], skill["connector_title"] = owners[name]
        headers = dict(response.headers)
        headers.pop("content-length", None)
        return JSONResponse(payload, headers=headers)
    except (ValueError, TypeError) as error:
        logger.warning("dashboard-profile-api: 스킬 목록에 설치 출처를 더하지 못했다: %s", _failure_kind(error))

        async def original_body():
            yield raw

        response.body_iterator = original_body()
        return response
