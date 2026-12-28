"use client";

import { useId, type ReactNode } from "react";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import {
  conflictReason,
  defaultReason,
  discountConsents,
  discountOf,
  otherCombinations,
  rewardOf,
  type ChangedPick,
  type OtherCombination,
} from "@/lib/choice-benefit";
import {
  cardWarning,
  chargeOf,
  combinationOf,
  orderShipping,
  partlyBuyable,
  partlyRead,
  pointsBlocked,
  pointsLimit,
  pointsOver,
  shipped,
  shippingWarning,
  totalOf,
  won,
  type ChoicePick,
  type LastChoice,
} from "@/lib/last-choice";
import { ConsentLines, RewardLines } from "./purchase-choice-benefit";

/**
 * 마지막 카드의 결제 조건이다(스펙 「마지막 선택」). 배송지 이름, 배송비와 할인을 반영한 주문 합계, 포인트 사용액(0원, 일부, 전액),
 * 가린 등록 카드, 카드 청구액을 보인다. 지원하지 않는 항목은 생략한다. 포인트를 전액 쓰면 카드를 고르지 않는다. 그 아래에 고른 카드와
 * 포인트에서 읽은 적립과 체감가를 보인다. 체감가는 포인트를 쓰기 전 주문 합계로 계산하고 결제 금액으로 보내지 않는다. 할인과 합계는 고른
 * 카드와 포인트에서 읽은 값만 보이고, 읽지 않은 조합이면 금액을 숨긴다. 포인트를 얼마를 써도 카드와 함께 쓸 수 없으면 입력 대신, 고른
 * 금액만 안 되면 입력 아래에 까닭과 가능한 조합을 보인다. 조건을 다 읽지 못한 카드면 맡길 수 있는지와 상관없이 모르는 배송지와 배송비, 결제수단을
 * 모른다고 적고 포인트는 받지 않는다.
 */
export function PurchaseChoiceTerms({
  choice,
  pick,
  disabled,
  onChange,
}: {
  choice: LastChoice;
  pick: ChoicePick;
  disabled: boolean;
  /** 사람이 바꾼 칸만 준다. 카드는 조건을 다시 읽어도 찾을 수 있게 이름으로 준다 */
  onChange: (changed: ChangedPick) => void;
}) {
  const terms = choice.conditions;
  if (!terms || choice.orderTotalKrw === undefined) return null;
  const limit = pointsLimit(choice);
  const total = totalOf(choice, pick);
  const discount = discountOf(choice, pick) ?? 0;
  const charge = chargeOf(choice, pick);
  const buying = choice.intent === "BUY";
  const blocked = pointsBlocked(choice, pick.cardId);
  const conflict = blocked === null ? conflictReason(choice, pick) : null;
  const others = otherCombinations(choice, pick);
  const reason = defaultReason(choice, pick);
  const reward = total === null ? null : rewardOf(choice, pick);
  const shipping = orderShipping(choice);
  const partly = partlyRead(choice);
  const delivered = shipped(choice);
  const warnings = [shippingWarning(choice), cardWarning(choice, pick)];
  return (
    <>
      <dl
        className="grid grid-cols-[auto_1fr] gap-x-3 gap-y-1 text-xs"
        data-testid="purchase-choice-terms"
      >
        {terms.destination ? (
          <Row name="배송지">{terms.destination}</Row>
        ) : partly && delivered ? (
          <Row name="배송지">{NOT_READ}</Row>
        ) : null}
        {shipping !== null ? (
          <Row name="배송비">{shipping}</Row>
        ) : partly && delivered ? (
          <Row name="배송비">{NOT_READ}</Row>
        ) : null}
        {discount > 0 ? (
          <Row name="할인" testId="purchase-choice-discount">
            -{won(discount)}
            <ConsentLines rows={discountConsents(choice, pick)} />
          </Row>
        ) : null}
        <Row
          name={partly ? "읽은 금액" : "주문 합계"}
          testId="purchase-choice-order-total"
        >
          {total === null ? (
            <span className="text-muted-foreground">
              {combinationOf(choice, pick) !== null
                ? "이 조합으로는 결제할 수 없어요."
                : pointsOver(choice, pick) !== null
                  ? "포인트가 이 조합의 합계보다 많아요."
                  : "아직 확인하지 못했어요."}
            </span>
          ) : (
            won(total)
          )}
        </Row>
        {partly ? null : buying && terms.pointsSupported && blocked !== null ? (
          <Row name="포인트" testId="purchase-choice-points-blocked">
            <p className="break-words">{blocked}</p>
            <OtherCombinations rows={others} />
          </Row>
        ) : buying && terms.pointsSupported ? (
          <Row name="포인트">
            <Points
              limit={limit}
              known={
                terms.balanceKrw !== undefined && terms.usableKrw !== undefined
              }
              balance={terms.balanceKrw}
              value={pick.pointsKrw}
              disabled={disabled}
              onChange={(pointsKrw) => onChange({ pointsKrw })}
            />
          </Row>
        ) : null}
        {conflict !== null ? (
          <Row name="안 되는 조합" testId="purchase-choice-conflict">
            <p className="break-words">{conflict}</p>
            <OtherCombinations rows={others} />
          </Row>
        ) : null}
        {partly && buying && terms.cards.length === 0 ? (
          <Row name="결제수단">{NOT_READ}</Row>
        ) : buying && terms.cardsSupported && charge !== 0 ? (
          <Row name="카드">
            <Cards
              cards={terms.cards}
              value={pick.cardId}
              disabled={disabled}
              onChange={(cardLabel) => onChange({ cardLabel })}
            />
          </Row>
        ) : null}
        {buying && reason ? (
          <dd
            className="col-start-2 break-words text-primary"
            data-testid="purchase-choice-default-reason"
          >
            {reason}
          </dd>
        ) : null}
        {buying && charge !== null && !partly ? (
          <Row name="카드 청구" testId="purchase-choice-charge">
            <span className="font-medium">{won(charge)}</span>
          </Row>
        ) : null}
      </dl>
      {warnings.map((warning) =>
        warning === null ? null : (
          <p
            key={warning}
            className="text-xs break-words"
            data-testid="purchase-choice-unread-warning"
          >
            {warning}
          </p>
        ),
      )}
      {partlyBuyable(choice) ? (
        <p
          className="text-xs break-words text-muted-foreground"
          data-testid="purchase-choice-partly"
        >
          {terms.failureReason ? `${terms.failureReason} ` : ""}
          모르는 값이 있어도 구매를 맡길 수 있어요. 누르기 전에 더 큰 금액을
          보면 다시 물어봐요.
        </p>
      ) : null}
      <RewardLines
        totalKrw={total ?? undefined}
        rewardKrw={reward?.expectedRewardKrw}
        conditionalKrw={reward?.conditionalRewardKrw}
        conditions={reward?.rewardConditions}
      />
    </>
  );
}

/** 읽지 못한 값의 자리다 */
const NOT_READ = (
  <span className="text-muted-foreground">확인하지 못했어요</span>
);

/** 함께 쓸 수 없는 까닭 아래에 두는 가능한 조합이다 */
function OtherCombinations({ rows }: { rows: OtherCombination[] }) {
  return rows.map((row) => (
    <p
      key={row.label}
      className="break-words text-muted-foreground"
      data-testid="purchase-choice-other-combination"
    >
      {row.label}:{" "}
      {row.pointsKrw === 0
        ? "포인트를 쓰지 않으면"
        : `포인트 ${won(row.pointsKrw)}을 쓰면`}{" "}
      주문 합계 {won(row.orderTotalKrw)}, 카드 청구 {won(row.chargeKrw)}
    </p>
  ));
}

function Row({
  name,
  testId,
  children,
}: {
  name: string;
  testId?: string;
  children: ReactNode;
}) {
  return (
    <>
      <dt className="text-muted-foreground">{name}</dt>
      <dd className="min-w-0" data-testid={testId}>
        {children}
      </dd>
    </>
  );
}

/** 포인트 사용액이다. 0원과 전액 단추, 직접 넣는 칸을 둔다. 상한을 넘는 값은 상한으로 맞춘다 */
function Points({
  limit,
  known,
  balance,
  value,
  disabled,
  onChange,
}: {
  limit: number;
  known: boolean;
  balance: number | undefined;
  value: number;
  disabled: boolean;
  onChange: (value: number) => void;
}) {
  const id = useId();
  if (!known)
    return (
      <span className="text-muted-foreground">
        잔액을 읽지 못해 포인트 없이 진행해요.
      </span>
    );
  return (
    <div className="space-y-1">
      <p className="text-muted-foreground">
        보유 {won(balance ?? 0)}, 이번에 {won(limit)}까지 쓸 수 있어요.
      </p>
      <div className="flex flex-wrap items-center gap-x-2 gap-y-3">
        <label htmlFor={id} className="sr-only">
          쓸 포인트
        </label>
        <Input
          id={id}
          inputMode="numeric"
          className="w-28"
          value={String(value)}
          disabled={disabled || limit === 0}
          data-testid="purchase-choice-points"
          onChange={(event) => {
            const digits = event.target.value.replace(/[^0-9]/g, "");
            const next = digits === "" ? 0 : Number(digits);
            onChange(Math.min(next, limit));
          }}
        />
        <Button
          type="button"
          size="sm"
          variant="outline"
          disabled={disabled || value === 0}
          data-testid="purchase-choice-points-none"
          onClick={() => onChange(0)}
        >
          안 쓰기
        </Button>
        <Button
          type="button"
          size="sm"
          variant="outline"
          disabled={disabled || limit === 0 || value === limit}
          data-testid="purchase-choice-points-all"
          onClick={() => onChange(limit)}
        >
          전액
        </Button>
      </div>
    </div>
  );
}

/** 가린 등록 카드 가운데 하나를 고른다. 화면에서 읽은 카드만 보인다 */
function Cards({
  cards,
  value,
  disabled,
  onChange,
}: {
  cards: readonly { id: string; label: string }[];
  value: string | null;
  disabled: boolean;
  onChange: (cardLabel: string) => void;
}) {
  const name = useId();
  if (cards.length === 0)
    return (
      <span className="text-muted-foreground">등록 카드를 읽지 못했어요.</span>
    );
  return (
    <div role="radiogroup" aria-label="결제 카드">
      {cards.map((card) => (
        <label key={card.id} className="flex min-h-11 items-center gap-2">
          <input
            type="radio"
            name={name}
            value={card.id}
            checked={value === card.id}
            disabled={disabled}
            data-testid="purchase-choice-card-option"
            onChange={() => onChange(card.label)}
          />
          <span>{card.label}</span>
        </label>
      ))}
    </div>
  );
}
