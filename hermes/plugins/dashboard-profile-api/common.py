from __future__ import annotations

import datetime
import json
import logging
import os
import pathlib
import re
import stat
import tempfile
import traceback
from typing import Optional


logger = logging.getLogger(__package__)

# Hermes 의 `hermes_constants.PROFILE_ID_RE` 와 같은 규칙이다. 경로에서 온 이름을 파일 경로로 쓰기 전에 본다.
PROFILE_NAME_RE = re.compile(r"^[a-z0-9][a-z0-9_-]{0,63}$")

# 토큰으로 만든 profile 에 쓰는 설정 틀이다. `hermes/bundle.sh` 가 이 파일 옆에 둔다.
PLUGIN_DIR = pathlib.Path(__file__).resolve().parent

# 이 토큰으로 만든 profile 이라는 표식이다. 지우기 판정이 이 파일 하나를 본다.
MANAGED_MARKER = ".fos-assistant-managed"
# 운영자가 사람이 만든 profile 에 두는 표식이다. 그 profile 이 플러그인의 바인딩 설치를 받는다는 뜻이다.
# 이 plugin 은 이 파일을 쓰지 않는다(ADR-20261204 / connector-binding).
CONNECTOR_HOST_MARKER = ".fos-connector-host"
# Control Plane MCP 서버 이름이다.
CONTROL_PLANE_MCP = "fos-assistant"

# PUT /api/env 로 쓸 수 있는 기본 key 다. Control Plane 이 profile 마다 넣는 값만 둔다.
# 플러그인 key 는 여기 두지 않는다. 카탈로그 manifest 의 `fields[].env` 로 요청마다 계산한다.
BASE_ENV_KEYS = frozenset({"API_SERVER_KEY", "API_SERVER_MODEL_NAME", "MCP_FOS_ASSISTANT_API_KEY"})

# 올린 스킬 이름이다. fos-assistant 의 스킬 이름 규칙보다 넓어 Hermes 기본 스킬도 켜고 끌 수 있다.
SKILL_NAME_RE = re.compile(r"^[a-z0-9][a-z0-9._-]{0,63}$")

# Control Plane 이 올린 스킬을 두는 루트의 Hermes 컨테이너 쪽 경로다. Compose 가 준다.
SKILL_ROOT_ENV = "FOS_ASSISTANT_SKILL_AGENT_ROOT"


# `_warn_once` 가 이미 남긴 (점검 이름, 예외 종류) 짝이다. 종류가 끝없이 늘지 않게 상한을 둔다.
_WARNED_ONCE: set = set()
WARNED_ONCE_MAX = 256


def _failure_kind(error: BaseException) -> str:
    """로그에 남길 예외 종류와 그 예외가 난 자리다. 예: `KeyError@product_page.py:271`.

    예외 메시지와 인자는 칸 값이나 설정 파일의 줄을 담을 수 있어 넣지 않는다.
    자리는 이 plugin 파일 가운데 예외에 가장 가까운 프레임이고, 그런 프레임이 없으면 가장 안쪽 프레임이다.
    plugin 파일은 plugin 폴더 기준 경로로 적는다. 하위 패키지의 파일 이름이 서로 같을 수 있다.
    던지지 않은 예외는 자리가 없어 종류만 낸다.
    """
    frames = [(frame.f_code.co_filename, line) for frame, line in traceback.walk_tb(error.__traceback__)]
    root = str(PLUGIN_DIR) + os.sep
    own = [(path[len(root):], line) for path, line in ((os.path.realpath(name), line) for name, line in frames)
           if path.startswith(root)]
    found = (own or frames or [None])[-1]
    kind = type(error).__name__
    return kind if found is None else "%s@%s:%d" % (kind, found[0] if own else os.path.basename(found[0]), found[1])


def _warn_once(check: str, error: BaseException) -> None:
    """같은 점검의 같은 실패를 이 프로세스에서 한 번만 경고한다. 상태 확인처럼 요청마다 도는 점검이 쓴다."""
    key = (check, _failure_kind(error))
    if key in _WARNED_ONCE or len(_WARNED_ONCE) >= WARNED_ONCE_MAX:
        return
    _WARNED_ONCE.add(key)
    logger.warning("dashboard-profile-api: %s 점검이 실패했다: %s", check, key[1])


def _rejected(detail: str, status_code: int = 400):
    from starlette.responses import JSONResponse

    return JSONResponse({"detail": detail}, status_code=status_code)


async def _json_object(request):
    """본문을 JSON 객체로 읽는다. 객체가 아니면 None 이다."""
    try:
        body = await request.json()
    except (ValueError, UnicodeDecodeError):
        return None
    return body if isinstance(body, dict) else None


def _skill_root() -> Optional[pathlib.Path]:
    raw = os.environ.get(SKILL_ROOT_ENV, "").strip()
    if not raw or not os.path.isabs(raw):
        return None
    return pathlib.Path(raw)


def _profile_rejection(profile, request) -> Optional[object]:
    """profile 이름과 query 를 본다. 문제가 있으면 거절 응답이다. 존재 여부는 보지 않는다."""
    if not isinstance(profile, str) or profile == "default" or not PROFILE_NAME_RE.match(profile):
        return _rejected("기본 profile 또는 잘못된 profile 이다")
    query_profiles = request.query_params.getlist("profile")
    if len(query_profiles) > 1 or (query_profiles and query_profiles[0] != profile):
        return _rejected("query 와 본문의 profile 이 다르다")
    return None


def _missing_profile(profile: str) -> Optional[object]:
    """없는 profile 이면 404 응답이다. 확인하지 못하면 예외를 낸다."""
    from hermes_cli.profiles import profile_exists

    return None if profile_exists(profile) else _rejected("없는 profile 이다", 404)


def _env_value(env_text: str, key: str) -> str:
    """profile `.env` 본문에서 그 key 의 마지막 값을 읽는다. 없으면 빈 문자열이다.

    `_env_line` 이 쓴 줄을 그대로 되돌린다. 큰따옴표 안의 `\\"` 와 `\\\\` 를 풀고, 작은따옴표 안은 그대로 읽는다.
    이름을 찾는 규칙은 `_env_line_key` 와 같아 `export KEY=` 꼴과 `=` 둘레의 공백도 받는다.
    """
    values = []
    for line in env_text.splitlines():
        if _env_line_key(line) != key:
            continue
        raw = line.partition("=")[2].strip()
        if len(raw) >= 2 and raw[0] == '"':
            value, index = [], 1
            while index < len(raw) and raw[index] != '"':
                if raw[index] == "\\" and index + 1 < len(raw) and raw[index + 1] in '"\\':
                    index += 1
                value.append(raw[index])
                index += 1
            values.append("".join(value))
        elif len(raw) >= 2 and raw[0] == "'" and raw.find("'", 1) > 0:
            values.append(raw[1:raw.find("'", 1)])
        else:
            values.append(raw)
    return values[-1] if values else ""


def _atomic_private_write(path: pathlib.Path, value: bytes) -> None:
    try:
        original = path.lstat()
    except FileNotFoundError:
        original = None

    fd, raw = tempfile.mkstemp(prefix=".connector-", dir=path.parent)
    temp = pathlib.Path(raw)
    try:
        with os.fdopen(fd, "wb") as handle:
            handle.write(value)
            if original is not None and stat.S_ISREG(original.st_mode):
                handle.flush()
                current = os.fstat(fd)
                if (current.st_uid, current.st_gid) != (original.st_uid, original.st_gid):
                    os.fchown(fd, original.st_uid, original.st_gid)
                # 쓰기나 소유자 변경이 특수 권한 비트를 지울 수 있어 권한은 마지막에 적용한다.
                os.fchmod(fd, stat.S_IMODE(original.st_mode))
        os.replace(temp, path)
    finally:
        temp.unlink(missing_ok=True)


def _rewrite_profile_configs(label: str, convert) -> dict:
    """기동 때 모든 profile 의 `config.yaml` 을 `convert(이름, 설정)` 이 돌려준 설정으로 맞춘다. 수를 담은 dict 를 돌려준다.

    `register` 가 경로를 감싸기 전에 부른다. 그래서 요청과 겹치지 않는다. 값이 같으면 파일을 쓰지 않는다.
    예외를 밖으로 내지 않는다. 다루지 못한 profile 은 세고 나머지와 기동은 이어 간다.
    """
    counts = {"changed": 0, "kept": 0, "unreadable": 0}
    try:
        import yaml
        from hermes_cli.profiles import get_profile_dir, list_profile_names

        names = sorted(list_profile_names())
    except Exception as error:
        logger.warning("dashboard-profile-api: %s: profile 목록을 읽지 못했다: %s", label, type(error).__name__)
        return counts
    for name in names:
        try:
            path = get_profile_dir(name) / "config.yaml"
            if path.is_symlink() or not path.is_file():
                continue
            saved = yaml.safe_load(path.read_bytes()) or {}
            if not isinstance(saved, dict):
                raise ValueError("profile 설정이 객체가 아니다")
            updated = convert(name, saved)
            if updated == saved:
                counts["kept"] += 1
                continue
            _atomic_private_write(path, yaml.safe_dump(updated, sort_keys=False, allow_unicode=True).encode())
            counts["changed"] += 1
        except Exception as error:
            logger.warning("dashboard-profile-api: %s: profile 설정을 다루지 못했다: %s", label, type(error).__name__)
            counts["unreadable"] += 1
    logger.info("dashboard-profile-api: %s: 바꿈 %d, 그대로 %d, 읽지 못함 %d",
                label, counts["changed"], counts["kept"], counts["unreadable"])
    return counts


def _env_line_key(line: str) -> str:
    """`.env` 한 줄이 값을 주는 이름이다. Hermes 의 `.env` 읽기처럼 `export` 와 `=` 둘레의 공백을 받는다."""
    stripped = line.strip()
    if stripped.startswith("export "):
        stripped = stripped[7:].lstrip()
    key, separator, _ = stripped.partition("=")
    return key.strip() if separator else ""


def _env_line(key: str, value: str) -> str:
    """Hermes 의 `.env` 쓰기와 같은 모양의 한 줄이다. dotenv 에서 뜻이 있는 글자가 있으면 따옴표로 감싼다."""
    if value and ("#" in value or '"' in value or "'" in value or any(ch.isspace() for ch in value)):
        value = '"%s"' % value.replace("\\", "\\\\").replace('"', '\\"')
    return "%s=%s\n" % (key, value)


def _write_managed_marker(profile_dir: pathlib.Path) -> None:
    marker = profile_dir / MANAGED_MARKER
    marker.write_text(
        json.dumps({
            "created_by": "fos-assistant-control-plane",
            "created_at": datetime.datetime.now(datetime.timezone.utc).isoformat(timespec="seconds"),
        }) + "\n",
        encoding="utf-8",
    )
    os.chmod(marker, 0o644)
