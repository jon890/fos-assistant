"use client";

import { Button } from "@/components/ui/button";
import { cn } from "cn";
import {
  candidateTotal,
  hasSelectableOptions,
  needsOptionStep,
  overBudget,
  won,
  type ChoiceCandidate,
  type ChoiceComparison,
  type ChoiceRecommendation,
  type LastChoice,
} from "@/lib/last-choice";
import { OfferImage } from "./product-offer-parts";

/** 마지막 선택 카드의 후보 목록과 고른 후보, 비교한 상품이다. `purchase-choice-card.tsx` 가 쓴다 */

/** 후보 목록이다. 배송비를 더한 합계가 예산을 넘거나 바로 살 수 없는 후보는 가격과 링크만 보인다(스펙 REQ3) */
export function CandidateList({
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
export function ComparisonList({
  rows,
}: {
  rows: readonly ChoiceComparison[];
}) {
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
export function ChosenCandidate({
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
