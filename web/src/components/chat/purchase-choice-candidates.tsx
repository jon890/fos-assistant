"use client";

import { LINK_CLASS } from "@/lib/link-class";
import { Button } from "@/components/ui/button";
import { cn } from "cn";
import {
  candidateCoupon,
  candidateOffer,
  comparedName,
  effectivePrice,
  overBudget,
  type ChoiceConfiguration,
} from "@/lib/choice-benefit";
import {
  candidateShipping,
  hasSelectableOptions,
  nameBesideShowtime,
  needsOptionStep,
  showtimeText,
  totalName,
  unpriced,
  won,
  type ChoiceCandidate,
  type ChoiceComparison,
  type LastChoice,
} from "@/lib/last-choice";
import { PlannedCoupon, unitPrice } from "./purchase-choice-benefit";
import { OfferImage } from "./product-offer-parts";
import { ShowtimeGroups } from "./purchase-choice-showtimes";

export type CandidateRow = {
  candidate: ChoiceCandidate;
  amount: number | undefined;
  comparison: ChoiceComparison | null;
  keepsCouponNotice: boolean;
  shipping: string | null;
  reason: string | null;
};

function unknownShipping(candidate: ChoiceCandidate) {
  return !candidate.noShipping && candidate.shippingKrw === undefined;
}

function candidateRow(
  choice: LastChoice,
  candidate: ChoiceCandidate,
  configuration: ChoiceConfiguration,
): CandidateRow {
  const { totalKrw, comparison } = candidateOffer(
    choice,
    candidate,
    configuration,
    {
      productOnly: unknownShipping(candidate),
    },
  );
  let reason = null;
  if (!candidate.available) reason = "여기서는 바로 살 수 없어요.";
  else if (!hasSelectableOptions(candidate))
    reason = "품절이 아니고 추가 금액을 확인한 옵션이 없어요.";
  else if (overBudget(choice, totalKrw))
    reason = `예산 ${won(choice.budgetKrw ?? 0)}을 넘어요.`;
  return {
    candidate,
    amount: totalKrw,
    comparison,
    keepsCouponNotice:
      comparison === null &&
      Boolean(candidateCoupon(choice, candidate, configuration.optionIds)),
    shipping: unknownShipping(candidate)
      ? "배송비는 아직 몰라요. 고르면 주문서에서 확인해요."
      : candidateShipping(candidate),
    reason,
  };
}

/** 고를 수 있는 추천만 먼저 보이고, 접은 후보도 한 번에 고를 수 있다. */
export function CandidateList({
  choice,
  configuration,
  disabled,
  onPick,
}: {
  choice: LastChoice;
  configuration: ChoiceConfiguration;
  disabled: boolean;
  onPick: (candidate: ChoiceCandidate) => void;
}) {
  const { quantity } = configuration;
  const rows = choice.candidates.map((candidate) => {
    // 다시 고르는 단추는 옵션을 비우므로 선택 가능 여부는 후보의 대표 구성으로 본다.
    const baseline = candidateRow(choice, candidate, {
      quantity,
      optionIds: [],
    });
    if (
      candidate.id !== choice.candidateId ||
      configuration.optionIds.length === 0
    )
      return baseline;
    const selected = candidateRow(choice, candidate, configuration);
    return { ...selected, reason: baseline.reason };
  });
  const selectable = rows.filter((row) => !row.reason);
  const priced = selectable.filter(({ candidate }) => !unpriced(candidate));
  const recommendation = priced.find(
    ({ candidate }) => choice.recommendation?.candidateId === candidate.id,
  );
  const featured = selectable.length === 1 ? priced[0] : recommendation;
  const others = priced.filter((row) => row !== featured);
  const showtimes = rows.filter(
    ({ candidate }) =>
      candidate.slotGroup &&
      candidate.slotLabel &&
      candidate !== featured?.candidate,
  );
  const othersWithoutTime = others.filter(
    ({ candidate }) => !candidate.slotGroup || !candidate.slotLabel,
  );
  const unavailable = rows.filter(
    (row) => row.reason && !showtimes.includes(row),
  );
  const units = new Set(
    priced
      .map(({ comparison }) => comparison?.unitCount)
      .filter((count) => count !== undefined),
  );
  const render = (row: CandidateRow, large = false) => (
    <CandidateItem
      key={row.candidate.id}
      choice={choice}
      row={row}
      quantity={quantity}
      featured={large}
      recommended={large && selectable.length > 1 && row === recommendation}
      showStore={rows.some(
        ({ candidate }) =>
          candidate.title === row.candidate.title &&
          candidate.store !== row.candidate.store,
      )}
      showUnit={units.size > 1}
      disabled={disabled}
      onPick={onPick}
    />
  );

  return (
    <div className="space-y-2" data-testid="purchase-choice-candidates">
      {featured && render(featured, true)}
      {othersWithoutTime.length > 0 ? (
        featured ? (
          <details>
            <summary className="min-h-11 cursor-pointer py-2.5 font-medium">
              다른 후보 {othersWithoutTime.length}개 보기
            </summary>
            <div className="space-y-2">
              {othersWithoutTime.map((row) => render(row))}
            </div>
          </details>
        ) : (
          <div className="space-y-2">
            {othersWithoutTime.map((row) => render(row))}
          </div>
        )
      ) : null}
      <ShowtimeGroups
        choice={choice}
        rows={showtimes}
        quantity={quantity}
        details={(row) => (
          <>
            {!unknownShipping(row.candidate) && !row.reason && (
              <CandidateReward comparison={row.comparison} />
            )}
            <CandidateDetails row={row} />
          </>
        )}
        folded={Boolean(featured)}
        disabled={disabled}
        onPick={onPick}
      />
      <UnavailableCandidates
        choice={choice}
        rows={unavailable}
        open={selectable.length === 0}
        quantity={quantity}
      />
    </div>
  );
}

function CandidateItem({
  choice,
  row,
  featured,
  recommended,
  quantity,
  showStore,
  showUnit,
  disabled,
  onPick,
}: {
  choice: LastChoice;
  row: CandidateRow;
  featured: boolean;
  recommended: boolean;
  quantity: number;
  showStore: boolean;
  showUnit: boolean;
  disabled: boolean;
  onPick: (candidate: ChoiceCandidate) => void;
}) {
  const { candidate } = row;
  return (
    <article
      className={cn(
        "space-y-2 rounded-md border border-border p-2.5",
        featured && "border-primary/50 p-3",
      )}
      data-testid="purchase-choice-candidate"
      data-featured={featured || undefined}
    >
      <div className="flex min-w-0 flex-wrap items-start gap-3">
        <OfferImage key={candidate.imageUrl} url={candidate.imageUrl ?? null} />
        <div className="min-w-0 flex-1 basis-40 space-y-1">
          <CandidateSummary
            {...{
              choice,
              row,
              quantity,
              featured,
              recommended,
              showUnit,
              showStore,
            }}
          />
        </div>
      </div>
      <div className="flex flex-wrap items-center gap-x-3 gap-y-1">
        <Button
          type="button"
          size="sm"
          variant={featured ? "default" : "outline"}
          className="min-h-11"
          disabled={disabled}
          data-testid="purchase-choice-pick"
          onClick={() => onPick(candidate)}
        >
          고르기
        </Button>
        <PlannedCoupon
          choice={choice}
          store={candidate.store}
          coupon={row.comparison?.consentCouponKrw}
          keepsNotice={row.keepsCouponNotice}
        />
      </div>
      <CandidateDetails row={row} />
    </article>
  );
}

function CandidateSummary({
  choice,
  row,
  quantity,
  featured,
  recommended,
  showStore,
  showUnit,
}: {
  choice: LastChoice;
  row: CandidateRow;
  quantity: number;
  featured: boolean;
  recommended: boolean;
  showStore?: boolean;
  showUnit: boolean;
}) {
  const { candidate, amount, comparison, shipping } = row;
  const time = showtimeText(candidate);
  const name = comparison && comparedName(candidate, comparison);
  const recommendation =
    featured && choice.recommendation?.candidateId === candidate.id
      ? choice.recommendation
      : undefined;
  const recommendedOptions = candidate.options
    .filter((option) => recommendation?.optionIds.includes(option.id))
    .map((option) => option.label);
  return (
    <>
      {recommended && (
        <p
          className="text-xs font-medium text-primary"
          data-testid="purchase-choice-recommended"
        >
          추천
        </p>
      )}
      <h3 className={cn("wrap-anywhere font-medium", featured && "text-base")}>
        {nameBesideShowtime(candidate)}
      </h3>
      {time && (
        <p className="wrap-anywhere text-xs" data-testid="purchase-choice-slot">
          {time}
        </p>
      )}
      {showStore && (
        <p className="wrap-anywhere text-xs text-muted-foreground">
          {candidate.store}
        </p>
      )}
      {name && (
        <p
          className="wrap-anywhere text-xs text-muted-foreground"
          data-testid="purchase-choice-compared-name"
        >
          {name} 기준
        </p>
      )}
      <CandidateAmount
        choice={choice}
        row={row}
        quantity={quantity}
        featured={featured}
        showUnit={showUnit}
      />
      {shipping && (
        <p
          className="text-xs text-muted-foreground"
          data-testid="purchase-choice-included"
        >
          {shipping}
        </p>
      )}
      {unknownShipping(candidate) && choice.budgetKrw !== undefined && (
        <p className="text-xs text-muted-foreground">
          배송비에 따라 예산 {won(choice.budgetKrw)}을 넘을 수 있어요.
        </p>
      )}
      {!candidate.noShipping && candidate.arrival && (
        <p className="wrap-anywhere text-xs text-muted-foreground">
          {candidate.arrival}
        </p>
      )}
      {recommendation ? (
        <p
          className="wrap-anywhere text-xs"
          data-testid="purchase-choice-recommendation"
        >
          {!name && recommendedOptions.length > 0
            ? `${recommendedOptions.join(", ")}. `
            : null}
          {recommendation.reason}
        </p>
      ) : !featured && candidate.difference ? (
        <p className="wrap-anywhere text-xs">{candidate.difference}</p>
      ) : null}
      {!unknownShipping(candidate) && amount !== undefined && (
        <CandidateReward comparison={comparison} />
      )}
    </>
  );
}

function quantityText(
  choice: LastChoice,
  candidate: ChoiceCandidate,
  quantity: number,
) {
  return quantity > 1 || candidate.noShipping
    ? `${quantity}${choice.quantityUnit ?? "개"}`
    : "";
}

function CandidateAmount({
  choice,
  row,
  quantity,
  featured,
  showUnit,
}: {
  choice: LastChoice;
  row: CandidateRow;
  quantity: number;
  featured: boolean;
  showUnit: boolean;
}) {
  const { candidate, amount, comparison } = row;
  if (amount === undefined) return null;
  const count = comparison?.unitCount;
  const unitTotal = comparison?.expectedTotalKrw;
  return (
    <p className="flex flex-wrap items-baseline gap-x-2">
      <span className="sr-only">
        {unknownShipping(candidate) ? "상품 값" : "결제 예상액"}
      </span>
      <strong
        className={featured ? "text-xl" : "text-sm"}
        data-testid="purchase-choice-total"
      >
        {[quantityText(choice, candidate, quantity), won(amount)]
          .filter(Boolean)
          .join(" ")}
      </strong>
      {showUnit &&
      !candidate.noShipping &&
      !unknownShipping(candidate) &&
      count &&
      count > 1 &&
      unitTotal !== undefined ? (
        <span
          className="text-xs text-muted-foreground"
          data-testid="purchase-choice-unit"
        >
          {comparison?.unitLabel ?? "단위"}당 {unitPrice(unitTotal, count)}
        </span>
      ) : null}
    </p>
  );
}

function CandidateReward({
  comparison,
}: {
  comparison: ChoiceComparison | null;
}) {
  const reward = comparison?.expectedRewardKrw;
  const effective = effectivePrice(comparison?.expectedTotalKrw, reward);
  if (!reward || effective === undefined) return null;
  return (
    <p className="text-xs text-success" data-testid="purchase-choice-reward">
      적립 {won(reward)}을 빼면 {won(effective)}인 셈이에요
    </p>
  );
}

function CandidateDetails({ row }: { row: CandidateRow }) {
  const { candidate, comparison } = row;
  const conditional = comparison?.conditionalRewardKrw;
  const conditions = comparison?.rewardConditions;
  return (
    <details className="text-xs text-muted-foreground">
      <summary className="min-h-11 cursor-pointer py-2.5">자세히</summary>
      <div className="space-y-1 wrap-anywhere">
        <OfferLink url={candidate.url}>{candidate.store}</OfferLink>
        {candidate.compareUrl && (
          <p>
            <OfferLink url={candidate.compareUrl}>가격비교 보기</OfferLink>
          </p>
        )}
        {candidate.lastPriceKrw !== undefined && (
          <p data-testid="purchase-choice-last">
            지난 구매 {won(candidate.lastPriceKrw)}
            {candidate.lastPaidAt ? ` (${candidate.lastPaidAt})` : ""}
          </p>
        )}
        {!unknownShipping(candidate) && !!comparison?.discountKrw && (
          <p>할인 {won(comparison.discountKrw)} 적용</p>
        )}
        {conditional || conditions ? (
          <p data-testid="purchase-choice-conditional">
            조건부 적립{conditional ? ` ${won(conditional)}` : ""}
            {conditions ? ` · ${conditions}` : ""}
          </p>
        ) : null}
      </div>
    </details>
  );
}

function OfferLink({ url, children }: { url: string; children: string }) {
  return (
    <a
      href={url}
      target="_blank"
      rel="noreferrer noopener"
      className={cn(LINK_CLASS, "touch-area")}
    >
      {children}
    </a>
  );
}

function UnavailableCandidates({
  choice,
  rows,
  open,
  quantity,
}: {
  choice: LastChoice;
  rows: CandidateRow[];
  open: boolean;
  quantity: number;
}) {
  const comparisons = (choice.comparisons ?? []).filter(
    (row) => row.excludedReason || row.candidateId === undefined,
  );
  const excluded = comparisons.filter(
    (row) => !rows.some(({ candidate }) => candidate.id === row.candidateId),
  );
  const count = rows.length + excluded.length;
  if (!count) return null;
  return (
    <details open={open} className="text-xs text-muted-foreground">
      <summary className="min-h-11 cursor-pointer py-2.5 font-medium">
        고를 수 없는 후보 {count}개 보기
      </summary>
      <ul className="space-y-2">
        {rows.map(({ candidate, amount, reason }) => (
          <li
            key={candidate.id}
            className="wrap-anywhere"
            data-testid="purchase-choice-unavailable"
          >
            <OfferLink
              url={candidate.url}
            >{`${candidate.title} · ${candidate.store}`}</OfferLink>
            {amount !== undefined && <p>{won(amount)}</p>}
            <p>{reason}</p>
            {comparisons
              .filter(
                (row) =>
                  row.candidateId === candidate.id &&
                  row.excludedReason !== reason,
              )
              .map((row, index) => (
                <p key={index}>
                  {[row.configuration, row.excludedReason]
                    .filter(Boolean)
                    .join(" · ")}
                </p>
              ))}
            {unknownShipping(candidate) && <p>배송비는 아직 몰라요.</p>}
          </li>
        ))}
        {excluded.map((row, index) => {
          const candidate = choice.candidates.find(
            (item) => item.id === row.candidateId,
          );
          const name = [
            row.title,
            row.store ?? candidate?.store,
            row.configuration,
          ]
            .filter(Boolean)
            .join(" · ");
          return (
            <li
              key={index}
              className="wrap-anywhere"
              data-testid="purchase-choice-unavailable"
            >
              {candidate ? (
                <OfferLink url={candidate.url}>{name}</OfferLink>
              ) : (
                <p>{name}</p>
              )}
              {choice.requestedQuantity === quantity &&
                row.expectedTotalKrw !== undefined && (
                  <p>{won(row.expectedTotalKrw)}</p>
                )}
              {row.excludedReason && <p>{row.excludedReason}</p>}
            </li>
          );
        })}
      </ul>
    </details>
  );
}

function ChosenFacts({
  choice,
  candidate,
  quantity,
  totalKrw,
}: {
  choice: LastChoice;
  candidate: ChoiceCandidate;
  quantity: number;
  totalKrw: number | undefined;
}) {
  const showtime = showtimeText(candidate);
  const recommendation =
    choice.recommendation?.candidateId === candidate.id
      ? choice.recommendation
      : null;
  return (
    <div className="min-w-0 space-y-1 text-xs text-muted-foreground">
      {recommendation && (
        <span
          className="inline-block rounded-sm bg-primary/10 px-1.5 py-0.5 font-medium text-primary"
          data-testid="purchase-choice-recommended"
        >
          추천
        </span>
      )}
      <p className="text-sm break-words text-foreground">
        {nameBesideShowtime(candidate)}
      </p>
      <p>
        <OfferLink url={candidate.url}>{candidate.store}</OfferLink>
        {candidate.arrival ? `, ${candidate.arrival}` : null}
      </p>
      {showtime && (
        <p
          className="break-words text-foreground"
          data-testid="purchase-choice-slot"
        >
          {showtime}
        </p>
      )}
      {totalKrw !== undefined && (
        <p>
          <span className="sr-only">{totalName(choice)}</span>
          <span className="text-foreground" data-testid="purchase-choice-total">
            {quantity > 1 ? `${quantity}개 ` : ""}
            {won(totalKrw)}
          </span>
        </p>
      )}
      {recommendation && (
        <p className="break-words" data-testid="purchase-choice-recommendation">
          {candidate.options
            .filter((option) => recommendation.optionIds.includes(option.id))
            .map((option) => `${option.label}. `)}
          {recommendation.reason}
        </p>
      )}
      {candidate.lastPriceKrw !== undefined && (
        <p data-testid="purchase-choice-last">
          지난 구매 {won(candidate.lastPriceKrw)}
          {candidate.lastPaidAt ? ` (${candidate.lastPaidAt})` : ""}
        </p>
      )}
      {candidate.compareUrl && (
        <OfferLink url={candidate.compareUrl}>가격비교 보기</OfferLink>
      )}
    </div>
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
        {choice.stage === "OPTIONS" || choice.stage === "READING" ? (
          <CandidateSummary
            choice={choice}
            row={candidateRow(choice, candidate, configuration)}
            quantity={configuration.quantity}
            showUnit={false}
            recommended={false}
            featured={false}
            showStore
          />
        ) : (
          <ChosenFacts
            choice={choice}
            candidate={candidate}
            quantity={configuration.quantity}
            totalKrw={totalKrw}
          />
        )}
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
