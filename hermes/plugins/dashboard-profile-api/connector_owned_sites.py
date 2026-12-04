"""플러그인이 맡는 사이트(`owned_sites`) 선언을 검사한다.

그 서비스 전체를 공식 길로 맡는 플러그인만 사이트를 적는다. 적은 호스트와 그 아래 호스트를 맡고, Control Plane 은 그 사이트로 가는 연결 요청을
브라우저 대신 그 플러그인으로 보낸다(docs/features/connectors/chat-service-connection/design.md 의 「PR2 맡는 사이트」).
틀린 선언은 그 칸만 버리고 플러그인은 남긴다.
"""

from __future__ import annotations

import re

from .common import logger

# Control Plane 의 사이트 모양 검사(`BlockedSites.SITE`)와 같은 식이다. 소문자 호스트이고 라벨이 둘 이상이다.
OWNED_SITE_RE = re.compile(r"(?=.{1,253}$)([a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?\.)+[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?")
OWNED_SITES_MAX = 20


def _owned_sites(connector_id: str, declared: dict, owner_browser_env: str | None) -> tuple[str, ...]:
    """선언의 `owned_sites` 다. 없으면 빈 튜플이고, 틀리면 경고 한 줄을 남기고 칸만 버린다.

    「내 브라우저」 를 쓰는 플러그인(`owner_browser_env`)은 사이트를 맡지 않는다. 맡으면 비서의 브라우저 도구가 그 사이트를 쓰지 못한다.
    """
    declared_sites = declared.get("owned_sites")
    if declared_sites is None:
        return ()
    if owner_browser_env is not None:
        logger.warning("dashboard-profile-api: %s 의 owned_sites 를 쓰지 않는다: owner_browser_env 와 함께 쓸 수 없다", connector_id)
        return ()
    if (not isinstance(declared_sites, list) or len(declared_sites) > OWNED_SITES_MAX
            or any(not isinstance(site, str) or not OWNED_SITE_RE.fullmatch(site) for site in declared_sites)):
        logger.warning("dashboard-profile-api: %s 의 owned_sites 를 쓰지 않는다: 소문자 호스트 이름 목록이 아니다", connector_id)
        return ()
    return tuple(dict.fromkeys(declared_sites))


def _catalog_owned_sites(manifests) -> dict[str, list[str]]:
    """플러그인마다 카탈로그에 낼 맡는 사이트다. 두 플러그인이 같은 호스트를 적으면 둘 다 그 호스트를 뺀다."""
    owners: dict[str, set[str]] = {}
    for manifest in manifests:
        for site in manifest.get("owned_sites", ()):
            owners.setdefault(site, set()).add(manifest["id"])
    shared = {site for site, ids in owners.items() if len(ids) > 1}
    for site in sorted(shared):
        logger.warning("dashboard-profile-api: 여러 플러그인이 같은 사이트 %s 를 맡아 모두 뺀다: %s", site, ", ".join(sorted(owners[site])))
    return {manifest["id"]: [site for site in manifest.get("owned_sites", ()) if site not in shared] for manifest in manifests}


def _with_catalog_owned_sites(manifests) -> list[dict]:
    """카탈로그 응답을 만들 manifest 에 겹침을 뺀 맡는 사이트(`catalog_owned_sites`)를 붙인 복사본이다."""
    manifests = list(manifests)
    owned = _catalog_owned_sites(manifests)
    return [{**manifest, "catalog_owned_sites": owned[manifest["id"]]} for manifest in manifests]
