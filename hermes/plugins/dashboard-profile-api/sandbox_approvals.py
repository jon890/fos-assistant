from __future__ import annotations


# 실행 공간의 승인 대기는 Control Plane 의 도구 판정으로 대신한다. Hermes Runs API 는 승인 알림 경로를
# 등록하므로 unattended_mode 만으로 셸과 파일 쓰기의 승인 대기를 없앨 수 없다.
APPROVAL_MODE_KEY = "mode"
UNATTENDED_APPROVAL_KEY = "unattended_mode"


def _with_sandbox_approvals(saved: dict, updated: dict) -> dict:
    """docker `terminal:` 을 쓰는 같은 쓰기에서 Hermes 의 사람 승인 대기를 끈다.

    `mode` 는 `off`, `unattended_mode` 는 `approve` 로 덮고 `deny`, `timeout` 등 나머지 키는 순서까지 유지한다.
    인자는 바꾸지 않고 새 설정을 돌려준다.
    """
    previous = saved.get("approvals")
    # 키가 없거나 값이 비었을 때(None)만 빈 객체로 본다. `false`, `[]` 같은 값을 덮어쓰지 않는다.
    if previous is None:
        previous = {}
    elif not isinstance(previous, dict):
        raise ValueError("approvals 설정이 객체가 아니다")
    approvals = {**previous, APPROVAL_MODE_KEY: "off", UNATTENDED_APPROVAL_KEY: "approve"}
    return {**updated, "approvals": approvals}
