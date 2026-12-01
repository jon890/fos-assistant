/** 아침 브리핑 설정이다(docs/features/chat/single-chat-ui/spec.md 의 REQ11). 시간대는 늘 Asia/Seoul 이다. */
export type BriefingSetting = {
  enabled: boolean;
  /** `HH:mm` */
  time: string;
  timezone: string;
  /** 다음 브리핑 시각. 꺼졌으면 `null` 이다 */
  nextFireAt: string | null;
};

export function fetchBriefing(): Promise<Response> {
  return fetch("/api/briefing", { cache: "no-store" });
}

export function saveBriefing(
  input: Pick<BriefingSetting, "enabled" | "time">,
): Promise<Response> {
  return fetch("/api/briefing", {
    method: "PUT",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify(input),
  });
}
