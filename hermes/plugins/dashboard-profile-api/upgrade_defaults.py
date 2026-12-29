"""Hermes 의 새 기본 기능을 관리하는 profile 에서 명시적으로 끈다."""

from .common import _rewrite_profile_configs


_DISABLED_DEFAULTS = {
    "approvals": "shared_chat_always",
    "cron": "proactive",
    "dashboard": "replay_coalesce_deltas",
}


def _with_upgrade_defaults(config: dict) -> dict:
    updated = config.copy()
    for section, key in _DISABLED_DEFAULTS.items():
        saved = config.get(section)
        saved = saved if isinstance(saved, dict) else {}
        updated[section] = {**saved, key: False}
    return updated


def _migrate_upgrade_defaults() -> dict:
    return _rewrite_profile_configs("Hermes 기본 기능 끄기", lambda name, saved: _with_upgrade_defaults(saved))
