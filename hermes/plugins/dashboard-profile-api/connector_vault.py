"""옛 보관 파일 디렉터리에 남은 파일과 연결 칸 값 검사다(docs/features/platform/user-secret-store/design.md 의 「PR3c 구현 개정」).

연결 값은 Control Plane 데이터베이스에만 있다. 대시보드는 보관 파일과 OAuth 파일을 쓰지도 읽지도 않고, 그 파일을 풀 key 도 없다.
옮기기가 남은 대상 없이 끝난 뒤에 남은 파일은 기동 때 세어 경고만 하고 지우지 않는다. 운영이 확인하고 지운다.
연결 값 purge 는 Control Plane 이 값을 옮긴 연결의 남은 파일을 이름으로 지운다. 파일 내용은 읽지 않는다.
"""

from __future__ import annotations

import pathlib
import re

from .common import logger


# 옛 보관 파일 디렉터리다. 대시보드의 Hermes 루트 아래다(ADR-083).
CONNECTOR_VAULT_DIR = "connector-vault"
# 연결 하나가 남겼을 수 있는 파일의 끝이다. 보관 파일, 대기 보관 파일, OAuth 파일, 대기 OAuth 파일 순서다.
VAULT_FILE_SUFFIXES = (".json", ".pending", ".oauth", ".oauth.pending")
VAULT_FILE_RE = re.compile(r"^c[1-9][0-9]{0,18}(\.json|\.pending|\.oauth|\.oauth\.pending)\Z")
# 옛 보관 파일 쓰기가 남긴 임시 파일의 앞부분이다. 쓰는 중에 프로세스가 죽었으면 평문일 수 있다.
VAULT_TEMP_PREFIX = ".connector-"
# 기동 로그에 남기는 수의 이름이다. 운영은 배포 뒤 모두 0 인지 본다.
LEFTOVER_COUNTS = {".json": "vault", ".pending": "vault_pending", ".oauth": "oauth", ".oauth.pending": "oauth_pending"}


def _vault_dir() -> pathlib.Path:
    """옛 보관 파일 디렉터리다. 대시보드의 Hermes 루트 아래다."""
    from hermes_constants import get_default_hermes_root

    return pathlib.Path(get_default_hermes_root()) / CONNECTOR_VAULT_DIR


def _vault_file_paths(vault: str) -> list:
    """그 연결이 남겼을 수 있는 파일의 경로다. `VAULT_FILE_SUFFIXES` 순서다. 내용은 읽지 않는다.

    디렉터리나 파일이 링크이거나 이름이 틀리면 `ValueError` 다. 메시지에 경로가 없다.
    """
    from .connector_schema import VAULT_ID_RE

    if not VAULT_ID_RE.match(vault):
        raise ValueError("연결 id 가 올바르지 않다")
    directory = _vault_dir()
    paths = [directory / (vault + suffix) for suffix in VAULT_FILE_SUFFIXES]
    if directory.is_symlink() or any(path.is_symlink() for path in paths):
        raise ValueError("보관 파일 경로에 심볼릭 링크가 있다")
    return paths


def _remove_vault_files(vault: str) -> int:
    """그 연결의 남은 보관 파일, 대기 보관 파일, OAuth 파일, 대기 OAuth 파일을 지운다. 지운 수다. 내용은 읽지 않는다."""
    removed = 0
    for path in _vault_file_paths(vault):
        if path.exists():
            path.unlink()
            removed += 1
    return removed


def _count_vault_leftovers() -> dict:
    """기동 때 옛 보관 파일 디렉터리에 남은 파일을 센다. 지우지 않는다. 값과 경로, 파일 이름은 로그에 싣지 않는다.

    하나라도 있으면 경고 한 줄이고, 없으면 안내 한 줄이다. 남은 파일은 Control Plane 이 옮기지 못한 Hermes 쪽 값이다.
    대시보드는 그 파일을 풀 key 가 없어 값을 내주는 데 쓰지 않는다(스펙 DECISION18). 수를 담은 dict 를 돌려준다.
    """
    counts = dict.fromkeys((*LEFTOVER_COUNTS.values(), "temp", "other"), 0)
    directory = _vault_dir()
    if directory.is_symlink():
        logger.warning("dashboard-profile-api: 옛 보관 파일 디렉터리가 링크라 남은 파일을 세지 않았다")
        return counts
    names = [entry.name for entry in directory.iterdir()] if directory.is_dir() else []
    for name in names:
        match = VAULT_FILE_RE.match(name)
        if match is not None:
            counts[LEFTOVER_COUNTS[match.group(1)]] += 1
        elif name.startswith(VAULT_TEMP_PREFIX):
            counts["temp"] += 1
        else:
            counts["other"] += 1
    line = ("보관 파일 %d, 대기 보관 파일 %d, OAuth 파일 %d, 대기 OAuth 파일 %d, 임시 파일 %d, 그 밖의 파일 %d"
            % (counts["vault"], counts["vault_pending"], counts["oauth"], counts["oauth_pending"], counts["temp"],
               counts["other"]))
    if any(counts.values()):
        logger.warning("dashboard-profile-api: 옛 보관 파일 디렉터리에 옮기지 못한 Hermes 쪽 값이 남았다. 지우지 않는다: %s", line)
    else:
        logger.info("dashboard-profile-api: 옛 보관 파일 디렉터리에 남은 파일: %s", line)
    return counts


def _field_values(manifest: dict, values, oauth: bool = False) -> dict | None:
    """칸 값을 manifest 의 칸으로 검사한다. 맞으면 빈 선택 칸을 뺀 값이고, 틀리면 None 이다.

    모르는 키, 문자열이 아닌 값, 두 줄 이상인 값을 받지 않는다. 필수 칸은 비어 있지 않아야 한다.
    형식은 `call` 과 같게 본다. 비운 선택 칸은 형식을 보지 않는다.
    `oauth` 가 참이면 단추로 채우는 칸(`oauth.fields`)을 선택 칸으로 본다(docs/features/connectors/connector-oauth/design.md 의 「선언」).
    """
    if not isinstance(values, dict):
        return None
    button = set(manifest["oauth"]["fields"]) if oauth and manifest.get("oauth") else set()
    fields = {field["key"]: ({**field, "required": False} if field["key"] in button else field)
              for field in manifest["fields"]}
    kept = {}
    for key, value in values.items():
        field = fields.get(key)
        if field is None or not isinstance(value, str) or any(ch in value for ch in "\r\n\0"):
            return None
        required = field.get("required", True)
        if "pattern" in field and (value or required) and not re.fullmatch(field["pattern"], value):
            return None
        if value:
            kept[key] = value
    if any(field.get("required", True) and key not in kept for key, field in fields.items()):
        return None
    return kept
