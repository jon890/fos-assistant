"use client";

import Link from "next/link";
import { useState } from "react";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { SERVICE_TIME_ZONE } from "@/lib/service-time";
import {
  readWorkLogRaw,
  WORK_LOG_KINDS,
  type WorkLogEntry,
  type WorkLogRaw,
} from "@/lib/work-log-api";

const recordTime = new Intl.DateTimeFormat("ko-KR", {
  timeZone: SERVICE_TIME_ZONE,
  dateStyle: "medium",
  timeStyle: "medium",
});
const results = { DONE: "완료", FAILED: "실패", UNKNOWN: "결과 모름" };
const linkClass =
  "touch-area rounded-sm text-primary underline-offset-4 hover:underline";

export function WorkLogRow({ entry }: { entry: WorkLogEntry }) {
  return (
    <article className="min-w-0 space-y-2 p-4">
      <div className="flex flex-wrap items-center gap-x-3 gap-y-1 text-sm">
        <Badge variant="secondary">{WORK_LOG_KINDS[entry.kind]}</Badge>
        <span>{entry.result ? results[entry.result] : "확인 중"}</span>
        <time
          className="text-muted-foreground sm:ml-auto"
          dateTime={entry.occurredAt}
        >
          {recordTime.format(new Date(entry.occurredAt))}
        </time>
      </div>
      <h2 className="break-words font-medium">{entry.summary}</h2>
      <div className="flex flex-wrap gap-x-3 gap-y-1 text-sm break-all text-muted-foreground">
        {entry.agentName && <span>{entry.agentName}</span>}
        <span>{entry.target}</span>
      </div>
      <div className="flex flex-wrap items-center gap-x-4 gap-y-1 text-sm">
        {entry.deletedConversation && (
          <span className="text-muted-foreground">지운 대화</span>
        )}
        {entry.conversationPublicId && (
          <Link
            className={linkClass}
            href={`/chat/${entry.conversationPublicId}`}
          >
            대화 보기
          </Link>
        )}
        {entry.executionId !== null && (
          <Link className={linkClass} href={`/executions/${entry.executionId}`}>
            실행 기록 보기
          </Link>
        )}
        {entry.rawErased && (
          <span className="text-muted-foreground">원문 삭제됨</span>
        )}
        {entry.hasRaw && <RawDetails publicId={entry.publicId} />}
      </div>
    </article>
  );
}

function RawDetails({ publicId }: { publicId: string }) {
  const [raw, setRaw] = useState<WorkLogRaw | null>(null);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState(false);
  const panelId = `work-log-raw-${publicId}`;

  async function toggleRaw() {
    if (raw) {
      setRaw(null);
      return;
    }
    setLoading(true);
    setError(false);
    try {
      setRaw(await readWorkLogRaw(publicId));
    } catch {
      setError(true);
    } finally {
      setLoading(false);
    }
  }

  return (
    <div className="w-full min-w-0">
      <Button
        variant="outline"
        size="sm"
        type="button"
        aria-expanded={raw !== null}
        aria-controls={panelId}
        disabled={loading}
        onClick={() => void toggleRaw()}
      >
        {loading ? "원문 읽는 중" : raw ? "원문 접기" : "원문 보기"}
      </Button>
      <div id={panelId}>
        {error && (
          <p role="alert" className="mt-2">
            원문을 읽지 못했어요.
          </p>
        )}
        {raw && (
          <div className="mt-2 space-y-2 rounded-md bg-muted p-3">
            {"head" in raw && (
              <dl className="space-y-1 break-all text-muted-foreground">
                <div className="flex flex-wrap gap-x-2">
                  <dt>전체 크기</dt>
                  <dd>{raw.bytes.toLocaleString("ko-KR")}바이트</dd>
                </div>
                <div className="flex flex-wrap gap-x-2">
                  <dt>SHA-256</dt>
                  <dd>{raw.sha256}</dd>
                </div>
              </dl>
            )}
            <pre className="text-xs break-all whitespace-pre-wrap">
              {"head" in raw ? raw.head : raw.text}
            </pre>
          </div>
        )}
      </div>
    </div>
  );
}
