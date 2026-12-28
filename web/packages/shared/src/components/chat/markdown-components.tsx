"use client";

import type { Components } from "react-markdown";
import { cn } from "cn";
import { MermaidBlock } from "../ui/mermaid-block.tsx";
import { LINK_CLASS } from "../../lib/link-class";
import { CodeBlock } from "./code-block";
import { SOURCE_SECTION_CLASS } from "./markdown-plugins";

/**
 * 글자와 간격의 묶음이다. `comfortable` 은 대화 답과 스킬 미리보기, `compact` 는 작업 과정 블록이 쓴다.
 * 제목, 표, 인용, 구분선, 링크, 출처 절의 모양은 두 묶음이 같고 크기와 간격만 다르다(spec.md 의 REQ18, DECISION29).
 */
export const DENSITY = {
  comfortable: {
    root: "text-answer",
    p: "my-3",
    h1: "mt-6 mb-2 text-xl",
    h2: "mt-6 mb-2 text-lg",
    h3: "mt-5 mb-1.5 text-base",
    h4: "mt-4 mb-1 text-answer",
    list: "my-2.5 space-y-1.5 pl-6",
    table: "my-3.5",
    blockquote: "my-3",
    hr: "my-5",
    sources: "mt-6 pt-3",
  },
  compact: {
    root: "text-sm leading-6",
    p: "my-2",
    h1: "mt-3 mb-1 text-base",
    h2: "mt-3 mb-1 text-base",
    h3: "mt-2 mb-1 text-sm",
    h4: "mt-2 mb-1 text-sm",
    list: "my-2 space-y-1 pl-5",
    table: "my-3",
    blockquote: "my-2",
    hr: "my-3",
    sources: "mt-3 pt-2",
  },
} as const;

export type MarkdownDensity = keyof typeof DENSITY;

/**
 * 부품 묶음을 만든다. 묶음이 바뀌면 react-markdown 이 그 아래를 다시 붙이므로 `density` 가 같으면 같은 묶음을 쓴다.
 * 흐르는지는 `remarkOpenFence` 가 `data-open` 으로 알린다. 묶음에 넣으면 답이 끝날 때 그림이 다시 붙어 한 번 튄다.
 * 흐르는 답은 글자마다 다시 그려져, 묶음이 바뀌면 mermaid 그림이 매번 처음부터 다시 그려진다.
 */
export function markdownComponents(density: MarkdownDensity): Components {
  const size = DENSITY[density];
  const heading = "font-semibold leading-snug text-primary first:mt-0";
  return {
    a: ({ children: label, ...props }) => (
      <a
        {...props}
        target="_blank"
        rel="noopener noreferrer"
        className={LINK_CLASS}
      >
        {label}
      </a>
    ),
    h1: ({ children: text, ...props }) => (
      <h1 {...props} className={cn(heading, size.h1)}>
        {text}
      </h1>
    ),
    h2: ({ children: text, ...props }) => (
      <h2 {...props} className={cn(heading, size.h2)}>
        {text}
      </h2>
    ),
    h3: ({ children: text, ...props }) => (
      <h3 {...props} className={cn(heading, size.h3)}>
        {text}
      </h3>
    ),
    h4: ({ children: text, ...props }) => (
      <h4 {...props} className={cn(heading, size.h4)}>
        {text}
      </h4>
    ),
    h5: ({ children: text, ...props }) => (
      <h5 {...props} className={cn(heading, size.h4)}>
        {text}
      </h5>
    ),
    h6: ({ children: text, ...props }) => (
      <h6 {...props} className={cn(heading, size.h4)}>
        {text}
      </h6>
    ),
    strong: ({ children: text, ...props }) => (
      // 링크 안의 굵은 글은 링크 색을 그대로 쓴다.
      <strong
        {...props}
        className="font-semibold text-primary in-[a]:text-inherit"
      >
        {text}
      </strong>
    ),
    blockquote: ({ children: quote, ...props }) => (
      <blockquote
        {...props}
        className={cn(
          "border-l-2 border-border pl-3 text-muted-foreground",
          size.blockquote,
        )}
      >
        {quote}
      </blockquote>
    ),
    hr: ({ ...props }) => (
      <hr {...props} className={cn("border-border", size.hr)} />
    ),
    section: ({ children: part, className, ...props }) => (
      <section
        {...props}
        className={cn(
          className,
          className?.includes(SOURCE_SECTION_CLASS) &&
            "border-t border-border text-sm leading-6 text-muted-foreground [&_h1]:mt-0 [&_h1]:text-sm [&_h2]:mt-0 [&_h2]:text-sm [&_h3]:mt-0 [&_h3]:text-sm [&_h4]:mt-0 [&_h4]:text-sm",
          className?.includes(SOURCE_SECTION_CLASS) && size.sources,
        )}
      >
        {part}
      </section>
    ),
    table: ({ children: tableChildren, ...props }) => (
      <div
        className={cn(
          "max-w-full overflow-x-auto rounded-lg border border-border bg-card",
          size.table,
        )}
      >
        {/* 표는 감싸개 폭 안에서 칸 글을 줄바꿈한다. 칸마다 최소 폭이 있어 짧은 숫자 열이 한 글자씩 꺾이지 않고,
            최소 폭의 합이나 칸의 가장 긴 낱말이 감싸개보다 넓을 때만 가로로 넘긴다. */}
        <table
          {...props}
          className="min-w-full border-collapse text-left text-sm [&_td]:min-w-16 [&_th]:min-w-16 [&_tr:last-child>td]:border-b-0"
        >
          {tableChildren}
        </table>
      </div>
    ),
    th: ({ children: cell, ...props }) => (
      <th
        {...props}
        className="border-b border-border bg-muted px-3 py-2 font-semibold"
      >
        {cell}
      </th>
    ),
    td: ({ children: cell, ...props }) => (
      <td {...props} className="border-b border-border px-3 py-2">
        {cell}
      </td>
    ),
    ul: ({ children: items, ...props }) => (
      <ul {...props} className={cn("list-disc marker:text-primary", size.list)}>
        {items}
      </ul>
    ),
    ol: ({ children: items, ...props }) => (
      <ol
        {...props}
        className={cn("list-decimal marker:text-primary", size.list)}
      >
        {items}
      </ol>
    ),
    p: ({ children: paragraph, ...props }) => (
      <p {...props} className={cn("first:mt-0 last:mb-0", size.p)}>
        {paragraph}
      </p>
    ),
    pre: ({ children: code }) => code,
    code: ({ className, children: code, ...props }) => {
      const language = /language-([^ ]+)/.exec(className ?? "")?.[1];
      const text = String(code).replace(/\n$/, "");
      const open = "data-open" in props;
      // 흐르는 중에 닫는 줄이 오지 않은 블록은 매 글자 그리기에 실패하므로 코드로 둔다.
      if (language === "mermaid" && !open) {
        return <MermaidBlock source={text} />;
      }
      if (language || String(code).endsWith("\n")) {
        return <CodeBlock code={text} language={language ?? "text"} />;
      }
      return (
        <code
          {...props}
          className="rounded-sm bg-muted px-1 py-0.5 font-mono text-[0.9em]"
        >
          {code}
        </code>
      );
    },
  };
}

/** 사람이 보낸 글의 바깥이다. 줄바꿈과 겹친 빈칸, 들여쓴 줄을 쓴 대로 보인다. */
export const MESSAGE_ROOT = "whitespace-pre-wrap";

/** 제목은 말풍선 안에서 커지지 않게 굵은 본문 크기로 둔다. */
function messageHeading(Tag: "h1" | "h2" | "h3" | "h4" | "h5" | "h6") {
  return function MessageHeading({ children }: { children?: React.ReactNode }) {
    return (
      <Tag className="my-2 font-semibold first:mt-0 last:mb-0">{children}</Tag>
    );
  };
}

/**
 * 사람이 보낸 글에서 바꾸는 부품이다. 주색 말풍선 위에서는 링크색과 주색 글자, 테두리색이 읽히지 않아 말풍선의 글자색을 그대로 쓴다.
 * 코드와 표는 제 바탕을 가지므로 그 바탕의 글자색을 정한다. mermaid 도 그리지 않고 쓴 코드로 보인다.
 */
export function messageComponents(): Components {
  const { table: Table } = markdownComponents("compact");
  return {
    h1: messageHeading("h1"),
    h2: messageHeading("h2"),
    h3: messageHeading("h3"),
    h4: messageHeading("h4"),
    h5: messageHeading("h5"),
    h6: messageHeading("h6"),
    a: ({ children: label, href }) => (
      <a
        href={href}
        target="_blank"
        rel="noopener noreferrer"
        className="font-medium underline underline-offset-2 focus-visible:outline-current"
      >
        {label}
      </a>
    ),
    strong: ({ children: text }) => (
      <strong className="font-semibold">{text}</strong>
    ),
    blockquote: ({ children: quote }) => (
      <blockquote className="my-2 border-l-2 border-primary-foreground pl-3 first:mt-0 last:mb-0">
        {quote}
      </blockquote>
    ),
    hr: () => <hr className="my-3 border-primary-foreground" />,
    ul: ({ children: items }) => (
      <ul className="my-2 list-disc space-y-1 pl-6 first:mt-0 last:mb-0">
        {items}
      </ul>
    ),
    ol: ({ children: items, start }) => (
      <ol start={start} className="my-2 space-y-1 first:mt-0 last:mb-0">
        {items}
      </ol>
    ),
    li: ({ children: item, ...props }) => {
      const marker = (props as { "data-marker"?: string })["data-marker"];
      if (!marker) return <li>{item}</li>;
      // 쓴 번호와 괄호를 글자로 둔다. 브라우저의 번호로 그리면 `1)` 이 `1.` 로 바뀌고 끌어서 복사할 때 빠진다.
      return (
        <li className="flex list-none [ul>&]:-ml-4">
          <span className="shrink-0 whitespace-pre">{`${marker} `}</span>
          <div className="min-w-0 flex-1">{item}</div>
        </li>
      );
    },
    table: (props) => (
      // 좁은 말풍선에서 칸이 한 글자씩 꺾이지 않게 칸을 글 폭으로 두고 넘치면 가로로 넘긴다.
      <div className="text-card-foreground [&_table]:w-max [&_td]:max-w-60 [&_th]:max-w-60">
        {typeof Table === "function" ? <Table {...props} /> : null}
      </div>
    ),
    code: ({ className, children: code }) => {
      const language = /language-([^ ]+)/.exec(className ?? "")?.[1];
      const text = String(code ?? "");
      if (language || text.endsWith("\n"))
        return (
          <div className="whitespace-normal text-foreground">
            <CodeBlock
              code={text.replace(/\n$/, "")}
              language={language ?? "text"}
            />
          </div>
        );
      return (
        <code className="rounded-sm bg-muted px-1 py-0.5 font-mono text-[0.9em] text-foreground">
          {code}
        </code>
      );
    },
  };
}
