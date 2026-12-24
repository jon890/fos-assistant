import Link from "next/link";
import { Badge } from "@/components/ui/badge";
import { formatRelative } from "@/lib/format";
import {
  provenanceHref,
  provenanceKinds,
  provenanceLabel,
  type ProvenanceMark,
} from "@/lib/memory-provenance";

/** 줄의 짧은 표시에 넣는 출처 종류다. 줄을 누르는 단추 안이라 링크를 두지 않는다. */
export function ProvenanceBadges({
  marks,
}: {
  marks: readonly ProvenanceMark[] | null | undefined;
}) {
  return provenanceKinds(marks).map((kind) => (
    <Badge key={kind} variant="outline" data-testid="memory-provenance-kind">
      {provenanceLabel(kind)}
    </Badge>
  ));
}

/** 펼친 줄에 보이는 출처 표시 목록이다. 요청자가 열 수 있는 대화에만 링크를 단다. */
export function ProvenanceList({
  marks,
  readAt,
}: {
  marks: readonly ProvenanceMark[] | null | undefined;
  readAt: string;
}) {
  const known = (marks ?? []).filter(
    (mark) => provenanceKinds([mark]).length > 0,
  );
  if (known.length === 0) return null;
  return (
    <section className="mt-3" aria-label="어디서 알았는지">
      <h4 className="text-xs font-semibold text-muted-foreground">
        어디서 알았는지
      </h4>
      <ul className="mt-1 text-xs">
        {known.map((mark, index) => {
          const href = provenanceHref(mark);
          return (
            <li
              key={`${mark.kind}-${mark.at}-${index}`}
              data-testid="memory-provenance"
              className="flex flex-wrap items-center gap-x-2 gap-y-1 break-words"
            >
              <span>{provenanceLabel(mark.kind)}</span>
              <span className="text-muted-foreground">
                <span aria-hidden>· </span>
                {formatRelative(mark.at, new Date(readAt))}
              </span>
              {href ? (
                <Link
                  href={href}
                  prefetch={false}
                  className="inline-flex min-h-11 items-center text-primary underline"
                >
                  {mark.conversationId ? "대화 보기" : "실행 기록 보기"}
                </Link>
              ) : null}
            </li>
          );
        })}
      </ul>
    </section>
  );
}
