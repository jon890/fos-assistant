"use client";

import type { ComponentProps, ReactNode } from "react";
import { Button } from "@/components/ui/button";
import { Notice } from "@/components/ui/notice";
import type { ScreenInput } from "./screen-input";
import { ScreenDialog } from "./screen-dialog";
import type { useScreenHold } from "./screen-hold-band";
import type { HoldBand } from "@/lib/screen-hold";

/**
 * 무대 모드의 얇은 줄이 쓰는 화면 상태다. 동작은 `docs/features/browser/handoff-screen/design.md` 의 「무대 모드」 가 갖는다.
 */
export type ScreenBarContext = {
  /** 지금 잠금 상태다. 끊겼으면 null 이다 */
  band: HoldBand | null;
  /** 「직접 할게요」, 「돌려주기」, 확인 줄이다 */
  holds: ReturnType<typeof useScreenHold>;
  /** 끊겼거나 보기 전용이면 참이다 */
  inputOff: boolean;
  /** 숨은 글자 칸에 초점을 둔다. 사용자 누름 안에서 불러야 휴대폰 키보드가 뜬다 */
  focusKeys(): void;
  send(input: ScreenInput): void;
  /**
   * 지금 화면 주소의 등록 도메인이다(예 example.com). 서버가 정하지 못했으면 null 이다. 아직 화면 사건을 받지 못했거나 사건에 칸이 없으면
   * undefined 다. 열 때마다 「주소를 확인할 수 없어요」 가 깜박이지 않게 둘을 나눈다(handoff-screen 설계 「웹의 비서 글(4번)」).
   */
  currentSite: string | null | undefined;
};

/**
 * 무대 모드의 화면이다. 끊김 알림과 「다시 열기」, 오류, 사이트 확인 창, 그림 칸, 그 아래 진입점이 그린 얇은 줄만 둔다
 * (handoff-screen 스펙 REQ1, DECISION28).
 */
export function StageView({
  bar,
  closed,
  notice,
  dialog,
  onReopen,
  frame,
  ctx,
}: {
  bar: (ctx: ScreenBarContext) => ReactNode;
  closed: string | null;
  notice: string | null;
  dialog: ComponentProps<typeof ScreenDialog>["dialog"] | null;
  onReopen: () => void;
  frame: ReactNode;
  ctx: ScreenBarContext;
}) {
  return (
    <section
      aria-label="내 브라우저 화면"
      className="flex min-h-0 flex-1 flex-col gap-2"
    >
      {closed ? (
        <Notice variant="info" role="status">
          <span>{closed}</span>
          <Button size="sm" className="ml-2" onClick={onReopen}>
            다시 열기
          </Button>
        </Notice>
      ) : null}
      {notice ? (
        <Notice variant="error" role="alert">
          {notice}
        </Notice>
      ) : null}
      {dialog ? <ScreenDialog dialog={dialog} send={ctx.send} /> : null}
      {frame}
      {bar(ctx)}
    </section>
  );
}
