"use client";

import Link from "next/link";
import { ArrowLeft } from "lucide-react";
import { cn } from "cn";
import { AssistantFace } from "./assistant-face";
import { HISTORY_PATH } from "./settings-area";
import type { FaceLook } from "@/lib/jelly-mood";

type Props = {
  /** 보일 글자다. 화면이 정한 제목이 없으면 앱 이름이다 */
  title: string;
  /** 보관함 대화를 보는 중이다. 왼쪽에 「지난 대화」 로 돌아가는 단추를 둔다 */
  archived: boolean;
  /** 기본 대화에서 앱 이름을 보일 때 그 앞에 비서 얼굴을 둔다(warm-companion 스펙 REQ9) */
  face: boolean;
  /** 얼굴의 모습이다. 기본 대화가 답의 상태로 정한다(agent-avatar 스펙 REQ6) */
  faceLook: FaceLook;
  /** 대화 화면이 이름 아래 한 줄과 오른쪽 끝 단추를 그릴 자리다(`TopBarSlot`) */
  onSubtitleSlot(node: HTMLElement | null): void;
  onActionSlot(node: HTMLElement | null): void;
  /** 기본 대화의 상태 줄 자리다. 상태 줄이 있으면 앱 이름 대신 보인다(chat-service-connection spec REQ10) */
  onStatusSlot?(node: HTMLElement | null): void;
};

/**
 * 좁은 화면 위 막대 한 줄이다(single-chat-ui spec REQ6). 넓은 화면에서는 CSS 가 숨긴다.
 *
 * <p>서랍 단추와 「새 대화」 는 없다. 기본 대화는 이름 아래에 맡긴 일 한 줄과 오른쪽 끝 「할 일」 단추를 이 막대의 자리에 그린다.
 */
export function MobileTopBar({
  title,
  archived,
  face,
  faceLook,
  onSubtitleSlot,
  onActionSlot,
  onStatusSlot,
}: Props) {
  return (
    <header
      className={cn(
        "flex flex-nowrap items-center gap-2 md:hidden",
        "min-h-14 shrink-0 px-4 py-1.5",
        "border-b border-border",
      )}
    >
      {archived ? (
        <Link
          href={HISTORY_PATH}
          aria-label="지난 대화로"
          className="flex size-9 shrink-0 items-center justify-center rounded-md hover:bg-accent"
        >
          <ArrowLeft aria-hidden="true" className="size-5" />
        </Link>
      ) : null}
      {/* 얼굴은 상태 줄이 보이는 동안에도 남고 제목만 숨는다(agent-avatar 스펙 DECISION20). */}
      {face ? <AssistantFace look={faceLook} /> : null}
      <div className="group/top flex min-w-0 flex-1 flex-col justify-center">
        <span
          data-testid="top-bar-title"
          className="min-w-0 truncate text-sm font-medium group-has-[[data-status-line]]/top:hidden"
        >
          {title}
        </span>
        <div ref={onStatusSlot} className="min-w-0 empty:hidden" />
        <div ref={onSubtitleSlot} className="min-w-0" />
      </div>
      <div ref={onActionSlot} className="flex shrink-0 items-center gap-1" />
    </header>
  );
}
