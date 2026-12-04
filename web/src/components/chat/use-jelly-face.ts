"use client";

import { useState } from "react";
import { useShellFace } from "@/components/shell/chat-chrome";
import type { ActivityState } from "./activity/activity-state";
import type { LiveAvatar } from "./waiting-indicator";
import { faceLook, liveMood, type FaceLook } from "@/lib/jelly-mood";

/**
 * 대화 화면의 비서 캐릭터 상태다(docs/features/chat/agent-avatar/design.md 의 「상태 고르기(PR2)」, 「얼굴의 모습(PR2)」).
 *
 * <p>답 자리 캐릭터는 기본 비서 대화에만 둔다. 다른 에이전트의 대화는 그 에이전트의 캐릭터가 생길 때까지 지금 그대로다(설계 DECISION9).
 * 위 막대와 넓은 화면 머리 줄의 얼굴은 기본 대화만 정해 화면 틀에 알린다.
 */
export function useJellyFace({
  currentAgent,
  room,
  sending,
  activity,
  todo,
}: {
  /** 대화 에이전트다. 기본 비서(`primary`)일 때만 답 자리 캐릭터를 둔다 */
  currentAgent: { primary?: boolean } | null | undefined;
  /** 기본 대화(목적 `ROOM`)다 */
  room: boolean;
  sending: boolean;
  activity: ActivityState | null;
  /** 위 막대 "확인할 일" 이 1건 이상인지다 */
  todo: { needsAction: boolean };
}): {
  liveAvatar: LiveAvatar;
  look: FaceLook | null;
} {
  const [answerVisible, setAnswerVisible] = useState(false);
  const live = currentAgent?.primary ? liveMood({ sending, activity }) : null;
  const look = room
    ? faceLook({ live, answerVisible, needsAction: todo.needsAction })
    : null;
  useShellFace(look);
  return { liveAvatar: { mood: live, onVisible: setAnswerVisible }, look };
}
