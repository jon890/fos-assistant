"""원문·SDK 인자와 금융 준비 결과의 키·타입·표시 값을 대조한다."""

from __future__ import annotations

import base64
import contextlib
import hashlib
import json
import re
import unicodedata

from .connector.guard.core import HEX, PROTOCOL, _strict_json
from .connector.guard.normalization import preserves


class GuardRejected(ValueError):
    """금융 준비나 실행을 거절한 검사의 고정 단계 코드를 담는다.

    `stage` 와 `code` 는 운영 로그와 금융 준비의 실패 응답에만 싣는다. Control Plane 은 준비 도구의 선언된 거절(`prepare_tool`)만 코드를
    모델에게 전하고 나머지는 로그에만 남긴다.
    인자 값, 계좌, 원격 응답은 담지 않는다.
    `code` 는 플러그인이 `errors` 표에 선언한 오류 코드이고 선언하지 않은 코드는 담지 않는다.
    """

    def __init__(self, stage=None, code=None, details=None):
        super().__init__("금융 입력을 검증하지 못했다")
        self.stage = stage
        self.code = code
        self.details = details


def _require(condition, stage=None):
    if not condition:
        raise GuardRejected(stage)


@contextlib.contextmanager
def _stage(name):
    """이 구간에서 난 실패에 단계 코드를 붙인다. 이미 단계가 붙은 거절은 그대로 둔다."""
    try:
        yield
    except GuardRejected as error:
        if error.stage is None:
            error.stage = name
        raise
    except Exception as error:
        raise GuardRejected(name) from error


def _guard_stage(error):
    """로그에 남길 단계 코드와 선언된 오류 코드다. 단계를 붙이지 않은 실패는 `unclassified` 다."""
    if isinstance(error, GuardRejected):
        return error.stage or "unclassified", error.code or "-"
    return "unclassified", "-"


def _bounded(value, limit, depth=0):
    _require(depth <= 5)
    if isinstance(value, dict):
        _require(all(isinstance(key, str) for key in value))
        for item in value.values():
            _bounded(item, limit, depth + 1)
    elif isinstance(value, list):
        for item in value:
            _bounded(item, limit, depth + 1)
    else:
        _require(value is None or type(value) in (str, bool, int, float))
    if depth == 0:
        _require(len(json.dumps(value, ensure_ascii=False, allow_nan=False).encode("utf-8")) <= limit)


def _same_json(left, right):
    if type(left) is not type(right):
        return False
    if isinstance(left, dict):
        return left.keys() == right.keys() and all(_same_json(left[key], right[key]) for key in left)
    if isinstance(left, list):
        return len(left) == len(right) and all(_same_json(a, b) for a, b in zip(left, right))
    return left == right


RESUME_TAB = re.compile(r"[A-Za-z0-9]{1,128}")
RESUME_STEP = re.compile(r"[a-z][a-z0-9_]{0,31}")


def _resume_env(resume):
    """사람 화면에서 멈춘 승인을 이어 갈 탭과 단계를 플러그인 env 로 넘긴다(fos-assistant browser-cowork spec REQ8).

    탭은 없을 수 있다. 나눈 주문서 채우기의 첫 단계(fos-assistant purchase-flow 설계 「PR1 주문서 채우기를 둘로 나눈다」)는 남긴 탭 없이 단계만 보낸다.
    """
    _require(isinstance(resume, dict) and set(resume) in ({"step"}, {"tab", "step"})
             and ("tab" not in resume or isinstance(resume["tab"], str) and RESUME_TAB.fullmatch(resume["tab"]))
             and isinstance(resume["step"], str) and RESUME_STEP.fullmatch(resume["step"]))
    return json.dumps({key: resume[key] for key in ("tab", "step") if key in resume}, separators=(",", ":"))


def _execution_env(execution, args, context=None):
    keys = {"v", "protocol", "ticket", "argsJson", "argsSha256"}
    _require(isinstance(execution, dict) and set(execution) in (keys, keys | {"resume"}))
    _require(type(execution["v"]) is int and execution["v"] == 1 and execution["protocol"] == PROTOCOL)
    raw, digest, ticket = execution["argsJson"], execution["argsSha256"], execution["ticket"]
    _require(isinstance(raw, str) and len(raw.encode("utf-8")) <= 16384
             and isinstance(digest, str) and HEX.fullmatch(digest)
             and hashlib.sha256(raw.encode("utf-8")).hexdigest() == digest)
    parsed = _strict_json(raw)
    _require(isinstance(parsed, dict) and _same_json(parsed, args))
    _bounded(parsed, 16384)
    _require(isinstance(ticket, str) and 1 <= len(ticket) <= 4096
             and re.fullmatch(r"[A-Za-z0-9_-]+\.[A-Za-z0-9_-]{43}", ticket))
    payload, signature = ticket.split(".")
    decoded = base64.urlsafe_b64decode(payload + "=" * (-len(payload) % 4))
    _require(len(decoded) <= 3072 and base64.urlsafe_b64encode(decoded).decode().rstrip("=") == payload)
    sig = base64.urlsafe_b64decode(signature + "=")
    _require(len(sig) == 32 and base64.urlsafe_b64encode(sig).decode().rstrip("=") == signature)
    claims = _strict_json(decoded)
    _require(isinstance(claims, dict) and set(claims) == {
        "v", "ticketId", "actionId", "userId", "agentId", "connectionId", "bindingId", "profile", "connectorId",
        "tool", "argsSha256", "scopeSha256", "issuedAt", "expiresAt"})
    _require(type(claims["v"]) is int and claims["v"] == 1 and claims["argsSha256"] == digest)
    _require(all(type(claims[key]) is int and 0 < claims[key] <= 9223372036854775807
                 for key in ("userId", "agentId", "connectionId", "bindingId")))
    import uuid
    for key in ("ticketId", "actionId"):
        _require(isinstance(claims[key], str) and str(uuid.UUID(claims[key])) == claims[key])
    for key, limit in (("profile", 64), ("connectorId", 64), ("tool", 128)):
        _require(isinstance(claims[key], str) and 1 <= len(claims[key]) <= limit)
    _require(isinstance(claims["scopeSha256"], str) and HEX.fullmatch(claims["scopeSha256"]))
    from .connector.guard.core import REVISION, _guard_instant
    for key in ("issuedAt", "expiresAt"):
        _require(isinstance(claims[key], str) and REVISION.fullmatch(claims[key]))
    issued, expires = (_guard_instant(claims[key]) for key in ("issuedAt", "expiresAt"))
    _require(0 < (expires - issued).total_seconds() <= 60)
    if context is not None:
        _require(all(_same_json(claims.get(key), value) for key, value in context.items()))
    # 인증·만료·현재 권한의 최종 판정은 실제 claim producer가 맡는다.
    env = {"FOS_APPROVAL_TICKET": ticket, "FOS_APPROVAL_ARGS_JSON": raw}
    if "resume" in execution:
        env["FOS_APPROVAL_RESUME_JSON"] = _resume_env(execution["resume"])
    return env


SUMMARY = set("account symbol market currency side quantity orderAmount price orderType timeInForce operation orderId original normalization".split())
ORIGINAL = set("orderId symbol market currency side quantity orderAmount price orderType timeInForce status filledQuantity".split())
NORMALIZED = {"symbol", "quantity", "orderAmount", "price", "timeInForce"}


def _decimal(value, zero=False):
    _require(isinstance(value, str) and re.fullmatch(r"[0-9]+(?:\.[0-9]+)?", value) and len(value) <= 30)
    from decimal import Decimal
    _require(Decimal(value) >= 0 if zero else Decimal(value) > 0)


def _display_text(value, maximum):
    _require(isinstance(value, str))
    value.encode("utf-8")
    # producer의 Java String.length와 ISO control 판정을 따른다. 본문 byte 상한은 _bounded가 맡는다.
    _require(1 <= len(value.encode("utf-16-le")) // 2 <= maximum
             and not any(ord(ch) <= 0x1f or 0x7f <= ord(ch) <= 0x9f for ch in value))


def _order(value, original=False):
    _require(isinstance(value["symbol"], str) and re.fullmatch(r"[A-Za-z0-9.-]{1,32}", value["symbol"]))
    _display_text(value["market"], 16)
    _require(isinstance(value["currency"], str) and re.fullmatch(r"[A-Z]{3}", value["currency"]))
    _require(value["side"] in ("BUY", "SELL") and value["orderType"] in ("LIMIT", "MARKET")
             and value["timeInForce"] in ("DAY", "CLS", "OPG"))
    for field in ("quantity", "orderAmount", "price"):
        if value[field] is not None:
            _decimal(value[field])
    _require((value["price"] is not None) == (value["orderType"] == "LIMIT"))
    _require(value["orderAmount"] is None or value["orderType"] == "MARKET")
    if original:
        _require(value["quantity"] is not None)
        _display_text(value["status"], 32)
        _decimal(value["filledQuantity"], zero=True)


def _prepared_display(display, args):
    _bounded(display, 4096)
    _require(isinstance(display, dict) and set(display) == {"title", "rows", "notices"})

    def display_text(value, maximum):
        _display_text(value, maximum)
        _require(all(unicodedata.category(ch) != "Cf" for ch in value))

    display_text(display["title"], 40)
    rows, notices = display["rows"], display["notices"]
    _require(isinstance(rows, list) and len(rows) <= 16)
    _require(isinstance(notices, list) and len(notices) <= 4)
    for row in rows:
        _require(isinstance(row, dict) and set(row) in ({"label", "value"}, {"label", "value", "ref"}))
        display_text(row["label"], 30)
        display_text(row["value"], 100)
        if "ref" in row:
            ref = row["ref"]
            display_text(ref, 128)
            source = args
            for key in ref.split("."):
                _require(bool(key) and isinstance(source, dict) and key in source)
                source = source[key]
            _require(isinstance(source, str) and (row["value"] == source
                     or (row["value"].endswith(f" ({source})") and len(row["value"]) > len(source) + 3)))
    for notice in notices:
        _require(isinstance(notice, dict) and set(notice) in ({"tone", "text"}, {"tone", "text", "consent"}))
        _require(notice["tone"] in ("warning", "info"))
        display_text(notice["text"], 200)
        if "consent" in notice:
            display_text(notice["consent"], 128)


def _prepare_result(payload, original_args, manifest, tool, env):
    _bounded(original_args, 16384)
    _require(isinstance(payload, dict) and set(payload) == {"v", "executionArgs", "summary"}
             and type(payload["v"]) is int and payload["v"] == 1)
    _bounded(payload, 32768)
    args, summary = payload["executionArgs"], payload["summary"]
    _require(isinstance(args, dict) and isinstance(summary, dict))
    _bounded(args, 16384)
    _bounded(summary, 8192)
    operation = manifest["execution_guard"]["operations"][tool]
    scopes = manifest["execution_guard"]["scope_fields"]
    fields = {field["key"]: field for field in manifest["fields"]}
    scope_keys = {field["arg"] for field in scopes}
    for field in scopes:
        value = args.get(field["arg"])
        _require(isinstance(value, str) and 1 <= len(value.encode("utf-8")) <= 128
                 and value == env.get(fields[field["field"]]["env"]))
    # 검증 분기는 prepare 가 낸 summary 가 아니라 manifest 가 도구에 선언한 종류가 정한다
    kind = manifest["execution_guard"].get("kinds", {}).get(tool, "ORDER")
    _require((summary.get("kind") == "CHECKOUT") == (kind == "CHECKOUT"))
    if kind == "CHECKOUT":
        _require(not scopes)
        return _checkout(payload, original_args, operation)
    _require((summary.get("orderKind") == "CONDITIONAL") == (kind == "CONDITIONAL"))
    if "display" in summary:
        _prepared_display(summary["display"], args)
    for consent in manifest["execution_guard"].get("consent_args", []):
        if args.get(consent) is True:
            _require(any(notice.get("consent") == consent and notice["tone"] == "warning"
                         for notice in summary.get("display", {}).get("notices", [])))
    if kind == "CONDITIONAL":
        from .connector.guard.conditional_validation import validate_conditional_prepare
        _require(scopes == [{"arg": "account_seq", "field": "account"}])
        return validate_conditional_prepare(payload, original_args, operation, {key: args[key] for key in scope_keys},
                                            manifest["execution_guard"].get("consent_args", []))
    _require(set(summary) in (SUMMARY, SUMMARY | {"display"}))
    allowed = ({"symbol", "side", "orderType", "quantity", "orderAmount", "price", "timeInForce", "confirmHighValueOrder"}
               if operation == "CREATE" else {"orderId", "orderType", "quantity", "price", "confirmHighValueOrder"}
               if operation == "MODIFY" else {"orderId"})
    _require(set(original_args) <= allowed)
    mandatory = {"symbol", "side", "orderType"} if operation == "CREATE" else {"orderId", "orderType"} if operation == "MODIFY" else {"orderId"}
    _require(mandatory <= set(original_args))
    if operation != "CANCEL":
        _require(original_args["orderType"] in ("LIMIT", "MARKET")
                 and (original_args["orderType"] == "LIMIT") == ("price" in original_args))
        _require(("quantity" in original_args) != ("orderAmount" in original_args) if operation == "CREATE"
                 else "orderAmount" not in original_args)
        for field in {"quantity", "orderAmount", "price"} & set(original_args):
            _decimal(original_args[field])
        if "timeInForce" in original_args:
            _require(original_args["timeInForce"] in ("DAY", "CLS", "OPG"))
    if operation == "CREATE":
        _require(isinstance(original_args["symbol"], str) and re.fullmatch(r"[A-Za-z0-9.-]{1,32}", original_args["symbol"])
                 and original_args["side"] in ("BUY", "SELL"))
    else:
        _require(isinstance(original_args["orderId"], str) and 1 <= len(original_args["orderId"]) <= 256)
    _require(summary["operation"] == operation and isinstance(summary["account"], str)
             and re.fullmatch(r"[0-9]{4}", summary["account"]))
    _order(summary)
    common = scope_keys | {"market", "currency"}
    if operation == "CREATE":
        expected = common | {"symbol", "side", "orderType", "timeInForce", "clientOrderId"}
        _require(("quantity" in args) != ("orderAmount" in args))
        expected |= {"quantity"} if "quantity" in args else {"orderAmount"}
        if summary["orderType"] == "LIMIT":
            expected.add("price")
        if original_args.get("confirmHighValueOrder") is True:
            _require("confirmHighValueOrder" in manifest["execution_guard"].get("consent_args", [])
                     and args.get("confirmHighValueOrder") is True)
            expected.add("confirmHighValueOrder")
        _require(summary["orderId"] is None and summary["original"] is None)
        import uuid
        _require(isinstance(args.get("clientOrderId"), str) and str(uuid.UUID(args["clientOrderId"])) == args["clientOrderId"])
    else:
        expected = common | {"orderId", "expected_order"}
        if operation == "MODIFY":
            expected.add("orderType")
            expected |= set(args) & {"quantity", "price"}
        order_id = summary["orderId"]
        _require(isinstance(order_id, str) and 1 <= len(order_id) <= 256 and not any(ord(ch) < 32 or ord(ch) == 127 for ch in order_id))
        original = summary["original"]
        _require(isinstance(original, dict) and set(original) == ORIGINAL)
        _order(original, original=True)
        _require(original["market"] == args["market"] and original["currency"] == args["currency"]
                 and original["orderId"] == order_id)
        expected_order = {key: value for key, value in original.items() if key not in {"market", "filledQuantity"}}
        expected_order["execution"] = {"filledQuantity": original["filledQuantity"]}
        _require(_same_json(args.get("expected_order"), expected_order) and args.get("orderId") == order_id)
    _require(set(args) == expected)
    for field in {"symbol", "market", "currency", "side", "quantity", "orderAmount", "price", "orderType", "timeInForce"}:
        if field in args:
            _require(_same_json(args[field], summary[field]))
        elif operation == "CREATE" or (field == "price" and operation == "MODIFY"):
            _require(summary[field] is None)
        else:
            _require(summary[field] == summary["original"][field])
    changes = summary["normalization"]
    _require(isinstance(changes, list) and len(changes) <= 8)
    seen = set()
    for change in changes:
        _require(isinstance(change, dict) and set(change) == {"field", "before", "after"})
        field = change["field"]
        _require(isinstance(field, str) and field in NORMALIZED and field not in seen)
        seen.add(field)
        _require(all(value is None or (isinstance(value, str) and 1 <= len(value) <= 32) for value in (change["before"], change["after"])))
        _require(change["before"] == original_args.get(field) and change["after"] == args.get(field))
        _require(change["before"] != change["after"] and preserves(field, change["before"], change["after"]))
    _require(seen == {field for field in NORMALIZED if original_args.get(field) != args.get(field)})
    _require("confirmHighValueOrder" not in original_args
             or original_args["confirmHighValueOrder"] is False
             or operation == "CREATE" and original_args["confirmHighValueOrder"] is True)
    for field in {"orderId", "side", "orderType"} & set(original_args):
        _require(_same_json(original_args[field], args.get(field)))
    return payload


CHECKOUT_INPUT = {"url", "options", "quantity"}
CHECKOUT_ARGS = {"checkout", "url", "optionLabels", "quantity", "expectedTotalKrw"}
CHECKOUT_SUMMARY = set("kind title store options quantity itemAmountKrw shippingFeeKrw expectedTotalKrw regionalExtraFee url".split())
CHECKOUT_URL = re.compile(r"https://[a-z0-9.-]{1,253}/[A-Za-z0-9_-]{1,100}/products/[0-9]{1,20}")


def _won(value):
    """원 단위 금액이다. JSON 정수이고 0 이상 10억 미만이다. bool 은 정수가 아니다."""
    _require(type(value) is int and 0 <= value < 1_000_000_000)
    return value


def _checkout(payload, original_args, operation):
    """주문서 준비 결과다(ADR-20261113 / purchase-checkout). Control Plane 의 `ConnectorCheckoutSnapshot` 과 같은 규칙이다."""
    args, summary = payload["executionArgs"], payload["summary"]
    _require(operation == "CREATE" and isinstance(original_args, dict) and set(original_args) == CHECKOUT_INPUT
             and set(args) == CHECKOUT_ARGS and set(summary) == CHECKOUT_SUMMARY and summary["kind"] == "CHECKOUT")
    _require(type(args["checkout"]) is int and args["checkout"] == 1)
    _display_text(original_args["url"], 2048)
    _display_text(args["url"], 400)
    _require(CHECKOUT_URL.fullmatch(args["url"]) is not None and summary["url"] == args["url"])
    quantity = args["quantity"]
    _require(type(quantity) is int and 1 <= quantity <= 99
             and type(original_args["quantity"]) is int and original_args["quantity"] == quantity
             and type(summary["quantity"]) is int and summary["quantity"] == quantity)
    _display_text(summary["title"], 200)
    _display_text(summary["store"], 50)
    _require(type(summary["regionalExtraFee"]) is bool)
    wanted, labels, shown = original_args["options"], args["optionLabels"], summary["options"]
    _require(isinstance(wanted, list) and isinstance(labels, list) and isinstance(shown, list)
             and len(labels) <= 3 and len(wanted) == len(labels) == len(shown))
    for want, label, option in zip(wanted, labels, shown):
        _display_text(want, 100)
        _display_text(label, 100)
        _require(isinstance(option, dict) and set(option) == {"name", "value"})
        _display_text(option["name"], 100)
        _require(option["value"] == label)
    item, shipping, total = (_won(summary[key]) for key in ("itemAmountKrw", "shippingFeeKrw", "expectedTotalKrw"))
    _require(item > 0 and item + shipping == total and _won(args["expectedTotalKrw"]) == total)
    return payload
