"""대화 뒤에 혼자 도는 되돌아보기(background review) 호출을 모든 profile 에서 끈다.

Hermes 는 답을 끝낸 뒤 기억과 스킬을 돌아보려고 모델을 더 부른다. 사용자가 시킨 답이 아니라 끈다(사용자 결정 2026-12-24).
설정이 없으면 켜지므로 새 profile 은 틀이 끄고, 이미 있는 profile 은 기동 때 여기서 끈다.
계약은 `hermes/docs/contract/settings-api.md` 의 「대화 뒤의 되돌아보기」 가 갖는다.
"""

from __future__ import annotations

import yaml

from .common import _atomic_private_write, logger


def _with_review_off(config: dict) -> dict:
    """`auxiliary.background_review.enabled` 를 거짓으로 둔 설정이다. 이미 거짓이면 그대로 돌려준다.

    객체가 아닌 값은 Hermes 가 빈 설정으로 보고 켜므로 새 객체로 바꾼다. 다른 보조 호출의 설정은 그대로 둔다.
    """
    auxiliary = config.get("auxiliary")
    auxiliary = auxiliary if isinstance(auxiliary, dict) else {}
    review = auxiliary.get("background_review")
    review = review if isinstance(review, dict) else {}
    if review.get("enabled") is False:
        return config
    return {**config, "auxiliary": {**auxiliary, "background_review": {**review, "enabled": False}}}


def _migrate_background_review() -> dict:
    """기동 때 모든 profile 의 되돌아보기를 끈다. 수를 담은 dict 를 돌려준다.

    `register` 가 경로를 감싸기 전에 부른다. 그래서 요청과 겹치지 않는다. 다시 돌려도 바뀌는 것이 없다.
    예외를 밖으로 내지 않는다. 기동은 이어 간다.
    """
    counts = {"changed": 0, "kept": 0, "unreadable": 0}
    try:
        from hermes_cli.profiles import get_profile_dir, list_profile_names

        names = sorted(list_profile_names())
    except Exception as error:
        logger.warning("dashboard-profile-api: 되돌아보기 끄기가 profile 목록을 읽지 못했다: %s", type(error).__name__)
        return counts
    for name in names:
        try:
            path = get_profile_dir(name) / "config.yaml"
            if path.is_symlink() or not path.is_file():
                continue
            saved = yaml.safe_load(path.read_bytes()) or {}
            if not isinstance(saved, dict):
                raise ValueError("profile 설정이 객체가 아니다")
            updated = _with_review_off(saved)
            if updated is saved:
                counts["kept"] += 1
                continue
            _atomic_private_write(path, yaml.safe_dump(updated, sort_keys=False, allow_unicode=True).encode())
            counts["changed"] += 1
        except Exception as error:
            logger.warning("dashboard-profile-api: 되돌아보기 끄기가 profile 설정을 다루지 못했다: %s", type(error).__name__)
            counts["unreadable"] += 1
    logger.info("dashboard-profile-api: 되돌아보기 끄기: 바꿈 %d, 그대로 %d, 읽지 못함 %d",
                counts["changed"], counts["kept"], counts["unreadable"])
    return counts
