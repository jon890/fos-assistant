import { flushSync } from "react-dom";
import { createRoot, type Root } from "react-dom/client";
import { AvatarFigureProvider } from "@/components/agent/avatar-figure";
import { MessageList } from "@/components/chat/message-list";
import type { Turn } from "@/components/chat/message-types";

/* message-list-card.spec.ts 와 request-box.spec.ts 가 서버 없이 띄우는 메시지 목록이다. 목록은 제품 코드 그대로이고 메시지와 카드 신호만 준다. */

export type ListScene = {
  /** 답의 번호다 */
  answers: number[];
  tasksVersion: string;
  cardsVersion: string;
  waitingVersion: string;
  /** 답 아래에 그리는 맡긴 일 카드의 높이다 */
  taskHeight: number;
  /** 주면 `answers` 대신 이 메시지를 그린다 */
  turns?: Turn[];
  sending?: boolean;
  /** 답에 붙지 않아 맨 아래에 그리는, 글 칸이 있는 카드다 */
  looseCard?: boolean;
};

const PAGING = {
  pages: { ranges: [] },
  edges: [],
  edgeStatus: {},
  tailStart: 1,
  openFailed: false,
  clearJump() {},
  loadEdge() {},
  moveTo() {},
} as never;

let root: Root | null = null;
let scene: ListScene;

const ignore = () => {};

function List({
  answers,
  tasksVersion,
  cardsVersion,
  waitingVersion,
  taskHeight,
  turns,
  sending = false,
  looseCard = false,
}: ListScene) {
  return (
    <MessageList
      turns={
        turns ??
        answers.flatMap((id) => [
          {
            id: id * 2,
            role: "USER" as const,
            content: `${id}번째 부탁`,
            senderName: null,
          },
          {
            id: id * 2 + 1,
            role: "ASSISTANT" as const,
            content: `${id}번째 답이에요`,
            senderName: null,
            executionId: id,
          },
        ])
      }
      outgoing={null}
      loading={false}
      sending={sending}
      activity={null}
      conversationId={null}
      liveExpanded={false}
      onLiveExpandedChange={ignore}
      expandedOnDone={null}
      turnError={null}
      onOpenSaved={ignore}
      onOpenArtifact={ignore}
      skillCommandChips={false}
      onOpenLive={ignore}
      onRetry={ignore}
      selectedVersions={{}}
      onVersionChange={ignore}
      renderTasks={(id) =>
        id === answers.at(-1) ? (
          <li data-testid="task-card" style={{ height: taskHeight }}>
            맡긴 일
          </li>
        ) : null
      }
      looseCards={
        looseCard ? [<input key="card" aria-label="카드의 칸" />] : []
      }
      tasksVersion={tasksVersion}
      cardsVersion={cardsVersion}
      waitingVersion={waitingVersion}
      paging={PAGING}
      jumpTarget={null}
    />
  );
}

/** 답의 얼굴은 그리지 않는다 */
function Room() {
  return (
    <AvatarFigureProvider value={() => null}>
      <List {...scene} />
    </AvatarFigureProvider>
  );
}

const listRoom = {
  /** 앞 장면을 지우고 처음부터 띄운다 */
  open(first: ListScene) {
    root?.unmount();
    scene = first;
    root = createRoot(document.getElementById("room")!);
    flushSync(() => root!.render(<Room />));
  },
  set(change: Partial<ListScene>) {
    scene = { ...scene, ...change };
    flushSync(() => root!.render(<Room />));
  },
};
declare global {
  interface Window {
    listRoom: typeof listRoom;
  }
}
window.listRoom = listRoom;
