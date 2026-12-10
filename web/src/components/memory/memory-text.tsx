import Link from "next/link";

/** 본문의 `[[key]]` 를 찾아 가리키는 주제 문서다. 같은 주인의 주제 문서만 담는다. */
export type TopicLink = { id: number; title: string };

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
  topics: ReadonlyMap<string, TopicLink>;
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
              href={`/memory?memory=${target.id}`}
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
