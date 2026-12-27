"use client";

import Link from "next/link";
import { createContext, useContext, useMemo } from "react";
import type { Components } from "react-markdown";
import { LINK_CLASS } from "@/lib/link-class";
import {
  NewWindowLink,
  type MarkdownLinkProps,
} from "@/components/markdown-links";
import { useStableHandler } from "./row-memo";

/** 비서가 지난 대화를 찾아 붙인 링크다(conversation-search 설계 「대화로 가는 링크」). */
const PLACE_HREF = /^\/chat\/([0-9a-f-]{36})\?atMessage=(\d+)$/;

type OpenPlace = {
  conversationId: string | null;
  open(messageId: number): void;
};

const OpenPlaceContext = createContext<OpenPlace | null>(null);

/** 이 안의 답에서 `conversationId` 의 메시지로 가는 링크를 누르면 `onOpen` 을 부른다. */
export function AnswerPlaceProvider({
  conversationId,
  onOpen,
  children,
}: {
  conversationId: string | null;
  onOpen(messageId: number): void;
  children: React.ReactNode;
}) {
  const open = useStableHandler(onOpen)!;
  const value = useMemo(
    () => ({ conversationId, open }),
    [conversationId, open],
  );
  return <OpenPlaceContext value={value}>{children}</OpenPlaceContext>;
}

/**
 * 지금 연 대화의 메시지로 가는 링크만 같은 창에서 연다. 다른 대화와 다른 화면은 쓰던 글과 올린 사진을 지키려고 새 창이다.
 *
 * <p>주소를 바꾸지 않고 대화 화면에 자리를 바로 넘긴다. 주소로 옮기면 첫 화면에서 시작한 대화는 화면이 새로 만들어지고,
 * 빠르게 두 번 누르면 주소에 자리가 남아 다음 누르기가 움직이지 않는다. 이력도 쌓이지 않는다.
 */
function AnswerLink({ node, href, ...props }: MarkdownLinkProps) {
  const place = useContext(OpenPlaceContext);
  const match = href?.match(PLACE_HREF);
  if (!href || !match || place === null || match[1] !== place.conversationId)
    return <NewWindowLink {...props} node={node} href={href} />;
  return (
    <Link
      {...props}
      href={href}
      prefetch={false}
      className={LINK_CLASS}
      onNavigate={(event) => {
        event.preventDefault();
        place.open(Number(match[2]));
      }}
    />
  );
}

/** 묶음이 바뀌면 react-markdown 이 그 아래를 다시 붙이므로 한 번만 만든다. */
export const answerLinks: Partial<Components> = { a: AnswerLink };
