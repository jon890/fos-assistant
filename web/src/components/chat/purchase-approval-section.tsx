"use client";

import { useRef, useState } from "react";
import { Button } from "@/components/ui/button";
import { NativeSelect } from "@/components/ui/native-select";
import type { ProductOffer } from "@/lib/product-offer";
import {
  approveBody,
  decidePurchaseApproval,
  initialPurchaseChoice,
  pointChoice,
  purchaseApprovalOpen,
  type PurchaseApproval,
  type PurchaseDecisionBody,
  type PurchasePick,
  type PurchasePointsMode,
} from "@/lib/purchase-approval";

const WON = new Intl.NumberFormat("ko-KR");
const won = (value: number) => `${WON.format(value)}원`;

const ENDED: Record<Exclude<PurchaseApproval["status"], "READY">, string> = {
  EXECUTING:
    "이미 승인한 조건으로 결제를 진행하고 있어요. 결과는 대화로 알려 드릴게요.",
  FINISHED: "이 주문서의 확인을 마쳤어요.",
  EXPIRED: "시간이 지나 승인할 수 없어요. 다시 찾아 달라고 말씀해 주세요.",
};

/**
 * 상품 카드 안의 최종 구매 승인 칸이다(docs/features/connectors/purchase-flow/design.md 의 「PR4b 구매 승인 카드」).
 * 주문서에서 읽은 상품, 옵션, 수량, 금액과 포인트 두 선택지, 등록 카드를 보이고 고른 조합의 카드 청구액을 결제 단추에 쓴다.
 * 금액은 서버가 계산한 선택지 값만 쓴다. 고른 값은 대화 수준(`useProductOffers`)이 카드와 개정마다 갖는다. 카드가 답 아래와 대화 맨 아래
 * 사이를 옮겨 다시 그려져도 고른 값이 남고, 개정이 바뀌면 서버 기본값으로 돌아간다([rule-69]).
 */
export function PurchaseApprovalSection({
  approval,
  now,
  changed,
  pick,
  onPick,
  onChanged,
}: {
  approval: PurchaseApproval;
  now: number;
  /** 이 화면에서 본 개정보다 새 개정이다. 주문서나 결제 기본값이 바뀌어 다시 묻는다고 알린다 */
  changed: boolean;
  /** 이 개정에서 사람이 고른 값이다. 아직 고르지 않았으면 `null` 이고 서버 기본값을 쓴다 */
  pick: PurchasePick | null;
  onPick: (next: PurchasePick) => void;
  onChanged: (next: ProductOffer | null) => void;
}) {
  const { pointsMode, cardId } = pick ?? initialPurchaseChoice(approval);
  const setPointsMode = (mode: PurchasePointsMode) =>
    onPick({ pointsMode: mode, cardId });
  const setCardId = (card: string | null) =>
    onPick({ pointsMode, cardId: card });
  const [sending, setSending] = useState(false);
  /** 다시 그리기 전에 온 두 번째 누름도 막는다. 같은 개정으로 결정을 두 번 보내지 않는다 */
  const inFlight = useRef(false);
  const [error, setError] = useState<string | null>(null);
  const open = purchaseApprovalOpen(approval, now);
  const status = open
    ? "READY"
    : approval.status === "READY"
      ? "EXPIRED"
      : approval.status;
  const chosen = pointsMode === null ? null : pointChoice(approval, pointsMode);
  const body = approveBody(approval, pointsMode, cardId);
  const needsCard = chosen !== null && chosen.chargeKrw > 0;

  async function send(decision: PurchaseDecisionBody) {
    if (inFlight.current) return;
    inFlight.current = true;
    setSending(true);
    setError(null);
    const result = await decidePurchaseApproval<ProductOffer>(
      approval.offerId,
      decision,
    );
    inFlight.current = false;
    setSending(false);
    if (result.ok) return onChanged(result.data);
    // 개정이 바뀌었거나 끝난 카드면 지금 카드를 다시 읽는다. 새 개정이면 바뀌었다는 안내와 함께 다시 그린다.
    if (result.code === "PRODUCT_OFFER_NOT_OPEN") {
      setError(
        "주문서 조건이 바뀌었거나 끝난 카드예요. 지금 카드를 확인해 주세요.",
      );
      return onChanged(null);
    }
    setError(
      result.code === "PRODUCT_OFFER_INVALID_CHOICE"
        ? "고른 포인트와 카드로는 결제할 수 없어요. 다시 골라 주세요."
        : result.message,
    );
  }

  return (
    <section
      data-testid="purchase-approval"
      data-status={status}
      data-revision={approval.revision}
      className="space-y-2 rounded-md border border-border p-2 text-xs"
    >
      <p className="text-sm font-medium">최종 결제 확인</p>
      {changed && open ? (
        <p data-testid="purchase-approval-changed" role="status">
          조건이 바뀌어 다시 확인을 받아요. 금액과 포인트, 카드를 다시 봐
          주세요.
        </p>
      ) : null}
      <OrderSummary approval={approval} />
      {open ? (
        <>
          <PointChoices
            approval={approval}
            value={pointsMode}
            disabled={sending}
            onChange={setPointsMode}
          />
          {needsCard ? (
            <CardChoice
              approval={approval}
              value={cardId}
              disabled={sending}
              onChange={setCardId}
            />
          ) : chosen !== null ? (
            <p className="text-muted-foreground">
              포인트로 모두 내서 카드는 쓰지 않아요.
            </p>
          ) : null}
          <p data-testid="purchase-approval-charge" className="text-sm">
            {chosen === null
              ? "고를 수 있는 결제 조합이 없어요. 직접 결제해 주세요."
              : `카드 청구 ${won(chosen.chargeKrw)}`}
          </p>
          <div className="flex flex-wrap gap-2">
            <Button
              type="button"
              size="sm"
              disabled={sending || body === null}
              data-testid="purchase-approval-approve"
              onClick={() => body && void send(body)}
            >
              {chosen === null
                ? "결제할 수 없어요"
                : `${won(chosen.chargeKrw)} 결제`}
            </Button>
            <Button
              type="button"
              variant="outline"
              size="sm"
              disabled={sending}
              data-testid="purchase-approval-manual"
              onClick={() =>
                void send({ revision: approval.revision, decision: "MANUAL" })
              }
            >
              직접 결제할게요
            </Button>
            <Button
              type="button"
              variant="ghost"
              size="sm"
              disabled={sending}
              data-testid="purchase-approval-stop"
              onClick={() =>
                void send({ revision: approval.revision, decision: "STOP" })
              }
            >
              그만두기
            </Button>
          </div>
        </>
      ) : (
        <p
          data-testid="purchase-approval-status"
          className="text-muted-foreground"
        >
          {ENDED[status as keyof typeof ENDED]}
        </p>
      )}
      {error ? (
        <p role="alert" className="text-destructive">
          {error}
        </p>
      ) : null}
    </section>
  );
}

/** 주문서에서 읽은 상품, 옵션, 수량, 포인트 쓰기 전 주문 금액이다. */
function OrderSummary({ approval }: { approval: PurchaseApproval }) {
  return (
    <dl className="grid grid-cols-[auto_minmax(0,1fr)] gap-x-3 gap-y-1">
      <dt className="text-muted-foreground">상품</dt>
      <dd data-testid="purchase-approval-title" className="break-words">
        {approval.title}
      </dd>
      {approval.options.length > 0 ? (
        <>
          <dt className="text-muted-foreground">옵션</dt>
          <dd className="break-words">{approval.options.join(", ")}</dd>
        </>
      ) : null}
      <dt className="text-muted-foreground">수량</dt>
      <dd>{approval.quantity}개</dd>
      <dt className="text-muted-foreground">주문 금액</dt>
      <dd data-testid="purchase-approval-total">
        {won(approval.orderTotalKrw)}
      </dd>
    </dl>
  );
}

/** 등록 카드 고르기다. 서버가 마지막 카드로 확인하지 못했으면 빈 값에서 시작해 사람이 고른다. */
function CardChoice({
  approval,
  value,
  disabled,
  onChange,
}: {
  approval: PurchaseApproval;
  value: string | null;
  disabled: boolean;
  onChange: (cardId: string | null) => void;
}) {
  return (
    <label className="block min-w-0 space-y-1">
      <span className="block text-muted-foreground">결제 카드</span>
      <NativeSelect
        data-testid="purchase-approval-card"
        value={value ?? ""}
        disabled={disabled || approval.cards.length === 0}
        onChange={(event) => onChange(event.target.value || null)}
      >
        {value === null ? <option value="">카드를 골라 주세요</option> : null}
        {approval.cards.map((card) => (
          <option key={card.id} value={card.id}>
            {card.label}
          </option>
        ))}
      </NativeSelect>
    </label>
  );
}

/** 포인트 두 선택지다. 쓸 수 없는 조합은 고를 수 없게 그린다. */
function PointChoices({
  approval,
  value,
  disabled,
  onChange,
}: {
  approval: PurchaseApproval;
  value: PurchasePointsMode | null;
  disabled: boolean;
  onChange: (mode: PurchasePointsMode) => void;
}) {
  return (
    <fieldset className="space-y-1" data-testid="purchase-approval-points">
      <legend className="text-muted-foreground">
        포인트 (사용 가능 {won(approval.usablePointsKrw)})
      </legend>
      {approval.pointChoices.map((choice) => (
        <label
          key={choice.mode}
          className="flex items-center gap-2 has-[:disabled]:text-muted-foreground"
        >
          <input
            type="radio"
            name={`purchase-points-${approval.offerId}`}
            value={choice.mode}
            checked={value === choice.mode}
            disabled={disabled || !choice.enabled}
            data-testid={`purchase-approval-points-${choice.mode}`}
            onChange={() => onChange(choice.mode)}
          />
          <span>
            {choice.mode === "ALL"
              ? `포인트 ${won(choice.pointsKrw)} 쓰기`
              : "포인트 쓰지 않기"}
            {choice.enabled ? "" : " (고를 수 없어요)"}
          </span>
        </label>
      ))}
    </fieldset>
  );
}
