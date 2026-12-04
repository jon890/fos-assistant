"use client";

import { useRef, type ReactNode, type RefObject } from "react";
import { AgentJelly } from "@/components/agent/agent-jelly";
import type { JellyMood } from "@/lib/jelly-mood";
import { useInScrollView } from "./use-in-scroll-view";

/**
 * 기본 비서 대화의 답 자리 캐릭터다(docs/features/chat/agent-avatar/spec.md 의 REQ4, REQ5). 상태가 없으면 둘 다 null 이다.
 *
 * <p>기다림 표시와 도는 작업 과정 알약이 같은 `avatar` 를 받아 한 곳에만 그린다. 상태가 바뀌어도 같은 요소에서 속성만 바뀐다.
 * 답 자리가 스크롤 상자 안에 보이는지 `onVisible` 로 알린다. 캐릭터가 있으면 캐릭터가, 없으면(글만 흐르는 답) 목록 끝에 둘
 * `tail` 표지가 보이는지로 정한다(설계 DECISION7).
 */
export function useLiveAvatar(
  scrollRef: RefObject<HTMLElement | null>,
  mood: JellyMood | null,
  onVisible: ((visible: boolean) => void) | undefined,
): { avatar: ReactNode; tail: ReactNode } {
  const seen = useRef<{ avatar: boolean | null; tail: boolean | null }>({
    avatar: null,
    tail: null,
  });
  const report = (part: "avatar" | "tail", visible: boolean | null) => {
    seen.current[part] = visible;
    onVisible?.(seen.current.avatar ?? seen.current.tail ?? false);
  };
  const observeAvatar = useInScrollView(scrollRef, (visible) =>
    report("avatar", visible),
  );
  const observeTail = useInScrollView(scrollRef, (visible) =>
    report("tail", visible),
  );
  if (!mood) return { avatar: null, tail: null };
  return {
    avatar: (
      <span ref={observeAvatar} className="flex shrink-0">
        <AgentJelly
          data-testid="live-avatar"
          mood={mood}
          motion="loop"
          className="size-7"
        />
      </span>
    ),
    tail: <span ref={observeTail} aria-hidden="true" className="block h-px" />,
  };
}
