"use client";

import { useRef, useState } from "react";
import { Button } from "@/components/ui/button";
import { NativeSelect } from "@/components/ui/native-select";
import {
  cancelProductOffer,
  chooseProductOffer,
  retryProductOffer,
} from "@/lib/product-offer-api";
import {
  initialChoice,
  mergedGroups,
  offerExpired,
  offerTotal,
  unknownExtra,
  type OfferOptions,
  type OfferSeller,
  type ProductOffer,
} from "@/lib/product-offer";
import { ChatCardFrame } from "./chat-card-frame";
import { OfferImage, offerStatusText, Quantity } from "./product-offer-parts";
import { PurchaseApprovalSection } from "./purchase-approval-section";
import { useOfferNow } from "./use-offer-now";
import {
  purchaseApprovalOpen,
  type PurchasePick,
} from "@/lib/purchase-approval";

/** 옵션과 수량의 고른 값이다. 카드가 단계 안과 줄 아래 사이를 옮겨 다시 그려져도 남게 대화 수준이 카드마다 갖는다(rule-69) */
export type OfferChoiceProps = {
  /** 아직 바꾸지 않았으면 null 이고 카드가 미리 고른 값을 쓴다 */
  value: Choice | null;
  onChange: (next: Choice) => void;
};

export type ApprovalPickProps = {
  firstRevision: number;
  pick: PurchasePick | null;
  onPick: (next: PurchasePick) => void;
};

const WON = new Intl.NumberFormat("ko-KR");
const won = (value: number) => `${WON.format(value)}원`;

/**
 * 상품 고르기 카드다(docs/features/connectors/purchase-flow/design.md 의 「카드 그리기」). 플러그인이 낸 원문만으로 그리고
 * 서비스 이름을 모른다. 옵션과 수량을 바꾸면 판매처 단추의 예상 합계가 바뀌고, 판매처 단추를 누르면 서버가 다시 계산해
 * 그 판매처의 주문 진행을 시작한다. 수명은 서버 시각(`expiresAt`)으로 정한다. 접힌 카드는 판매처 단추를 끄고 새 카드에서
 * 고르라고 안내한다. 카드가 떠도 옆 패널을 열지 않는다.
 *
 * <p>하위 작업 줄 안의 카드(`inLine`)는 시간이 지나면 머리가 「시간이 지났어요」 이고 「다시 찾기」 를 둔다. 누르면 서버가 카드를 `RETRIED` 로
 * 바꾸고 그 하위 작업을 메시지 없이 다시 실행한다(purchase-flow design 「다시 찾기」). 줄 밖 카드는 다시 찾아 달라고 말하라는 지금 문구다.
 */
export function ProductOfferCard({
  offer,
  approvalPick,
  offerChoice,
  inLine = false,
  lineTimedOut = false,
  onChanged,
}: {
  offer: ProductOffer;
  /** 하위 작업 줄의 카드다(`SubtaskLine.offerIds`). 시간이 지나면 「다시 찾기」 를 둔다 */
  inLine?: boolean;
  /** 시간 지남 줄의 가장 새 카드다. 주문서 전에 준비 시간이 지난 고른 카드도 다시 찾는다 */
  lineTimedOut?: boolean;
  /** 승인 칸의 고른 값과 이 화면이 처음 본 개정이다. 카드가 자리를 옮겨 다시 그려져도 남게 대화 수준이 갖는다 */
  approvalPick: ApprovalPickProps;
  offerChoice: OfferChoiceProps;
  /** 고르기나 취소가 카드를 바꿨다. 받은 카드로 바꿔 그리고, 고른 결과를 화면에 반영한다 */
  onChanged: (next: ProductOffer | null) => void;
}) {
  const snapshot = offer.snapshot;
  const choice = offerChoice.value ?? initialChoice(snapshot);
  const setChoice = (update: (current: Choice) => Choice) =>
    offerChoice.onChange(update(choice));
  const [sending, setSending] = useState(false);
  /** 다시 그리기 전에 온 두 번째 누름도 막는다. 같은 카드로 고르기를 두 번 보내지 않는다 */
  const inFlight = useRef(false);
  const [error, setError] = useState<string | null>(null);
  const now = useOfferNow(offer);
  const folded = offer.status === "FOLDED";
  const expired = offerExpired(offer, now);
  const open = offer.status === "OPEN" && !expired;
  const groups = mergedGroups(snapshot.sellers);
  const approval = offer.purchaseApproval;

  const retry = () => retryProductOffer(offer.offerId);

  async function send(action: () => ReturnType<typeof cancelProductOffer>) {
    if (inFlight.current) return;
    inFlight.current = true;
    setSending(true);
    setError(null);
    const result = await action();
    inFlight.current = false;
    setSending(false);
    if (result.ok) {
      // 다시 찾기를 서버가 받지 않으면(줄이 멈추지 않음, 기기와 서버 시각 차이) 바뀌지 않은 카드가 온다. 단추만 남지 않게 알린다.
      if (action === retry && result.data.status !== "RETRIED")
        setError("지금은 다시 찾을 수 없어요. 잠시 뒤 다시 눌러 주세요.");
      return onChanged(result.data);
    }
    // 이미 고르거나 끝난 카드면 문구 없이 지금 상태를 다시 읽는다.
    if (result.code === "PRODUCT_OFFER_NOT_OPEN") return onChanged(null);
    setError(result.message);
  }

  // 줄 밖에서 바로 받은 카드에는 승인 칸이 아예 없을 수 있어 null 과 함께 본다.
  const approvalExpired =
    !!approval &&
    offer.status === "CHOSEN" &&
    !purchaseApprovalOpen(approval, now) &&
    (approval.status === "READY" || approval.status === "EXPIRED");
  const canRetry =
    inLine &&
    (expired ||
      approvalExpired ||
      (lineTimedOut && offer.status === "CHOSEN" && !approval));
  const status = canRetry
    ? "시간이 지났어요"
    : offerStatusText(offer, folded, expired);

  return (
    <ChatCardFrame
      title={snapshot.title}
      status={status}
      label="상품 고르기"
      testId="product-offer-card"
      actions={
        canRetry && !approval ? (
          <Button
            type="button"
            size="sm"
            disabled={sending}
            data-testid="product-offer-retry"
            onClick={() => void send(retry)}
          >
            다시 찾기
          </Button>
        ) : open ? (
          <Button
            type="button"
            variant="outline"
            size="sm"
            disabled={sending}
            data-testid="product-offer-cancel"
            onClick={() => void send(() => cancelProductOffer(offer.offerId))}
          >
            취소
          </Button>
        ) : null
      }
    >
      <div className="flex min-w-0 gap-3">
        <OfferImage key={snapshot.image_url} url={snapshot.image_url} />
        <div className="min-w-0 space-y-1 text-xs text-muted-foreground">
          {snapshot.last_purchase ? (
            <p data-testid="product-offer-last">
              지난 구매 {won(snapshot.last_purchase.amount_krw)} (
              {snapshot.last_purchase.paid_at})
            </p>
          ) : null}
          {snapshot.compare_url ? (
            <a
              href={snapshot.compare_url}
              target="_blank"
              rel="noreferrer noopener"
              className="inline-flex min-h-11 items-center underline underline-offset-2 hover:text-foreground"
              data-testid="product-offer-compare"
            >
              가격비교 보기
            </a>
          ) : null}
        </div>
      </div>
      {open ? (
        <ChoiceFields
          groups={groups}
          choice={choice}
          disabled={sending}
          onChange={setChoice}
        />
      ) : null}
      <ul className="space-y-2" data-testid="product-offer-sellers">
        {snapshot.sellers.map((seller, index) => (
          <SellerRow
            key={seller.url}
            seller={seller}
            options={choice.options}
            quantity={choice.quantity}
            open={open}
            sending={sending}
            onChoose={() =>
              void send(() =>
                chooseProductOffer(offer.offerId, {
                  seller: index,
                  options: sellerOptions(seller, choice.options),
                  quantity: choice.quantity,
                }),
              )
            }
          />
        ))}
        {snapshot.others.map((other) => (
          <li
            key={other.url}
            data-testid="product-offer-other"
            className="flex min-h-10 min-w-0 items-center justify-between gap-2 text-xs"
          >
            <a
              href={other.url}
              target="_blank"
              rel="noreferrer noopener"
              className="touch-area min-w-0 underline underline-offset-2"
            >
              <span className="block break-words">{other.store}</span>
            </a>
            <span className="shrink-0 text-muted-foreground">
              {won(other.price_krw)}
            </span>
          </li>
        ))}
      </ul>
      {approval ? (
        <PurchaseApprovalSection
          key={approval.revision}
          {...{ approval, now, onChanged }}
          changed={approval.revision > approvalPick.firstRevision}
          pick={approvalPick.pick}
          onPick={approvalPick.onPick}
          retry={
            canRetry
              ? {
                  onRetry: () => void send(retry),
                  disabled: sending,
                }
              : null
          }
          retried={offer.status === "RETRIED"}
        />
      ) : null}
      {error ? (
        <p role="alert" className="text-xs text-destructive">
          {error}
        </p>
      ) : null}
    </ChatCardFrame>
  );
}

export type Choice = ReturnType<typeof initialChoice>;

/** 합친 옵션 묶음마다 고르는 칸과 수량이다. */
function ChoiceFields({
  groups,
  choice,
  disabled,
  onChange,
}: {
  groups: ReturnType<typeof mergedGroups>;
  choice: Choice;
  disabled: boolean;
  onChange: (update: (current: Choice) => Choice) => void;
}) {
  return (
    <div className="grid gap-2 sm:grid-cols-2">
      {groups.map((group) => (
        <label key={group.name} className="min-w-0 space-y-1 text-xs">
          <span className="block truncate text-muted-foreground">
            {group.name}
          </span>
          <NativeSelect
            value={choice.options[group.name]}
            disabled={disabled}
            onChange={(event) => {
              const label = event.target.value;
              onChange((current) => ({
                ...current,
                options: { ...current.options, [group.name]: label },
              }));
            }}
          >
            {group.labels.map((label) => (
              <option key={label} value={label}>
                {label}
              </option>
            ))}
          </NativeSelect>
        </label>
      ))}
      <Quantity
        value={choice.quantity}
        disabled={disabled}
        onChange={(quantity) =>
          onChange((current) => ({ ...current, quantity }))
        }
      />
    </div>
  );
}

/** 판매처 한 곳이다. 고를 수 있으면 예상 합계를 담은 단추이고, 옵션을 모르면 가격과 링크만 보인다. */
function SellerRow({
  seller,
  options,
  quantity,
  open,
  sending,
  onChoose,
}: {
  seller: OfferSeller;
  options: OfferOptions;
  quantity: number;
  open: boolean;
  sending: boolean;
  onChoose: () => void;
}) {
  const total = offerTotal(seller, options, quantity);
  const shipping = seller.shipping;
  const notes = [
    shipping.fee_krw === null
      ? "배송비는 주문서에서 확인돼요"
      : shipping.fee_krw === 0
        ? "무료배송"
        : `배송비 ${won(shipping.fee_krw)}` +
          (shipping.free_over_krw === null
            ? ""
            : `, ${won(shipping.free_over_krw)} 이상 무료`),
    seller.regional_extra ? "지역에 따라 배송비가 더 붙을 수 있어요" : null,
    total !== null && unknownExtra(seller, options)
      ? "옵션 추가 금액은 주문서에서 확인돼요"
      : null,
  ].filter((note) => note !== null);
  return (
    <li
      data-testid="product-offer-seller"
      className="space-y-1 rounded-md border border-border p-2"
    >
      <div className="flex min-w-0 flex-wrap items-center justify-between gap-2">
        <a
          href={seller.url}
          target="_blank"
          rel="noreferrer noopener"
          className="touch-area min-w-0 text-sm underline underline-offset-2"
        >
          <span className="block break-words">{seller.store}</span>
        </a>
        {seller.options_unknown ? (
          <span className="shrink-0 text-xs text-muted-foreground">
            {won(seller.price_krw)}
          </span>
        ) : (
          <Button
            type="button"
            size="sm"
            className="max-w-full whitespace-normal"
            disabled={!open || sending || total === null}
            data-testid="product-offer-choose"
            onClick={onChoose}
          >
            {total === null ? "고를 수 없어요" : `${won(total)} · 주문서 준비`}
          </Button>
        )}
      </div>
      <p className="text-xs text-muted-foreground">
        {seller.options_unknown
          ? "옵션을 읽지 못해 판매처에서 확인해 주세요"
          : notes.join(", ")}
      </p>
    </li>
  );
}

/** 그 판매처에 있는 묶음의 고른 값만 보낸다. 그 판매처에 없는 묶음은 서버도 보지 않는다. */
function sellerOptions(seller: OfferSeller, options: OfferOptions) {
  return Object.fromEntries(
    seller.options
      .filter((group) => Object.hasOwn(options, group.name))
      .map((group) => [group.name, options[group.name]]),
  );
}
