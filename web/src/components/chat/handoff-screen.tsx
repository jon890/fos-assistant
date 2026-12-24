"use client";

import { useCallback, useEffect, useRef, useState } from "react";
import { BrowserScreen } from "@/components/browser/browser-screen";
import { ScreenBar } from "@/components/browser/screen-bar";
import { ScreenStage } from "@/components/browser/screen-stage";
import type { ScreenView } from "@/components/browser/use-screen-stream";
import {
  handoffActions,
  handoffKey,
  watchHandoffScreen,
  type Handoff,
  type HandoffAction,
  type HandoffWatch,
} from "@/lib/handoff";
import { viewHandoff } from "@/lib/handoff-api";
import {
  handoffSiteName,
  paymentReopened,
  stageActions,
  stageGuide,
  stageKind,
  stageLine,
} from "@/lib/handoff-stage";

/** 펼치고 접을 때 서버에 알리는 넘기기다. 결제 넘기기는 펼칠 때 서버가 화면 만료를 판단한다(payment-handoff 「화면 판단」). */
const VIEW_SIGNAL_NEEDS = new Set(["PAYMENT", "PAYMENT_AUTH", "HUMAN_STEP"]);

/** 카드 자리 화면은 브라우저 상태를 다시 읽을 것이 없다. 렌더마다 같은 함수여야 화면 연결이 다시 열리지 않는다. */
const NOOP = () => {};

/**
 * 넘기기 번호마다 주소 바뀜의 기준과 "화면이 바뀌었어요" 표시를 든다. 같은 넘기기 카드가 답 아래와 대화 맨 아래 사이를 옮겨
 * `HandoffScreen` 이 다시 만들어져도 남게 대화 화면의 hook 이 갖는다(rule-69).
 */
export function useHandoffWatches() {
  const watches = useRef(new Map<string, HandoffWatch>());
  /** 넘기기 번호마다 마지막으로 받은 화면의 주소를 기준으로 삼은 상태다. 펼친 채 새 인증 화면으로 바뀌면 새 주소가 카드 목록보다 먼저 와서, 새 열쇠의 기준으로 쓴다 */
  const latest = useRef(new Map<string, HandoffWatch>());
  /** 넘긴 화면의 주소가 바뀐 넘기기의 열쇠(`handoffKey`)다. 다시 띄운 인증 화면은 번호가 같고 넘긴 시각만 달라 번호로 구분하지 못한다 */
  const [changedKeys, setChangedKeys] = useState<string[]>([]);
  const setChanged = useCallback((key: string, on: boolean) => {
    setChangedKeys((current) => [
      ...current.filter((value) => value !== key),
      ...(on ? [key] : []),
    ]);
  }, []);
  /**
   * 화면을 한 번 닫은 넘기기의 열쇠다. 새로 띄운 결제 화면의 까닭 글은 사람이 그 화면을 닫을 때까지만 보이고, 다시 열면 원래 한 줄이다
   * (payment-handoff 스펙 DECISION25). 카드가 자리를 옮겨 화면이 다시 만들어지는 것은 닫은 것이 아니라 닫는 동작에서만 켠다.
   */
  const [foldedKeys, setFoldedKeys] = useState<string[]>([]);
  const fold = useCallback((handoff: Handoff) => {
    const key = handoffKey(handoff);
    setFoldedKeys((current) =>
      current.includes(key) ? current : [...current, key],
    );
  }, []);
  /** 넘긴 화면의 주소가 바뀌었으면 표시를 켠다. 딸린 창이 뜨거나 닫히는 것으로는 켜지 않는다 */
  const onScreen = useCallback(
    (handoff: Handoff, view: ScreenView) => {
      const key = handoffKey(handoff);
      const next = watchHandoffScreen(
        watches.current.get(key) ??
          latest.current.get(handoff.handoffId) ?? { phase: "waiting" },
        view,
      );
      if (!view.attached)
        latest.current.set(
          handoff.handoffId,
          watchHandoffScreen({ phase: "waiting" }, view).state,
        );
      watches.current.set(key, next.state);
      if (next.changed) setChanged(key, true);
    },
    [setChanged],
  );
  /** 화면을 열거나 「다시 열기」 다. 기준을 비워 그때 받은 첫 화면을 새 기준으로 삼는다(스펙 DECISION31). */
  const reset = useCallback(
    (handoff: Handoff) => {
      const key = handoffKey(handoff);
      watches.current.set(key, { phase: "waiting" });
      latest.current.delete(handoff.handoffId);
      setChanged(key, false);
    },
    [setChanged],
  );
  return {
    changed: (handoff: Handoff) => changedKeys.includes(handoffKey(handoff)),
    folded: (handoff: Handoff) => foldedKeys.includes(handoffKey(handoff)),
    fold,
    onScreen,
    reset,
  };
}

/**
 * 화면 넘기기 카드 자리에 펼치는 넘겨받은 화면이다. 휴대폰은 화면 전체를 덮고 데스크톱은 창 오른쪽에 연다. 도구 줄 없이
 * 그림 아래 얇은 줄에 무엇을 해 달라는지 한 줄과 카드와 같은 두 단추만 둔다. 동작은 `docs/features/browser/handoff-screen/design.md` 와
 * `docs/features/browser/user-browser/flow.md` 의 「대화 위 화면」 이 갖는다.
 *
 * <p>시작 탭 없이 지금 화면을 연다. 넘긴 화면의 주소가 바뀌면 한 줄만 바꾸고 보내지 않는다. 판정 기준은 넘기기 번호마다 hook 이 들어
 * 카드가 자리를 옮겨도 남고(rule-69), 화면을 열 때와 「다시 열기」 에서만 비운다(스펙 DECISION31). 뒤로 가기와 Esc 는 화면만 접는다.
 */
export function HandoffScreen({
  handoff,
  conversationId,
  changed,
  folded,
  onScreen,
  onReset,
  onClose,
  onDone,
  onGivenBack,
}: {
  handoff: Handoff;
  conversationId: string | null;
  /** 넘긴 화면의 주소가 바뀌었다 */
  changed: boolean;
  /** 사람이 이 넘기기의 화면을 한 번 닫았다. 새로 띄운 결제 화면의 까닭 글을 더 보이지 않는다 */
  folded: boolean;
  /** 받은 지금 화면이다. 넘긴 화면의 주소가 바뀌었는지 hook 이 판정한다 */
  onScreen(view: ScreenView): void;
  /** 주소 기준을 비운다. 「다시 열기」 가 부른다 */
  onReset(): void;
  /** 화면만 접는다. 넘기기는 열린 채 둔다 */
  onClose(): void;
  onDone(action: HandoffAction): void;
  /** 화면의 「돌려주기」 가 성공한 뒤 부른다. 열린 넘기기가 있으면 글을 보낸다. */
  onGivenBack(): void;
}) {
  // 다시 열 때마다 화면을 새로 만들어 연결을 처음부터 다시 연다.
  const [screenKey, setScreenKey] = useState(0);
  // 결제 넘기기를 펼치면 한 번, 접으면 한 번 알린다. 실패해도 화면은 그대로 둔다. 서버가 늦은 열기를 지금 상태로 받는다
  const handoffId = handoff.handoffId;
  const signals = VIEW_SIGNAL_NEEDS.has(handoff.need);
  useEffect(() => {
    if (conversationId === null || !signals) return;
    void viewHandoff(conversationId, handoffId, "OPENED");
    return () => {
      void viewHandoff(conversationId, handoffId, "FOLDED");
    };
  }, [conversationId, handoffId, signals]);
  const actions = handoffActions(handoff.need);
  const [left, right] = stageActions({ kind: "handoff", need: handoff.need });
  // 새로 띄운 결제 화면의 까닭은 화면을 닫을 때까지 남고, 주소가 바뀌면 「화면이 바뀌었어요」 가 앞서며, 닫았다 다시 열면 원래 한 줄이다
  // (payment-handoff 스펙 DECISION25)
  const reopened = paymentReopened(handoff) && !folded;
  const line = stageLine({
    need: handoff.need,
    siteName: handoffSiteName(handoff),
    changed,
    doneLabel: left.label,
    reopened,
  });

  return (
    <ScreenStage
      testId="handoff-screen"
      id={handoffId}
      label="내 브라우저"
      onClose={onClose}
    >
      <BrowserScreen
        key={screenKey}
        handoffId={handoffId}
        conversationId={conversationId}
        onGivenBack={onGivenBack}
        onOpen={NOOP}
        onScreen={onScreen}
        onReopen={() => {
          onReset();
          setScreenKey((value) => value + 1);
        }}
        fill
        bar={(ctx) => (
          <ScreenBar
            ctx={ctx}
            line={line}
            guide={stageGuide(handoff.guide, changed, reopened)}
            kind={stageKind(handoff.need)}
            tools
            left={{ label: left.label, onClick: () => onDone(actions[0]) }}
            right={{ label: right.label, onClick: () => onDone(actions[1]) }}
          />
        )}
      />
    </ScreenStage>
  );
}
