"use client";

import { useState } from "react";
import { Markdown } from "@/components/chat/markdown";
import type { TaskCard } from "@/lib/task-card";
import type { SubtaskLine } from "@/lib/work-card";
import type { TaskCardActions } from "./task-card";

/** 펼친 줄의 결과 글을 읽은 상태다 */
type ResultView =
  | { kind: "loading" }
  | { kind: "read"; text: string | null }
  | { kind: "failed" };

/** 읽기 한 번의 결과다. 줄이 다시 돌아 비운 뒤에 늦게 온 답은 표지가 달라 버린다(`useSubtaskResult`) */
type ResultRead = { token: symbol; view: ResultView };

/**
 * 줄을 펼친 상태와 읽은 결과 글이다. 보고가 없는 끝난 줄은 처음 펼칠 때 결과 글을 한 번 읽고, 읽지 못했으면 다시 펼칠 때 다시 읽는다. 보고가
 * 있는 줄은 결과 글 대신 보고를 그리므로 읽지 않는다(multi-task-card spec DECISION45).
 *
 * <p>처음 펼친 상태는 `defaultOpen` 이다. 사람이 펼치거나 접으면 그 줄의 상태가 바뀔 때까지 그 선택을 따른다(REQ13, DECISION53).
 *
 * <p>대화로 고친 줄은 같은 번호로 다시 돈다. 끝남이 아니게 되면 읽은 결과를 비워, 다시 끝났을 때 새 결과를 읽는다(REQ7, rule-68).
 * 비운 뒤에 늦게 온 답은 표지가 달라 버린다.
 */
export function useSubtaskResult(
  card: TaskCard,
  line: SubtaskLine,
  actions: TaskCardActions,
  defaultOpen: boolean,
) {
  const [chosen, setChosen] = useState<boolean | null>(null);
  const [result, setResult] = useState<ResultRead | null>(null);
  const [seenState, setSeenState] = useState(line.state);
  if (seenState !== line.state) {
    setSeenState(line.state);
    setChosen(null);
    if (line.state !== "SUCCEEDED") setResult(null);
  }
  const expanded = chosen ?? defaultOpen;
  const reads = (line.report ?? null) === null && line.state === "SUCCEEDED";

  async function toggle() {
    const next = !expanded;
    setChosen(next);
    if (!next || !reads || (result !== null && result.view.kind !== "failed"))
      return;
    const token = Symbol("subtask-result");
    setResult({ token, view: { kind: "loading" } });
    const read = await actions.subtaskResult?.(card, line.subtaskId);
    const view: ResultView = read
      ? { kind: "read", text: read.text?.trim() || null }
      : { kind: "failed" };
    setResult((current) =>
      current?.token === token ? { token, view } : current,
    );
  }

  return { expanded, result: result?.view ?? null, toggle };
}

/** 펼친 줄의 결과 글이다. 맡은 에이전트가 쓴 글이라 신뢰하지 않는 Markdown 으로 그린다(rule-57) */
export function SubtaskResultBody({ view }: { view: ResultView }) {
  return (
    <div data-testid="work-subtask-result" className="mt-1 pl-7">
      {view.kind === "loading" ? (
        <p className="text-muted-foreground">결과를 불러오고 있어요</p>
      ) : view.kind === "failed" ? (
        <p role="alert" className="text-destructive">
          결과를 불러오지 못했어요
        </p>
      ) : view.text === null ? (
        <p className="text-muted-foreground">결과 글이 없어요</p>
      ) : (
        <Markdown density="compact">{view.text}</Markdown>
      )}
    </div>
  );
}
