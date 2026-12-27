"use client";

import { createContext, useContext, useMemo, useState } from "react";
import type { Dispatch, ReactNode, SetStateAction } from "react";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import {
  undoDraft,
  withUndoDraft,
  writeHint,
  writeItemName,
  writeResultText,
  type RunWrite,
  type RunWrites,
} from "@/lib/run-writes";
import { focusComposerEnd } from "./composer-focus";

/** 처음에 보이는 대상 수다. 나머지는 눌러 펼친다 */
const SHOWN_ITEMS = 5;

const RESULT_VARIANTS = {
  DONE: "success",
  FAILED: "destructive",
  UNKNOWN: "warning",
} as const satisfies Record<RunWrite["result"], string>;

type Actions = {
  /** 되돌릴 글을 입력창에 채운다. 보내지 않는다. 메시지를 보낼 수 없는 대화면 없다 */
  onUndo?(draft: string): void;
  onRetry?(runId: string): void;
};

const RunWriteActions = createContext<Actions>({});

/** 메시지 목록의 속성을 늘리지 않으려고 답 줄의 한 일 목록이 쓸 동작을 context 로 넘긴다 */
export function RunWritesProvider({
  setDraft,
  retry,
  children,
}: {
  /** 이어 쓸 수 없는 대화면 null 이다 */
  setDraft: Dispatch<SetStateAction<string>> | null;
  retry(runId: string): void;
  children: ReactNode;
}) {
  const actions = useMemo<Actions>(
    () => ({
      onRetry: retry,
      onUndo:
        setDraft === null
          ? undefined
          : (draft) => {
              setDraft((current) => withUndoDraft(current, draft));
              focusComposerEnd();
            },
    }),
    [setDraft, retry],
  );
  return <RunWriteActions value={actions}>{children}</RunWriteActions>;
}

/** 예약 작업이 바깥 서비스에 한 일 목록이다. 답이 빠뜨린 일도 서버 기록대로 보인다(scheduled-write-permission 스펙 REQ5, REQ6). */
export function RunWritesList({
  runId,
  writes,
}: {
  runId: string;
  writes: RunWrites;
}) {
  const { onRetry } = useContext(RunWriteActions);
  if (writes === "failed")
    return (
      <div
        data-testid="run-writes-failed"
        className="mt-2 flex flex-wrap items-center gap-2 text-sm text-muted-foreground"
      >
        <span>예약 작업이 한 일을 불러오지 못했어요.</span>
        <Button
          type="button"
          variant="outline"
          size="sm"
          onClick={() => onRetry?.(runId)}
        >
          다시 불러오기
        </Button>
      </div>
    );
  return (
    <section
      data-testid="run-writes"
      aria-label="예약 작업이 한 일"
      className="flow-card mt-2 rounded-md border border-border bg-card px-4 py-3 text-sm"
    >
      <h3 className="font-medium">예약 작업이 한 일</h3>
      <ul className="mt-2 flex flex-col gap-3">
        {writes.map((write, index) => (
          // 서버가 부른 순으로 주고 번호는 주지 않는다. 읽은 목록은 바뀌지 않아 자리로 가른다.
          <RunWriteRow key={index} write={write} />
        ))}
      </ul>
    </section>
  );
}

function RunWriteRow({ write }: { write: RunWrite }) {
  const { onUndo } = useContext(RunWriteActions);
  const [expanded, setExpanded] = useState(false);
  const draft = undoDraft(write);
  const hint = writeHint(write);
  const items = expanded ? write.items : write.items.slice(0, SHOWN_ITEMS);
  const hidden = write.items.length - items.length;
  return (
    <li data-testid="run-write" className="min-w-0">
      <div className="flex flex-wrap items-center gap-2">
        <span className="min-w-0 break-words">
          {write.service} · {write.title}
        </span>
        <Badge variant={RESULT_VARIANTS[write.result]}>
          {writeResultText(write.result)}
        </Badge>
        {draft !== null && onUndo ? (
          <Button
            type="button"
            variant="outline"
            size="sm"
            className="ml-auto"
            aria-label={`${write.title} 되돌리기`}
            onClick={() => onUndo(draft)}
          >
            되돌리기
          </Button>
        ) : null}
      </div>
      {items.length > 0 ? (
        <ul className="mt-1 list-disc pl-5 text-foreground-soft">
          {items.map((item, index) => (
            <li key={index} className="wrap-anywhere">
              {writeItemName(item)}
            </li>
          ))}
        </ul>
      ) : null}
      {hidden > 0 ? (
        <Button
          type="button"
          variant="ghost"
          size="sm"
          onClick={() => setExpanded(true)}
        >
          {hidden}개 더 보기
        </Button>
      ) : null}
      {hint !== null ? (
        <p className="mt-1 text-muted-foreground">{hint}</p>
      ) : null}
    </li>
  );
}
