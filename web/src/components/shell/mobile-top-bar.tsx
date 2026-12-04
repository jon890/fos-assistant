"use client";

import Link from "next/link";
import { ArrowLeft } from "lucide-react";
import { cn } from "cn";
import { AssistantPresence } from "./assistant-presence";
import type { ShellPresence } from "./chat-chrome";
import { HISTORY_PATH } from "./settings-area";
import type { FaceLook } from "@/lib/jelly-mood";

type Props = {
  /** 보일 글자다. 화면이 정한 제목이 없으면 앱 이름이다 */
  title: string;
  /** 보관함 대화를 보는 중이다. 왼쪽에 「지난 대화」 로 돌아가는 단추를 둔다 */
  archived: boolean;
  /** 기본 대화다. 가운데에 비서 묶음을 두는 세 칸 줄로 그린다(assistant-presence 스펙 REQ1) */
  face: boolean;
  /** 얼굴의 모습이다. 기본 대화가 답의 상태로 정한다(assistant-presence 스펙 REQ4) */
  faceLook: FaceLook;
  /** 가운데 묶음을 보일지다. 대화 화면이 알린다 */
  presence: ShellPresence;
  /** 대화 화면이 이름 아래 한 줄과 오른쪽 끝 단추를 그릴 자리다(`TopBarSlot`) */
  onSubtitleSlot(node: HTMLElement | null): void;
  onActionSlot(node: HTMLElement | null): void;
};

const BAR = "shrink-0 border-b border-border px-4 md:hidden";

/**
 * 좁은 화면 위 막대다(single-chat-ui spec REQ6). 넓은 화면에서는 CSS 가 숨긴다.
 *
 * <p>기본 대화는 좌우에 같은 폭의 칸을 둔 세 칸 줄로 그려 가운데 비서 묶음의 가로 가운데가 화면 가운데와 같다
 * (assistant-presence 설계 DECISION2). 이력을 읽는 동안(`pending`)은 같은 높이로 가운데를 비우고, 새 대화 화면(`start`)은
 * 지금 높이로 오른쪽 단추만 둔다(스펙 DECISION21). 그 밖의 화면은 제목 한 줄이다.
 */
export function MobileTopBar({
  title,
  archived,
  face,
  faceLook,
  presence,
  onSubtitleSlot,
  onActionSlot,
}: Props) {
  const actions = (
    <div
      ref={onActionSlot}
      className="flex shrink-0 items-center justify-end gap-1"
    />
  );
  if (face && presence !== "start")
    return (
      <header
        className={cn(
          BAR,
          "grid h-22 grid-cols-[3rem_minmax(0,1fr)_3rem] items-center py-1",
        )}
      >
        <span aria-hidden="true" />
        {presence === "shown" ? (
          <AssistantPresence
            data-testid="top-bar-presence"
            look={faceLook}
            title={title}
            lineRef={onSubtitleSlot}
            faceTestId="assistant-face"
            titleTestId="top-bar-title"
          />
        ) : (
          <span aria-hidden="true" />
        )}
        {actions}
      </header>
    );
  return (
    <header
      className={cn(
        BAR,
        "flex min-h-14 flex-nowrap items-center gap-2 py-1.5",
        face && "justify-end",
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
      {face ? null : (
        <div className="flex min-w-0 flex-1 flex-col justify-center">
          <span
            data-testid="top-bar-title"
            className="min-w-0 truncate text-sm font-medium"
          >
            {title}
          </span>
          <div ref={onSubtitleSlot} className="min-w-0" />
        </div>
      )}
      {actions}
    </header>
  );
}
