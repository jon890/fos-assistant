"use client";

import type { ReactNode } from "react";
import { Keyboard } from "lucide-react";
import { Button } from "@/components/ui/button";
import { useMediaQuery } from "@/components/ui/use-media-query";
import type { ScreenBarContext } from "./browser-screen";
import { ScreenHoldBand } from "./screen-hold-band";
import { ScreenPaste } from "./screen-paste";

/** 얇은 줄의 글자 단추 하나다. */
export type BarButton = {
  label: string;
  onClick: () => void;
  disabled?: boolean;
};

/**
 * 넘겨받은 화면과 보기 화면의 그림 아래 얇은 줄이다. 무엇을 해 달라는지 한 줄(두 줄까지)을 단추 위에 따로 두고, 아래 줄에 글자 단추 둘을
 * 둔다(handoff-screen 스펙 REQ1, DECISION29). 휴대폰이고 `tools` 면 단추 앞에 키보드와 붙여넣기 그림 단추를 작게 붙인다(DECISION32).
 * 보기 전용 화면을 누르면 「직접 하시겠어요?」 확인 줄이 맨 위에 뜬다. 꼴은 `docs/features/browser/handoff-screen/design.md` 의
 * 「얇은 줄의 내용」 이 갖는다.
 */
export function ScreenBar({
  ctx,
  line,
  left,
  right,
  tools,
  notice,
}: {
  ctx: ScreenBarContext;
  line: ReactNode;
  left: BarButton;
  /** 없으면 왼쪽 단추 하나만 그린다(승인한 작업을 마무리하는 중인 보기 화면) */
  right: BarButton | null;
  /** 사람이 입력하는 화면이면 참이다. 휴대폰에서만 그림 단추를 그린다 */
  tools: boolean;
  /** 진입점이 보일 오류다. 예: 로그인 카드의 완료 실패 */
  notice?: ReactNode;
}) {
  const phone = useMediaQuery("(min-width: 1024px)") === false;
  return (
    <div
      data-testid="screen-bar"
      className="space-y-2 border-t border-border pt-2 text-sm"
    >
      {ctx.holds.confirm ? <ScreenHoldBand {...ctx.holds} /> : null}
      {notice}
      <p data-testid="screen-bar-line" className="line-clamp-2 break-words">
        {line}
      </p>
      <div
        data-testid="screen-bar-actions"
        className="flex flex-wrap items-center gap-2"
      >
        {phone && tools ? (
          <>
            <Button
              variant="outline"
              size="icon"
              aria-label="키보드"
              disabled={ctx.inputOff}
              onClick={ctx.focusKeys}
            >
              <Keyboard aria-hidden />
            </Button>
            <ScreenPaste send={ctx.send} off={ctx.inputOff} icon />
          </>
        ) : null}
        <div className="ml-auto flex gap-2">
          <Button size="sm" disabled={left.disabled} onClick={left.onClick}>
            {left.label}
          </Button>
          {right ? (
            <Button
              size="sm"
              variant="outline"
              disabled={right.disabled}
              onClick={right.onClick}
            >
              {right.label}
            </Button>
          ) : null}
        </div>
      </div>
    </div>
  );
}
