"use client";

import { cn } from "cn";
import { Markdown } from "@fos/shared/components/chat/markdown.tsx";
import { revealedTime } from "./variants";
import { formatWhen } from "@/lib/format";
import { MessageActions } from "./message-actions";
import { useReplyMenu, type PressMenuItem } from "./reply-menu";

/**
 * 내 말풍선 상자 하나다. 저장된 사용자 행의 말풍선과 대화 맨 아래 대기 말풍선이 같은 상자를 쓴다(instant-bubble 설계 「따뜻한 동반자 PR4 와의 관계」).
 *
 * <p>말풍선의 색과 모양은 이 부품 한 곳에 있다. 주색 면에 그 위 글자색이다(warm-companion 스펙 REQ10). 시각은 말풍선 바깥 왼쪽에 겹쳐 둔다. 안에 두면 보일 때마다 말풍선이 한 줄 늘어 아래가 밀린다.
 * 길게 누르기 메뉴는 말풍선마다 건다. 복사는 그 말풍선의 글이다(설계 DECISION8).
 */
export function UserBubbleBox({
  sentAt,
  appear,
  copyText,
  onReply,
  menuItems,
  testId = "user-message",
  children,
}: {
  sentAt: string | undefined;
  /** 처음 나타날 때 움직인다. 저장된 줄과 행으로 바뀐 말풍선은 움직이지 않는다 */
  appear: boolean;
  copyText: string;
  onReply?(): void;
  /** 주면 길게 누르기 메뉴에 이 항목만 둔다 */
  menuItems?: PressMenuItem[];
  testId?: string;
  children: React.ReactNode;
}) {
  const replyMenu = useReplyMenu({ onReply, copyText, items: menuItems });
  const when = sentAt ? formatWhen(sentAt) : null;
  return (
    <div
      data-testid={testId}
      {...replyMenu.bind}
      className={cn(
        "relative max-w-[70%] rounded-xl rounded-br-sm bg-primary px-4 py-2.5 text-primary-foreground",
        // 초점 테두리는 말풍선과 같은 주색이라 말풍선 밖 바탕 위에 그린다.
        "group-focus-visible:outline-2 group-focus-visible:outline-offset-2 group-focus-visible:outline-ring",
        appear && "animate-message-user",
        replyMenu.bind.className,
      )}
    >
      {children}
      {when ? (
        <time
          dateTime={sentAt}
          className={cn(
            revealedTime(),
            "absolute bottom-2 right-full mr-2 whitespace-nowrap",
          )}
        >
          {when}
        </time>
      ) : null}
      {replyMenu.menu}
    </div>
  );
}

/** 말풍선 글이다. 마크다운으로 그리되 사람이 그냥 쓴 글은 쓴 대로 보인다. 저장된 글, 대기 글, 보내는 중인 글이 같이 쓴다 */
export function UserBubbleText({ children }: { children: string }) {
  return (
    <Markdown density="compact" message>
      {children}
    </Markdown>
  );
}

/**
 * 넓은 화면에서 말풍선 아래 틈에 띄우는 복사와 답장 단추다. 자리를 차지하지 않아 질문이 저장될 때 아래 답이 밀리지 않는다.
 * 휴대폰은 길게 누르기 메뉴를 쓰고, 화면 낭독기로는 찾을 수 있게 남긴다(스펙 chat-reference REQ3).
 *
 * <p>`own` 이면 경계로 나눈 말풍선 하나의 단추라, 그 말풍선에 마우스를 올렸을 때만 보인다.
 */
export function UserBubbleActions({
  content,
  onReply,
  own = false,
}: {
  content: string;
  onReply(): void;
  own?: boolean;
}) {
  return (
    <div
      className={cn(
        "max-md:sr-only md:absolute md:right-0 md:top-full md:-mt-1.5",
        // 나눈 말풍선의 단추는 다음 말풍선 위에 뜬다. 행 하나의 단추 아래에 오는 답 없음 줄은 겹치지 않게 그 줄이 스스로 내려간다.
        own &&
          "md:z-10 md:opacity-0 md:group-hover/bubble:opacity-100 md:group-focus-within/bubble:opacity-100",
      )}
    >
      <MessageActions
        content={content}
        latest={false}
        copyLabel="메시지 복사"
        onReply={onReply}
      />
    </div>
  );
}

/** 말풍선 아래의 상태 글이다. "읽음", "답이 끝나면 읽어요", "멈춰 뒀어요" 가 이 자리에 온다 */
export function BubbleStatus({
  testId,
  floating = false,
  children,
}: {
  testId: string;
  /** 자리를 차지하지 않고 줄 아래 틈에 띄운다. 생기고 옮겨 가도 아래 줄이 밀리지 않고, 넓은 화면에서 마우스를 올리면 단추 줄에 자리를 내준다 */
  floating?: boolean;
  children: React.ReactNode;
}) {
  return (
    <div
      data-testid={testId}
      className={cn(
        "flex items-center gap-2 text-xs text-muted-foreground",
        floating
          ? "absolute right-0 top-full mt-0.5 md:group-hover:opacity-0 md:group-focus-within:opacity-0"
          : "mt-1",
      )}
    >
      {children}
    </div>
  );
}
