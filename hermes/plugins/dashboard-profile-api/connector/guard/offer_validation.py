"""상품 고르기 카드 원문의 모양을 본다(fos-assistant purchase-flow 설계 「PR3 상품 고르기 카드」).

Control Plane 의 `OfferSnapshot` 이 같은 사례 표(`test/resources/offer-snapshot-v1.json`)로 같은 판정을 낸다.
값의 뜻은 보지 않는다. 금액은 Control Plane 이 이 원문으로 다시 계산한다.
"""

from __future__ import annotations

import json
import re

from ...connector_guard_validation import _require

# 카드 원문 전체의 크기 상한이다. 판매처 8곳, 옵션 묶음 3개, 값 50개를 넣어도 넘지 않는다.
OFFER_BYTES = 131072
AMOUNT_BOUND = 1_000_000_000
CONTROL = re.compile(r"[\u0000-\u001f\u007f-\u009f]")
HTTPS = re.compile(r"https://\S{1,2040}")
OFFER_KEYS = {"v", "title", "image_url", "last_purchase", "compare_url", "sellers", "others", "defaults"}
SELLER_KEYS = {"store", "url", "price_krw", "options", "options_unknown", "shipping", "regional_extra"}


def _text(value, maximum):
    return (isinstance(value, str) and value.strip() != "" and len(value) <= maximum
            and CONTROL.search(value) is None)


def _https(value):
    return isinstance(value, str) and HTTPS.fullmatch(value) is not None


def _int(value, low, high=AMOUNT_BOUND):
    return type(value) is int and low <= value < high


def _optional(value, check):
    return value is None or check(value)


def _shape(value, keys):
    return isinstance(value, dict) and set(value) == keys


def _option_value(value):
    return (_shape(value, {"label", "extra_krw", "sold_out"}) and _text(value["label"], 100)
            and _optional(value["extra_krw"], lambda extra: _int(extra, -AMOUNT_BOUND + 1))
            and (value["sold_out"] is None or type(value["sold_out"]) is bool))


def _option_group(group):
    values = group.get("values") if isinstance(group, dict) else None
    return (_shape(group, {"name", "values"}) and _text(group["name"], 100)
            and isinstance(values, list) and 1 <= len(values) <= 50 and all(_option_value(value) for value in values))


def _seller(seller):
    if not _shape(seller, SELLER_KEYS):
        return False
    options, shipping = seller["options"], seller["shipping"]
    return (_text(seller["store"], 100) and _https(seller["url"]) and _int(seller["price_krw"], 1)
            and type(seller["options_unknown"]) is bool and type(seller["regional_extra"]) is bool
            and isinstance(options, list) and len(options) <= 3 and all(_option_group(group) for group in options)
            and (not seller["options_unknown"] or options == [])
            and _shape(shipping, {"fee_krw", "free_over_krw"})
            and _optional(shipping["fee_krw"], lambda fee: _int(fee, 0))
            and _optional(shipping["free_over_krw"], lambda free: _int(free, 0)))


def _other(other):
    return (_shape(other, {"store", "price_krw", "url"}) and _text(other["store"], 100)
            and _int(other["price_krw"], 0) and _https(other["url"]))


def _defaults(defaults):
    options = defaults.get("options") if isinstance(defaults, dict) else None
    return (_shape(defaults, {"options", "quantity"}) and isinstance(options, list) and len(options) <= 3
            and all(_text(option, 100) for option in options) and _int(defaults["quantity"], 1, 100))


def _offer_result(payload):
    """카드 원문이 정한 모양일 때만 그대로 돌려준다. 아니면 거절한다."""
    _require(_shape(payload, OFFER_KEYS))
    _require(len(json.dumps(payload, ensure_ascii=False, allow_nan=False).encode("utf-8")) <= OFFER_BYTES)
    sellers, others = payload["sellers"], payload["others"]
    _require(type(payload["v"]) is int and payload["v"] == 1 and _text(payload["title"], 200)
             and _optional(payload["image_url"], _https) and _optional(payload["compare_url"], _https)
             and _optional(payload["last_purchase"], lambda last: _shape(last, {"amount_krw", "paid_at"})
                           and _int(last["amount_krw"], 0) and _text(last["paid_at"], 40))
             and _optional(payload["defaults"], _defaults))
    _require(isinstance(sellers, list) and 1 <= len(sellers) <= 8 and all(_seller(seller) for seller in sellers)
             and len({seller["url"] for seller in sellers}) == len(sellers))
    _require(isinstance(others, list) and len(others) <= 40 and all(_other(other) for other in others))
    return payload
