// 리뷰 모델에 줄 PR 크기 입력(size.md)을 만든다. 크기 지적을 올릴지는 여기서 정하고, 어떻게 나눌지만 모델이 정한다.

// 앞 리뷰가 같은 지적을 이미 올렸는지 이 제목으로 안다. 지시문이 모델에게 제목을 그대로 쓰게 한다.
export const SPLIT_TITLE = "PR 이 커서 나누기를 제안한다";
export const EXCEPTION_TITLE = "크기 예외의 까닭을 확인했다";

/** PR 본문의 `크기 예외: <까닭>` 줄에서 까닭을 읽는다. 주석과 채우지 않은 틀은 예외로 보지 않는다. */
export function exceptionReason(body: string): string | null {
  const reason = /^\s*(?:[-*]\s+)?`?크기 예외:[ \t]*(\S.*?)`?\s*$/m.exec(
    body.replace(/<!--[\s\S]*?-->/g, ""),
  )?.[1];
  return !reason || /^<[^>]*>$/.test(reason) ? null : reason;
}

function order(input: SizeInput): string {
  const { size, reason, first, full, said } = input;
  if (!size)
    return "크기를 재지 못했다. 크기 지적을 올리지 않고 나머지 리뷰를 끝까지 한다.";
  if (!size.large) return "등급이 보통이다. 크기 지적을 올리지 않는다.";
  const title = reason ? EXCEPTION_TITLE : SPLIT_TITLE;
  if (!first) return "크기 지적은 첫 부분이 올린다. 여기서는 올리지 않는다.";
  if (!full && said.some((body) => body.includes(title)))
    return "앞 리뷰가 크기 지적을 이미 올렸다. 다시 올리지 않는다.";
  return reason
    ? `예외 확인. 제목은 "${title}" 이고, 작성자가 적은 까닭은 이것이다: ${reason}`
    : `나누기 제안. 제목은 "${title}" 이다.`;
}

export type SizeInput = {
  /** 재지 못했으면 null */
  size: { large: boolean; text: string } | null;
  reason: string | null;
  /** 나눈 리뷰의 첫 부분인지 */
  first: boolean;
  /** PR 전체를 보는 리뷰인지. 새 변경만 볼 때는 같은 지적을 되풀이하지 않는다. */
  full: boolean;
  /** 우리 봇이 앞서 단 리뷰의 본문 */
  said: string[];
};

export function sizeNote(input: SizeInput): string {
  return [
    "# PR 크기",
    `할 일: ${order(input)}`,
    ...(input.size ? [input.size.text] : []),
  ]
    .join("\n\n")
    .concat("\n");
}
