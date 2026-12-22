"use client";

import { useEffect, useRef, useState, type ReactNode } from "react";
import { Button } from "@/components/ui/button";
import { cn } from "cn";
import {
  cancelProductOffer,
  commitProductChoice,
  confirmProductPrice,
  previewProductOffer,
  retryProductOffer,
} from "@/lib/product-offer-api";
import type { ProductOffer } from "@/lib/product-offer";
import {
  candidateTotal,
  chargeOf,
  commitBlocked,
  commitLabel,
  hasSelectableOptions,
  initialPick,
  needsOptionStep,
  overBudget,
  selectableOption,
  variantGroups,
  won,
  type ChoiceCandidate,
  type ChoiceComparison,
  type ChoicePick,
  type ChoiceRecommendation,
  type LastChoice,
} from "@/lib/last-choice";
import { ChatCardFrame } from "./chat-card-frame";
import { OfferImage, Quantity } from "./product-offer-parts";
import { PurchaseChoiceTerms } from "./purchase-choice-terms";
import { useOfferNow } from "./use-offer-now";

/**
 * 화면에서 고르는 중인 값이다. 카드가 단계 안과 답 아래 사이를 옮겨 다시 그려져도 남게 대화 수준이 카드마다 갖는다(rule-69).
 * 그 개정에만 쓴다. 서버가 개정을 올리면 서버 값으로 돌아간다.
 */
export type ChoiceDraft = {
  revision: number;
  /** 옵션 묶음 이름마다 고른 옵션 번호다 */
  options: Record<string, string>;
  quantity: number;
  pick: ChoicePick;
  /** 후보를 고른 뒤 「다른 후보 보기」 로 목록을 펼쳤다 */
  showCandidates: boolean;
};

export type ChoiceDraftProps = {
  value: ChoiceDraft | null;
  onChange: (next: ChoiceDraft) => void;
};

type Sent = ReturnType<typeof cancelProductOffer>;

const STAGE_TEXT: Record<LastChoice["stage"], string> = {
  CANDIDATES: "후보를 골라 주세요",
  OPTIONS: "옵션을 골라 주세요",
  READING: "결제 조건을 읽고 있어요",
  READY: "결제 조건을 정해 주세요",
  CHOSEN: "맡겼어요",
  PRICE: "바뀐 금액을 확인해 주세요",
  DECLINED: "결제하지 않았어요",
  EXPIRED: "시간이 지났어요",
  CLOSED: "끝난 선택이에요",
};

/**
 * 맡긴 구매의 마지막 선택 카드다(docs/features/connectors/purchase-flow/design.md 의 「선택과 미리 읽기」). 후보 목록, 옵션 사진과
 * 수량, 포인트와 카드, 금액 변경 확인을 한 카드에서 그린다. 서버가 준 단계(`stage`)와 할 수 있는 동작(`can*`)만 따른다.
 * 마지막 단추를 누르기 전에는 주문이나 결제를 요청하지 않는다. 카드가 떠도 옆 패널을 열지 않는다.
 */
export function PurchaseChoiceCard({
  offer,
  choice,
  draft,
  onChanged,
}: {
  offer: ProductOffer;
  choice: LastChoice;
  draft: ChoiceDraftProps;
  /** 서버가 바꾼 카드다. 다른 카드로 바뀌었거나 다시 읽어야 하면 null 이다 */
  onChanged: (next: ProductOffer | null) => void;
}) {
  const value = currentDraft(choice, draft.value);
  const { send, sending, error } = useChoiceSend(offer, onChanged);
  const now = useOfferNow(offer);
  const expired =
    choice.stage === "EXPIRED" ||
    (choice.stage !== "CLOSED" && Date.parse(choice.expiresAt) <= now);
  const stage = expired ? "EXPIRED" : choice.stage;
  const live = !expired && !sending;
  useExpiryReload(expired && choice.stage !== "EXPIRED", onChanged);
  const candidate = choice.candidates.find(
    (row) => row.id === choice.candidateId,
  );
  const update = (next: Partial<ChoiceDraft>) =>
    draft.onChange({ ...value, ...next });

  const preview = (
    candidateId: string,
    optionIds: string[],
    quantity: number,
  ) =>
    void send(() =>
      previewProductOffer(offer.offerId, {
        revision: choice.revision,
        candidateId,
        optionIds,
        quantity,
        pointsKrw: 0,
      }),
    );
  const selectedIds = () =>
    candidate
      ? variantGroups(candidate).flatMap((group) => {
          const id = value.options[group.name];
          return id === undefined ? [] : [id];
        })
      : [];

  return (
    <ChatCardFrame
      title={candidate?.title ?? offer.snapshot.title}
      status={STAGE_TEXT[stage]}
      label="구매 선택"
      testId="purchase-choice-card"
      actions={
        <CardActions
          choice={choice}
          stage={stage}
          sending={sending}
          onRetry={() => void send(() => retryProductOffer(offer.offerId))}
          onCancel={() => void send(() => cancelProductOffer(offer.offerId))}
        />
      }
    >
      <CandidateSection
        choice={choice}
        stage={stage}
        value={value}
        live={live}
        update={update}
        preview={preview}
      />
      {choice.comparisons?.length ? (
        <ComparisonList rows={choice.comparisons} />
      ) : null}
      {stage === "OPTIONS" && candidate ? (
        <OptionPicker
          candidate={candidate}
          draft={value}
          disabled={!live || !choice.canPreview}
          onChange={update}
          onSubmit={() => preview(candidate.id, selectedIds(), value.quantity)}
        />
      ) : null}
      {stage === "READING" ? (
        <p className="text-xs text-muted-foreground" role="status">
          비서가 배송비, 포인트와 카드를 읽고 있어요.
        </p>
      ) : null}
      {stage === "READY" && candidate ? (
        <ReadyStep
          choice={choice}
          pick={value.pick}
          live={live}
          onQuantity={(quantity) =>
            preview(candidate.id, [...choice.optionIds], quantity)
          }
          onPick={(pick) => update({ pick })}
          onCommit={() =>
            void send(() =>
              commitProductChoice(
                offer.offerId,
                commitBody(choice, candidate.id, value.pick),
              ),
            )
          }
        />
      ) : null}
      <ChosenSummary
        choice={choice}
        stage={stage}
        submitted={offer.actionId !== null}
        confirm={
          stage === "PRICE"
            ? {
                disabled: !live || !choice.canConfirmPrice,
                onDecide: (accept) =>
                  void send(() =>
                    confirmProductPrice(offer.offerId, {
                      revision: choice.revision,
                      accept,
                    }),
                  ),
              }
            : null
        }
      />
      {error ? (
        <p role="alert" className="text-xs text-destructive">
          {error}
        </p>
      ) : null}
    </ChatCardFrame>
  );
}

/**
 * 화면 시각으로 선택 기한이 지났는데 서버가 아직 시간 지남을 주지 않은 카드는 한 번 다시 읽는다. 서버가 주는 「다시 찾기」 가능 여부를 받으려는 것이다
 */
function useExpiryReload(
  stale: boolean,
  onChanged: (next: ProductOffer | null) => void,
) {
  const reload = useRef(onChanged);
  useEffect(() => {
    reload.current = onChanged;
  });
  useEffect(() => {
    if (stale) reload.current(null);
  }, [stale]);
}

/**
 * 카드 단추의 요청이다. 응답 전 두 번째 누름은 보내지 않는다. 개정이 지났으면 목록을 다시 읽고 다시 고르게 하며 자동으로 다시 보내지 않는다
 */
function useChoiceSend(
  offer: ProductOffer,
  onChanged: (next: ProductOffer | null) => void,
) {
  const [sending, setSending] = useState(false);
  /** 다시 그리기 전에 온 두 번째 누름도 막는다. 같은 개정으로 두 번 보내지 않는다 */
  const inFlight = useRef(false);
  const [error, setError] = useState<string | null>(null);
  async function send(action: () => Sent) {
    if (inFlight.current) return;
    inFlight.current = true;
    setSending(true);
    setError(null);
    const result = await action();
    inFlight.current = false;
    setSending(false);
    // 다시 고른 카드는 서버가 새 카드로 바꿔 돌려준다. 목록을 다시 읽어 새 카드를 그린다.
    if (result.ok)
      return onChanged(
        result.data.offerId === offer.offerId ? result.data : null,
      );
    if (
      result.code === "PRODUCT_OFFER_INVALID_CHOICE" ||
      result.code === "PRODUCT_OFFER_NOT_OPEN"
    ) {
      setError("선택 내용이 바뀌었어요. 지금 내용을 보고 다시 골라 주세요.");
      return onChanged(null);
    }
    setError(result.message);
  }
  return { send, sending, error };
}

/** 후보 목록이나 고른 후보다. 고른 뒤에도 다른 후보 보기와 옵션 다시 고르기로 돌아갈 수 있다(스펙 REQ14) */
function CandidateSection({
  choice,
  stage,
  value,
  live,
  update,
  preview,
}: {
  choice: LastChoice;
  stage: LastChoice["stage"];
  value: ChoiceDraft;
  live: boolean;
  update: (next: Partial<ChoiceDraft>) => void;
  preview: (candidateId: string, optionIds: string[], quantity: number) => void;
}) {
  const candidate = choice.candidates.find(
    (row) => row.id === choice.candidateId,
  );
  // 맡긴 뒤(CHOSEN)와 인상 확인 중(PRICE)에는 다시 고르는 단추를 두지 않는다. 한 번 눌러 맡긴 구매가 바로 끝나지 않게 한다.
  const reopenable =
    choice.canPreview && live && (stage === "OPTIONS" || stage === "READY");
  return stage === "CANDIDATES" ||
    (value.showCandidates && choice.canPreview) ? (
    <CandidateList
      choice={choice}
      selected={choice.candidateId}
      disabled={!live || !choice.canPreview}
      onPick={(row) => {
        update({ showCandidates: false, options: {} });
        preview(row.id, [], value.quantity);
      }}
    />
  ) : candidate ? (
    <ChosenCandidate
      candidate={candidate}
      recommendation={choice.recommendation}
      optionIds={choice.optionIds}
      quantity={choice.quantity}
      onShowOthers={
        reopenable && choice.candidates.length > 1
          ? () => update({ showCandidates: true })
          : null
      }
      onRepickOptions={
        // 후보가 하나여도 고른 옵션을 바꿀 수 있다. 같은 후보에 빈 옵션을 보내면 서버가 옵션 단계를 다시 연다.
        reopenable && stage !== "OPTIONS" && needsOptionStep(candidate)
          ? () => {
              update({ options: {} });
              preview(candidate.id, [], choice.quantity);
            }
          : null
      }
    />
  ) : null;
}

/** 저장한 값이 지금 개정의 것이면 그 값을, 아니면 서버 값으로 처음 값을 만든다 */
function currentDraft(choice: LastChoice, stored: ChoiceDraft | null) {
  if (stored && stored.revision === choice.revision) return stored;
  const candidate = choice.candidates.find(
    (row) => row.id === choice.candidateId,
  );
  const options: Record<string, string> = {};
  if (candidate)
    for (const option of candidate.options)
      if (choice.optionIds.includes(option.id))
        options[option.group] = option.id;
  return {
    revision: choice.revision,
    options,
    quantity: choice.quantity,
    pick: initialPick(choice),
    showCandidates: false,
  } satisfies ChoiceDraft;
}

/** 마지막 선택 본문이다. 준비만 맡겼으면 포인트와 카드를 보내지 않고, 청구액이 0원이면 카드를 보내지 않는다 */
function commitBody(choice: LastChoice, candidateId: string, pick: ChoicePick) {
  const paid =
    choice.intent === "PREPARE"
      ? { pointsKrw: 0 }
      : chargeOf(choice, pick) === 0 || pick.cardId === null
        ? { pointsKrw: pick.pointsKrw }
        : { pointsKrw: pick.pointsKrw, cardId: pick.cardId };
  return {
    revision: choice.revision,
    candidateId,
    optionIds: [...choice.optionIds],
    quantity: choice.quantity,
    ...paid,
    intent: choice.intent,
  };
}

/** 조건을 읽은 마지막 카드다. 수량을 바꾸면 조건을 다시 읽고, 포인트와 카드는 화면에서 고른 뒤 마지막 단추로 보낸다 */
function ReadyStep({
  choice,
  pick,
  live,
  onQuantity,
  onPick,
  onCommit,
}: {
  choice: LastChoice;
  pick: ChoicePick;
  live: boolean;
  onQuantity: (quantity: number) => void;
  onPick: (pick: ChoicePick) => void;
  onCommit: () => void;
}) {
  return (
    <>
      <Quantity
        value={choice.quantity}
        disabled={!live || !choice.canPreview}
        onChange={onQuantity}
      />
      {!choice.conditions?.ready && choice.canPreview ? (
        <Button
          type="button"
          size="sm"
          variant="outline"
          disabled={!live}
          onClick={() => onQuantity(choice.quantity)}
        >
          결제 조건 다시 읽기
        </Button>
      ) : null}
      <PurchaseChoiceTerms
        choice={choice}
        pick={pick}
        disabled={!live}
        onPick={onPick}
      />
      <CommitButton
        choice={choice}
        pick={pick}
        disabled={!live}
        onCommit={onCommit}
      />
    </>
  );
}

function CardActions({
  choice,
  stage,
  sending,
  onRetry,
  onCancel,
}: {
  choice: LastChoice;
  stage: LastChoice["stage"];
  sending: boolean;
  onRetry: () => void;
  onCancel: () => void;
}) {
  const retry = stage === "EXPIRED" && choice.canRetry;
  if (!retry && !choice.canCancel) return null;
  return (
    <div className="flex flex-wrap gap-2">
      {retry ? (
        <Button
          type="button"
          size="sm"
          disabled={sending}
          data-testid="purchase-choice-retry"
          onClick={onRetry}
        >
          다시 찾기
        </Button>
      ) : null}
      {choice.canCancel ? (
        <Button
          type="button"
          variant="outline"
          size="sm"
          disabled={sending}
          data-testid="purchase-choice-cancel"
          onClick={onCancel}
        >
          그만두기
        </Button>
      ) : null}
    </div>
  );
}

/** 후보 목록이다. 배송비를 더한 합계가 예산을 넘거나 바로 살 수 없는 후보는 가격과 링크만 보인다(스펙 REQ3) */
function CandidateList({
  choice,
  selected,
  disabled,
  onPick,
}: {
  choice: LastChoice;
  selected: string | undefined;
  disabled: boolean;
  onPick: (candidate: ChoiceCandidate) => void;
}) {
  return (
    <ul className="space-y-2" data-testid="purchase-choice-candidates">
      {choice.candidates.map((row) => {
        const over = overBudget(choice, row);
        return (
          <li
            key={row.id}
            data-testid="purchase-choice-candidate"
            data-selected={row.id === selected || undefined}
            className={cn(
              "flex min-w-0 gap-3 rounded-md border border-border p-2",
              row.id === selected && "border-primary",
            )}
          >
            <OfferImage key={row.imageUrl} url={row.imageUrl ?? null} />
            <div className="min-w-0 flex-1 space-y-1">
              <CandidateFacts candidate={row} quantity={choice.quantity} />
              <Recommendation
                candidate={row}
                recommendation={choice.recommendation}
              />
              {!row.available ? (
                <p className="text-xs text-muted-foreground">
                  여기서는 바로 살 수 없어요. 링크에서 확인해 주세요.
                </p>
              ) : !hasSelectableOptions(row) ? (
                <p className="text-xs text-muted-foreground">
                  품절이 아니고 추가 금액을 확인한 옵션이 없어요. 링크에서
                  확인해 주세요.
                </p>
              ) : over ? (
                <p className="text-xs text-muted-foreground">
                  배송비를 더하면 예산 {won(choice.budgetKrw ?? 0)}을 넘어요.
                </p>
              ) : (
                <Button
                  type="button"
                  size="sm"
                  variant={needsOptionStep(row) ? "outline" : "default"}
                  disabled={disabled}
                  data-testid="purchase-choice-pick"
                  onClick={() => onPick(row)}
                >
                  {needsOptionStep(row) ? "옵션 보기" : "이 상품 고르기"}
                </Button>
              )}
            </div>
          </li>
        );
      })}
    </ul>
  );
}

/** 후보 한 개의 이름, 판매처, 요청 수량의 합계, 도착 예정, 지난 구매가와 비교 링크다 */
function CandidateFacts({
  candidate,
  quantity,
}: {
  candidate: ChoiceCandidate;
  quantity: number;
}) {
  const shipping =
    candidate.shippingKrw === undefined
      ? "배송비는 주문서에서 확인돼요"
      : candidate.shippingKrw === 0
        ? "무료배송"
        : `배송비 ${won(candidate.shippingKrw)} 포함`;
  return (
    <div className="min-w-0 space-y-0.5 text-xs text-muted-foreground">
      <p className="truncate text-sm text-foreground">{candidate.title}</p>
      <p>
        <a
          href={candidate.url}
          target="_blank"
          rel="noreferrer noopener"
          className="underline underline-offset-2 hover:text-foreground"
        >
          {candidate.store}
        </a>
        {" · "}
        <span data-testid="purchase-choice-total">
          {quantity > 1 ? `${quantity}개 ` : ""}
          {won(candidateTotal(candidate, quantity))}
        </span>{" "}
        ({shipping})
      </p>
      {candidate.arrival ? <p>{candidate.arrival}</p> : null}
      {candidate.lastPriceKrw !== undefined ? (
        <p data-testid="purchase-choice-last">
          지난 구매 {won(candidate.lastPriceKrw)}
          {candidate.lastPaidAt ? ` (${candidate.lastPaidAt})` : ""}
        </p>
      ) : null}
      {candidate.compareUrl ? (
        <a
          href={candidate.compareUrl}
          target="_blank"
          rel="noreferrer noopener"
          className="underline underline-offset-2 hover:text-foreground"
        >
          가격비교 보기
        </a>
      ) : null}
    </div>
  );
}

/** 비교한 구성마다 실제 확인한 값만 그린다. 단위 가격과 체감가는 확인된 금액으로 계산한다. */
function ComparisonList({ rows }: { rows: readonly ChoiceComparison[] }) {
  return (
    <section
      aria-label="비교한 상품 조건"
      data-testid="purchase-choice-comparisons"
      className="space-y-2"
    >
      <h3 className="text-sm font-medium">비교한 상품 조건</h3>
      {rows.map((row, index) => {
        const total = row.expectedTotalKrw;
        const reward = row.expectedRewardKrw;
        const effective =
          total !== undefined && reward !== undefined
            ? Math.max(0, total - reward)
            : undefined;
        const unit = row.unitLabel ?? "단위";
        const perUnit = (value: number | undefined) =>
          value !== undefined && row.unitCount !== undefined
            ? `${value % row.unitCount === 0 ? "" : "약 "}${won(Math.round(value / row.unitCount))}/${unit}`
            : "확인 못 함";
        const displayed = (value: number | undefined) =>
          value === undefined ? "확인 못 함" : won(value);
        return (
          <div
            key={`${row.title}-${row.store}-${row.configuration}-${index}`}
            data-testid="purchase-choice-comparison"
            className="rounded-md border border-border p-2 space-y-1"
          >
            <p className="text-sm font-medium break-words">{row.title}</p>
            <p className="text-xs text-muted-foreground break-words">
              {row.store ?? "판매처 확인 못 함"} ·{" "}
              {row.configuration ?? "구성 확인 못 함"}
            </p>
            <dl className="grid grid-cols-2 gap-x-3 gap-y-1 text-xs">
              <div>
                <dt className="text-muted-foreground">결제 예상액</dt>
                <dd>{displayed(total)}</dd>
              </div>
              <div>
                <dt className="text-muted-foreground">{unit}당 결제 예상액</dt>
                <dd>{perUnit(total)}</dd>
              </div>
              <div>
                <dt className="text-muted-foreground">확인한 적립 예상액</dt>
                <dd>{displayed(reward)}</dd>
              </div>
              <div>
                <dt className="text-muted-foreground">조건부 추가 적립</dt>
                <dd>{displayed(row.conditionalRewardKrw)}</dd>
              </div>
              <div>
                <dt className="text-muted-foreground">실 체감가</dt>
                <dd>{displayed(effective)}</dd>
              </div>
              <div>
                <dt className="text-muted-foreground">{unit}당 실 체감가</dt>
                <dd>{perUnit(effective)}</dd>
              </div>
            </dl>
            {row.rewardConditions ? (
              <p className="text-xs text-muted-foreground break-words">
                {row.rewardConditions}
              </p>
            ) : null}
            {row.excludedReason ? (
              <p className="text-xs text-muted-foreground break-words">
                비교 제외: {row.excludedReason}
              </p>
            ) : null}
          </div>
        );
      })}
    </section>
  );
}

function Recommendation({
  candidate,
  recommendation,
}: {
  candidate: ChoiceCandidate;
  recommendation?: ChoiceRecommendation;
}) {
  if (recommendation?.candidateId !== candidate.id) return null;
  const options = candidate.options.filter((option) =>
    recommendation.optionIds.includes(option.id),
  );
  return (
    <div
      className="space-y-0.5 text-xs"
      data-testid="purchase-choice-recommendation"
    >
      <span className="rounded bg-primary/10 px-1.5 py-0.5 font-medium text-primary">
        추천
      </span>
      {options.length > 0 ? (
        <p>{options.map((option) => option.label).join(", ")}</p>
      ) : null}
      <p className="text-muted-foreground">{recommendation.reason}</p>
    </div>
  );
}

/** 고른 후보와 고른 옵션의 사진이다. 다른 후보나 옵션을 다시 고를 수 있으면 그 단추를 둔다 */
function ChosenCandidate({
  candidate,
  recommendation,
  optionIds,
  quantity,
  onShowOthers,
  onRepickOptions,
}: {
  candidate: ChoiceCandidate;
  recommendation?: ChoiceRecommendation;
  optionIds: readonly string[];
  quantity: number;
  onShowOthers: (() => void) | null;
  onRepickOptions: (() => void) | null;
}) {
  const chosen = candidate.options.filter((option) =>
    optionIds.includes(option.id),
  );
  const photo =
    chosen.find((option) => option.imageUrl)?.imageUrl ??
    (needsOptionStep(candidate) ? null : (candidate.imageUrl ?? null));
  return (
    <div
      className="flex min-w-0 gap-3"
      data-testid="purchase-choice-chosen-candidate"
    >
      <OfferImage key={photo} url={photo} />
      <div className="min-w-0 flex-1 space-y-1">
        <CandidateFacts candidate={candidate} quantity={quantity} />
        <Recommendation candidate={candidate} recommendation={recommendation} />
        {chosen.length > 0 ? (
          <p className="text-xs" data-testid="purchase-choice-chosen-options">
            {chosen
              .map((option) => `${option.group} ${option.label}`)
              .join(", ")}
          </p>
        ) : null}
        {onShowOthers ? (
          <Button
            type="button"
            size="sm"
            variant="ghost"
            data-testid="purchase-choice-others"
            onClick={onShowOthers}
          >
            다른 후보 보기
          </Button>
        ) : null}
        {onRepickOptions ? (
          <Button
            type="button"
            size="sm"
            variant="ghost"
            data-testid="purchase-choice-repick-options"
            onClick={onRepickOptions}
          >
            옵션 다시 고르기
          </Button>
        ) : null}
      </div>
    </div>
  );
}

/** 옵션 묶음마다 사진과 이름, 추가 금액과 품절을 보이고 하나씩 고른다. 사진을 읽지 못한 옵션은 상품 화면을 안내한다(스펙 「마지막 선택」) */
function OptionPicker({
  candidate,
  draft,
  disabled,
  onChange,
  onSubmit,
}: {
  candidate: ChoiceCandidate;
  draft: ChoiceDraft;
  disabled: boolean;
  onChange: (next: Partial<ChoiceDraft>) => void;
  onSubmit: () => void;
}) {
  const groups = variantGroups(candidate);
  const done = groups.every((group) =>
    group.values.some(
      (option) =>
        option.id === draft.options[group.name] && selectableOption(option),
    ),
  );
  return (
    <div className="space-y-3" data-testid="purchase-choice-options">
      {groups.map((group) => (
        <fieldset key={group.name} className="min-w-0 space-y-1">
          <legend className="text-xs text-muted-foreground">
            {group.name}
          </legend>
          <div className="grid grid-cols-2 gap-2 sm:grid-cols-3">
            {group.values.map((option) => (
              <OptionTile
                key={option.id}
                selected={draft.options[group.name] === option.id}
                disabled={disabled || !selectableOption(option)}
                label={option.label}
                photo={option.imageUrl ?? null}
                note={
                  option.soldOut
                    ? "품절"
                    : option.extraKrw === undefined
                      ? "추가 금액 모름"
                      : option.extraKrw === 0
                        ? null
                        : `${option.extraKrw > 0 ? "+" : ""}${won(option.extraKrw)}`
                }
                onSelect={() =>
                  onChange({
                    options: { ...draft.options, [group.name]: option.id },
                  })
                }
              />
            ))}
          </div>
        </fieldset>
      ))}
      {groups.some((group) => group.values.some((o) => !o.imageUrl)) ? (
        <p className="text-xs text-muted-foreground">
          사진을 읽지 못한 옵션은{" "}
          <a
            href={candidate.url}
            target="_blank"
            rel="noreferrer noopener"
            className="underline underline-offset-2"
          >
            상품 화면
          </a>
          에서 확인해 주세요.
        </p>
      ) : null}
      <Quantity
        value={draft.quantity}
        disabled={disabled}
        onChange={(quantity) => onChange({ quantity })}
      />
      <Button
        type="button"
        size="sm"
        disabled={disabled || !done}
        data-testid="purchase-choice-options-done"
        onClick={onSubmit}
      >
        이 옵션으로 조건 보기
      </Button>
    </div>
  );
}

function OptionTile({
  selected,
  disabled,
  label,
  photo,
  note,
  onSelect,
}: {
  selected: boolean;
  disabled: boolean;
  label: string;
  photo: string | null;
  note: string | null;
  onSelect: () => void;
}) {
  return (
    <button
      type="button"
      aria-pressed={selected}
      disabled={disabled}
      data-testid="purchase-choice-option"
      onClick={onSelect}
      className={cn(
        "flex min-w-0 flex-col items-center gap-1 rounded-md border border-border p-2 text-xs disabled:opacity-50",
        selected && "border-primary ring-1 ring-primary",
      )}
    >
      {photo ? (
        <OfferImage key={photo} url={photo} />
      ) : (
        <span
          className="flex size-16 items-center justify-center rounded-md bg-muted text-[11px] text-muted-foreground"
          data-testid="purchase-choice-no-photo"
        >
          사진 없음
        </span>
      )}
      <span className="max-w-full truncate">{label}</span>
      {note ? <span className="text-muted-foreground">{note}</span> : null}
    </button>
  );
}

/** 마지막 단추와 그 위 안내다. 구매를 맡기면 추가 인증 없이 결제될 수 있음을 바로 위에 알린다(스펙 REQ4) */
function CommitButton({
  choice,
  pick,
  disabled,
  onCommit,
}: {
  choice: LastChoice;
  pick: ChoicePick;
  disabled: boolean;
  onCommit: () => void;
}) {
  const blocked = commitBlocked(choice, pick);
  return (
    <div className="space-y-1">
      {blocked ? (
        <p
          className="text-xs text-muted-foreground"
          data-testid="purchase-choice-blocked"
        >
          {blocked}
        </p>
      ) : null}
      <p
        className="text-xs text-muted-foreground"
        data-testid="purchase-choice-notice"
      >
        {choice.intent === "BUY"
          ? "누르면 비서가 주문서를 채우고 결제 단추까지 눌러요. 추가 인증 없이 바로 결제될 수 있어요."
          : "누르면 비서가 주문서까지만 준비해요. 결제하지 않아요."}
      </p>
      <Button
        type="button"
        className="w-full"
        disabled={disabled || blocked !== null || !choice.canCommit}
        data-testid="purchase-choice-commit"
        onClick={onCommit}
      >
        {commitLabel(choice, pick)}
      </Button>
    </div>
  );
}

/** 맡긴 뒤의 한 줄과 금액 변경 안내다(스펙 REQ9) */
function ChosenSummary({
  choice,
  stage,
  submitted,
  confirm,
}: {
  choice: LastChoice;
  stage: LastChoice["stage"];
  /** 비서가 제출을 기록해 카드가 닫혔다(`actionId`). 사람 확인 없이 지나간 금액 변경도 이때 보인다 */
  submitted: boolean;
  /** 인상 확인 단계의 단추다. 그 밖의 단계는 null 이다 */
  confirm: { disabled: boolean; onDecide: (accept: boolean) => void } | null;
}) {
  const lines: ReactNode[] = [];
  const handed = stage === "CHOSEN" || (stage === "CLOSED" && submitted);
  if (handed)
    lines.push(
      choice.intent === "BUY"
        ? `${won(choice.chargeKrw ?? 0)} 구매를 맡겼어요. 비서가 주문서를 채우고 결제 단추까지 눌러요.`
        : "주문서 준비를 맡겼어요. 결제하지 않아요.",
    );
  if (stage === "DECLINED")
    lines.push(
      "바뀐 금액으로는 결제하지 않았어요. 이 구매를 끝내려면 그만두기를 눌러 주세요.",
    );
  const change = choice.change;
  if (change && (handed || stage === "PRICE" || stage === "DECLINED"))
    lines.push(
      `주문 합계 ${won(change.previousTotalKrw)} → ${won(change.orderTotalKrw)}, 카드 청구 ${won(change.previousChargeKrw)} → ${won(change.chargeKrw)}`,
    );
  if (lines.length === 0 && !confirm) return null;
  return (
    <>
      <div className="space-y-1 text-xs" data-testid="purchase-choice-summary">
        {lines.map((line, index) => (
          <p key={index}>{line}</p>
        ))}
      </div>
      {confirm ? (
        <PriceConfirm chargeKrw={change?.chargeKrw ?? null} {...confirm} />
      ) : null}
    </>
  );
}

/** 인증 없이 바로 결제되는데 금액이 올랐을 때 한 번 확인받는다(스펙 「금액과 조건 대조」) */
function PriceConfirm({
  chargeKrw,
  disabled,
  onDecide,
}: {
  chargeKrw: number | null;
  disabled: boolean;
  onDecide: (accept: boolean) => void;
}) {
  return (
    <div className="space-y-1">
      <p className="text-xs">
        금액이 올랐어요. 인증 없이 바로 결제되는 주문이라 이 금액으로 결제할지
        골라 주세요.
      </p>
      <div className="flex flex-wrap gap-2">
        <Button
          type="button"
          size="sm"
          disabled={disabled}
          data-testid="purchase-choice-price-accept"
          onClick={() => onDecide(true)}
        >
          {chargeKrw === null
            ? "바뀐 금액으로 결제"
            : `${won(chargeKrw)}으로 결제`}
        </Button>
        <Button
          type="button"
          size="sm"
          variant="outline"
          disabled={disabled}
          data-testid="purchase-choice-price-decline"
          onClick={() => onDecide(false)}
        >
          결제하지 않기
        </Button>
      </div>
    </div>
  );
}
