"use client";

import type { ReactNode } from "react";
import { Button } from "@/components/ui/button";
import { Notice } from "@/components/ui/notice";
import { comparedName } from "@/lib/choice-benefit";
import {
  nameBesideShowtime,
  showtimeNames,
  showtimeTitle,
  won,
  type ChoiceCandidate,
  type LastChoice,
} from "@/lib/last-choice";

/**
 * 자리를 골라야 금액이 나오는 회차다(스펙 「금액을 모르는 회차」). 고르는 것은 결제 승인이 아니라서 금액과 결제 단추를 두지 않는다.
 * `purchase-choice-candidates.tsx` 와 `purchase-choice-card.tsx` 가 쓴다
 */

import { PlannedCoupon } from "./purchase-choice-benefit";
import type { CandidateRow } from "./purchase-choice-candidates";

/** 극장과 날짜를 그대로 묶어 표시한다. 가격을 모르는 회차는 가격이 있는 묶음 뒤에 둔다. */
export function ShowtimeGroups({
  choice,
  rows,
  quantity,
  folded,
  disabled,
  details,
  onPick,
}: {
  choice: LastChoice;
  rows: CandidateRow[];
  quantity: number;
  folded: boolean;
  disabled: boolean;
  details: (row: CandidateRow) => ReactNode;
  onPick: (candidate: ChoiceCandidate) => void;
}) {
  if (rows.length === 0) return null;
  const groups = new Map<string, CandidateRow[]>();
  for (const row of rows) {
    const name = row.candidate.slotGroup ?? row.candidate.store;
    groups.set(name, [...(groups.get(name) ?? []), row]);
  }
  const times = [...groups]
    .flatMap(([name, group]) =>
      [true, false].flatMap((priced) => {
        const matching = group.filter(
          ({ amount }) => (amount !== undefined) === priced,
        );
        return matching.length ? [{ name, rows: matching, priced }] : [];
      }),
    )
    .sort((left, right) => Number(right.priced) - Number(left.priced));
  const content = (
    <div className="space-y-2">
      {times.map(({ name, rows, priced }) => (
        <ShowtimeGroup
          key={JSON.stringify([name, priced])}
          {...{ choice, name, rows, quantity, disabled, details, onPick }}
        />
      ))}
    </div>
  );
  return folded ? (
    <details>
      <summary className="min-h-11 cursor-pointer py-2.5 font-medium">
        다른 시간
      </summary>
      {content}
    </details>
  ) : (
    content
  );
}

function ShowtimeGroup({
  choice,
  name,
  rows,
  quantity,
  disabled,
  details,
  onPick,
}: {
  choice: LastChoice;
  name: string;
  rows: CandidateRow[];
  quantity: number;
  disabled: boolean;
  details: (row: CandidateRow) => ReactNode;
  onPick: (candidate: ChoiceCandidate) => void;
}) {
  const names = showtimeNames(
    choice.candidates.filter((candidate) => candidate.slotGroup === name),
  );
  const first = rows[0];
  const commonAmount = first.amount;
  const movie =
    names.size === 0
      ? (showtimeNames(choice.candidates).get(first.candidate.id) ??
        (commonAmount !== undefined && !showtimeTitle(choice.candidates)
          ? nameBesideShowtime(first.candidate)
          : undefined))
      : undefined;
  const people = choice.quantityUnit ? `${quantity}${choice.quantityUnit}` : "";
  return (
    <fieldset
      className="min-w-0 space-y-1.5 rounded-md border border-border p-2.5"
      data-testid="purchase-choice-showtimes"
    >
      <legend className="sr-only">{name}</legend>
      <p className="text-sm wrap-anywhere" aria-hidden="true">
        {name}
      </p>
      {movie && <p className="text-xs wrap-anywhere">{movie}</p>}
      <p className="text-xs text-muted-foreground">
        {people && <span>{people} · </span>}
        {commonAmount === undefined
          ? "금액은 자리를 고르면 알려 드려요"
          : won(commonAmount)}
      </p>
      <div className="flex flex-wrap gap-2">
        {rows.map((row) => {
          const { candidate, amount, reason, comparison } = row;
          const movie = names.get(candidate.id);
          const compared = comparison && comparedName(candidate, comparison);
          return (
            <div key={candidate.id} className="max-w-full space-y-1">
              <Button
                type="button"
                variant="outline"
                size="sm"
                className="h-auto min-h-11 max-w-full whitespace-normal wrap-anywhere"
                aria-pressed={candidate.id === choice.candidateId}
                disabled={disabled || reason !== null}
                data-testid="purchase-choice-showtime"
                onClick={() => onPick(candidate)}
              >
                <span className="min-w-0">
                  {movie && (
                    <span
                      className="block text-xs text-muted-foreground"
                      data-testid="purchase-choice-showtime-name"
                    >
                      {movie}{" "}
                    </span>
                  )}
                  {candidate.slotLabel}
                  {amount !== undefined && amount !== commonAmount
                    ? ` · ${won(amount)}`
                    : ""}
                  {!candidate.available ? " 선택 불가" : ""}
                </span>
              </Button>
              {compared && (
                <p
                  className="text-xs text-muted-foreground wrap-anywhere"
                  data-testid="purchase-choice-compared-name"
                >
                  {compared} 기준
                </p>
              )}
              {reason && candidate.available && (
                <p className="text-xs text-muted-foreground">{reason}</p>
              )}
              {candidate.difference && (
                <p className="text-xs wrap-anywhere">{candidate.difference}</p>
              )}
              {row.shipping && (
                <p className="text-xs text-muted-foreground">{row.shipping}</p>
              )}
              <PlannedCoupon
                choice={choice}
                store={candidate.store}
                coupon={row.comparison?.consentCouponKrw}
                keepsNotice={row.keepsCouponNotice}
              />
              {amount !== undefined && details(row)}
            </div>
          );
        })}
      </div>
    </fieldset>
  );
}

/** 고른 회차의 자리와 금액을 읽지 못했을 때다. 까닭과 다시 읽는 단추만 두고 결제 단추는 두지 않는다 */
export function UnreadShowtime({
  choice,
  live,
  onRead,
}: {
  choice: LastChoice;
  live: boolean;
  onRead: () => void;
}) {
  return (
    <>
      <p className="text-xs break-words" data-testid="purchase-choice-unread">
        {choice.conditions?.failureReason ??
          "이 회차의 자리와 금액을 읽지 못했어요."}
      </p>
      {choice.canPreview ? (
        <Button
          type="button"
          size="sm"
          variant="outline"
          disabled={!live}
          onClick={onRead}
        >
          자리와 금액 다시 읽기
        </Button>
      ) : null}
    </>
  );
}

/** 앞 카드에서 고른 회차와 승인할 회차가 다를 때 승인 단추 바로 위에 보인다. 다른지는 서버가 정한다 */
export function ChangedShowtime({
  change,
}: {
  change: LastChoice["changedShowtime"];
}) {
  if (!change) return null;
  return (
    <Notice
      variant="warning"
      role="status"
      className="wrap-anywhere"
      data-testid="purchase-choice-changed-showtime"
    >
      <p className="font-medium">고른 회차와 달라요</p>
      <p>고른 회차: {change.picked}</p>
      <p>새 회차: {change.current}</p>
    </Notice>
  );
}
