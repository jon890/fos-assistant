"use client";

import Link from "next/link";
import { useCallback, useEffect, useState } from "react";
import { Markdown } from "@fos/shared/components/chat/markdown.tsx";
import { EmptyState } from "@fos/shared/components/ui/empty-state.tsx";
import { PageFrame } from "@fos/shared/components/ui/page-frame.tsx";
import {
  ListSkeleton,
  LoadFailure,
} from "@fos/shared/components/ui/page-state.tsx";
import { formatWhen } from "@fos/shared/lib/format.ts";
import {
  fetchEvalConversation,
  type EvalMessage,
} from "../../lib/quality-api.ts";

const ROLE: Record<string, string> = {
  USER: "보낸 글",
  ASSISTANT: "답",
  SYSTEM: "알림 줄",
};

type State =
  | { kind: "loading" }
  | { kind: "failed" }
  | { kind: "missing" }
  | { kind: "loaded"; messages: EvalMessage[] };

/**
 * 남겨 둔 평가 대화를 읽기 전용으로 보인다. 실패 문항의 까닭을 보고, 사람 비교 문항의 답을 ChatGPT 의 답과 나란히 본다.
 *
 * <p>통과해 지웠거나 보관 기간(30일)이 지난 대화, 평가 사용자의 것이 아닌 대화는 404 라 「없어요」 로 보인다.
 */
export function QualityEvalConversation({ publicId }: { publicId: string }) {
  const [state, setState] = useState<State>({ kind: "loading" });
  const [attempt, setAttempt] = useState(0);

  useEffect(() => {
    let cancelled = false;
    void fetchEvalConversation(publicId)
      .then(async (response) => {
        if (cancelled) return;
        if (response.status === 404) setState({ kind: "missing" });
        else if (!response.ok) setState({ kind: "failed" });
        else
          setState({
            kind: "loaded",
            messages: (await response.json()) as EvalMessage[],
          });
      })
      .catch(() => {
        if (!cancelled) setState({ kind: "failed" });
      });
    return () => {
      cancelled = true;
    };
  }, [publicId, attempt]);

  const retry = useCallback(() => {
    setState({ kind: "loading" });
    setAttempt((value) => value + 1);
  }, []);

  return (
    <PageFrame
      title="평가 대화"
      description="평가 사용자가 문항을 보내고 받은 답이에요. 읽기만 할 수 있어요."
      back={{ href: "/admin/quality/runs", label: "실행 기록" }}
    >
      {state.kind === "loading" ? (
        <ListSkeleton />
      ) : state.kind === "failed" ? (
        <LoadFailure message="대화를 불러오지 못했어요" onRetry={retry} />
      ) : state.kind === "missing" ? (
        <EmptyState
          title="대화가 없어요"
          description="통과해 지웠거나 보관 기간 30일이 지난 대화예요."
        />
      ) : (
        <ol className="space-y-3">
          {state.messages.map((message, index) => (
            <li
              key={`${message.createdAt}-${index}`}
              data-testid="quality-eval-message"
              className="rounded-md border border-border bg-card p-3 text-sm"
            >
              <div className="mb-2 flex flex-wrap items-baseline gap-x-3 text-muted-foreground">
                <span className="font-medium text-foreground">
                  {ROLE[message.role] ?? message.role}
                </span>
                <span className="tabular-nums">
                  {formatWhen(message.createdAt)}
                </span>
                {message.executionId !== null ? (
                  <Link
                    href={`/admin/quality/executions/${message.executionId}`}
                    prefetch={false}
                    className="underline underline-offset-4"
                  >
                    {`실행 #${message.executionId}`}
                  </Link>
                ) : null}
              </div>
              {message.role === "ASSISTANT" ? (
                <Markdown>{message.content ?? ""}</Markdown>
              ) : (
                <p className="whitespace-pre-wrap">{message.content ?? ""}</p>
              )}
            </li>
          ))}
        </ol>
      )}
    </PageFrame>
  );
}
