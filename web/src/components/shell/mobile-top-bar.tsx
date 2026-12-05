"use client";

import { cn } from "cn";
import {
  AssistantPresence,
  GLASS_ACTION,
  PresenceVeil,
} from "./assistant-presence";
import type { PresenceFloat, ShellPresence } from "./chat-chrome";
import type { FaceLook } from "@/lib/jelly-mood";

type Props = {
  /** 보일 글자다. 화면이 정한 제목이 없으면 앱 이름이다 */
  title: string;
  /** 대화 경로다. 기본 대화면 위 막대 없이 비서 묶음을 띄운다(assistant-presence 스펙 REQ1, DECISION26) */
  face: boolean;
  /** 얼굴의 모습이다. 기본 대화가 답의 상태로 정한다(assistant-presence 스펙 REQ4) */
  faceLook: FaceLook;
  /** 가운데 묶음을 보일지다. 대화 화면이 알린다 */
  presence: ShellPresence;
  /** 위쪽 배치와 누르는 동작이다. 대화 화면이 알린다 */
  float: PresenceFloat;
  /** 대화 화면이 이름 아래 한 줄과 오른쪽 끝 단추를 그릴 자리다(`TopBarSlot`) */
  onSubtitleSlot(node: HTMLElement | null): void;
  onActionSlot(node: HTMLElement | null): void;
};

/**
 * 좁은 화면 위쪽이다(single-chat-ui spec REQ6). 넓은 화면에서는 CSS 가 숨긴다.
 *
 * <p>기본 대화(`face` 이고 `float.floating`)는 위 막대가 없다. 대화가 화면 맨 위까지 올라가고, 위쪽 84px 만 흐림과 바탕색
 * 그러데이션으로 옅게 덮은 위에 비서 묶음과 반투명 원 「할 일」 단추가 떠 있다(assistant-presence 스펙 DECISION26).
 * 이 자리는 레이아웃 흐름 밖이라 대화 영역을 밀어내지 않고, 단추와 묶음이 아닌 곳은 누르기를 대화로 통과시킨다. 묶음은 좌우에
 * 같은 폭을 비운 가운데에 두어 가로 가운데가 화면 가운데와 같다. 이력을 읽는 동안(`pending`)과 새 대화 화면(`start`)은 묶음 없이
 * 단추만 둔다(스펙 DECISION21). 그 밖의 화면은 예전처럼 56px 제목 막대가 대화를 밀어낸다.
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
  if (face && float.floating) {
    return (
      <header className="pointer-events-none absolute inset-x-0 top-0 z-30 h-[84px] md:hidden">
        {presence === "start" ? null : <PresenceVeil />}
        {presence === "shown" ? (
          <AssistantPresence
            data-testid="top-bar-presence"
            className="absolute inset-x-16 top-1"
            look={faceLook}
            title={title}
            lineRef={onSubtitleSlot}
            onOpen={float.onOpen}
            faceTestId="assistant-face"
            titleTestId="top-bar-title"
          />
        ) : null}
        <div
          ref={onActionSlot}
          className={cn(GLASS_ACTION, "absolute top-2 right-3 z-20")}
        />
      </header>
    );
  }
  return (
    <header className="flex min-h-14 shrink-0 flex-nowrap items-center gap-2 border-b border-border px-4 py-1.5 md:hidden">
      <div className="flex min-w-0 flex-1 flex-col justify-center">
        <span
          data-testid="top-bar-title"
          className="min-w-0 truncate text-sm font-medium"
        >
          {title}
        </span>
        <div ref={onSubtitleSlot} className="min-w-0" />
      </div>
      <div
        ref={onActionSlot}
        className="flex shrink-0 items-center justify-end gap-1"
      />
    </header>
  );
}
