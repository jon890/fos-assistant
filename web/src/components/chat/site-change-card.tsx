"use client";

import { useState } from "react";
import { Check } from "lucide-react";
import { cn } from "cn";
import { LINK_CLASS } from "@/lib/link-class";
import { cardList, type CardList } from "@/lib/card-list";
import { withParticle } from "@/lib/korean-particle";
import {
  chooseSite,
  readSiteChanges,
  type SiteChange,
  type SiteChoice,
} from "@/lib/site-change";
import { optionClass } from "./ask-option";
import { AnsweredText } from "./ask-answered";
import { useDeadlineClock } from "./use-ask-expired";
import { useCardRead } from "./use-card-read";

const REREAD_ON = ["visible"] as const;

/** 대화의 사이트 변경 카드다. 답 아래에는 모든 상태를, 띄운 답이 화면에 없으면 열린 카드만 대화 맨 아래에 그린다. */
export function useSiteChanges(
  conversationId: string | null,
  refreshKey: number,
  shown: ReadonlySet<number>,
): CardList & { revision: number } {
  const { data, revision, reload, update } = useCardRead({
    conversationId,
    refreshKey,
    read: readSiteChanges,
    rereadOn: REREAD_ON,
  });
  const cards = useCardDeadlines(data ?? []);

  function changed(next: SiteChange) {
    update((current) =>
      current.map((card) => (card.cardId === next.cardId ? next : card)),
    );
    // 새 선택 카드나 로그인 카드가 생겼을 수 있어 같은 대화의 목록도 갱신한다.
    reload();
  }
  const list = cardList(cards, shown, {
    answerOf: (card) => card.originExecutionId,
    underHidden: true,
    looseWhen: (card) => card.state === "OPEN",
    needs: (card) => card.state === "OPEN",
    versionOf: (card) => `${card.cardId}:${card.state}`,
    render: (card) =>
      conversationId && (
        <SiteChangeCard
          key={card.cardId}
          conversationId={conversationId}
          card={card}
          replacement={
            card.state === "SUPERSEDED" &&
            cards.some(
              (next) =>
                next.cardId === card.replacementId &&
                (shown.has(next.originExecutionId) || next.state === "OPEN"),
            )
              ? card.replacementId
              : null
          }
          changed={changed}
        />
      ),
  });
  /** `revision` 이 바뀌면 이 카드가 띄운 로그인 카드도 다시 읽는다 */
  return { ...list, revision };
}

/** 열린 카드 중 가장 이른 기한에 한 번만 깨워 카드와 위 막대의 셈을 함께 바꾼다. */
function useCardDeadlines(rows: SiteChange[]): SiteChange[] {
  const now = useDeadlineClock(
    rows
      .filter((card) => card.state === "OPEN")
      .map((card) => Date.parse(card.expiresAt)),
  );
  return rows.map((card): SiteChange =>
    card.state === "OPEN" && Date.parse(card.expiresAt) <= now
      ? { ...card, state: "EXPIRED" }
      : card,
  );
}

function SiteChangeCard({
  conversationId,
  card,
  replacement,
  changed,
}: {
  conversationId: string;
  card: SiteChange;
  replacement?: string | null;
  changed: (next: SiteChange) => void;
}) {
  const [status, setStatus] = useState<
    "idle" | "sending" | "retry" | "unknown"
  >("idle");
  const open = card.state === "OPEN";
  const choice = card.state === "ANSWERED" ? card.choice : null;
  const site = withParticle(card.site, "으로", "로");
  const labels = { SWITCH: `${site} 진행`, KEEP: "그대로 두기" };

  async function recheck() {
    setStatus("sending");
    const result = await readSiteChanges(conversationId);
    const current =
      result.ok && result.data.find((row) => row.cardId === card.cardId);
    if (!current) {
      setStatus("unknown");
      return;
    }
    changed(current);
    setStatus(current.state === "OPEN" ? "retry" : "idle");
  }
  async function answer(value: SiteChoice) {
    setStatus("sending");
    const result = await chooseSite(conversationId, card.cardId, value);
    // 응답만 유실됐을 때 이미 받은 선택을 다시 보내지 않는다.
    if (!result.ok || !result.data || result.data.state === "OPEN")
      return recheck();
    changed(result.data);
    setStatus("idle");
  }

  return (
    <section
      id={`site-change-${card.cardId}`}
      tabIndex={-1}
      data-testid="site-change-card"
      data-flow-todo={open || undefined}
      className="flow-card my-3 flex flex-col gap-3 rounded-lg border border-border bg-card p-4 text-sm text-card-foreground shadow-card"
    >
      <p className="break-words font-medium">{site} 로그인할까요?</p>
      <p className="break-words text-muted-foreground">
        {site} 바꾸면{" "}
        <span className="font-medium text-primary">
          {withParticle(card.tasks.join(", "), "을", "를")}
        </span>{" "}
        그만둬요.
      </p>
      <div className="flex flex-col gap-2">
        {(["SWITCH", "KEEP"] as const).map((value) => (
          <button
            type="button"
            key={value}
            disabled={!open || status === "sending" || status === "unknown"}
            aria-pressed={choice === value}
            className={optionClass({
              layout: "rows",
              selected: choice === value,
              dimmed: !open && choice !== value,
              wide: false,
            })}
            onClick={() => void answer(value)}
          >
            {choice === value && (
              <Check aria-hidden className="size-4 shrink-0 text-primary" />
            )}
            <span className="min-w-0 break-words">{labels[value]}</span>
          </button>
        ))}
      </div>
      {choice && (
        <div data-testid="ask-answered">
          <AnsweredText answered={[[labels[choice]]]} />
        </div>
      )}
      {card.state === "EXPIRED" ? (
        <p className="text-muted-foreground">
          선택 시간이 지나 {card.site} 로그인을 시작하지 않았어요.
        </p>
      ) : (
        card.message && <p className="text-muted-foreground">{card.message}</p>
      )}
      {replacement && (
        <a
          className={cn(LINK_CLASS, "touch-area w-fit")}
          href={`#site-change-${replacement}`}
        >
          새 선택 카드로 이동
        </a>
      )}
      {open && status === "retry" && (
        <p role="alert" className="text-destructive">
          선택을 보내지 못했어요. 다시 골라 주세요.
        </p>
      )}
      {open && status === "unknown" && (
        <p role="alert">
          선택 결과를 확인하지 못했어요.{" "}
          <button
            type="button"
            className="text-primary underline"
            onClick={() => void recheck()}
          >
            다시 확인
          </button>
        </p>
      )}
    </section>
  );
}
