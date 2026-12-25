/** 브라우저를 지금 조작하는 쪽이다. 서버의 `owner` 사건이 알린다. */
export type ScreenOwner = "AGENT" | "APPROVED" | "HUMAN" | "NONE";

/**
 * 사람이 입력할 수 없는 동안 얇은 줄에 보일 글이다. 사람 차례이거나 첫 `owner` 사건이 오기 전이면 null 이다.
 * 동작은 `docs/features/browser/browser-per-subtask/design.md` 의 「로그인과 화면」 이 갖는다.
 */
export function viewOnlyText(owner: ScreenOwner | null): string | null {
  switch (owner) {
    case "AGENT":
      return "비서가 이 화면을 쓰는 중이에요. 끝난 뒤 화면을 닫았다 다시 열면 입력할 수 있어요.";
    case "APPROVED":
      return "승인한 작업을 마무리하는 중이에요. 끝난 뒤 화면을 닫았다 다시 열면 입력할 수 있어요.";
    case "NONE":
      return "지금은 볼 수만 있어요. 화면을 닫았다 다시 열면 입력할 수 있어요.";
    default:
      return null;
  }
}
