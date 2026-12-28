"use client";

import { Button } from "@/components/ui/button";
import { Notice } from "@/components/ui/notice";
import {
  showtimeGroups,
  showtimeNames,
  type ChoiceCandidate,
  type LastChoice,
} from "@/lib/last-choice";

/**
 * 자리를 골라야 금액이 나오는 회차다(스펙 「금액을 모르는 회차」). 고르는 것은 결제 승인이 아니라서 금액과 결제 단추를 두지 않는다.
 * `purchase-choice-candidates.tsx` 와 `purchase-choice-card.tsx` 가 쓴다
 */

/** 장소와 날짜로 묶은 시간 단추다. 안내는 묶음마다 한 번 쓴다 */
export function ShowtimeGroups({
  choice,
  disabled,
  onPick,
}: {
  choice: LastChoice;
  disabled: boolean;
  onPick: (candidate: ChoiceCandidate) => void;
}) {
  return showtimeGroups(choice.candidates).map((group) => {
    const names = showtimeNames(group.times);
    return (
      <fieldset
        key={group.name}
        className="min-w-0 space-y-1.5 rounded-md border border-border p-2.5"
        data-testid="purchase-choice-showtimes"
      >
        <legend className="sr-only">{group.name}</legend>
        <p className="text-sm break-words" aria-hidden="true">
          {group.name}
        </p>
        <p className="text-xs text-muted-foreground">
          금액은 자리를 고르면 알려 드려요
        </p>
        <div className="flex flex-wrap gap-2">
          {group.times.map((row) => (
            <Button
              key={row.id}
              type="button"
              variant="outline"
              size="sm"
              className="h-auto min-h-11 max-w-full whitespace-normal wrap-anywhere"
              aria-pressed={row.id === choice.candidateId}
              disabled={disabled || !row.available}
              data-testid="purchase-choice-showtime"
              onClick={() => onPick(row)}
            >
              <span className="min-w-0">
                {names.has(row.id) ? (
                  <span
                    className="block text-xs text-muted-foreground"
                    data-testid="purchase-choice-showtime-name"
                  >
                    {names.get(row.id)}{" "}
                  </span>
                ) : null}
                {row.slotLabel}
                {row.available ? null : " 선택 불가"}
              </span>
            </Button>
          ))}
        </div>
      </fieldset>
    );
  });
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
