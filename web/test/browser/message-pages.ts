/**
 * 대화 기록 나눠 받기(`.../messages/page`)의 가짜 응답을 만드는 도우미다. 실제 서버 응답처럼
 * `{ messages, hasOlder, hasNewer }` 꼴이다(`ChatDtos.MessagePageView`).
 */

/** 그 대화의 페이지 조회를 가로채는 주소 모양이다. 커서 인자(`?before=` 등)까지 맞춘다. */
export function messagePages(conversationId: string): string {
  return `**/api/chat/conversations/${conversationId}/messages/page*`;
}

/** 한 페이지 응답이다. 기본은 앞뒤에 더 없는 짧은 대화다. */
export function asPage<T>(messages: T[], hasOlder = false, hasNewer = false) {
  return { messages, hasOlder, hasNewer };
}

type Unit = { id: number; replacesMessageId?: number | null };

/**
 * 저장된 줄 전체에서 서버처럼 커서의 한 페이지를 자른다. 단위는 다른 줄이 대신하지 않은 줄이고, 앞 버전은 그 단위와 함께 온다.
 * 경계 묶음의 시작 줄 규칙은 서버 테스트가 보므로 여기서는 자르지 않은 줄을 그대로 둔다.
 */
export function sliceMessages<T extends Unit>(
  all: T[],
  url: string,
  size = 30,
) {
  const params = new URL(url).searchParams;
  const replaced = new Set(all.map((message) => message.replacesMessageId));
  const units = all
    .filter((message) => !replaced.has(message.id))
    .map((message) => message.id);
  let picked: number[];
  const before = params.get("before");
  const after = params.get("after");
  const around = params.get("around");
  if (before !== null)
    picked = units.filter((id) => id < Number(before)).slice(-size);
  else if (after !== null)
    picked = units.filter((id) => id > Number(after)).slice(0, size);
  else if (around !== null) {
    const at = units.findIndex((id) => id >= Number(around));
    picked = units.slice(Math.max(0, at - 15), Math.max(0, at - 15) + size);
  } else picked = units.slice(-size);
  const chosen = new Set(picked);
  // 앞 버전은 그 사슬의 마지막 버전을 따라간다.
  const unitOf = (id: number): number => {
    const next = all.find((message) => message.replacesMessageId === id);
    return next ? unitOf(next.id) : id;
  };
  const messages = all.filter((message) => chosen.has(unitOf(message.id)));
  const low = Math.min(...picked);
  const high = Math.max(...picked);
  return asPage(
    messages,
    picked.length > 0 && units.some((id) => id < low),
    picked.length > 0 && units.some((id) => id > high),
  );
}
