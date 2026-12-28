"use client";

import { LINK_CLASS } from "@/lib/link-class";
import { Button } from "@/components/ui/button";
import { cn } from "cn";
import {
  candidateOffer,
  comparedName,
  comparedQuantity,
  effectivePrice,
  foldedComparisons,
  overBudget,
  unlinkedComparisons,
  type ChoiceConfiguration,
} from "@/lib/choice-benefit";
import {
  candidateShipping,
  hasSelectableOptions,
  nameBesideShowtime,
  needsOptionStep,
  showtimeText,
  totalUnread,
  unpriced,
  won,
  type ChoiceCandidate,
  type ChoiceComparison,
  type ChoiceRecommendation,
  type LastChoice,
} from "@/lib/last-choice";
import { RewardLines, unitPrice } from "./purchase-choice-benefit";
import { OfferImage } from "./product-offer-parts";
import { ShowtimeGroups } from "./purchase-choice-showtimes";

/** 마지막 선택 카드의 후보 목록과 고른 후보, 비교한 상품이다. `purchase-choice-card.tsx` 가 쓴다 */

/** 후보 목록이다. 보이는 합계가 예산을 넘거나 바로 살 수 없는 후보는 가격과 링크만 보인다(스펙 REQ3). 금액을 모르는 회차는 목록 아래에 시간 단추로 묶는다 */
export function CandidateList({
  choice,
  configuration,
  disabled,
  onPick,
}: {
  choice: LastChoice;
  /** 화면에서 지금 고른 옵션과 수량이다. 옵션은 고른 후보에만 쓴다 */
  configuration: ChoiceConfiguration;
  disabled: boolean;
  onPick: (candidate: ChoiceCandidate) => void;
}) {
  const { quantity } = configuration;
  const priced = choice.candidates.filter((row) => !unpriced(row));
  const folded = unlinkedComparisons(choice) ? [] : foldedComparisons(choice);
  return (
    <>
      {priced.length > 0 ? (
        <ul
          className="@container space-y-2"
          data-testid="purchase-choice-candidates"
        >
          {priced.map((row) => {
            const selected = row.id === choice.candidateId;
            // 다시 고르면 옵션도 처음부터 고르므로 예산은 고른 옵션이 아니라 후보의 대표 구성으로 본다.
            const before = candidateOffer(choice, row, {
              optionIds: [],
              quantity,
            });
            const recommended = choice.recommendation?.candidateId === row.id;
            // 글자를 키우면 사진 옆자리가 단추 글자보다 좁아진다. 자리가 모자라면 내용을 사진 아래로 내린다.
            return (
              <li
                key={row.id}
                data-testid="purchase-choice-candidate"
                data-selected={selected || undefined}
                className={cn(
                  "flex min-w-0 flex-wrap gap-3 rounded-md border border-border p-2.5",
                  (selected || recommended) && "border-primary",
                )}
              >
                <OfferImage key={row.imageUrl} url={row.imageUrl ?? null} />
                <div className="min-w-0 flex-1 basis-40 space-y-1.5 @lg:flex @lg:items-start @lg:gap-4 @lg:space-y-0">
                  <div className="min-w-0 flex-1">
                    <CandidateFacts
                      choice={choice}
                      candidate={row}
                      configuration={
                        selected
                          ? configuration
                          : { ...configuration, optionIds: [] }
                      }
                      benefit
                    />
                  </div>
                  <PickAction
                    choice={choice}
                    candidate={row}
                    over={overBudget(choice, before.totalKrw)}
                    disabled={disabled}
                    onPick={() => onPick(row)}
                  />
                </div>
              </li>
            );
          })}
        </ul>
      ) : null}
      <ShowtimeGroups choice={choice} disabled={disabled} onPick={onPick} />
      {folded.length > 0 ? (
        <FoldedComparisons
          rows={folded}
          stale={!comparedQuantity(choice, quantity)}
        />
      ) : null}
    </>
  );
}

/** 후보를 고르는 단추다. 고를 수 없으면 단추 대신 까닭을 보인다 */
function PickAction({
  choice,
  candidate,
  over,
  disabled,
  onPick,
}: {
  choice: LastChoice;
  candidate: ChoiceCandidate;
  over: boolean;
  disabled: boolean;
  onPick: () => void;
}) {
  const reason = !candidate.available
    ? "여기서는 바로 살 수 없어요. 링크에서 확인해 주세요."
    : !hasSelectableOptions(candidate)
      ? "품절이 아니고 추가 금액을 확인한 옵션이 없어요. 링크에서 확인해 주세요."
      : over
        ? `${candidate.noShipping ? "" : "배송비를 더하면 "}예산 ${won(choice.budgetKrw ?? 0)}을 넘어요.`
        : null;
  if (reason)
    return (
      <p className="text-xs text-muted-foreground @lg:max-w-40">{reason}</p>
    );
  const options = needsOptionStep(candidate);
  // 추천이 있으면 추천한 후보의 단추만 채워 눈에 띄게 한다.
  const filled = choice.recommendation
    ? choice.recommendation.candidateId === candidate.id
    : !options;
  return (
    <Button
      type="button"
      size="sm"
      className="shrink-0"
      variant={filled ? "default" : "outline"}
      disabled={disabled}
      data-testid="purchase-choice-pick"
      onClick={onPick}
    >
      {options ? "옵션 보기" : "이 상품 고르기"}
    </Button>
  );
}

/**
 * 후보 한 개의 이름, 판매처, 결제 예상액과 비교 링크다. `benefit` 이면 확인한 할인과 적립, 체감가를 고르는 단추 가까이에 함께 보인다. 조건을
 * 읽은 뒤에는 후보 때의 금액이 주문서와 어긋날 수 있어 주문서에서 읽은 합계만 보이고, 읽지 못했으면 금액을 두지 않는다.
 */
function CandidateFacts({
  choice,
  candidate,
  configuration,
  benefit,
  totalKrw: read,
}: {
  choice: LastChoice;
  candidate: ChoiceCandidate;
  configuration: ChoiceConfiguration;
  benefit: boolean;
  /** 고른 카드와 포인트에서 읽은 주문 합계다. 읽지 않았으면 없다 */
  totalKrw?: number;
}) {
  const { totalKrw, comparison } = candidateOffer(
    choice,
    candidate,
    configuration,
  );
  const unit =
    comparison?.unitCount === undefined
      ? undefined
      : {
          count: comparison.unitCount,
          label: comparison.unitLabel ?? "단위",
        };
  const discount = comparison?.discountKrw ?? 0;
  const included = [
    discount > 0 ? `할인 ${won(discount)} 적용` : null,
    candidateShipping(candidate),
  ].filter((note) => note !== null);
  const showtime = showtimeText(candidate);
  const quantityText =
    configuration.quantity > 1 ? `${configuration.quantity}개 ` : "";
  const name = comparison && comparedName(candidate, comparison);
  const recommended = choice.recommendation?.candidateId === candidate.id;
  return (
    <div className="min-w-0 space-y-1 text-xs text-muted-foreground">
      {recommended ? (
        <span
          className="inline-block rounded-sm bg-primary/10 px-1.5 py-0.5 font-medium text-primary"
          data-testid="purchase-choice-recommended"
        >
          추천
        </span>
      ) : null}
      <p className="text-sm break-words text-foreground">
        {nameBesideShowtime(candidate)}
      </p>
      <p>
        <a
          href={candidate.url}
          target="_blank"
          rel="noreferrer noopener"
          className={cn(LINK_CLASS, "touch-area")}
        >
          {candidate.store}
        </a>
        {candidate.arrival ? `, ${candidate.arrival}` : null}
      </p>
      {name && benefit ? (
        <p data-testid="purchase-choice-compared-name">{name} 기준</p>
      ) : null}
      {showtime ? (
        <p
          className="break-words text-foreground"
          data-testid="purchase-choice-slot"
        >
          {showtime}
        </p>
      ) : null}
      {benefit && totalKrw !== undefined ? (
        <>
          <p className="flex flex-wrap items-baseline gap-x-2">
            <span className="sr-only">결제 예상액</span>
            <span
              className="text-base font-semibold text-foreground"
              data-testid="purchase-choice-total"
            >
              {quantityText}
              {won(totalKrw)}
            </span>
            {unit && comparison?.expectedTotalKrw !== undefined ? (
              <span data-testid="purchase-choice-unit">
                {unit.label}당{" "}
                {unitPrice(comparison.expectedTotalKrw, unit.count)}
              </span>
            ) : null}
          </p>
          {included.length > 0 ? (
            <p data-testid="purchase-choice-included">{included.join(", ")}</p>
          ) : null}
        </>
      ) : read !== undefined ? (
        <p>
          <span className="sr-only">
            {totalUnread(choice) ? "읽은 금액" : "주문 합계"}
          </span>
          <span className="text-foreground" data-testid="purchase-choice-total">
            {quantityText}
            {won(read)}
          </span>
        </p>
      ) : null}
      {benefit && !unpriced(candidate) && !unlinkedComparisons(choice) ? (
        <RewardLines
          totalKrw={comparison?.expectedTotalKrw}
          rewardKrw={comparison?.expectedRewardKrw}
          conditionalKrw={comparison?.conditionalRewardKrw}
          conditions={comparison?.rewardConditions}
          unit={unit}
        />
      ) : null}
      {benefit ? (
        <PlannedCoupon
          choice={choice}
          store={candidate.store}
          couponKrw={comparison?.consentCouponKrw ?? 0}
        />
      ) : null}
      {recommended ? (
        <Recommendation
          candidate={candidate}
          recommendation={choice.recommendation}
        />
      ) : null}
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
          className={cn(LINK_CLASS, "mb-1.5 inline-flex min-h-11 items-center")}
        >
          가격비교 보기
        </a>
      ) : null}
    </div>
  );
}

/** 고르면 받을 예정인 소식 받기 쿠폰이다. 아직 받지 않아 결제 예상액과 체감가에 넣지 않는다. 이미 동의한 판매처에는 보이지 않는다 */
function PlannedCoupon({
  choice,
  store,
  couponKrw,
}: {
  choice: LastChoice;
  store: string;
  couponKrw: number;
}) {
  if (couponKrw === 0 || choice.consents?.some((row) => row.store === store))
    return null;
  return (
    <p
      className="rounded-md border border-dashed border-border px-2 py-1"
      data-testid="purchase-choice-planned-coupon"
    >
      고르면 소식 받기 쿠폰 {won(couponKrw)}을 더 받을 예정이에요
    </p>
  );
}

/** 비교에서 뺀 상품과 후보에 붙이지 못한 비교다. 후보를 고르는 데 방해되지 않게 접어 둔다 */
function FoldedComparisons({
  rows,
  stale,
}: {
  rows: readonly ChoiceComparison[];
  /** 비교한 때와 수량이 다르다. 앞 수량의 금액을 보이지 않는다 */
  stale: boolean;
}) {
  const excluded = rows.every((row) => row.excludedReason !== undefined);
  return (
    <details
      className="border-t border-border pt-2 text-xs text-muted-foreground"
      data-testid="purchase-choice-folded"
    >
      <summary className="touch-area cursor-pointer">
        {excluded ? "비교에서 뺀 상품" : "그 밖에 비교한 상품"} {rows.length}개
      </summary>
      <ul className="mt-1 list-disc space-y-1 pl-4">
        {rows.map((row, index) => {
          const effective = effectivePrice(
            row.expectedTotalKrw,
            row.expectedRewardKrw,
          );
          const facts = [
            row.title,
            row.store,
            row.configuration,
            ...(stale
              ? []
              : [
                  row.expectedTotalKrw === undefined
                    ? "결제 예상액 확인 못 함"
                    : `결제 예상액 ${won(row.expectedTotalKrw)}`,
                  effective === undefined
                    ? undefined
                    : `체감가 ${won(effective)}`,
                ]),
          ].filter((fact) => fact !== undefined);
          return (
            <li
              key={index}
              className="break-words"
              data-testid="purchase-choice-folded-row"
            >
              {facts.join(", ")}
              {row.excludedReason ? `. ${row.excludedReason}` : null}
            </li>
          );
        })}
      </ul>
    </details>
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
        const effective = effectivePrice(total, reward);
        const unit = row.unitLabel ?? "단위";
        const perUnit = (value: number | undefined) =>
          value !== undefined && row.unitCount !== undefined
            ? `${unitPrice(value, row.unitCount)}/${unit}`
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

/** 비서가 추천한 옵션과 까닭이다 */
function Recommendation({
  candidate,
  recommendation,
}: {
  candidate: ChoiceCandidate;
  recommendation?: ChoiceRecommendation;
}) {
  if (!recommendation) return null;
  const options = candidate.options.filter((option) =>
    recommendation.optionIds.includes(option.id),
  );
  return (
    <p className="break-words" data-testid="purchase-choice-recommendation">
      {options.length > 0
        ? `${options.map((option) => option.label).join(", ")}. `
        : ""}
      {recommendation.reason}
    </p>
  );
}

/** 고른 후보와 고른 옵션의 사진이다. 다른 후보나 옵션을 다시 고를 수 있으면 그 단추를 둔다 */
export function ChosenCandidate({
  choice,
  candidate,
  configuration,
  totalKrw,
  onShowOthers,
  onRepickOptions,
}: {
  choice: LastChoice;
  candidate: ChoiceCandidate;
  /** 화면에서 지금 고른 옵션과 수량이다 */
  configuration: ChoiceConfiguration;
  /** 고른 카드와 포인트에서 읽은 주문 합계다. 읽지 않았으면 없다 */
  totalKrw: number | undefined;
  onShowOthers: (() => void) | null;
  onRepickOptions: (() => void) | null;
}) {
  const chosen = candidate.options.filter((option) =>
    choice.optionIds.includes(option.id),
  );
  const photo =
    chosen.find((option) => option.imageUrl)?.imageUrl ??
    (needsOptionStep(candidate) ? null : (candidate.imageUrl ?? null));
  return (
    // 후보 목록의 줄처럼 자리가 모자라면 내용을 사진 아래로 내린다.
    <div
      className="flex min-w-0 flex-wrap gap-3"
      data-testid="purchase-choice-chosen-candidate"
    >
      <OfferImage key={photo} url={photo} />
      <div className="min-w-0 flex-1 basis-40 space-y-1">
        <CandidateFacts
          choice={choice}
          candidate={candidate}
          configuration={configuration}
          totalKrw={totalKrw}
          benefit={choice.stage === "OPTIONS" || choice.stage === "READING"}
        />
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
