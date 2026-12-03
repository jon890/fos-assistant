/**
 * 기본 비서의 처음 이름이다. 이 이름인 동안은 사용자가 이름을 짓기 전으로 본다(docs/features/chat/agent-avatar/spec.md 의 DECISION12, DECISION24).
 */
export const DEFAULT_ASSISTANT_NAME = "비서";

/**
 * 기본 대화의 휴대폰 위 막대에 보일 비서 이름이다. 이름을 짓기 전이면 `null` 이라 화면 틀이 앱 이름을 보인다.
 * 이름을 지었으면 그 이름이다. 위 막대는 어느 경우든 그 앞에 비서 얼굴을 둔다(agent-avatar 스펙 DECISION6).
 */
export function chosenAssistantName(
  name: string | null | undefined,
): string | null {
  const trimmed = name?.trim();
  return trimmed && trimmed !== DEFAULT_ASSISTANT_NAME ? trimmed : null;
}
