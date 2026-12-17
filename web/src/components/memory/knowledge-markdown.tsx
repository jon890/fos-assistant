"use client";

import Link from "next/link";
import type { Components } from "react-markdown";
import { Markdown } from "@fos/shared/components/chat/markdown.tsx";
import { remarkTopicLinks, type TopicTarget } from "@/lib/topic-links";

/** 지식 문서의 `[[key]]` 만 이 화면 안에서 연다. 그 밖 주소는 대화 답과 같이 새 창이다. */
const TOPIC_HREF = /^\/memory\?memory=\d+(?:&merged=1)?$/;

const components: Partial<Components> = {
  a: ({ href, children }) => {
    if (typeof href === "string" && TOPIC_HREF.test(href)) {
      return (
        <Link
          href={href}
          prefetch={false}
          className="underline underline-offset-2"
        >
          {children}
        </Link>
      );
    }
    return (
      <a
        href={href}
        target="_blank"
        rel="noopener noreferrer"
        className="underline underline-offset-2"
      >
        {children}
      </a>
    );
  },
};

/**
 * 지식 문서와 작업 지식의 본문이다. 대화 답과 같은 마크다운으로 그리되 제목과 간격은 더 작다.
 * 원문 HTML 은 그리지 않는다. 줄바꿈 한 번은 줄바꿈으로 보인다.
 */
export function KnowledgeMarkdown({
  content,
  topics,
}: {
  content: string;
  /** 지식 문서의 `[[key]]` 를 풀 때 준다. 작업 지식 본문에는 주지 않는다. */
  topics?: ReadonlyMap<string, TopicTarget>;
}) {
  return (
    <div data-testid="knowledge-body">
      <Markdown
        density="compact"
        components={components}
        extraRemarkPlugins={topics ? [[remarkTopicLinks, topics]] : undefined}
      >
        {content}
      </Markdown>
    </div>
  );
}
