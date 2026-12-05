"use client";

import { cn } from "cn";
import { AssistantPresence, PresenceFade } from "./assistant-presence";
import type { PresenceFloat, ShellPresence } from "./chat-chrome";
import type { FaceLook } from "@/lib/jelly-mood";

type Props = {
  /** 보일 글자다. 화면이 정한 제목이 없으면 앱 이름이다 */
  title: string;
  /** 기본 대화다. 가운데에 비서 묶음을 두는 세 칸 줄로 그린다(assistant-presence 스펙 REQ1) */
  face: boolean;
  /** 얼굴의 모습이다. 기본 대화가 답의 상태로 정한다(assistant-presence 스펙 REQ4) */
  faceLook: FaceLook;
  /** 가운데 묶음을 보일지다. 대화 화면이 알린다 */
  presence: ShellPresence;
  /** 가운데 묶음의 모양과 누르는 동작이다. 대화 화면이 알린다 */
  float: PresenceFloat;
  /** 대화 화면이 이름 아래 한 줄과 오른쪽 끝 단추를 그릴 자리다(`TopBarSlot`) */
  onSubtitleSlot(node: HTMLElement | null): void;
  onActionSlot(node: HTMLElement | null): void;
};

const BAR = "shrink-0 border-b border-border px-4 md:hidden";

/**
 * 좁은 화면 위 막대다(single-chat-ui spec REQ6). 넓은 화면에서는 CSS 가 숨긴다.
 *
 * <p>막대는 어느 화면에서나 예전 높이(56px) 한 줄이다. 기본 대화는 가운데 비서 묶음을 레이아웃 흐름 밖에서 막대 위에 겹쳐 띄워,
 * 묶음이 대화 영역을 밀어내지 않는다(assistant-presence 스펙 DECISION25). 묶음은 좌우에 같은 폭을 비운 가운데에 두어
 * 가로 가운데가 화면 가운데와 같다. 이력을 읽는 동안(`pending`)과 새 대화 화면(`start`)은 묶음 없이 오른쪽 단추만 둔다
 * (스펙 DECISION21). 그 밖의 화면은 제목 한 줄이다.
 */
export function MobileTopBar({
  title,
  face,
  faceLook,
  presence,
  float,
  onSubtitleSlot,
  onActionSlot,
}: Props) {
  return (
    <header
      className={cn(
        BAR,
        "relative flex min-h-14 flex-nowrap items-center gap-2 py-1.5",
        face && "justify-end",
      )}
    >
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
      <div
        ref={onActionSlot}
        className="flex shrink-0 items-center justify-end gap-1"
      />
      {face && presence === "shown" ? (
        <>
          <PresenceFade className="h-[42px]" />
          <AssistantPresence
            data-testid="top-bar-presence"
            className="absolute inset-x-16 top-1.5"
            look={faceLook}
            title={title}
            lineRef={onSubtitleSlot}
            compact={float.compact}
            onOpen={float.onOpen}
            faceTestId="assistant-face"
            titleTestId="top-bar-title"
          />
        </>
      ) : null}
    </header>
  );
}
