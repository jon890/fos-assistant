"use client";

import { useEffect, useId, useState } from "react";
import { Button } from "@/components/ui/button";
import { Notice } from "@/components/ui/notice";
import { withParticle } from "@/lib/korean-particle";
import { ChatCardFrame } from "./chat-card-frame";
import {
  OfferFields,
  OfferOthers,
  OfferSellers,
  OfferSummary,
} from "./product-offer-parts";
import {
  cancelProductOffer,
  chooseProductOffer,
  initialChoice,
  offerGroups,
  offerOpen,
  savedChoice,
  sellerUsable,
  unknownExtra,
  type OfferChoice,
  type ProductOffer,
} from "@/lib/product-offer";

/** setTimeout 이 받는 가장 긴 기다림이다. 더 먼 수명은 다시 그릴 때 다시 잰다. */
const TIMER_MAX_MS = 2_147_483_647;

/** 머리의 상태 한 줄이다. */
function statusLine(offer: ProductOffer, open: boolean): string {
  if (open) return "옵션과 수량을 고르고 살 판매처를 눌러 주세요";
  if (offer.status === "CHOSEN" && offer.choice) {
    const store = withParticle(offer.choice.store, "을", "를");
    return offer.actionId
      ? `${store} 골랐어요. 아래 승인 카드에서 확인해 주세요`
      : `${store} 골랐어요. 승인 카드를 여는 중이에요`;
  }
  if (offer.status === "CANCELLED") return "취소했어요";
  return "다시 찾아 달라고 말씀해 주세요";
}

/**
 * 답 아래의 상품 고르기 카드다. 플러그인이 낸 원문만으로 그리고 서비스 이름을 모른다. 동작은
 * `docs/features/connectors/purchase-flow/design.md` 의 「PR3 상품 고르기 카드」 가 갖는다.
 *
 * <p>옵션과 수량을 바꾸면 판매처 단추의 예상 합계를 다시 그린다. 금액은 서버로 보내지 않고, 고를 때 서버가 같은 식으로 다시 계산한다.
 * 수명(`expiresAt`)이 지나면 단추를 끈다. 카드가 떠도 옆 패널을 열지 않는다.
 */
export function ProductOfferCard({
  offer,
  onReplace,
  onReload,
}: {
  offer: ProductOffer;
  /** 고르기나 취소 응답으로 받은 카드다 */
  onReplace: (offer: ProductOffer) => void;
  /** 이미 닫힌 카드를 만나면 목록을 다시 읽는다 */
  onReload: () => void;
}) {
  const { snapshot } = offer;
  const id = useId();
  const [picked, setPicked] = useState(() => initialChoice(snapshot));
  // 이미 고른 카드는 서버에 적힌 값을 보인다. 다른 기기나 새로 연 화면에서도 같다.
  const choice = savedChoice(offer) ?? picked;
  const [sending, setSending] = useState<"choose" | "cancel" | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [now, setNow] = useState(() => Date.now());
  const expiresAt = Date.parse(offer.expiresAt);

  // 수명이 지나는 때에 다시 그려 단추를 끈다. 서버를 부르지 않는다.
  useEffect(() => {
    if (offer.status !== "OPEN") return;
    const wait = expiresAt - Date.now();
    if (wait <= 0) return;
    const timer = window.setTimeout(
      () => setNow(Date.now()),
      Math.min(wait + 50, TIMER_MAX_MS),
    );
    return () => window.clearTimeout(timer);
  }, [expiresAt, offer.status, now]);

  const open = offerOpen(offer, now);
  const groups = offerGroups(snapshot.sellers);
  const extraUnknown = snapshot.sellers.some(
    (seller) => sellerUsable(seller) && unknownExtra(seller, choice.options),
  );

  async function send(kind: "choose" | "cancel", body?: OfferChoice) {
    setSending(kind);
    setError(null);
    const result =
      kind === "choose" && body
        ? await chooseProductOffer(offer.offerId, body)
        : await cancelProductOffer(offer.offerId);
    setSending(null);
    if (result.ok) return onReplace(result.data);
    setError(result.message);
    if (result.code === "PRODUCT_OFFER_NOT_OPEN") onReload();
  }

  const choose = (seller: number) =>
    void send("choose", {
      seller,
      options: Object.fromEntries(
        snapshot.sellers[seller].options.map((group) => [
          group.name,
          choice.options[group.name] ?? "",
        ]),
      ),
      quantity: choice.quantity,
    });

  // 고른 뒤 승인 카드를 열기 전에 끊긴 카드다. 서버는 적어 둔 값으로 같은 승인 카드를 다시 연다.
  const reopen =
    offer.status === "CHOSEN" && offer.choice && !offer.actionId
      ? offer.choice
      : null;

  return (
    <div data-product-offer={offer.offerId}>
      <ChatCardFrame
        title={snapshot.title}
        status={statusLine(offer, open)}
        label="상품 고르기"
        testId="product-offer-card"
        actions={
          open ? (
            <Button
              type="button"
              variant="outline"
              size="sm"
              data-testid="offer-cancel"
              disabled={sending !== null}
              onClick={() => void send("cancel")}
            >
              취소
            </Button>
          ) : reopen ? (
            <Button
              type="button"
              variant="outline"
              size="sm"
              data-testid="offer-reopen"
              disabled={sending !== null}
              onClick={() =>
                void send("choose", {
                  seller: reopen.seller,
                  options: {},
                  quantity: reopen.quantity,
                })
              }
            >
              승인 카드 다시 열기
            </Button>
          ) : null
        }
      >
        <OfferSummary snapshot={snapshot} />
        <OfferFields
          id={id}
          groups={groups}
          choice={choice}
          disabled={!open || sending !== null}
          onChange={setPicked}
        />
        <OfferSellers
          offer={offer}
          choice={choice}
          disabled={!open || sending !== null}
          onChoose={choose}
        />
        <OfferOthers others={snapshot.others} />

        {open && extraUnknown ? (
          <p className="text-xs text-muted-foreground">
            옵션 추가 금액은 주문서에서 확인돼요
          </p>
        ) : null}
        {error ? <Notice variant="error">{error}</Notice> : null}
      </ChatCardFrame>
    </div>
  );
}
