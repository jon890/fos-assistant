"""플러그인의 버전과 최근 바뀐 점을 읽는다(docs/features/connectors/plugin-version/design.md).

버전은 정의 파일의 `version` 칸, 바뀐 점은 플러그인 root 의 `CHANGELOG.md` 다.
변경 기록의 꼴은 `hermes/connectors/README.md` 의 「버전과 바뀐 점」 이 소유한다.
같은 규칙을 Control Plane 의 `ConnectorReleases` 가 다시 본다. 한쪽을 바꾸면 다른 쪽도 바꾼다.
"""

from __future__ import annotations

import datetime
import os
import pathlib
import re
import stat

from .connector_appearance import _connector_link

VERSION_RE = re.compile(r"(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)")
CHANGELOG = "CHANGELOG.md"
CHANGELOG_MAX_BYTES = 64 * 1024
CHANGES_MAX = 3
CHANGE_ITEMS_MAX = 10
CHANGE_ITEM_MAX_CHARS = 300

_HEADING_RE = re.compile(r"## (?:\[([^\]]*)\]|(\S+)) - (\d{4}-\d{2}-\d{2})")
_CONTROL_RE = re.compile(r"[\x00-\x1f\x7f-\x9f\u2028\u2029]")


def _version_key(version: str) -> tuple[int, int, int]:
    major, minor, patch = (int(part) for part in version.split("."))
    return major, minor, patch


def _plugin_version(manifests: list[dict]) -> str | None:
    """`version` 칸이 있는 첫 정의의 값이다. 어디에도 없으면 None, 그 칸이 꼴에 맞지 않으면 예외다.

    틀린 칸에서 뒤 정의로 넘어가지 않는다. 작성자가 적은 값을 다른 파일의 값으로 바꿔 보이지 않기 위해서다.
    """
    for manifest in manifests:
        if "version" in manifest:
            version = manifest["version"]
            if not isinstance(version, str) or not VERSION_RE.fullmatch(version):
                raise ValueError("version 은 0.2.0 같은 숫자 세 자리다")
            return version
    return None


def _read_changelog_text(root: pathlib.Path) -> str | None:
    """`CHANGELOG.md` 를 읽는다. 없으면 None, 링크이거나 크거나 UTF-8 이 아니면 예외다."""
    path = root / CHANGELOG
    if not os.path.lexists(path):
        return None
    # `root` 는 링크가 없음을 앞에서 확인했다. 그러므로 푼 경로가 같으면 경로의 어느 조각도 링크가 아니다.
    if path.resolve() != path or not path.is_file():
        raise ValueError("CHANGELOG.md 가 링크 없는 파일이 아니다")
    try:
        descriptor = os.open(path, os.O_RDONLY | os.O_NOFOLLOW | os.O_NONBLOCK)
    except OSError:
        raise ValueError("CHANGELOG.md 가 링크 없는 파일이 아니다") from None
    with os.fdopen(descriptor, "rb") as handle:
        if not stat.S_ISREG(os.fstat(handle.fileno()).st_mode):
            raise ValueError("CHANGELOG.md 가 링크 없는 파일이 아니다")
        data = handle.read(CHANGELOG_MAX_BYTES + 1)
    if len(data) > CHANGELOG_MAX_BYTES:
        raise ValueError("CHANGELOG.md 는 %d 바이트 이하다" % CHANGELOG_MAX_BYTES)
    try:
        return data.decode("utf-8")
    except UnicodeDecodeError:
        raise ValueError("CHANGELOG.md 가 UTF-8 이 아니다") from None


def _parse_changes(text: str, version: str) -> list[dict]:
    """변경 기록의 앞 3개 항목을 읽는다. 읽은 범위에서 꼴을 하나라도 어기면 예외다."""
    entries: list[dict] = []
    title_seen = False
    for raw in text.split("\n"):
        line = raw[:-1] if raw.endswith("\r") else raw
        if line.startswith("## "):
            if len(entries) == CHANGES_MAX:
                break
            heading = _HEADING_RE.fullmatch(line)
            if not heading:
                raise ValueError("항목 제목은 '## <버전> - <YYYY-MM-DD>' 다")
            entry_version = heading.group(1) if heading.group(1) is not None else heading.group(2)
            if not VERSION_RE.fullmatch(entry_version):
                raise ValueError("항목 제목의 버전이 숫자 세 자리가 아니다")
            try:
                datetime.date.fromisoformat(heading.group(3))
            except ValueError:
                raise ValueError("항목 제목의 날짜가 실제 날짜가 아니다") from None
            entries.append({"version": entry_version, "date": heading.group(3), "items": []})
        elif not line.strip():
            continue
        elif not entries:
            if title_seen or not line.startswith("# "):
                raise ValueError("첫 항목 앞에는 '# ' 제목 한 줄과 빈 줄만 둔다")
            title_seen = True
        elif line.startswith("- "):
            item = line[2:]
            items = entries[-1]["items"]
            if (not item.strip() or len(item) > CHANGE_ITEM_MAX_CHARS or _CONTROL_RE.search(item)
                    or len(items) == CHANGE_ITEMS_MAX):
                raise ValueError("바뀐 점 줄은 항목마다 %d줄 이하, 한 줄 %d자 이하의 제어 문자 없는 글이다"
                                 % (CHANGE_ITEMS_MAX, CHANGE_ITEM_MAX_CHARS))
            items.append(item)
        else:
            raise ValueError("항목 본문에는 '- ' 로 시작하는 줄과 빈 줄만 둔다")
    if not entries:
        raise ValueError("변경 기록에 항목이 없다")
    if any(not entry["items"] for entry in entries):
        raise ValueError("항목마다 바뀐 점 줄이 하나 이상 있다")
    if entries[0]["version"] != version:
        raise ValueError("첫 항목의 버전이 플러그인 버전과 다르다")
    keys = [_version_key(entry["version"]) for entry in entries]
    if any(newer <= older for newer, older in zip(keys, keys[1:])):
        raise ValueError("항목은 버전이 새것부터 줄어든다")
    return entries


def _read_changes(root: pathlib.Path, version: str | None) -> list[dict] | None:
    """최근 3개 버전의 바뀐 점이다. 버전이나 변경 기록이 없으면 None, 꼴이 틀리면 예외다.

    버전이 없으면 첫 항목을 맞춰 볼 수 없어 읽지 않는다. 예외 글에 경로와 내용을 넣지 않는다. 로그로 나가기 때문이다.
    """
    if version is None:
        return None
    text = _read_changelog_text(root)
    if text is None:
        return None
    return _parse_changes(text, version)


# 카탈로그 항목에 값이 있을 때만 넣는 칸이다. 옛 Control Plane 은 읽지 않는다(rule-66).
RELEASE_FIELDS = ("version", "changes", "changelog_url")


def _release_fields(read, manifests: list[dict], root: pathlib.Path, declared: dict) -> dict:
    """버전과 바뀐 점, 기록 주소를 카드 칸으로 읽는다. `read(name, reader)` 가 틀린 칸만 None 으로 비운다.

    `declared` 는 `assistant.json` 의 선언이다. 표준 플러그인은 선언에서 만든 값이라 기록 주소가 없다.
    """
    version = read("version", lambda: _plugin_version(manifests))
    return {"version": version, "changes": read("changes", lambda: _read_changes(root, version)),
            "changelog_url": read("changelog_url", lambda: _connector_link(declared.get("changelog_url")))}
