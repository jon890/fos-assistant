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
  type PurchaseChoiceGroup,
  type PurchaseDecisionBody,
  type PurchaseFact,
  type PurchasePick,
  type PurchasePointsMode,
} from "@/lib/purchase-approval";

const WON = new Intl.NumberFormat("ko-KR");
const won = (value: number) => `${WON.format(value)}원`;

const ENDED: Record<Exclude<PurchaseApproval["status"], "READY">, string> = {
  WAITING:
    "다른 결제가 끝나기를 기다리고 있어요. 끝나면 승인한 조건으로 이어서 결제해요.",
  EXECUTING:
    "이미 승인한 조건으로 결제를 진행하고 있어요. 결과는 대화로 알려 드릴게요.",
  FINISHED: "이 주문서의 확인을 마쳤어요.",
  EXPIRED: "시간이 지나 승인할 수 없어요. 다시 찾아 달라고 말씀해 주세요.",
};

/** 확인 줄 종류마다 앞에 붙일 이름이다. 모르는 종류는 이름 없는 줄로 그린다(계약 `PurchaseFact`) */
const FACT_NAMES: Record<string, string> = {
  shipping: "배송지",
  delivery: "도착 예정",
  subscription: "정기배송",
};

/**
 * 상품 카드 안의 최종 구매 승인 칸이다(docs/features/connectors/purchase-flow/design.md 의 「PR4b 구매 승인 카드」, 「승인 카드의 칸
 * 계약」). 주문서에서 읽은 상품, 옵션, 수량, 금액과 읽기 전용 확인 줄(`facts`), 고를 묶음(`choices`)을 보이고 고른 조합의 카드 청구액을
 * 결제 단추에 쓴다. 묶음은 종류(`points`, `payment_method`)로만 그리고 사이트 이름을 모른다.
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
  retry = null,
  retried = false,
}: {
  approval: PurchaseApproval;
  now: number;
  /** 이 화면에서 본 개정보다 새 개정이다. 주문서나 결제 기본값이 바뀌어 다시 묻는다고 알린다 */
  changed: boolean;
  /** 이 개정에서 사람이 고른 값이다. 아직 고르지 않았으면 `null` 이고 서버 기본값을 쓴다 */
  pick: PurchasePick | null;
  onPick: (next: PurchasePick) => void;
  onChanged: (next: ProductOffer | null) => void;
  /** 하위 작업 줄 안의 시간이 지난 카드에 둘 「다시 찾기」 다. 줄 밖 카드는 null 이고 다시 찾아 달라고 말하라고 안내한다 */
  retry?: { onRetry: () => void; disabled: boolean } | null;
  /** 이 카드에서 이미 다시 찾기를 눌렀다(`RETRIED`) */
  retried?: boolean;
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
          {approval.choices.map((group) =>
            group.kind === "points" ? (
              <PointChoices
                key={group.kind}
                group={group}
                usablePointsKrw={approval.usablePointsKrw}
                offerId={approval.offerId}
                value={pointsMode}
                disabled={sending}
                onChange={setPointsMode}
              />
            ) : needsCard ? (
              <CardChoice
                key={group.kind}
                group={group}
                value={cardId}
                disabled={sending}
                onChange={setCardId}
              />
            ) : null,
          )}
          {needsCard && !hasMethods(approval) ? (
            <p className="text-muted-foreground">
              등록한 결제 카드를 읽지 못했어요. 직접 결제해 주세요.
            </p>
          ) : null}
          {!needsCard && chosen !== null ? (
            <p className="text-muted-foreground">
              포인트로 모두 내서 카드는 쓰지 않아요.
            </p>
          ) : null}
          <p data-testid="purchase-approval-charge" className="text-sm">
            {chosen === null
              ? "고를 수 있는 결제 조합이 없어요. 직접 결제해 주세요."
              : `카드 청구 ${won(chosen.chargeKrw)}`}
          </p>
          <p
            data-testid="purchase-approval-notice"
            className="text-muted-foreground"
          >
            결제는 이 카드의 결제 단추를 누를 때만 해요.
          </p>
          <div className="flex flex-wrap gap-x-2 gap-y-3">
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
        <>
          <p
            data-testid="purchase-approval-status"
            className="text-muted-foreground"
          >
            {retried
              ? "다시 찾기를 요청했어요. 지금 가격으로 다시 준비해요."
              : status === "EXPIRED" && retry !== null
                ? "시간이 지나 승인할 수 없어요. 다시 찾으면 지금 가격으로 다시 준비해요."
                : ENDED[status as keyof typeof ENDED]}
          </p>
          {status === "WAITING" && !retried ? (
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
          ) : null}
          {retry !== null && status === "EXPIRED" && !retried ? (
            <Button
              type="button"
              size="sm"
              disabled={retry.disabled}
              data-testid="purchase-approval-retry"
              onClick={retry.onRetry}
            >
              다시 찾기
            </Button>
          ) : null}
        </>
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
      {approval.facts.map((fact, index) => (
        <FactRow key={`${index}:${fact.kind}`} fact={fact} />
      ))}
    </dl>
  );
}

/** 읽기 전용 확인 줄 하나다. 모델이 아니라 주문서에서 읽은 글이지만 평문으로만 그린다(rule-57). */
function FactRow({ fact }: { fact: PurchaseFact }) {
  const name = Object.hasOwn(FACT_NAMES, fact.kind)
    ? FACT_NAMES[fact.kind]
    : null;
  // 이름 없는 줄도 dt 를 둔다. 없으면 스크린 리더가 앞 칸(주문 금액)의 값으로 읽는다.
  return name === null ? (
    <>
      <dt className="sr-only">확인</dt>
      <dd
        data-testid="purchase-approval-fact"
        data-kind={fact.kind}
        className="col-span-2 break-words text-muted-foreground"
      >
        {fact.text}
      </dd>
    </>
  ) : (
    <>
      <dt className="text-muted-foreground">{name}</dt>
      <dd
        data-testid="purchase-approval-fact"
        data-kind={fact.kind}
        className="break-words"
      >
        {fact.text}
      </dd>
    </>
  );
}

/** 결제 수단 묶음이 있는가. 등록 카드가 없으면 서버가 묶음을 보내지 않는다 */
function hasMethods(approval: PurchaseApproval) {
  return approval.choices.some(
    (group) => group.kind === "payment_method" && group.options.length > 0,
  );
}

/** 결제 수단 묶음이다. 서버가 마지막 카드로 확인하지 못했으면 빈 값에서 시작해 사람이 고른다. */
function CardChoice({
  group,
  value,
  disabled,
  onChange,
}: {
  group: Extract<PurchaseChoiceGroup, { kind: "payment_method" }>;
  value: string | null;
  disabled: boolean;
  onChange: (cardId: string | null) => void;
}) {
  return (
    <label className="block min-w-0 space-y-1">
      <span className="block text-muted-foreground">결제 수단</span>
      <NativeSelect
        data-testid="purchase-approval-card"
        value={value ?? ""}
        disabled={disabled || group.options.length === 0}
        onChange={(event) => onChange(event.target.value || null)}
      >
        {value === null ? (
          <option value="">결제 수단을 골라 주세요</option>
        ) : null}
        {group.options.map((option) => (
          <option key={option.id} value={option.id}>
            {option.label}
          </option>
        ))}
      </NativeSelect>
    </label>
  );
}

/** 포인트 묶음이다. 쓸 수 없는 선택지는 고를 수 없게 그린다. 선택지 글은 서버가 준 것이고 쓰는 금액을 붙인다. */
function PointChoices({
  group,
  usablePointsKrw,
  offerId,
  value,
  disabled,
  onChange,
}: {
  group: Extract<PurchaseChoiceGroup, { kind: "points" }>;
  usablePointsKrw: number;
  offerId: string;
  value: PurchasePointsMode | null;
  disabled: boolean;
  onChange: (mode: PurchasePointsMode) => void;
}) {
  return (
    <fieldset className="space-y-1" data-testid="purchase-approval-points">
      <legend className="text-muted-foreground">
        포인트 (사용 가능 {won(usablePointsKrw)})
      </legend>
      {group.options.map((option) => (
        <label
          key={option.id}
          className="flex min-h-11 items-center gap-2 has-[:disabled]:text-muted-foreground"
        >
          <input
            type="radio"
            name={`purchase-points-${offerId}`}
            value={option.id}
            checked={value === option.id}
            disabled={disabled || !option.enabled}
            data-testid={`purchase-approval-points-${option.id}`}
            onChange={() => onChange(option.id)}
          />
          <span>
            {option.pointsKrw > 0
              ? `${option.label} (${won(option.pointsKrw)})`
              : option.label}
            {option.enabled ? "" : " (고를 수 없어요)"}
          </span>
        </label>
      ))}
    </fieldset>
  );
}
