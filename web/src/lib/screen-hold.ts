/** 브라우저를 지금 조작하는 쪽이다. 서버의 `owner` 사건이 알린다. */
export type ScreenOwner = "AGENT" | "APPROVED" | "HUMAN" | "NONE";

/**
 * 사람이 입력할 수 없는 동안 얇은 줄에 보일 글이다. 사람 차례이거나 첫 `owner` 사건이 오기 전이면 null 이다.
 * `passed` 는 카드가 넘긴 화면이 이미 없다는 서버의 `card` 사건이다. `work` 는 지금 쓰는 일의 이름이고, 서버가 찾지 못했으면 없다.
 * 동작은 `docs/features/browser/browser-per-subtask/design.md` 의 「로그인과 화면」 이 갖는다.
 */
export function viewOnlyText(
  owner: ScreenOwner | null,
  passed: boolean,
  work?: string | null,
): string | null {
  if (owner === null || owner === "HUMAN") return null;
  // 다시 열어도 입력할 수 없는 카드다. 카드마다 단추 이름이 달라 단추를 적지 않는다.
  if (passed)
    return "넘긴 화면이 바뀌어 이 카드로는 입력할 수 없어요. 카드를 끝내고 비서에게 다시 부탁해 주세요.";
  switch (owner) {
    case "AGENT":
      return `${work ? `「${work}」 작업이` : "비서가"} 이 화면을 쓰는 중이에요. 끝난 뒤 화면을 닫았다 다시 열면 입력할 수 있어요.`;
    case "APPROVED":
      return `승인한 ${work ? `「${work}」 ` : ""}작업을 마무리하는 중이에요. 끝난 뒤 화면을 닫았다 다시 열면 입력할 수 있어요.`;
    case "NONE":
      return "지금은 볼 수만 있어요. 화면을 닫았다 다시 열면 입력할 수 있어요.";
  }
}
