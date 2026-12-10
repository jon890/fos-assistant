"use client";

import {
  useCallback,
  useEffect,
  useRef,
  useState,
  type KeyboardEvent,
} from "react";
import { Button } from "@/components/ui/button";
import { useMediaQuery } from "@/components/ui/use-media-query";
import { BrowserScreen } from "@/components/browser/browser-screen";
import type { ScreenView } from "@/components/browser/use-screen-stream";
import {
  handoffActions,
  handoffBrowserHref,
  handoffDoneHint,
  rebaseHandoffWatch,
  watchHandoffScreen,
  type Handoff,
  type HandoffAction,
  type HandoffWatch,
  paymentHandoff,
} from "@/lib/handoff";

/** 카드 자리 화면은 브라우저 상태를 다시 읽을 것이 없다. 렌더마다 같은 함수여야 화면 연결이 다시 열리지 않는다. */
const NOOP = () => {};

/** 넘긴 화면의 주소 바뀜을 판정하는 기준과 마지막으로 받은 딸린 창이 아닌 화면이다 */
type WatchState = { watch: HandoffWatch; lastScreen: ScreenView | null };

/**
 * 넘기기 번호마다 주소 바뀜의 기준과 "화면이 바뀌었어요" 표시를 든다. 같은 넘기기 카드가 답 아래와 대화 맨 아래 사이를 옮겨
 * `HandoffScreen` 이 다시 만들어져도 남게 대화 화면의 hook 이 갖는다(rule-69).
 */
export function useHandoffWatches() {
  const watches = useRef(new Map<string, WatchState>());
  /** 주소가 바뀌어 끝났는지 묻는 중인 넘기기 번호다 */
  const [changedIds, setChangedIds] = useState<string[]>([]);
  const setChanged = useCallback((handoffId: string, on: boolean) => {
    setChangedIds((current) => [
      ...current.filter((value) => value !== handoffId),
      ...(on ? [handoffId] : []),
    ]);
  }, []);
  /** 넘긴 화면의 주소가 바뀌었으면 끝났는지 묻는다. 딸린 창이 뜨거나 닫히는 것으로는 묻지 않는다 */
  const onScreen = useCallback(
    (handoff: Handoff, view: ScreenView) => {
      const before = watches.current.get(handoff.handoffId);
      const next = watchHandoffScreen(
        before?.watch ?? { phase: "waiting" },
        view,
      );
      watches.current.set(handoff.handoffId, {
        watch: next.state,
        lastScreen: view.attached ? (before?.lastScreen ?? null) : view,
      });
      if (next.changed) setChanged(handoff.handoffId, true);
    },
    [setChanged],
  );
  /** 「아직이에요」 다. 지금 주소를 새 기준으로 삼아 다시 바뀔 때만 묻는다 */
  const notYet = useCallback(
    (handoff: Handoff) => {
      const lastScreen =
        watches.current.get(handoff.handoffId)?.lastScreen ?? null;
      watches.current.set(handoff.handoffId, {
        watch: rebaseHandoffWatch(lastScreen),
        lastScreen,
      });
      setChanged(handoff.handoffId, false);
    },
    [setChanged],
  );
  return {
    changed: (handoffId: string) => changedIds.includes(handoffId),
    onScreen,
    notYet,
  };
}

/** 화면 글자 칸이나 크게 보기 중인 화면에서 난 Esc 는 원격 페이지나 크게 보기가 받는다. 카드 자리 화면을 접지 않는다. */
function escapeBelongsToScreen(target: EventTarget | null): boolean {
  if (!(target instanceof Element)) return false;
  return (
    target.matches('input[aria-label="화면에 글자 넣기"]') ||
    target.closest('section[aria-modal="true"]') !== null
  );
}

/**
 * 화면 넘기기 카드 자리에 펼치는 원격 화면이다. 1024px 이상은 카드 바로 아래에, 그보다 좁으면 전체 화면으로 덮는다.
 * 동작은 `docs/features/browser/user-browser/flow.md` 의 「대화 위 화면」 이 갖는다.
 *
 * <p>시작 탭 없이 지금 화면을 연다. 넘긴 화면의 주소가 바뀌면 끝났는지 묻기만 하고 보내지 않는다. 판정 기준은 넘기기 번호마다 hook 이 들어(`onScreen`, `onNotYet`),
 * 다른 창에 밀린 뒤 「다시 열기」 로 화면을 새로 만들거나 카드가 자리를 옮겨도 기준 주소가 남는다(rule-69). 전체 화면이면 뒤 화면을 막고(`inert`)
 * Esc 를 먼저 받아 화면만 접는다. 대화 화면의 Esc 처리는 이미 처리된 사건을 건너뛰어 도는 답을 멈추지 않는다.
 */
export function HandoffScreen({
  handoff,
  conversationId,
  changed,
  onScreen,
  onNotYet,
  onClose,
  onDone,
  onGivenBack,
}: {
  handoff: Handoff;
  conversationId: string | null;
  /** 주소가 바뀌어 끝났는지 묻는 중이다 */
  changed: boolean;
  /** 받은 지금 화면이다. 넘긴 화면의 주소가 바뀌었는지 hook 이 판정한다 */
  onScreen(view: ScreenView): void;
  /** 「아직이에요」 다. 지금 주소를 새 기준으로 삼는다 */
  onNotYet(): void;
  /** 화면만 접는다. 넘기기는 열린 채 둔다 */
  onClose(): void;
  onDone(action: HandoffAction): void;
  /** 화면의 「돌려주기」 가 성공한 뒤 부른다. 열린 넘기기가 있으면 글을 보낸다. */
  onGivenBack(): void;
}) {
  const box = useRef<HTMLDivElement>(null);
  // 다시 열 때마다 화면을 새로 만들어 연결을 처음부터 다시 연다.
  const [screenKey, setScreenKey] = useState(0);
  const narrow = useMediaQuery("(min-width: 1024px)") === false;
  const actions = handoffActions(handoff.need);

  // 전체 화면이면 초점을 화면 안으로 옮기고 뒤 화면을 막는다. 크게 보기(`useScreenFullscreen`)와 같은 방식이다.
  useEffect(() => {
    const element = box.current;
    if (!narrow || !element) return;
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
  }, [narrow]);

  function onKeyDown(event: KeyboardEvent<HTMLDivElement>) {
    if (!narrow || event.key !== "Escape" || event.nativeEvent.isComposing)
      return;
    if (event.defaultPrevented || escapeBelongsToScreen(event.target)) return;
    event.preventDefault();
    onClose();
  }

  return (
    <div
      ref={box}
      data-testid="handoff-screen"
      data-card-screen=""
      role={narrow ? "dialog" : undefined}
      aria-modal={narrow ? true : undefined}
      aria-label="내 브라우저"
      onKeyDown={onKeyDown}
      className="fixed inset-0 z-50 flex flex-col gap-3 overflow-auto bg-background p-3 lg:static lg:z-auto lg:mt-2 lg:bg-transparent lg:p-0"
    >
      <div className="flex justify-end">
        <a
          href={handoffBrowserHref()}
          target="_blank"
          rel="noopener"
          data-testid="handoff-open-window"
          onClick={onClose}
          className="text-xs text-muted-foreground underline underline-offset-4"
        >
          새 창으로 열기
        </a>
      </div>
      <BrowserScreen
        key={screenKey}
        startUrl={null}
        conversationId={conversationId}
        onGivenBack={onGivenBack}
        onOpen={NOOP}
        onClose={onClose}
        onScreen={onScreen}
        onReopen={() => setScreenKey((value) => value + 1)}
        fill={narrow}
      />
      <div className="space-y-2 text-sm">
        {changed ? (
          <div
            role="status"
            data-testid="handoff-changed"
            className="space-y-2 rounded-md border border-border bg-muted p-3"
          >
            <p>화면이 바뀌었어요. 다 마치셨나요?</p>
            <div className="flex flex-wrap gap-2">
              {paymentHandoff(handoff.need) ? (
                actions.map((action) => (
                  <Button
                    key={action.label}
                    size="sm"
                    onClick={() => onDone(action)}
                  >
                    {action.label}
                  </Button>
                ))
              ) : (
                <Button size="sm" onClick={() => onDone(actions[0])}>
                  {handoff.need === "HUMAN_BROWSER"
                    ? "돌려주기"
                    : "다 했어요, 이어서 해 주세요"}
                </Button>
              )}
              <Button size="sm" variant="outline" onClick={onNotYet}>
                아직이에요
              </Button>
            </div>
          </div>
        ) : null}
        <div className="flex flex-wrap items-center justify-between gap-2">
          <p className="text-muted-foreground">
            {paymentHandoff(handoff.need) || handoff.need === "HUMAN_BROWSER"
              ? handoffDoneHint(handoff.need)
              : "마친 뒤 「다 했어요」를 누르면 이어서 해요."}
          </p>
          <div
            data-testid="handoff-screen-actions"
            className="flex flex-wrap gap-2"
          >
            {actions.map((action) => (
              <Button
                key={action.label}
                size="sm"
                onClick={() => onDone(action)}
              >
                {action.label}
              </Button>
            ))}
          </div>
        </div>
      </div>
    </div>
  );
}
