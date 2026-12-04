"use client";

import { useEffect, useState, type ReactNode } from "react";
import { readConnectors } from "@/lib/connection";
import type { ConnectorAction } from "@/lib/connector-action";
import type { Handoff } from "@/lib/handoff";
import {
  browserCatalog,
  cardState,
  isBrowserTool,
  needsBrowserCatalog,
  STATUS_TEXT,
  statusLine,
  type BrowserCatalog,
  type HumanWait,
} from "@/lib/status-line";
import { BrowserCard } from "./browser-card";
import type { ActivityState } from "./activity/activity-state";
import type { Turn } from "./message-types";

/** 답 하나의 도구 줄이다. 이름과 사이트(도는 답만), 플러그인 서비스 이름이다. */
type ToolUse = {
  name: string | null;
  site: string | null;
  service: string | null;
};

/**
 * 답 안 브라우저 카드와 대화의 상태 줄을 만든다. 판정은 `@/lib/status-line` 이, 카탈로그는 판정에 플러그인 도구가 있을 때 한 번만 읽는다.
 * 동작은 `docs/features/connectors/chat-service-connection/design.md` 의 「PR5 브라우저 카드」, 「PR5 상태 줄」 이 갖는다.
 */
export function useBrowserCards({
  conversationId,
  turns,
  shownAnswers,
  sending,
  activity,
  liveExecutionId,
  handoffs,
  approvals,
  onGivenBack,
}: {
  conversationId: string | null;
  turns: Turn[];
  /** 지금 대화 안에 보이는 답의 실행 번호다 */
  shownAnswers: ReadonlySet<number>;
  sending: boolean;
  activity: ActivityState | null;
  liveExecutionId: number | null;
  /** 그 대화의 열린 넘기기다. `originExecutionId` 가 그 넘기기를 띄운 트리의 루트다 */
  handoffs: Handoff[];
  approvals: ConnectorAction[];
  /** 카드의 원격 화면에서 「돌려주기」 를 누른 뒤 부른다. 열린 넘기기가 있으면 대화를 이어 간다 */
  onGivenBack?: () => void;
}) {
  const [catalog, setCatalog] = useState<BrowserCatalog | null>(null);
  // 원격 화면을 연 카드의 실행 번호다. 카드가 다시 만들어져도 열린 화면을 지킨다.
  const [openScreen, setOpenScreen] = useState<number | null>(null);
  const live = sending ? liveExecutionId : null;

  const usesOf = (executionId: number): ToolUse[] => {
    if (executionId === live)
      return (activity?.items ?? []).flatMap((item) =>
        item.kind === "tool"
          ? [
              {
                name: item.calledToolName ?? item.name,
                site: item.detail,
                service: item.connector?.service ?? null,
              },
            ]
          : [],
      );
    const turn = turns.find(
      (row) => row.role === "ASSISTANT" && row.executionId === executionId,
    );
    return (turn?.activity?.uses ?? []).flatMap((use) =>
      use.kind === "TOOL"
        ? [
            {
              name: use.toolName,
              site: use.site ?? null,
              service: use.connector?.service ?? null,
            },
          ]
        : [],
    );
  };

  const wanted =
    catalog === null &&
    needsBrowserCatalog(
      [...shownAnswers].flatMap((id) => usesOf(id).map((use) => use.name)),
    );
  useEffect(() => {
    if (!wanted) return;
    let stale = false;
    void readConnectors().then((result) => {
      if (!stale && result.ok) setCatalog(browserCatalog(result.data));
    });
    return () => {
      stale = true;
    };
  }, [wanted]);

  const waitsOf = (executionId: number): HumanWait[] => [
    ...handoffs
      .filter((handoff) => handoff.originExecutionId === executionId)
      .map((handoff): HumanWait =>
        handoff.need === "LOGIN" ? "login" : "human",
      ),
    ...approvals
      .filter(
        (action) =>
          action.rootExecutionId === executionId && action.status === "PENDING",
      )
      .map((): HumanWait => "approval"),
  ];

  // 답이 끝난 뒤 승인한 화면 조작이나 브라우저를 쓰는 플러그인 호출이 도는 동안은 카드가 일하는 중이다.
  const actingOf = (executionId: number) =>
    approvals.some(
      (action) =>
        action.rootExecutionId === executionId &&
        action.status === "EXECUTING" &&
        (action.toolName === "browser_page_act" ||
          (action.toolName !== null &&
            (catalog?.tools.has(action.toolName) ?? false))),
    );

  const browserUses = (executionId: number) =>
    usesOf(executionId).filter((use) =>
      isBrowserTool(use.name, catalog, use.site),
    );

  /** 그 답 안에 그릴 브라우저 카드다. 브라우저 도구를 쓰지 않은 답이면 null 이다. */
  const cardFor = (executionId: number | null | undefined): ReactNode => {
    if (conversationId === null || typeof executionId !== "number") return null;
    const uses = browserUses(executionId);
    if (uses.length === 0) return null;
    const last = uses[uses.length - 1];
    const named = uses.findLast((use) => use.site || use.service);
    return (
      <BrowserCard
        key={`browser-card-${executionId}`}
        conversationId={conversationId}
        executionId={executionId}
        state={cardState(
          executionId === live,
          waitsOf(executionId),
          actingOf(executionId),
        )}
        screenOpen={openScreen === executionId}
        onScreenChange={(open) => setOpenScreen(open ? executionId : null)}
        onGivenBack={onGivenBack}
        name={named?.site ?? named?.service ?? null}
        lastTool={last.name}
      />
    );
  };

  // 상태 줄은 보고 있는 대화의 마지막 답만 본다(chat-service-connection spec DECISION40).
  const lastAnswer =
    live ??
    turns.findLast(
      (turn) =>
        turn.role === "ASSISTANT" &&
        typeof turn.executionId === "number" &&
        shownAnswers.has(turn.executionId),
    )?.executionId ??
    null;
  const key =
    lastAnswer === null
      ? null
      : statusLine({
          running: lastAnswer === live,
          waits: waitsOf(lastAnswer),
          acting: actingOf(lastAnswer),
          browsing: browserUses(lastAnswer).length > 0,
        });
  const status =
    key === null || lastAnswer === null ? null : (
      <button
        type="button"
        data-testid="status-line"
        data-status-line={key}
        onClick={() =>
          document
            .querySelector<HTMLElement>(
              `[data-browser-card-execution="${lastAnswer}"]`,
            )
            ?.scrollIntoView({ block: "nearest" })
        }
        className="block max-w-full truncate rounded-sm text-left text-xs font-medium text-foreground focus-visible:ring-3 focus-visible:ring-ring/50 focus-visible:outline-none"
      >
        {STATUS_TEXT[key]}
      </button>
    );

  return {
    cardFor,
    status,
    version: `${catalog === null}:${key}:${handoffs.length}:${approvals.length}:${openScreen}`,
  };
}
