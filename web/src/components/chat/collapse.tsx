"use client";

import { useEffect, useState, type ReactNode } from "react";
import { cn } from "cn";

/**
 * 대화 카드의 접고 펼치는 자리다. `globals.css` 의 `collapsible` 로 높이를 움직이고, 동작 줄이기 설정이면 바로 바뀐다
 * (docs/features/agent/work-in-view/design.md 의 "접힘 움직임"). 접힌 동안에도 내용을 그려 두어 접힐 때 줄어드는 움직임이 보이고,
 * 접힌 내용에는 초점과 화면 읽기가 닿지 않는다.
 *
 * <p>`appear` 가 참이면 처음 그릴 때 접힌 채 그린 뒤 다음 그림에서 펼쳐, 나타나는 움직임이 보인다. 이 화면에서 바뀌는 것을 본 때만 준다.
 * 테스트는 움직임 시간을 기다리지 않고 `data-open` 과 보이는 글로 본다(rule-59).
 */
export function Collapse({
  open,
  appear = false,
  className,
  children,
  ...rest
}: {
  open: boolean;
  appear?: boolean;
  className?: string;
  children: ReactNode;
} & Record<`data-${string}`, string | undefined>) {
  const [entered, setEntered] = useState(!appear);
  useEffect(() => {
    if (entered) return;
    const frame = window.requestAnimationFrame(() => setEntered(true));
    return () => window.cancelAnimationFrame(frame);
  }, [entered]);
  const shown = open && entered;
  return (
    <div
      {...rest}
      className={cn("collapsible", className)}
      data-open={shown ? "true" : "false"}
    >
      <div aria-hidden={!shown} inert={!shown}>
        {children}
      </div>
    </div>
  );
}
