"use client";

import { useEffect, useRef, type ReactNode } from "react";

/** 접히는 시간(`--duration-slow`, 260ms)보다 조금 길게 기다린 뒤 지운다 */
const FOLD_MS = 320;

/**
 * 끝나 닫히는 카드를 바로 지우지 않고 높이를 0 으로 접은 뒤 지운다. 갑자기 사라져 아래 글이 튀어 오르지 않게 한다.
 *
 * 감싼 틀은 떠나기 전에도 늘 같은 모양으로 그려 둔다. 떠날 때 틀을 새로 끼우면 카드와 입력창이 새로 만들어진다(rule-69).
 * 접는 동안에는 누를 수 없고 화면 읽기에도 닿지 않는다. 움직임 줄이기 설정이면 바로 접힌다(`.collapsible`).
 */
export function FoldAway({
  leaving,
  onGone,
  children,
}: {
  leaving: boolean;
  /** 다 접힌 뒤 한 번 부른다. 이때 부모가 카드를 목록에서 뺀다 */
  onGone: () => void;
  children: ReactNode;
}) {
  const gone = useRef(onGone);
  useEffect(() => {
    gone.current = onGone;
  }, [onGone]);
  useEffect(() => {
    if (!leaving) return;
    const timer = setTimeout(() => gone.current(), FOLD_MS);
    return () => clearTimeout(timer);
  }, [leaving]);
  return (
    <div
      className="collapsible"
      data-open={!leaving}
      data-testid="fold-away"
      // 전역 `[data-leaving]` 은 흐리기 transition 으로 높이 transition 을 덮어써 바로 접히게 한다. 접힘 전용 속성을 쓴다
      data-folding={leaving ? "true" : undefined}
      aria-hidden={leaving ? true : undefined}
      inert={leaving}
    >
      <div>{children}</div>
    </div>
  );
}
