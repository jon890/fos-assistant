import Link from "next/link";
import { topicHref, type TopicTarget } from "@/lib/topic-links";

/**
 * 지식 문서가 아닌 본문이다. 평문으로 두고, 목록에서 찾은 key 에만 그 줄로 가는 내부 주소를 붙인다.
 * 지식 문서 본문은 `KnowledgeMarkdown` 가 마크다운으로 그린다.
 * 이름을 바꿔도 key 는 그대로라 연결이 유지된다(docs/features/memory/memory-capture-rules/design.md 의 「key」).
 */
export function MemoryText({
  content,
  topics,
}: {
  content: string;
  topics: ReadonlyMap<string, TopicTarget>;
}) {
  return (
    <p className="whitespace-pre-wrap break-words text-sm">
      {content
        .split(/\[\[([a-z0-9][a-z0-9-]{0,127})\]\]/g)
        .map((part, index) => {
          if (index % 2 === 0) return part;
          const target = topics.get(part);
          return target ? (
            <Link
              key={index}
              href={topicHref(target)}
              prefetch={false}
              className="text-primary underline"
            >
              {target.title}
            </Link>
          ) : (
            <span key={index} className="text-muted-foreground">
              {part} (없는 문서)
            </span>
          );
        })}
    </p>
  );
}
