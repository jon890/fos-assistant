"use client";

import {
  consentText,
  effectivePrice,
  type ChoiceConsent,
} from "@/lib/choice-benefit";
import { won } from "@/lib/last-choice";

/** 낱개 한 개의 값이다. 나누어떨어지지 않으면 약을 붙인다 */
export function unitPrice(totalKrw: number, unitCount: number): string {
  return `${totalKrw % unitCount === 0 ? "" : "약 "}${won(Math.round(totalKrw / unitCount))}`;
}

/**
 * 적립과 체감가다(스펙 「할인, 적립과 체감가」). 확인한 적립만 뺀 체감가는 결제할 금액이 아니라 이름을 붙여 따로 두고, 조건이 남은 적립은
 * 다른 줄에 둔다. 읽지 못한 적립을 0원으로 보이지 않는다. 후보와 마지막 카드가 함께 쓴다.
 */
export function RewardLines({
  totalKrw,
  rewardKrw,
  conditionalKrw,
  conditions,
  unit,
}: {
  /** 비서가 확인한 합계다. 화면이 단가로 계산한 값은 넣지 않는다 */
  totalKrw: number | undefined;
  rewardKrw: number | undefined;
  conditionalKrw: number | undefined;
  conditions: string | undefined;
  unit?: { count: number; label: string };
}) {
  const effective = effectivePrice(totalKrw, rewardKrw);
  const conditional =
    conditionalKrw === undefined
      ? conditions && `조건부 적립: ${conditions}`
      : conditionalKrw > 0 &&
        `조건부 적립 ${won(conditionalKrw)}${conditions ? ` (${conditions})` : ""}`;
  return (
    <>
      {rewardKrw === undefined ? (
        <p
          className="text-xs text-muted-foreground"
          data-testid="purchase-choice-reward-unknown"
        >
          적립을 확인하지 못했어요
        </p>
      ) : (
        <p
          className="flex flex-wrap gap-x-2.5 rounded-md bg-success-soft px-2 py-1 text-xs text-success"
          data-testid="purchase-choice-reward"
        >
          {effective === undefined ? null : (
            <span
              className="font-semibold"
              data-testid="purchase-choice-effective"
            >
              체감가 {won(effective)}
            </span>
          )}
          <span>적립 {won(rewardKrw)}</span>
          {effective !== undefined && unit ? (
            <span>
              {unit.label}당 {unitPrice(effective, unit.count)}
            </span>
          ) : null}
        </p>
      )}
      {conditional ? (
        <p
          className="rounded-md border border-dashed border-border px-2 py-1 text-xs break-words text-muted-foreground"
          data-testid="purchase-choice-conditional"
        >
          {conditional}
        </p>
      ) : null}
    </>
  );
}

/** 비서가 대신 한 판매처 소식 받기 동의다. 다시 고르거나 끝난 카드에도 남긴다(스펙 「판매처 소식 받기 쿠폰」) */
export function ConsentLines({ rows }: { rows: readonly ChoiceConsent[] }) {
  return rows.map((row) => (
    <p
      key={row.id}
      className="text-xs break-words text-muted-foreground"
      data-testid="purchase-choice-consent"
    >
      {consentText(row)}
    </p>
  ));
}
