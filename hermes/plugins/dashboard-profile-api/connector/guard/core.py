"""보호 선언과 바인딩 지원을 검증한다. 금융 도구의 exclude는 이 단계에서 풀지 않는다."""

from __future__ import annotations

import hashlib
import json
import os
import re
import urllib.request
import urllib.error
import uuid

PROTOCOL = "approval-claim-v2"
# 지원 확인 하나의 제한이다. Control Plane 이 답하려고 이 대시보드의 카탈로그를 다시 읽는다.
# 준비 안의 확인은 준비 도구의 한도에서 빠진다. 앞뒤의 상태 조회가 길어지면 Control Plane 의 준비 기한(22초)이 카드를 막는다.
GUARD_SUPPORT_TIMEOUT_SECONDS = 3
EXECUTION_ENV = frozenset({"FOS_APPROVAL_TICKET", "FOS_APPROVAL_ARGS_JSON", "FOS_APPROVAL_CLAIM_URL", "FOS_APPROVAL_RESUME_JSON"})
GUARD_KEYS = {"v", "protocol", "bindingId", "connectionId", "connectionUpdatedAt", "manifestSha256"}
RESERVED = set("orderId symbol market currency side quantity orderAmount price orderType timeInForce status "
               "filledQuantity execution clientOrderId expected_order confirmHighValueOrder userId connectionId tool".split())
HEX = re.compile(r"[0-9a-f]{64}")
IDENTIFIER = re.compile(r"[A-Za-z][A-Za-z0-9_]{0,63}")
NAVIGATION_PAGE = re.compile(r"https://[a-z0-9.-]{1,253}(?::[0-9]{1,5})?/[A-Za-z0-9._~/-]{0,200}")
REVISION = re.compile(r"\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}(?:\.\d{3}(?:\d{3})?)?Z")


def _unique_object(pairs):
    result = {}
    for key, value in pairs:
        if key in result:
            raise ValueError("중복 JSON 키다")
        result[key] = value
    return result


def _strict_json(raw):
    return json.loads(raw, object_pairs_hook=_unique_object,
                      parse_constant=lambda value: (_ for _ in ()).throw(ValueError("JSON 숫자가 아니다")))


async def _guard_request_body(request):
    # 실제 HTTP 본문은 tree 변환 전에 검증한다. 기존 시험 요청은 json()만 제공한다.
    if hasattr(request, "body"):
        try:
            raw = await request.body()
            if len(raw) > 32 * 1024:
                return None
            body = _strict_json(raw)
        except (ValueError, UnicodeError):
            return None
    else:
        body = await request.json()
    return body if isinstance(body, dict) else None


def _guard_manifest(manifest, declared):
    if set(manifest["server"].get("env", {})) & EXECUTION_ENV:
        raise ValueError("실행 전용 env 는 설치에 선언하지 않는다")
    guard = declared.get("execution_guard")
    manifest["execution_guard"] = None
    manifest["execution_guard_manifest_sha256"] = None
    if guard is None:
        return manifest
    if (declared["schema"] != 2 or not isinstance(guard, dict)
            or set(guard) - {"kinds", "navigation", "offer_tool", "consent_args", "purchase_prepare_tool"} != {"protocol", "prepare_tool", "scope_fields", "operations"}
            or guard["protocol"] != PROTOCOL):
        raise ValueError("지원하지 않는 보호 선언이다")
    consent = guard.get("consent_args", [])
    if (not isinstance(consent, list) or len(consent) > 4
            or any(not isinstance(arg, str) or not IDENTIFIER.fullmatch(arg) for arg in consent)
            or len(set(consent)) != len(consent)):
        raise ValueError("consent_args 는 중복 없는 실행 인자 이름이다")
    policies = manifest["tools"]
    prepare = guard["prepare_tool"]
    if not isinstance(prepare, str) or policies.get(prepare, {}).get("risk") != "READ" or policies[prepare]["approval"] != "none":
        raise ValueError("prepare_tool 은 READ/none 도구다")
    operations = guard["operations"]
    if (not isinstance(operations, dict) or not 1 <= len(operations) <= 8
            or any(not isinstance(name, str) or operation not in {"CREATE", "MODIFY", "CANCEL"}
                   for name, operation in operations.items())):
        raise ValueError("operations 는 실행 도구의 동작이다")
    # 도구가 받는 summary 종류다. 선언하지 않은 도구는 일반 주문이다
    kinds = guard.get("kinds")
    if "kinds" in guard and (not isinstance(kinds, dict) or not kinds
                             or any(name not in operations or kind not in {"ORDER", "CONDITIONAL", "CHECKOUT", "PAYMENT"}
                                    for name, kind in kinds.items())):
        raise ValueError("kinds 는 operations 도구의 summary 종류다")
    if "navigation" in guard:
        _guard_navigation(guard["navigation"], _guard_checkout(guard))
    if "offer_tool" in guard:
        _guard_offer_tool(guard, policies)
    if "purchase_prepare_tool" in guard:
        _guard_purchase_prepare_tool(guard, policies)
    # 주문서 준비(CHECKOUT) 도구는 PURCHASE/always 로 만들기만, 나머지는 FINANCIAL/always 다. 한 선언에 섞지 않는다(ADR-20261113 / purchase-checkout).
    checkout = _guard_checkout(guard)
    for name, operation in operations.items():
        kind = (kinds or {}).get(name)
        purchase = kind in {"CHECKOUT", "PAYMENT"}
        if (purchase != checkout or (purchase and operation != "CREATE")
                or policies.get(name, {}).get("risk") != ("PURCHASE" if purchase else "FINANCIAL")
                or policies[name]["approval"] != "always"
                or (kind == "PAYMENT" and (not policies[name].get("control_plane_only") or not guard.get("purchase_prepare_tool")))):
            raise ValueError("operations 는 FINANCIAL/always 도구나 주문서 준비의 PURCHASE/always 도구다")
    fields = guard["scope_fields"]
    public = {field["key"] for field in manifest["fields"] if not field.get("secret", False)}
    args, names = set(), set()
    # 쇼핑 연결에는 계좌 같은 공개 칸이 없어 주문서 준비의 scope 는 비어 있다.
    if not isinstance(fields, list) or len(fields) > 8 or (len(fields) == 0) != checkout:
        raise ValueError("scope_fields 는 1~8개다. 주문서 준비는 빈 배열이다")
    for field in fields:
        if (not isinstance(field, dict) or set(field) != {"arg", "field"}
                or any(not isinstance(value, str) or not IDENTIFIER.fullmatch(value) for value in field.values())
                or field["arg"] in RESERVED or field["arg"] in args or field["field"] in names or field["field"] not in public):
            raise ValueError("scope_fields 는 중복 없는 공개 칸이다")
        args.add(field["arg"])
        names.add(field["field"])
    manifest["execution_guard"] = guard
    manifest["execution_guard_manifest_sha256"] = hashlib.sha256(
        json.dumps(declared, sort_keys=True, ensure_ascii=False, separators=(",", ":"), allow_nan=False).encode("utf-8")).hexdigest()
    return manifest


def _guard_offer_tool(guard, policies):
    """상품 고르기 카드 도구의 선언을 본다(fos-assistant purchase-flow 설계 「PR3 상품 고르기 카드」).

    주문서 준비 선언에만 두고, 사람이 연 대화에서만 도는 READ/none 도구이며 준비 도구와 다른 이름이다.
    Control Plane 이 준비 경로로 이 도구를 부르고 결과를 카드 줄로 남긴다.
    """
    offer = guard["offer_tool"]
    policy = policies.get(offer, {}) if isinstance(offer, str) else {}
    if (not _guard_checkout(guard) or offer == guard["prepare_tool"] or offer in guard["operations"]
            or policy.get("risk") != "READ" or policy.get("approval") != "none" or policy.get("attended_only") is not True):
        raise ValueError("offer_tool 은 주문서 준비 선언의 사람이 연 대화 전용 READ/none 도구다")


def _guard_purchase_prepare_tool(guard, policies):
    tool = guard["purchase_prepare_tool"]
    policy = policies.get(tool, {}) if isinstance(tool, str) else {}
    if (not _guard_checkout(guard) or "navigation" not in guard or tool in {guard["prepare_tool"], guard.get("offer_tool")} or tool in guard["operations"]
            or policy.get("risk") != "READ" or policy.get("approval") != "none"
            or policy.get("attended_only") is not True or policy.get("control_plane_only") is not True
            or list(guard["kinds"].values()).count("PAYMENT") != 1):
        raise ValueError("purchase_prepare_tool 은 시스템의 주문서 읽기 전용 도구다")


def _guard_navigation(navigation, checkout):
    """구매 탭 허락의 선언 모양만 본다(fos-assistant purchase-flow 설계 「PR1 구매 탭 허락」). 판정은 Control Plane 이 한다.

    `checkout_pages` 는 허락을 두지 않을 주문서 주소의 `https://` 앞부분 1~8개, `avoid_labels` 는 막을 단추 이름 낱말 0~16개다.
    주문서 준비 선언에만 둔다.
    """
    pages = navigation.get("checkout_pages") if isinstance(navigation, dict) else None
    labels = navigation.get("avoid_labels") if isinstance(navigation, dict) else None
    if (not checkout or set(navigation) != {"checkout_pages", "avoid_labels"}
            or not isinstance(pages, list) or not 1 <= len(pages) <= 8 or len(set(map(str, pages))) != len(pages)
            or any(not isinstance(page, str) or not NAVIGATION_PAGE.fullmatch(page) for page in pages)
            or not isinstance(labels, list) or len(labels) > 16 or len(set(map(str, labels))) != len(labels)
            or any(not isinstance(label, str) or not 1 <= len(label.strip()) == len(label) <= 40 for label in labels)):
        raise ValueError("navigation 은 주문서 준비의 주문서 주소와 피할 단추 이름이다")


def _guard_checkout(guard):
    """주문서 준비 선언인가. 그 선언의 실행 도구는 모두 PURCHASE 이고 scope 가 없다."""
    kinds = guard.get("kinds")
    return isinstance(kinds, dict) and "CHECKOUT" in kinds.values()


def _binding_guard(guard):
    if (not isinstance(guard, dict) or set(guard) != GUARD_KEYS or type(guard["v"]) is not int
            or guard["v"] != 1 or guard["protocol"] != PROTOCOL
            or not isinstance(guard["manifestSha256"], str) or not HEX.fullmatch(guard["manifestSha256"])
            or not isinstance(guard["connectionUpdatedAt"], str) or not REVISION.fullmatch(guard["connectionUpdatedAt"])):
        raise ValueError("바인딩 보호 맥락이 틀리다")
    _guard_instant(guard["connectionUpdatedAt"])
    for key in ("bindingId", "connectionId"):
        if (not isinstance(guard[key], str) or not re.fullmatch(r"[1-9][0-9]{0,18}", guard[key])
                or int(guard[key]) > 9223372036854775807):
            raise ValueError("바인딩 번호는 양의 Long 문자열이다")
    return dict(guard)


def _guard_instant(raw):
    from datetime import datetime
    value = datetime.fromisoformat(raw.replace("Z", "+00:00"))
    canonical = value.isoformat(timespec="seconds").split("+")[0]
    if value.microsecond:
        canonical += ".%03d" % (value.microsecond // 1000) if value.microsecond % 1000 == 0 else ".%06d" % value.microsecond
    if raw != canonical + "Z":
        raise ValueError("MICROS canonical Instant가 아니다")
    return value


def _guard_hide_financial(profile_dir, state):
    """소유한 서버의 금융 숨김만 복구한다. 현재 설치 기록은 바꾸지 않아 재설치가 필요하다."""
    import yaml
    from ...common import _atomic_private_write
    from ...connector_manifest import _connector_manifest
    config_file = profile_dir / "config.yaml"
    if not config_file.is_file():
        return
    if config_file.is_symlink():
        raise ValueError("profile 설정이 링크다")
    original = config_file.read_bytes()
    config = yaml.safe_load(original) or {}
    servers = config.get("mcp_servers", {})
    changed = False
    for connector, entry in state.items():
        manifest = _connector_manifest(connector)
        if manifest is None:
            continue
        server = servers.get(entry.get("mcp_server"))
        if not isinstance(server, dict) or server != entry["server"]:
            continue
        # 사람이 승인한 준비로만 실행하는 도구는 모델 목록에서 뺀다. 구매 도구도 같다(ADR-20261113 / purchase-checkout).
        required = {name for name, policy in manifest["tools"].items()
                    if policy["risk"] in {"FINANCIAL", "PURCHASE"} or policy.get("control_plane_only")}
        excluded = server.get("tools", {}).get("exclude", [])
        if required - set(excluded):
            server["tools"] = {"exclude": sorted(set(excluded) | required)}
            changed = True
    if changed:
        if config_file.is_symlink() or config_file.read_bytes() != original:
            raise ValueError("profile 설정이 확인 중 바뀌었다")
        _atomic_private_write(config_file, yaml.safe_dump(config, sort_keys=False, allow_unicode=True).encode("utf-8"))


class _NoRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, request, fp, code, msg, headers, newurl):
        return None


def _guard_endpoint(suffix):
    # 주소와 호스트 비밀은 고정 운영 환경만 결정한다. manifest와 요청은 지정하지 못한다.
    base = os.environ.get("FOS_CONNECTOR_EXECUTIONS_BASE_URL", "").rstrip("/")
    from urllib.parse import urlsplit
    parsed = urlsplit(base)
    if parsed.scheme not in {"http", "https"} or not parsed.hostname or parsed.username or parsed.query or parsed.fragment:
        return None
    return base + "/internal/connector-executions/" + suffix


def _guard_support(profile, manifest, entry):
    guard = entry.get("guard") if isinstance(entry, dict) and entry.get("mode") == "bind" else None
    result = {"protocol": PROTOCOL, "state": "unsupported"}
    if not manifest or not manifest.get("execution_guard") or guard is None:
        return result
    try:
        guard = _binding_guard(guard)
        result.update({key: value for key, value in guard.items() if key != "v"})
        result["state"] = "pending"
        if guard["manifestSha256"] != manifest["execution_guard_manifest_sha256"]:
            # 선언이 바뀐 배포 뒤 바인딩을 다시 설치하지 않았다. Control Plane 의 어긋남 점검이 다시 설치해 맞춘다.
            _guard_support_failed(manifest, "manifest_changed")
            return result
        url = _guard_endpoint("support")
        secret = os.environ.get("HERMES_DASHBOARD_PROFILE_API_SECRET", "")
        if not url or not secret:
            return result
        expected = {**guard, "nonce": str(uuid.uuid4())}
        body = {**expected, "profile": profile, "connectorId": manifest["id"]}
        request = urllib.request.Request(url, data=json.dumps(body).encode("utf-8"), method="POST",
                                         headers={"Authorization": "Bearer " + secret, "Content-Type": "application/json"})
        # 한 요청, 3초 제한, redirect·재시도 없음. nonce와 성공 원문은 호출 스택에서만 산다.
        with urllib.request.build_opener(_NoRedirect()).open(request, timeout=GUARD_SUPPORT_TIMEOUT_SECONDS) as response:
            raw = response.read(4097)
            if response.status != 200 or len(raw) > 4096:
                return result
        answer = _strict_json(raw)
        if (answer == expected and type(answer.get("v")) is int
                and all(type(answer[key]) is type(value) for key, value in expected.items())):
            result["state"] = "verified"
    except urllib.error.HTTPError as error:
        error.close()
        _guard_support_failed(manifest, "http_%d" % error.code)
    except Exception as error:
        # 응답·예외·권한 원문은 로그에 남기지 않는다. 종류와 자리만 남긴다. 실패는 금융 차단 상태다.
        from ...common import _failure_kind

        _guard_support_failed(manifest, _failure_kind(error))
    return result


def _guard_support_failed(manifest, kind: str) -> None:
    from ...common import logger

    logger.warning("dashboard-profile-api: %s 의 금융 보호 지원을 확인하지 못했다: %s", manifest.get("id"), kind)
