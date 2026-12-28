"use client";

import { AssistantPresence, PresenceVeil } from "./assistant-presence";
import type { PresenceFloat, ShellPresence } from "./chat-chrome";
import type { FaceLook } from "@/lib/avatar-look";

type Props = {
  /** 보일 글자다. 화면이 정한 제목이 없으면 앱 이름이다 */
  title: string;
  /** 비서에게 지은 이름이다. 짓기 전이면 null 이고, `title` 처럼 앱 이름으로 바꾸지 않는다. 얼굴이 답 줄과 같은 모습이어야 한다 */
  assistantName: string | null;
  /** 대화 경로다. 기본 대화면 위 막대 없이 비서 묶음을 띄운다(assistant-presence 스펙 REQ1, DECISION26) */
  face: boolean;
  /** 얼굴의 모습이다. 기본 대화가 답의 상태로 정한다(assistant-presence 스펙 REQ4) */
  faceLook: FaceLook;
  /** 가운데 묶음을 보일지다. 대화 화면이 알린다 */
  presence: ShellPresence;
  /** 위쪽 배치와 누르는 동작이다. 대화 화면이 알린다 */
  float: PresenceFloat;
  /** 대화 화면이 이름 아래 한 줄을 그릴 자리다(`TopBarSlot`) */
  onSubtitleSlot(node: HTMLElement | null): void;
};

/**
 * 좁은 화면 위쪽이다(single-chat-ui spec REQ6). 넓은 화면에서는 CSS 가 숨긴다.
 *
 * <p>기본 대화(`face` 이고 `float.floating`)는 위 막대가 없다. 대화가 화면 맨 위까지 올라가고, 위쪽 84px 만 바탕색
 * 그러데이션으로 옅게 덮은 위에 비서 묶음이 떠 있다(assistant-presence 스펙 DECISION26). 오른쪽 위 「할 일」 단추는 없다.
 * 할 일은 메인 내비게이션의 할 일 화면이 보인다(todo-screen 스펙 REQ6). 이 자리는 레이아웃 흐름 밖이라 대화 영역을 밀어내지
 * 않고, 묶음이 아닌 곳은 누르기를 대화로 통과시킨다. 묶음은 좌우에 같은 폭을 비운 가운데에 두어 가로 가운데가 화면 가운데와
 * 같다. 이력을 읽는 동안(`pending`)은 그러데이션만, 새 대화 화면(`start`)은 아무것도 그리지 않는다(스펙 DECISION21). 그 밖의 화면은
 * 예전처럼 56px 제목 막대가 대화를 밀어낸다. 막대의 오른쪽 64px 은 떠 있는 이름 단추(`settings-button.tsx`) 자리로 비운다.
 */
export function MobileTopBar({
  title,
  assistantName,
  face,
  faceLook,
  presence,
  float,
  onSubtitleSlot,
}: Props) {
  if (face && float.floating) {
    return (
      <header className="pointer-events-none absolute inset-x-0 top-0 z-30 h-[84px] md:hidden">
        {presence === "start" ? null : <PresenceVeil />}
        {presence === "shown" ? (
          <AssistantPresence
            data-testid="top-bar-presence"
            className="absolute inset-x-[64px] top-1"
            look={faceLook}
            name={assistantName}
            title={title}
            lineRef={onSubtitleSlot}
            onOpen={float.onOpen}
            faceTestId="assistant-face"
            titleTestId="top-bar-title"
          />
        ) : null}
      </header>
    );
  }
  return (
    <header className="flex min-h-14 shrink-0 flex-nowrap items-center gap-2 border-b border-border py-1.5 pr-[64px] pl-4 md:hidden">
      <div className="flex min-w-0 flex-1 flex-col justify-center">
        <span
          data-testid="top-bar-title"
          className="min-w-0 truncate text-sm font-medium"
        >
          {title}
        </span>
        <div ref={onSubtitleSlot} className="min-w-0" />
      </div>
    </header>
  );
}
