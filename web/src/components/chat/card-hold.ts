import { CARD_MOVED_EVENT, onPerson, PERSON_MOVES } from "./card-dock";

/** 화면이 이 카드로 갔다는 메시지 목록 사건이다. 대상은 그 카드다. `usePageAnchors` 가 그 뒤 카드가 가려지지 않게 지킨다 */
export const CARD_SHOWN_EVENT = "chat-card-shown";

/** 알림이나 새 카드가 떠서 화면을 이 카드로 옮긴다. 카드가 뒤늦게 길어져도 아래쪽이 입력창에 가리지 않게 목록에 알린다. */
export function showCard(card: HTMLElement | null) {
  if (!card) return;
  card.scrollIntoView({ block: "nearest" });
  card.dispatchEvent(new Event(CARD_SHOWN_EVENT, { bubbles: true }));
}

/**
 * 화면이 간 카드를 지킨다. 카드는 상태를 받기 전에는 짧고, 떠 있는 입력창은 안내가 뜨면 높아진다. 다 보이던 카드가 그래서 가려지면 다시 맞추게
 * `CARD_MOVED_EVENT` 로 알린다. 화면보다 긴 카드는 목록이 위쪽을 맞춘다.
 *
 * <p>사람이 스크롤하거나 누르거나 글쇠를 치면 그만둔다. 이미 다 보이지 않던 카드는 다른 곳을 읽는 것으로 보고 옮기지 않는다.
 * 돌려준 함수를 불러도 그만둔다.
 */
export function holdCard(card: HTMLElement, scroll: HTMLElement): () => void {
  const measure = () => ({
    height: card.offsetHeight,
    /** 입력창에 가리지 않는 자리의 높이다 */
    room:
      scroll.clientHeight -
      (Number.parseFloat(getComputedStyle(scroll).scrollPaddingBottom) || 0),
  });
  let seen = measure();
  const observer = new ResizeObserver(() => {
    const before = seen;
    seen = measure();
    if (!card.isConnected) return;
    if (seen.height <= before.height && seen.room >= before.room) return;
    const top =
      card.getBoundingClientRect().top - scroll.getBoundingClientRect().top;
    if (top < 0 || top + before.height > before.room + 1) return;
    card.dispatchEvent(new Event(CARD_MOVED_EVENT, { bubbles: true }));
  });
  observer.observe(card);
  observer.observe(scroll);
  const person = new AbortController();
  const stop = () => {
    observer.disconnect();
    person.abort();
  };
  onPerson([...PERSON_MOVES, "keydown"], stop, person);
  return stop;
}
