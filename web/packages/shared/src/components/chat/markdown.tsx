"use client";

import { memo, useMemo } from "react";
import ReactMarkdown, { type Components, type Options } from "react-markdown";
import { cn } from "cn";
import { normalizeMarkdown } from "./normalize-markdown.ts";
import { MARKDOWN_SYNTAX_PLUGINS } from "../../lib/markdown-syntax.ts";
import {
  DENSITY,
  markdownComponents,
  MESSAGE_ROOT,
  messageComponents,
  type MarkdownDensity,
} from "./markdown-components";
import {
  plainMessageSource,
  rehypePlainMessage,
  remarkPlainMessage,
} from "./plain-message.ts";
import {
  rehypeAnswerBubbles,
  rehypeSoftBreaks,
  rehypeSourceSection,
  remarkOpenFence,
} from "./markdown-plugins";
import { rehypeRevealFade, type TailFade } from "./reveal-fade";

export type { MarkdownDensity };

type PluggableList = NonNullable<Options["rehypePlugins"]>;

/**
 * 비서 답의 글 문단을 담는 흰 말풍선이다. 짧으면 왼쪽에 붙은 좁은 말풍선이고 길면 대화 폭까지 넓어진다.
 * 안의 첫 요소와 끝 요소의 바깥 여백은 말풍선 안쪽 여백이 대신한다.
 */
const ANSWER_BUBBLE_CLASS =
  "my-3 w-fit max-w-full rounded-xl rounded-tl-sm border border-border bg-card px-4 py-2.5 first:mt-0 last:mb-0 [&>*:first-child]:mt-0 [&>*:last-child]:mb-0";

/**
 * 마크다운 글을 그린다. 글이 같고 `fades` 가 없으면 부모가 다시 그려도 다시 읽지 않는다.
 * `fades` 는 막 보이기 시작한 글 끝의 구간이다. 흐르는 답이 새 낱말을 흐릿하게 그릴 때만 준다.
 * 줄바꿈 한 번은 줄바꿈으로 보이고, 글이 「출처」 인 제목부터 다음 제목 앞까지는 출처 절로 나눠 보인다.
 * `streaming` 이면 닫는 줄이 아직 오지 않은 mermaid 블록을 그리지 않고 코드로 둔다.
 * `bubbles` 면 글 문단을 흰 말풍선으로 묶고 표, 코드, 그림은 말풍선 밖에 둔다. 대화의 비서 답만 켠다.
 * `message` 면 사람이 보낸 글이다. 보통 글의 뜻이 바뀌지 않게 읽고 주색 말풍선 위의 색으로 그린다. 내 말풍선만 켠다.
 */
export const Markdown = memo(function Markdown({
  children,
  fades,
  density = "comfortable",
  streaming = false,
  bubbles = false,
  message = false,
  components: componentOverrides,
  extraRemarkPlugins,
}: {
  children: string;
  fades?: TailFade[];
  density?: MarkdownDensity;
  streaming?: boolean;
  bubbles?: boolean;
  message?: boolean;
  /**
   * 대화 답의 부품 일부를 바꾼다.
   * 지식 문서가 화면 안 `[[key]]` 링크만 새 창으로 열지 않을 때 쓴다.
   */
  components?: Partial<Components>;
  /**
   * 글을 읽은 뒤에 더 돌릴 플러그인이다.
   * 지식 문서가 코드가 아닌 글의 `[[key]]` 만 주제 링크로 바꿀 때 쓴다.
   * 대화 답은 넘기지 않는다.
   */
  extraRemarkPlugins?: PluggableList;
}) {
  const source = message
    ? plainMessageSource(children)
    : normalizeMarkdown(children);
  const base = useMemo(
    () => ({
      ...markdownComponents(density),
      ...(message ? messageComponents() : {}),
    }),
    [density, message],
  );
  const components = useMemo(
    () => (componentOverrides ? { ...base, ...componentOverrides } : base),
    [base, componentOverrides],
  );
  // 출처 절은 흐림이 제목 글을 span 으로 쪼개기 전에 찾고, 줄바꿈은 흐림이 위치로 구간을 찾은 뒤에 바꾼다.
  // 말풍선은 위치로 구간을 찾는 흐림이 끝난 뒤 맨 끝에 묶는다.
  const rehypePlugins: PluggableList = message ? [] : [rehypeSourceSection];
  if (fades && fades.length > 0)
    rehypePlugins.push([
      rehypeRevealFade,
      { fades, sourceLength: source.length },
    ]);
  rehypePlugins.push(message ? rehypePlainMessage : rehypeSoftBreaks);
  if (bubbles)
    rehypePlugins.push([
      rehypeAnswerBubbles,
      { className: ANSWER_BUBBLE_CLASS },
    ]);
  return (
    <div
      className={cn(
        "min-w-0 break-words",
        DENSITY[density].root,
        message && MESSAGE_ROOT,
      )}
    >
      <ReactMarkdown
        remarkPlugins={[
          ...MARKDOWN_SYNTAX_PLUGINS,
          [remarkOpenFence, { streaming }],
          ...(message ? [remarkPlainMessage] : []),
          ...(extraRemarkPlugins ?? []),
        ]}
        rehypePlugins={rehypePlugins}
        components={components}
      >
        {source}
      </ReactMarkdown>
    </div>
  );
});
