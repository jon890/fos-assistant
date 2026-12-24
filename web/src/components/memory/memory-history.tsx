"use client";

import { useState } from "react";
import { Button } from "@/components/ui/button";
import { formatFullTime } from "@/lib/format";
import { readRevisions, type MemoryRevision } from "@/lib/memory-list-api";

/** 버전의 바뀐 까닭을 화면 말로 바꾼다. 서버의 까닭 값은 내부 값이라 그대로 보이지 않는다(web/docs/code-architecture.md 의 「화면 문구와 제품 용어」). */
function reasonLabel(reason: string | undefined): string {
  if (reason === "UPDATED") return "고치기 전";
  if (reason === "DELETED" || reason === "FORGOTTEN") return "지우기 전";
  if (reason?.startsWith("merged:")) return "합치기 전";
  return "바뀌기 전";
}

/**
 * 펼친 줄의 이력이다. 누를 때만 버전을 읽고, 접으면 받은 값을 버린다.
 *
 * <p>지운 버전은 서버가 값을 주지 않으므로 「지움」 과 지운 날짜만 보인다.
 */
export function MemoryHistory({ memoryId }: { memoryId: number }) {
  const [revisions, setRevisions] = useState<readonly MemoryRevision[] | null>(
    null,
  );
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState<string>();

  async function toggle() {
    if (revisions !== null) {
      setRevisions(null);
      return;
    }
    setLoading(true);
    setError(undefined);
    const result = await readRevisions(memoryId);
    setLoading(false);
    if (result.ok) setRevisions(result.data);
    else setError(result.message);
  }

  return (
    <section className="mt-3" aria-label="이력">
      <Button
        size="sm"
        variant="ghost"
        loading={loading}
        loadingText="읽는 중"
        aria-expanded={revisions !== null}
        onClick={() => void toggle()}
      >
        {revisions === null ? "이력 보기" : "이력 접기"}
      </Button>
      {error ? (
        <p role="alert" className="mt-1 text-sm text-destructive">
          {error}
        </p>
      ) : null}
      {revisions !== null ? (
        revisions.length > 0 ? (
          <ol className="mt-2 space-y-2 text-sm" aria-label="이력 목록">
            {[...revisions].reverse().map((revision) => (
              <li
                key={revision.revision}
                data-testid="memory-revision"
                className="rounded-md border border-border px-3 py-2"
              >
                {revision.erased ? (
                  <p className="text-muted-foreground">
                    지움
                    {revision.erasedAt ? (
                      <>
                        <span aria-hidden> · </span>
                        {formatFullTime(revision.erasedAt)}
                      </>
                    ) : null}
                  </p>
                ) : (
                  <>
                    <p className="text-xs text-muted-foreground">
                      {reasonLabel(revision.reason)}
                      {revision.changedAt ? (
                        <>
                          <span aria-hidden> · </span>
                          {formatFullTime(revision.changedAt)}
                        </>
                      ) : null}
                    </p>
                    <p className="mt-1 break-words font-semibold">
                      {revision.title}
                    </p>
                    {revision.summary ? (
                      <p className="mt-1 break-words text-muted-foreground">
                        {revision.summary}
                      </p>
                    ) : null}
                    <p className="mt-1 whitespace-pre-wrap break-words">
                      {revision.content}
                    </p>
                  </>
                )}
              </li>
            ))}
          </ol>
        ) : (
          <p className="mt-1 text-sm text-muted-foreground">
            아직 바뀐 적이 없어요.
          </p>
        )
      ) : null}
    </section>
  );
}
