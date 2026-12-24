"use client";

import { useEffect, useRef } from "react";
import { usePathname, useRouter, useSearchParams } from "next/navigation";
import { useCatalogResumeEntry } from "./briefing-resume";
import { answerOf } from "./task-card-navigation";
import { useStableHandler } from "./row-memo";
import { scrollToTask } from "./task-stop-actions";
import { FLOW_SEEK_EVENT } from "./todo-entry-focus";
import type { MessagePaging } from "./use-message-pages";

const PARAMS = ["at", "atMessage", "card"] as const;
const CARD_KEY = /^(task|work):\d+$/;

function numberParam(value: string | null): number | null {
  return value !== null && /^\d+$/.test(value) ? Number(value) : null;
}

/**
 * 「할 일」 화면의 「대화에서 보기」(todo-screen 설계 「대화에서 보기(PR1)」)와 새 창으로 연 대화 링크(conversation-search 설계
 * 「대화로 가는 링크」)의 진입이다. 주소의 `at`(답의 실행 번호)이나 `atMessage`(메시지 번호)와 `card`(카드 열쇠)를 처음 읽기가 끝난 뒤 읽고 지운다.
 * 같은 화면에서 다음 링크를 누르면 다시 읽는다.
 *
 * <p>받은 기록에 그 줄이 없으면 주변을 받아 열고(`openMessage`) 그 줄로 간다. 다시 생성으로 숨은 이전 버전이면 그 버전으로 바꾸는 것은
 * `jumpTo` 가 한다. 카드가 그려져 있으면 카드로 스크롤하고 맨 아래 따라가기를 멈춘다. 카드가 없으면 답 자리에 머문다. 순서는 맡긴 일 카드의
 * 「카드로 가기」(`taskCardNavigation` 의 `goTo`)와 같다.
 *
 * @returns 메시지로 가는 함수다. 답 안의 같은 대화 링크가 주소를 거치지 않고 부른다
 */
export function useChatPlaceEntry({
  ready,
  paging,
}: {
  /** 메시지와 카드 목록을 처음 읽었다 */
  ready: boolean;
  paging: MessagePaging;
}) {
  const searchParams = useSearchParams();
  const router = useRouter();
  const pathname = usePathname();
  const at = numberParam(searchParams.get("at"));
  const atMessage = numberParam(searchParams.get("atMessage"));
  const rawCard = searchParams.get("card");
  // 카드 열쇠는 `task:<번호>` 와 `work:<번호>` 뿐이다. 다른 값은 선택자에 넣지 않는다.
  const card = rawCard !== null && CARD_KEY.test(rawCard) ? rawCard : null;
  const entry = PARAMS.some((name) => searchParams.has(name));
  const place = PARAMS.map((name) => searchParams.get(name) ?? "").join("&");
  // 지금 주소에서 이미 다룬 자리다. 주소에서 지워지면 비워, 같은 링크를 다시 눌러도 간다.
  const handled = useRef<string | null>(null);
  // 몇 번째 진입인지다. 앞 링크의 기록을 늦게 받았으면 뒤에 누른 링크의 자리를 지킨다.
  const latest = useRef(0);
  // 할 일 보드 대기 카드의 「이어 하기」 가 넘긴 살아 있는 카드로 가는 것도 같은 때 한다(task-catalog spec REQ33).
  useCatalogResumeEntry(ready, paging);

  /** @returns 그사이 다른 자리를 누르지 않았는가. 받지 못했으면 답장 상자와 같이 알린다 */
  async function goTo(messageId: number, turn: number): Promise<boolean> {
    const loaded = await paging.openMessage({ messageId });
    if (latest.current !== turn) return false;
    if (loaded?.some((line) => line.id === messageId)) paging.jumpTo(messageId);
    else paging.notifyOpenFailed();
    return true;
  }
  const openPlace = useStableHandler(goTo)!;

  useEffect(() => {
    if (!entry) handled.current = null;
    if (!entry || !ready || handled.current === place) return;
    handled.current = place;
    const turn = ++latest.current;
    // 경로는 그대로라 대화 화면이 다시 만들어지지 않는다. 다른 검색어는 둔다.
    const rest = new URLSearchParams(searchParams.toString());
    for (const name of PARAMS) rest.delete(name);
    const query = rest.toString();
    router.replace(query ? `${pathname}?${query}` : pathname);

    void (async () => {
      if (atMessage !== null) {
        if (!(await openPlace(atMessage, turn))) return;
      } else if (at !== null) {
        const loaded = await paging.openMessage({ executionId: at });
        if (latest.current !== turn) return;
        // 카드로 가는 진입이면 카드가 갈 자리라 알리지 않는다.
        if (loaded === null && card === null) paging.notifyOpenFailed();
        const answer = loaded && answerOf(loaded, at);
        if (answer) paging.jumpTo(answer.id);
      }
      if (card === null) return;
      // 버전을 바꾸거나 답을 받았으면 카드가 그려진 다음 그림에서 찾는다. 답으로 옮기는 스크롤보다 뒤에 돈다.
      window.requestAnimationFrame(() =>
        window.requestAnimationFrame(() => {
          const found = document.querySelector(
            `[data-testid="task-card"][data-task-key="${card}"]`,
          );
          if (!found) return;
          document
            .querySelector('[data-testid="message-scroll"]')
            ?.dispatchEvent(new Event(FLOW_SEEK_EVENT));
          scrollToTask(card);
        }),
      );
    })();
  }, [
    entry,
    place,
    ready,
    at,
    atMessage,
    card,
    paging,
    router,
    pathname,
    searchParams,
    openPlace,
  ]);

  return (messageId: number) => void openPlace(messageId, ++latest.current);
}
