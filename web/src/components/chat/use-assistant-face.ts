"use client";

import { useShellFace } from "@/components/shell/chat-chrome";
import type { ActivityState } from "./activity/activity-state";
import type { LiveAvatar } from "./waiting-indicator";
import {
  faceLook,
  liveMood,
  type FaceLook,
  type AvatarMood,
} from "@/lib/avatar-look";

/**
 * 대화 화면의 비서 캐릭터 상태다(docs/features/chat/agent-avatar/design.md 의 「상태 고르기(PR2)」,
 * docs/features/chat/assistant-presence/design.md 의 「큰 얼굴의 모습(PR1)」).
 *
 * <p>답 자리 캐릭터는 대화 에이전트가 있는 모든 대화에 둔다. 캐릭터의 색은 답 줄 문맥의 그 에이전트다(agent-avatar 설계 DECISION9).
 * 위 막대와 넓은 화면 머리 줄의 큰 얼굴은 기본 대화만 정해 화면 틀에 알린다. 큰 얼굴과 지금 하는 일 줄은 대화 에이전트 행이 없어도
 * 답의 상태(`live`)로 움직인다(assistant-presence 설계 「실패와 일관성」).
 */
export function useAssistantFace({
  currentAgent,
  room,
  sending,
  activity,
  todo,
}: {
  /** 대화 에이전트다. 없으면(지운 에이전트의 대화) 답 자리 캐릭터를 두지 않는다 */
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
  /** 답이 도는 동안 비서가 하는 일이다. 돌지 않으면 null 이다 */
  live: AvatarMood | null;
} {
  const live = liveMood({ sending, activity });
  const look = room ? faceLook({ live, needsAction: todo.needsAction }) : null;
  useShellFace(look);
  return { liveAvatar: { mood: currentAgent ? live : null }, look, live };
}
