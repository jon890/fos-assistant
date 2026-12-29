"use client";

import { useEffect, useRef, useState, type ReactNode } from "react";
import { LINK_CLASS } from "@/lib/link-class";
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
  chargeOf,
  commitBlocked,
  changedTotals,
  changeWarning,
  commitLabel,
  missingOptionText,
  needsOptionStep,
  partlyRead,
  PREPARE_LEFT,
  totalUnread,
  prefilledOptions,
  selectableOption,
  shownTotal,
  showtimeTitle,
  unpriced,
  unread,
  variantGroups,
  won,
  type ChoiceCandidate,
  type ChoicePick,
  type LastChoice,
} from "@/lib/last-choice";
import {
  discountConsents,
  pickOf,
  type ChangedPick,
} from "@/lib/choice-benefit";
import { ChatCardFrame } from "./chat-card-frame";
import { CandidateList, ChosenCandidate } from "./purchase-choice-candidates";
import { OfferImage, Quantity } from "./product-offer-parts";
import { ConsentLines } from "./purchase-choice-benefit";
import { ChangedShowtime, UnreadShowtime } from "./purchase-choice-showtimes";
import { PurchaseChoiceTerms } from "./purchase-choice-terms";
import { useOfferNow } from "./use-offer-now";

/**
 * 화면에서 고르는 중인 값이다. 카드가 단계 안과 답 아래 사이를 옮겨 다시 그려져도 남게 대화 수준이 카드마다 갖는다(rule-61).
 * 옵션과 수량은 그 개정에만 쓰고, 서버가 개정을 올리면 서버 값으로 돌아간다. 포인트와 카드는 사람이 바꾼 것만 남긴다.
 */
export type ChoiceDraft = {
  revision: number;
  /** 옵션 묶음 이름마다 고른 옵션 번호다 */
  options: Record<string, string>;
  quantity: number;
  /** 사람이 직접 바꾼 포인트와 카드다. 조건을 다시 읽어 개정이 올라도 남긴다 */
  changed: ChangedPick;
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

/** 금액을 모르는 회차를 고른 카드는 결제 조건이 아니라 자리와 금액을 찾는다 */
function stageText(
  stage: LastChoice["stage"],
  candidate: ChoiceCandidate | undefined,
): string {
  if (candidate && unpriced(candidate)) {
    if (stage === "READING") return "자리와 금액을 찾고 있어요";
    if (stage === "READY") return "자리와 금액을 읽지 못했어요";
  }
  return STAGE_TEXT[stage];
}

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
  const pick = pickOf(choice, value.changed);
  const { send, sending, error } = useChoiceSend(offer, onChanged);
  const now = useOfferNow(offer);
  const expired =
    choice.stage === "EXPIRED" ||
    // 닫힌 카드와 이미 거절한 카드는 기한이 지나도 서버가 준 단계로 남는다
    (choice.stage !== "CLOSED" &&
      choice.stage !== "DECLINED" &&
      Date.parse(choice.expiresAt) <= now);
  const stage = expired ? "EXPIRED" : choice.stage;
  const browsingCandidates =
    value.showCandidates &&
    choice.canPreview &&
    (stage === "READY" || stage === "OPTIONS");
  // 결제 조건을 접거나 만료되면 할인 아래에 두던 동의도 카드 아래에 보인다.
  const inDiscount =
    stage === "READY" && !browsingCandidates
      ? discountConsents(choice, pick)
      : [];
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
    asked: ChoicePick = { pointsKrw: 0, cardId: null },
  ) =>
    void send(() =>
      previewProductOffer(offer.offerId, {
        revision: choice.revision,
        candidateId,
        optionIds,
        quantity,
        pointsKrw: asked.pointsKrw,
        ...(asked.cardId === null ? {} : { cardId: asked.cardId }),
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
      title={
        candidate?.title ??
        showtimeTitle(choice.candidates) ??
        offer.snapshot.title
      }
      head={
        stage === "CANDIDATES" || stage === "OPTIONS" || browsingCandidates ? (
          <>
            {showtimeTitle(choice.candidates) &&
            (stage === "CANDIDATES" || browsingCandidates) ? (
              <h3 className="wrap-anywhere text-sm font-semibold">
                {showtimeTitle(choice.candidates)}
              </h3>
            ) : null}
            <p className="sr-only" role="status">
              {stageText(browsingCandidates ? "CANDIDATES" : stage, candidate)}
            </p>
          </>
        ) : undefined
      }
      status={stageText(stage, candidate)}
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
      {choice.closedNote ? (
        <p className="break-words" data-testid="purchase-choice-closed-note">
          {choice.closedNote}
        </p>
      ) : null}
      {browsingCandidates && (
        <Button
          type="button"
          size="sm"
          variant="outline"
          onClick={() => update({ showCandidates: false })}
        >
          고른 상품으로 돌아가기
        </Button>
      )}
      <CandidateSection
        choice={choice}
        stage={stage}
        browsingCandidates={browsingCandidates}
        value={value}
        totalKrw={shownTotal(choice, pick)}
        live={live}
        update={update}
        preview={preview}
      />
      {stage === "OPTIONS" && candidate && !browsingCandidates ? (
        <OptionPicker
          candidate={candidate}
          draft={value}
          quantityUnit={choice.quantityUnit}
          disabled={!live || !choice.canPreview}
          onChange={update}
          onSubmit={() => preview(candidate.id, selectedIds(), value.quantity)}
        />
      ) : null}
      {stage === "READING" ? (
        <p className="text-xs text-muted-foreground" role="status">
          {candidate && unpriced(candidate)
            ? "비서가 이 회차의 자리와 금액을 찾고 있어요. 찾으면 금액이 적힌 카드를 따로 보여 드려요."
            : `비서가 ${candidate?.noShipping ? "" : "배송비, "}포인트와 카드를 읽고 있어요.`}
        </p>
      ) : null}
      {stage === "READY" &&
      candidate &&
      !browsingCandidates &&
      unpriced(candidate) ? (
        <UnreadShowtime
          choice={choice}
          live={live}
          onRead={() => preview(candidate.id, [], choice.quantity)}
        />
      ) : null}
      {stage === "READY" &&
      candidate &&
      !browsingCandidates &&
      !unpriced(candidate) ? (
        <ReadyStep
          choice={choice}
          pick={pick}
          live={live}
          onQuantity={(quantity) =>
            preview(candidate.id, [...choice.optionIds], quantity)
          }
          onReadTotal={() =>
            preview(candidate.id, [...choice.optionIds], choice.quantity, pick)
          }
          onChange={(changed) =>
            update({ changed: { ...value.changed, ...changed } })
          }
          onCommit={() =>
            void send(() =>
              commitProductChoice(
                offer.offerId,
                commitBody(choice, candidate.id, pick),
              ),
            )
          }
        />
      ) : null}
      <ConsentLines
        rows={(choice.consents ?? []).filter(
          (row) => !inDiscount.includes(row),
        )}
      />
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
  browsingCandidates,
  value,
  totalKrw,
  live,
  update,
  preview,
}: {
  choice: LastChoice;
  stage: LastChoice["stage"];
  browsingCandidates: boolean;
  value: ChoiceDraft;
  /** 고른 카드와 포인트에서 읽은 주문 합계다 */
  totalKrw: number | undefined;
  live: boolean;
  update: (next: Partial<ChoiceDraft>) => void;
  preview: (candidateId: string, optionIds: string[], quantity: number) => void;
}) {
  const candidate = choice.candidates.find(
    (row) => row.id === choice.candidateId,
  );
  // 고르는 중인 옵션과 수량이 비교한 때와 다르면 앞 금액과 체감가가 남지 않게 화면의 값을 쓴다.
  const configuration = {
    optionIds:
      stage === "READING" ? choice.optionIds : Object.values(value.options),
    quantity: value.quantity,
  };
  // 맡긴 뒤(CHOSEN)와 인상 확인 중(PRICE)에는 다시 고르는 단추를 두지 않는다. 한 번 눌러 맡긴 구매가 바로 끝나지 않게 한다.
  const reopenable =
    choice.canPreview && live && (stage === "OPTIONS" || stage === "READY");
  return stage === "CANDIDATES" || browsingCandidates ? (
    <CandidateList
      choice={choice}
      configuration={configuration}
      disabled={!live || !choice.canPreview}
      onPick={(row) => {
        update({ showCandidates: false, options: {} });
        preview(row.id, [], value.quantity);
      }}
    />
  ) : candidate ? (
    <ChosenCandidate
      choice={choice}
      candidate={candidate}
      configuration={configuration}
      totalKrw={totalKrw}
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

/** 저장한 값이 지금 개정의 것이면 그 값을, 아니면 서버 값으로 처음 값을 만든다. 옵션 단계가 열리면 추천한 옵션과 하나뿐인 옵션을 골라 둔다 */
function currentDraft(choice: LastChoice, stored: ChoiceDraft | null) {
  if (stored && stored.revision === choice.revision) return stored;
  const candidate = choice.candidates.find(
    (row) => row.id === choice.candidateId,
  );
  const options: Record<string, string> =
    candidate && choice.stage === "OPTIONS"
      ? prefilledOptions(candidate, choice.recommendation)
      : {};
  if (candidate)
    for (const option of candidate.options)
      if (choice.optionIds.includes(option.id))
        options[option.group] = option.id;
  return {
    revision: choice.revision,
    options,
    quantity: choice.quantity,
    changed: stored?.changed ?? {},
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
  onReadTotal,
  onChange,
  onCommit,
}: {
  choice: LastChoice;
  pick: ChoicePick;
  live: boolean;
  onQuantity: (quantity: number) => void;
  /** 고른 카드와 포인트의 할인과 합계를 비서에게 읽게 한다. 주문하지 않는다 */
  onReadTotal: () => void;
  onChange: (changed: ChangedPick) => void;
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
        onChange={onChange}
      />
      {unread(choice, pick) && choice.canPreview ? (
        <Button
          type="button"
          size="sm"
          variant="outline"
          disabled={!live}
          data-testid="purchase-choice-read-total"
          onClick={onReadTotal}
        >
          이 결제수단으로 합계 읽기
        </Button>
      ) : null}
      <ChangedShowtime change={choice.changedShowtime} />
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
    <div className="flex flex-wrap gap-x-2 gap-y-3">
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

/**
 * 옵션 묶음마다 사진과 이름, 추가 금액과 품절을 보이고 하나씩 고른다. 사진이 하나도 없는 묶음은 글자 단추로 작게 보이고, 일부만 읽지 못한
 * 묶음이 있으면 상품 화면을 안내한다(스펙 「마지막 선택」). 덜 골랐으면 단추 바로 위에 남은 묶음을 알린다.
 */
function OptionPicker({
  candidate,
  draft,
  quantityUnit,
  disabled,
  onChange,
  onSubmit,
}: {
  candidate: ChoiceCandidate;
  draft: ChoiceDraft;
  quantityUnit: string | undefined;
  disabled: boolean;
  onChange: (next: Partial<ChoiceDraft>) => void;
  onSubmit: () => void;
}) {
  const groups = variantGroups(candidate);
  const missing = missingOptionText(candidate, draft.options);
  return (
    <div className="space-y-3.5 pb-1" data-testid="purchase-choice-options">
      {groups.map((group) => (
        <fieldset key={group.name} className="min-w-0 space-y-1">
          <legend className="text-xs text-muted-foreground">
            {group.name}
          </legend>
          <div
            className={
              hasPhoto(group)
                ? "grid grid-cols-2 gap-2 sm:grid-cols-3"
                : "flex flex-wrap gap-2"
            }
          >
            {group.values.map((option) => (
              <OptionTile
                key={option.id}
                selected={draft.options[group.name] === option.id}
                disabled={disabled || !selectableOption(option)}
                label={option.label}
                photo={option.imageUrl ?? null}
                textOnly={!hasPhoto(group)}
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
      {groups.some(
        (group) =>
          !candidate.noShipping && group.values.some((o) => !o.imageUrl),
      ) ? (
        <p className="text-xs text-muted-foreground">
          <a
            href={candidate.url}
            target="_blank"
            rel="noreferrer noopener"
            className={cn(LINK_CLASS, "inline-flex min-h-11 items-center")}
          >
            상품 화면에서 사진 보기
          </a>
        </p>
      ) : null}
      <Quantity
        value={draft.quantity}
        label={quantityUnit === "명" ? "인원" : "수량"}
        unit={quantityUnit}
        disabled={disabled}
        onChange={(quantity) => onChange({ quantity })}
      />
      <div className="space-y-1">
        {missing ? (
          <p
            className="text-xs text-muted-foreground"
            data-testid="purchase-choice-options-missing"
          >
            {missing}
          </p>
        ) : null}
        <Button
          type="button"
          size="sm"
          // 글자를 키우면 단추 이름이 카드보다 길어진다. 넘치지 않고 줄을 바꾼다.
          className="max-w-full whitespace-normal"
          disabled={disabled || missing !== null}
          data-testid="purchase-choice-options-done"
          onClick={onSubmit}
        >
          이 옵션으로 조건 보기
        </Button>
      </div>
    </div>
  );
}

function hasPhoto(group: ReturnType<typeof variantGroups>[number]): boolean {
  return group.values.some((option) => option.imageUrl);
}

function OptionTile({
  selected,
  disabled,
  label,
  photo,
  textOnly,
  note,
  onSelect,
}: {
  selected: boolean;
  disabled: boolean;
  label: string;
  photo: string | null;
  /** 묶음에 사진이 하나도 없어 사진 칸 없이 글자만 보인다 */
  textOnly: boolean;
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
        "flex min-w-0 items-center gap-1 rounded-md border border-border text-xs disabled:opacity-50",
        textOnly ? "min-h-11 max-w-full px-3 py-1.5" : "min-h-11 flex-col p-2",
        selected && "border-primary ring-1 ring-primary",
      )}
    >
      {photo ? <OfferImage key={photo} url={photo} /> : null}
      <span
        className={
          textOnly
            ? "min-w-0 text-left wrap-anywhere"
            : "max-w-full wrap-anywhere"
        }
      >
        {label}
      </span>
      {note ? (
        <span className="shrink-0 text-muted-foreground">{note}</span>
      ) : null}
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
        ? `${totalUnread(choice) ? "읽은 금액 " : ""}${won(choice.chargeKrw ?? 0)} 구매를 맡겼어요. 비서가 주문서를 채우고 결제 단추까지 눌러요.`
        : "주문서 준비를 맡겼어요. 결제하지 않아요.",
    );
  if (stage === "CHOSEN" && choice.intent === "PREPARE" && partlyRead(choice))
    lines.push(PREPARE_LEFT);
  if (stage === "DECLINED")
    lines.push("바뀐 금액으로는 결제하지 않았어요. 비서가 이 구매를 마쳐요.");
  const change = choice.change;
  if (change && (handed || stage === "PRICE" || stage === "DECLINED"))
    lines.push(
      `${changedTotals(choice)}, 카드 청구 ${won(change.previousChargeKrw)} → ${won(change.chargeKrw)}`,
    );
  const warning = stage === "PRICE" ? changeWarning(choice) : null;
  if (warning !== null) lines.push(warning);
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

/** 금액이 승인한 금액보다 올랐을 때 인증이 있는지와 상관없이 확인받는다(스펙 「금액과 조건 대조」) */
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
        금액이 올랐어요. 이 금액으로 결제할지 골라 주세요.
      </p>
      <div className="flex flex-wrap gap-x-2 gap-y-3">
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
