"use client";

import { useEffect, useRef, type ReactNode } from "react";
import { useSearchParams } from "next/navigation";
import { useMediaQuery } from "@/components/ui/use-media-query";
import { useBackToClose } from "@/components/media/use-back-to-close";
import { HANDOFF_ENTRY_PARAM } from "@/lib/notification";
import { useScreenEscape } from "./use-screen-escape";

/**
 * 넘겨받은 화면(넘기기 카드, 로그인 카드)과 보기 화면(답 안 브라우저 카드)이 함께 쓰는 껍데기다. 동작은
 * `docs/features/browser/handoff-screen/design.md` 의 「휴대폰 전체 화면과 키보드」 와 「Esc 와 뒤로 가기」 가 갖는다.
 *
 * <p>1024px 보다 좁으면 대화 머리, 입력창, 탭 바까지 화면 전체를 덮고 뒤 화면을 막는다(`inert`). 키보드가 올라온 동안의 높이는
 * `globals.css` 의 `[data-screen-stage]` 규칙이 보이는 화면에 맞춘다. 뒤로 가기는 이력 칸 하나로 받아 화면만 접고, 화면이 어떤 길로
 * 내려가든 그 칸을 정리한다. 알림 진입의 검색어가 남아 있는 동안은 칸을 넣지 않는다. 지우는 `router.replace` 가 칸을 덮기 때문이다.
 * `fullscreen` 이면 1024px 이상에서도 같게 덮는다. 아니면 1024px 이상은 카드 바로 아래에 펼치고 이력 칸을 넣지 않는다. Esc 는 두 폭 모두 화면만 접는다.
 */
export function ScreenStage({
  testId,
  label,
  onClose,
  fullscreen = false,
  children,
}: {
  testId: string;
  label: string;
  /** 화면만 접는다. 부탁 카드는 그대로 둔다 */
  onClose: () => void;
  /** 데스크톱에서도 휴대폰처럼 화면 전체를 덮는다. 사람에게 넘긴 화면(넘기기, 로그인)이 쓴다 */
  fullscreen?: boolean;
  children: ReactNode;
}) {
  const box = useRef<HTMLDivElement>(null);
  const covers = useMediaQuery("(min-width: 1024px)") === false || fullscreen;
  const entryPending = useSearchParams().has(HANDOFF_ENTRY_PARAM);
  useScreenEscape(true, onClose);
  useBackToClose(covers && !entryPending, onClose, { release: "unmount" });

  // 전체 화면이면 초점을 화면 안으로 옮기고 뒤 화면을 막는다.
  useEffect(() => {
    const element = box.current;
    if (!covers || !element) return;
    const siblings: { element: HTMLElement; inert: boolean }[] = [];
    let branch: HTMLElement = element;
    while (branch.parentElement) {
      for (const sibling of branch.parentElement.children) {
        if (sibling !== branch && sibling instanceof HTMLElement) {
          siblings.push({ element: sibling, inert: sibling.inert });
          sibling.inert = true;
        }
      }
      branch = branch.parentElement;
    }
    element.querySelector<HTMLElement>("a, button:not(:disabled)")?.focus();
    return () =>
      siblings.forEach(({ element: sibling, inert }) => {
        sibling.inert = inert;
      });
  }, [covers]);

  return (
    <div
      ref={box}
      data-testid={testId}
      data-screen-stage=""
      data-card-screen=""
      role={covers ? "dialog" : undefined}
      aria-modal={covers ? true : undefined}
      aria-label={label}
      className={
        "fixed inset-0 z-50 flex flex-col bg-background px-2 pt-2 pb-[max(0.5rem,env(safe-area-inset-bottom))]" +
        (fullscreen
          ? ""
          : " lg:static lg:z-auto lg:mt-2 lg:bg-transparent lg:p-0")
      }
    >
      {children}
    </div>
  );
}
