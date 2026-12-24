"use client";

import Link from "next/link";
import type { ComponentProps } from "react";
import type { Components, ExtraProps } from "react-markdown";

export const LINK_CLASS = "underline underline-offset-2";

export type MarkdownLinkProps = ComponentProps<"a"> & ExtraProps;

/** `Markdown` 의 기본과 같이 새 창으로 여는 링크다. 각주의 `id` 와 `aria-*`, `title` 도 그대로 둔다. */
export function NewWindowLink({ node: _node, ...props }: MarkdownLinkProps) {
  return (
    <a
      {...props}
      target="_blank"
      rel="noopener noreferrer"
      className={LINK_CLASS}
    />
  );
}

/**
 * `href` 가 `inApp` 에 맞는 링크만 이 화면 안에서 연다. 그 밖 주소는 `Markdown` 의 기본과 같이 새 창이다.
 * 묶음이 바뀌면 react-markdown 이 그 아래를 다시 붙이므로 모듈에서 한 번만 만들어 쓴다.
 */
export function sameWindowLinks(inApp: RegExp): Partial<Components> {
  return {
    a: ({ node: _node, href, ...props }) =>
      typeof href === "string" && inApp.test(href) ? (
        <Link {...props} href={href} prefetch={false} className={LINK_CLASS} />
      ) : (
        <NewWindowLink {...props} href={href} />
      ),
  };
}
