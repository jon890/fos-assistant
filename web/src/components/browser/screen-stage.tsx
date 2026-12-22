"use client";

import { useEffect, useRef, useState, type ReactNode } from "react";
import { createPortal } from "react-dom";
import { Maximize2, Minimize2 } from "lucide-react";
import { useSearchParams } from "next/navigation";
import { Button } from "@/components/ui/button";
import { cn } from "cn";
import { useMediaQuery } from "@/components/ui/use-media-query";
import { useBackToClose } from "@/components/media/use-back-to-close";
import { HANDOFF_ENTRY_PARAM } from "@/lib/notification";
import { useScreenEscape } from "./use-screen-escape";
import { useSideSlot } from "./use-side-slot";

/**
 * 「전체 화면」 으로 펼쳐 둔 화면이다. 답이 끝나며 카드가 자리를 옮기면 껍데기가 다시 만들어지므로 부품 밖에 둔다(rule-69).
 * 화면이 모두 내려가면 비운다. 옆 자리에는 화면이 하나뿐이라 하나만 기억한다.
 */
let expandedScreen: string | null = null;

/**
 * 넘겨받은 화면(넘기기 카드, 로그인 카드)과 보기 화면(답 안 브라우저 카드)이 함께 쓰는 껍데기다. 동작은
 * `docs/features/browser/handoff-screen/design.md` 의 「휴대폰 전체 화면과 키보드」, 「오른쪽 영역과 전체 화면」, 「Esc 와 뒤로 가기」 가 갖는다.
 *
 * <p>카드 안이 아니라 문서 맨 위(`body`)에 그린다. 조상에 `transform` 을 움직인 효과가 남으면 `fixed` 가 그 조상 상자 안에 갇히기
 * 때문이다. 1024px 보다 좁으면 화면 전체를 덮는다. 1024px 이상은 창 오른쪽에 붙고 대화가 왼쪽으로 비켜선다(`globals.css` 의
 * `[data-screen-side]`). 「전체 화면」 은 클래스만 바꿔 원격 화면을 새로 만들지 않는다.
 *
 * <p>덮는 동안에는 뒤 화면을 막고(`inert`) 뒤로 가기를 이력 칸 하나로 받아 화면만 접는다. 키보드가 올라온 동안의 높이는 `globals.css` 의
 * `[data-screen-stage]` 규칙이 보이는 화면에 맞춘다. 알림 진입의 검색어가 남아 있는 동안은 칸을 넣지 않는다. 지우는 `router.replace` 가
 * 칸을 덮기 때문이다. Esc 는 어느 꼴이든 화면만 접는다.
 */
export function ScreenStage({
  testId,
  label,
  onClose,
  children,
}: {
  testId: string;
  label: string;
  /** 화면만 접는다. 부탁 카드는 그대로 둔다 */
  onClose: () => void;
  children: ReactNode;
}) {
  const box = useRef<HTMLDivElement>(null);
  const screenId = `${testId}:${label}`;
  const [expanded, setExpanded] = useState(() => expandedScreen === screenId);
  const covers = useMediaQuery("(min-width: 1024px)") === false || expanded;
  const entryPending = useSearchParams().has(HANDOFF_ENTRY_PARAM);
  useScreenEscape(true, onClose);
  useBackToClose(covers && !entryPending, onClose, { release: "unmount" });
  useSideSlot(true, onClose);

  // 바로 다시 만들어지는 화면이 읽을 수 있게 한 박자 뒤에 비운다.
  useEffect(
    () => () => {
      window.setTimeout(() => {
        if (!document.querySelector("[data-stage-toggle]"))
          expandedScreen = null;
      }, 0);
    },
    [],
  );

  // 덮는 동안에는 뒤 화면을 막는다.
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
    return () =>
      siblings.forEach(({ element: sibling, inert }) => {
        sibling.inert = inert;
      });
  }, [covers]);

  // 열 때 초점을 화면 안으로 옮긴다. 「전체 화면」 을 오갈 때는 안에 있던 초점을 그대로 둔다.
  // 옆에 선 화면이 다시 만들어질 때 사람이 입력창에 글을 쓰는 중이면 뺏지 않는다. 뺏으면 이어 친 띄어쓰기가 첫 단추를 누른다.
  useEffect(() => {
    const element = box.current;
    if (!element || element.contains(document.activeElement)) return;
    if (!covers && document.activeElement?.matches("input, textarea")) return;
    element
      .querySelector<HTMLElement>(
        "a, button:not(:disabled):not([data-stage-toggle])",
      )
      ?.focus();
  }, [covers]);

  return createPortal(
    <div
      ref={box}
      data-testid={testId}
      data-screen-stage=""
      data-card-screen=""
      data-screen-side={expanded ? undefined : ""}
      role={covers ? "dialog" : undefined}
      aria-modal={covers ? true : undefined}
      aria-label={label}
      className={cn(
        "fixed inset-0 z-50 flex flex-col bg-background px-2 pt-2 pb-[max(0.5rem,env(safe-area-inset-bottom))]",
        !expanded &&
          "lg:left-auto lg:w-(--screen-side-width) lg:border-l lg:border-border",
      )}
    >
      <div className="hidden shrink-0 justify-end pb-2 lg:flex">
        <Button
          variant="outline"
          size="sm"
          data-stage-toggle=""
          aria-pressed={expanded}
          onClick={() => {
            expandedScreen = expanded ? null : screenId;
            setExpanded(!expanded);
          }}
        >
          {expanded ? (
            <Minimize2 aria-hidden="true" />
          ) : (
            <Maximize2 aria-hidden="true" />
          )}
          전체 화면
        </Button>
      </div>
      {children}
    </div>,
    document.body,
  );
}
