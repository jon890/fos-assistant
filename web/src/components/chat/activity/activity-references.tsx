import { cn } from "cn";
import { LINK_CLASS } from "../../../../packages/shared/src/lib/link-class.ts";
import type { SourceReadSummary } from "@/components/chat/message-types";

/** 결과에서 확인한 주소와 요청 주소를 한 목록으로 합친다. 같은 주소는 한 번만 둔다. */
function sourceUrls(sourceReads: SourceReadSummary | null | undefined) {
  if (!sourceReads) return [];
  return [
    ...new Set([...sourceReads.urls, ...(sourceReads.requestedUrls ?? [])]),
  ];
}

/**
 * 끝난 답의 작업 과정 맨 끝에 그 답이 연 원문을 작게 둔다. 없으면 아무것도 그리지 않는다.
 *
 * <p>사용자가 확인할 내용이 아니라 작업 과정의 일부라 접힌 줄에는 개수를 더하지 않는다.
 * 읽은 기억은 여기 따로 나열하지 않고 「기억을 떠올렸어요」 줄 아래에 둔다(사용자 결정 2026-12-01).
 */
export function ActivityReferences({
  sourceReads,
}: {
  sourceReads?: SourceReadSummary | null;
}) {
  const urls = sourceUrls(sourceReads);
  if (urls.length === 0) return null;
  return (
    <div className="mt-2 flex min-w-0 flex-col gap-2 border-t border-border pt-2 text-xs text-muted-foreground">
      <section data-testid="activity-source-reads">
        <h4 className="font-medium text-foreground-soft">연 원문</h4>
        <ul className="list-disc pl-5">
          {urls.map((url) => (
            <li key={url} className="break-all">
              <a
                href={url}
                target="_blank"
                rel="noreferrer noopener"
                className={cn(LINK_CLASS, "flex min-h-11 items-center")}
              >
                {url}
              </a>
            </li>
          ))}
        </ul>
      </section>
    </div>
  );
}
