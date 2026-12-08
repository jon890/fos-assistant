"use client";

import { Check, ChevronRight, Circle, Loader2, XCircle } from "lucide-react";
import { useState, type ReactNode } from "react";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { cn } from "cn";
import {
  offerLive,
  offerPickerText,
  type ProductOffer,
} from "@/lib/product-offer";
import {
  subtaskStateText,
  waitsForGiveBack,
  type SubtaskLine,
} from "@/lib/work-card";
import { GiveBackButton } from "@/components/browser/give-back-button";
import type { ReportField, WorkReport } from "@/lib/work-report";
import {
  lineOffers,
  pickStage,
  stepCardPlace,
  stepPlaces,
  stepsFolded,
  type StepPlace,
} from "@/lib/work-steps";
import type { Handoff } from "@/lib/handoff";
import { stuckPreparationOffer } from "@/lib/handoff-retry";
import type { TaskCardActions } from "./task-card";
import { touchTarget } from "./touch-target";

/**
 * 일 카드의 단계 보기다(multi-task-card design 「플러그인 카드 기다림과 단계 보기(2026-12-07)」, purchase-flow design 「PR7 카드 한
 * 장(웹)」). 맡은 에이전트가 `steps` 를 참으로 남긴 보고의 칸을 차례로 하는 단계로 그린다.
 *
 * <p>반영한 단계는 체크와 이름, 후 값 한 줄로 접고 누르면 전 값과 후 값을 펼친다. 지금 단계(반영하지 않은 첫 칸)는 줄의 상태대로 돌아가는
 * 표시와 진행 안내, 또는 사람 손 카드(`waits`)를 그 안에 그린다. 나머지 단계는 빈 원과 흐린 이름이다. 줄의 고르기 카드와 구매 승인 카드는
 * 단계 종류(`stage`)로 정한 단계 안에 놓는다. 줄이 끝났고 모든 단계를 반영했으면 한 줄로 접고 「단계 보기」 로 펼친다.
 *
 * <p>단계 이름과 값은 모델이 쓴 글이라 평문으로만 그린다(rule-57). 단계 종류 코드는 자리에만 쓰고 사이트 이름으로 가르지 않는다.
 */
export function WorkStepsView({
  line,
  report,
  waits,
  stop,
  actions,
}: {
  line: SubtaskLine;
  report: WorkReport;
  /** 그 줄의 질문, 로그인, 넘기기, 승인 카드다. 지금 단계 안에 그린다 */
  waits: ReactNode;
  /** 시간이 지난 지금 단계에 둘 「그만두기」 단추다. 줄 머리에 그만두기가 따로 있는 카드는 주지 않는다 */
  stop: ReactNode;
  actions: TaskCardActions;
}) {
  const fields = report.fields;
  const folded = stepsFolded(line.state, report);
  const [open, setOpen] = useState(false);
  const places = stepPlaces(fields);
  // 줄의 고르기 카드를 단계 종류로 정한 단계 안에 놓는다. 고른 단계의 알약은 고른 값이 있는 가장 새 카드로 정한다.
  const offers = lineOfferList(line, actions);
  const chosen = offers.findLast((offer) => offer.choice !== null) ?? null;
  // 시간 지남인 줄의 가장 새 카드는 사람이 볼 일(다시 찾기)이 남았다. 주문서 전에 준비 시간이 지난 고른 카드도 지금 단계에 그린다.
  const timedOut = line.state === "TIMED_OUT" ? offers.at(-1) : undefined;
  const placed = lineOffers(offers).flatMap((offer) => {
    const at = stepCardPlace(
      fields,
      offer.purchaseApproval ? "approve" : "pick",
      offerLive(offer) || offer === timedOut,
    );
    return at === null ? [] : [{ offer, at }];
  });
  const offerNodes = (at: number) =>
    placed
      .filter((row) => row.at === at)
      .map(({ offer }) => (
        <div
          key={offer.offerId}
          data-testid="work-stage-offer"
          className="mt-2"
        >
          {actions.renderOffer?.(offer.offerId)}
        </div>
      ));
  const current = places.indexOf("current");

  if (folded && !open)
    return (
      <Button
        type="button"
        variant="link"
        size="xs"
        aria-expanded={false}
        data-testid="work-stages-toggle"
        className={cn(touchTarget, "mt-1 px-0")}
        onClick={() => setOpen(true)}
      >
        단계 보기
      </Button>
    );

  return (
    <div data-testid="work-stages" className="mt-2">
      <ol className="flex flex-col gap-1">
        {fields.map((field, index) => (
          <StepRow
            key={`${index}:${field.name}`}
            field={field}
            place={places[index]}
            line={line}
            pill={
              places[index] === "done" &&
              pickStage(field) &&
              chosen?.choice != null
                ? offerPickerText(chosen.choice.by)
                : null
            }
          >
            {index === current ? (
              <>
                {line.state === "TIMED_OUT" ? stop : null}
                {waits}
              </>
            ) : null}
            {offerNodes(index)}
          </StepRow>
        ))}
      </ol>
      {current === -1 ? waits : null}
      {offerNodes(fields.length)}
      {folded ? (
        <Button
          type="button"
          variant="link"
          size="xs"
          aria-expanded
          data-testid="work-stages-toggle"
          className={cn(touchTarget, "mt-1 px-0")}
          onClick={() => setOpen(false)}
        >
          접기
        </Button>
      ) : null}
    </div>
  );
}

/** 단계 한 줄이다. 자리와 줄 상태로 아이콘과 글을 고르고, 그 단계 안에 둘 카드를 아래에 그린다 */
function StepRow({
  field,
  place,
  line,
  pill,
  children,
}: {
  field: ReportField;
  place: StepPlace;
  line: SubtaskLine;
  pill: string | null;
  children: ReactNode;
}) {
  const [open, setOpen] = useState(false);
  const failed = place === "current" && line.state === "FAILED";
  const running = place === "current" && line.state === "RUNNING";
  const values =
    !field.sensitive && (field.before !== null || field.after !== null);
  return (
    <li
      data-testid="work-stage"
      data-place={place}
      data-stage={field.stage ?? undefined}
      className="min-w-0"
    >
      <div className="flex min-w-0 items-center gap-2">
        <StepIcon place={place} running={running} failed={failed} />
        {place === "done" && values ? (
          <button
            type="button"
            aria-expanded={open}
            onClick={() => setOpen((value) => !value)}
            className={cn(
              touchTarget,
              "flex min-w-0 items-center gap-1 rounded-sm text-left focus-visible:ring-3 focus-visible:ring-ring/50 focus-visible:outline-none",
            )}
          >
            <ChevronRight
              aria-hidden="true"
              className={cn(
                "size-3.5 shrink-0 transition-transform",
                open ? "rotate-90" : "",
              )}
            />
            <span data-testid="work-stage-name" className="shrink-0">
              {field.name}
            </span>
            {!open && field.after !== null ? (
              <span
                data-testid="work-stage-after"
                className="min-w-0 truncate text-muted-foreground"
              >
                {field.after}
              </span>
            ) : null}
          </button>
        ) : (
          <span
            data-testid="work-stage-name"
            className={cn(
              "min-w-0 break-words",
              place === "later" ? "text-muted-foreground" : "",
              place === "current" ? "font-medium" : "",
            )}
          >
            {field.name}
          </span>
        )}
        {pill !== null ? (
          <Badge variant="outline" data-testid="work-stage-pill">
            {pill}
          </Badge>
        ) : null}
      </div>
      {place === "done" && open && values ? (
        <p className="mt-1 flex min-w-0 flex-col gap-0.5 pl-5.5 text-xs">
          {field.before !== null ? (
            <del
              data-testid="work-stage-before"
              className="break-words text-muted-foreground"
            >
              {field.before}
            </del>
          ) : null}
          {field.after !== null ? (
            <span className="break-words text-foreground">{field.after}</span>
          ) : null}
        </p>
      ) : null}
      {place === "current" && line.state !== "NEEDS_ACTION" ? (
        <p
          data-testid="work-stage-state"
          className={cn(
            "mt-0.5 line-clamp-2 min-w-0 break-words pl-5.5",
            failed ? "text-destructive" : "text-muted-foreground",
          )}
        >
          {subtaskStateText(line)}
        </p>
      ) : null}
      {place === "current" && waitsForGiveBack(line) ? (
        <GiveBackButton className="mt-1 pl-5.5" />
      ) : null}
      {children ? <div className="pl-5.5">{children}</div> : null}
    </li>
  );
}

/** 단계의 아이콘이다. 색만으로 구분하지 않게 모양을 다르게 둔다 */
function StepIcon({
  place,
  running,
  failed,
}: {
  place: StepPlace;
  running: boolean;
  failed: boolean;
}) {
  const className = "size-3.5 shrink-0";
  if (place === "done")
    return (
      <Check aria-hidden="true" className={cn(className, "text-success")} />
    );
  if (failed)
    return (
      <XCircle
        aria-hidden="true"
        className={cn(className, "text-destructive")}
      />
    );
  if (running)
    return (
      <Loader2
        aria-hidden="true"
        className={cn(className, "animate-spin text-muted-foreground")}
      />
    );
  return (
    <Circle
      aria-hidden="true"
      className={cn(
        className,
        place === "current" ? "text-warning" : "text-muted-foreground/60",
      )}
    />
  );
}

/** 줄의 고르기 카드를 만든 차례로 읽는다. 아직 읽지 못한 카드는 뺀다. 화면은 라우트가 읽은 값을 그대로 받으므로 번호 칸이 없을 수 있다 */
function lineOfferList(
  line: Pick<SubtaskLine, "offerIds">,
  actions: TaskCardActions,
): ProductOffer[] {
  return (line.offerIds ?? []).flatMap((id) => {
    const offer = actions.offerOf?.(id) ?? null;
    return offer === null ? [] : [offer];
  });
}

/**
 * 줄 안 넘기기 카드의 「다시 하기」 와, 준비 시간이 지나 거절된 뒤 둘 「다시 찾기」, 거절 까닭이다. 막힌 주문서 준비 넘기기인지는
 * `stuckPreparationOffer` 가 정한다
 */
export function handoffRetryProps(
  handoff: Handoff,
  line: Pick<SubtaskLine, "offerIds"> | null,
  actions: TaskCardActions,
) {
  const offerId =
    line === null
      ? null
      : stuckPreparationOffer(handoff.need, lineOfferList(line, actions));
  const retryOffer = actions.retryOffer;
  return {
    retryable: offerId !== null,
    onSearchAgain:
      offerId !== null && retryOffer ? () => retryOffer(offerId) : undefined,
    error: actions.handoffErrorOf?.(handoff.handoffId) ?? null,
  };
}

/** 단계 보기가 아닌 줄의 고르기 카드다. 단계 보기와 같은 기준(`lineOffers`)으로 골라 기다림 카드 자리(보고 아래)에 그린다 */
export function LineOffers({
  line,
  actions,
}: {
  line: Pick<SubtaskLine, "offerIds">;
  actions: TaskCardActions;
}) {
  const shown = lineOffers(lineOfferList(line, actions));
  if (shown.length === 0 || !actions.renderOffer) return null;
  return (
    <div className="mt-2 flex flex-col gap-2">
      {shown.map((offer) => (
        <div key={offer.offerId} data-testid="work-line-offer">
          {actions.renderOffer?.(offer.offerId)}
        </div>
      ))}
    </div>
  );
}
