"""연결 칸 값 검사와 옛 보관 파일 디렉터리의 자리다(docs/features/platform/user-secret-store/design.md 의 「값 보관」).

연결 값은 Control Plane 데이터베이스에만 있다. 대시보드는 보관 파일과 OAuth 파일을 쓰지도 읽지도 세지도 않는다.
옛 디렉터리의 자리는 실행 공간의 마운트가 그 디렉터리와 겹치는지 보는 데만 쓴다(`sandbox_connector_mount.py`).
"""

from __future__ import annotations

import pathlib
import re


# 옛 보관 파일 디렉터리다. 대시보드의 Hermes 루트 아래다(ADR-083).
CONNECTOR_VAULT_DIR = "connector-vault"


def _vault_dir() -> pathlib.Path:
    """옛 보관 파일 디렉터리다. 대시보드의 Hermes 루트 아래다."""
    from hermes_constants import get_default_hermes_root

    return pathlib.Path(get_default_hermes_root()) / CONNECTOR_VAULT_DIR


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
