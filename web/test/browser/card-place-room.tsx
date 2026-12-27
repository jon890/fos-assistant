import { useMemo, useRef, useSyncExternalStore } from "react";
import { flushSync } from "react-dom";
import { createRoot, type Root } from "react-dom/client";
import { JumpToLatest } from "@/components/chat/jump-to-latest";
import { useConversationHandoffs } from "@/components/chat/use-conversation-handoffs";
import { usePageAnchors } from "@/components/chat/use-page-anchors";
import { currentSearch, setSearch } from "./card-place-navigation.ts";

/*
 * card-place.spec.ts 가 서버 없이 띄우는 대화 화면이다. 로그인과 연결 카드, 카드를 놓고 옮기는 것(`CardDock`, `CardSlot`, `DockedCard`),
 * 스크롤(`usePageAnchors`)은 제품 코드 그대로다. 메시지와 맡긴 일 카드는 높이가 있는 상자이고, 서버의 답은 `fetch` 를 대신해 준다.
 * 무엇을 따라가고 언제 멈출지는 여기서 정하지 않는다. 받은 장면을 그리기만 한다.
 */

export const ROOM_ID = "0190f5b4-0000-7000-8000-0000000000c0";

export type RoomTask = {
  id: number;
  /** 원래 답의 번호다 */
  answer: number;
  handoffIds: string[];
  /** 그 메시지 아래로 옮긴 카드다 */
  movedAfter?: number;
};
type Row = { id: number; height: number };
export type Scene = {
  /** null 이면 아직 받지 못했다 */
  rows: Row[] | null;
  tasks: RoomTask[] | null;
  handoffs: { handoffId: string; originExecutionId: number }[];
  /** 넘기기 목록을 다시 읽게 한다. 대화 사건이 올리는 값이다 */
  revision: number;
  sending: boolean;
  /** 카드의 상태 응답이다. null 이면 답하지 않고 붙잡아 둔다 */
  states: Record<string, object> | null;
  /** 옮긴 자리가 늦게 펼쳐지는 것처럼 배치를 바꿀 때 쓴다 */
  css: string;
};

let scene: Scene;
let release: (() => void)[] = [];
const listeners = new Set<() => void>();
const posts: { url: string; body: unknown }[] = [];
let root: Root | null = null;

const NO_TASKS: RoomTask[] = [];
const PAGING = {
  pages: { ranges: [] },
  edges: [],
  edgeStatus: {},
  tailStart: null,
  openFailed: false,
  clearJump() {},
  loadEdge() {},
  moveTo() {},
} as never;

function Room() {
  const { rows, tasks, revision, sending, css } = useSyncExternalStore(
    (listener) => {
      listeners.add(listener);
      return () => void listeners.delete(listener);
    },
    () => scene,
  );
  const scrollRef = useRef<HTMLDivElement>(null);
  const contentRef = useRef<HTMLDivElement>(null);
  const cards = tasks ?? NO_TASKS;
  const attached = useMemo(
    () => new Set(cards.flatMap((card) => card.handoffIds)),
    [cards],
  );
  const shownAnswers = useMemo(
    () => new Set((rows ?? []).map((row) => row.id)),
    [rows],
  );
  const handoffs = useConversationHandoffs({
    conversationId: ROOM_ID,
    refreshKey: String(revision),
    submit() {},
    attached,
    shownAnswers,
    placesReady: rows !== null && tasks !== null,
    writable: true,
    onReopened() {},
  });
  const turns = useMemo(
    () => (rows ?? []).map(({ id }) => ({ id, role: "ASSISTANT" })),
    [rows],
  );
  const anchors = usePageAnchors({
    scrollRef,
    contentRef,
    conversationId: ROOM_ID,
    loading: rows === null,
    sending,
    streamedAnswer: sending,
    tailVersion: JSON.stringify(rows),
    cardsVersion: handoffs.loginVersion,
    tasksVersion: JSON.stringify(cards),
    placeVersion: cards
      .filter((card) => card.movedAfter !== undefined)
      .map((card) => `${card.id}>${card.movedAfter}`)
      .join(","),
    turns: turns as never,
    paging: PAGING,
    jumpTarget: null,
    onVersionChange() {},
  });
  const view = (card: RoomTask) => (
    <div key={card.id} data-testid="task-card" data-task-id={card.id}>
      <p>맡긴 일</p>
      {handoffs.attachedLoginCards(card.handoffIds)}
    </div>
  );
  return (
    <>
      <style>{css}</style>
      <div
        ref={scrollRef}
        data-testid="message-scroll"
        data-conversation-id={ROOM_ID}
        onScroll={(event) => anchors.onScroll(event.currentTarget)}
      >
        <div ref={contentRef}>
          {(rows ?? []).map((row) => (
            <div key={row.id}>
              <div data-message-id={row.id}>
                <div style={{ height: row.height }}>답 {row.id}</div>
                {handoffs.loginCardsFor(row.id)}
              </div>
              {cards
                .filter((card) => !card.movedAfter && card.answer === row.id)
                .map(view)}
              {cards
                .filter((card) => card.movedAfter === row.id)
                .map((card) => (
                  <div key={card.id} data-moved-card={card.id}>
                    {view(card)}
                  </div>
                ))}
            </div>
          ))}
        </div>
      </div>
      <JumpToLatest
        hasNewMessage={anchors.hasNewMessage}
        awayFromLatest={anchors.awayFromLatest}
        onClick={anchors.scrollToBottom}
      />
      {handoffs.dockedLogins}
    </>
  );
}

const json = (body: unknown) =>
  new Response(JSON.stringify(body), {
    headers: { "Content-Type": "application/json" },
  });

window.fetch = async (input, init) => {
  const url = String(input);
  if (url.endsWith("/handoffs")) return json(scene.handoffs);
  if (init?.method === "POST")
    posts.push({ url, body: JSON.parse(String(init.body ?? "null")) });
  const kind = url.split("/").at(-1)!;
  while (scene.states === null)
    await new Promise<void>((resolve) => release.push(resolve));
  const state = scene.states[kind];
  if (!state) throw new Error(`대역하지 않은 요청이다: ${url}`);
  return json(state);
};

function set(change: Partial<Scene>) {
  scene = { ...scene, ...change };
  flushSync(() => {
    for (const listener of listeners) listener();
  });
  if (scene.states !== null) for (const resolve of release.splice(0)) resolve();
}

/** 앞 장면의 화면을 지우고 새 화면을 처음부터 띄운다. `notice` 면 알림에서 들어온 주소다. */
function open(first: Scene, notice: boolean) {
  root?.unmount();
  release = [];
  posts.length = 0;
  scene = first;
  setSearch(notice ? `handoff=${ROOM_ID}` : "");
  root = createRoot(document.getElementById("room")!);
  flushSync(() => root!.render(<Room />));
}

const room = {
  open,
  set,
  posts: () => posts,
  search: currentSearch,
};
declare global {
  interface Window {
    room: typeof room;
  }
}
window.room = room;
