import assert from "node:assert/strict";
import test, { type TestContext } from "node:test";
import {
  answerFetch,
  effects,
  loadChatHook,
  skipTimers,
  withNoops,
} from "./screen-hooks.ts";

/**
 * 답장 상자와 대화 링크를 이어 누를 때 어느 메시지로 가고 언제 알리는지를 화면의 hook 을 직접 불러 본다
 * (docs/features/chat/chat-paging/design.md 「받지 않은 줄로 이동」). 스크롤한 자리는 chat-paging.spec.ts 가 본다.
 */

type Move = (
  target: { messageId: number },
  options?: { notify?: boolean },
) => Promise<string>;

const { useMessagePages } = loadChatHook<{
  useMessagePages(context: object): { moveTo: Move };
}>("use-message-pages.ts");

const ID = "11111111-2222-4333-8444-555555555555";

/** 최근 기록만 받은 대화다. 주변 조회는 번호마다 붙잡아 두고 `release` 로 푼다. */
function conversation(t: TestContext, failing: number[] = []) {
  const waits = skipTimers();
  const held = new Map<number, () => void>();
  answerFetch(t, async (path) => {
    const id = Number(new URL(path, "http://web").searchParams.get("around"));
    await new Promise<void>((resolve) => held.set(id, resolve));
    return failing.includes(id)
      ? Response.json({ code: "MESSAGE_NOT_FOUND" }, { status: 404 })
      : Response.json({
          messages: [{ id, role: "ASSISTANT", content: "답" }],
          hasOlder: true,
          hasNewer: true,
        });
  });
  const turnsRef = { current: [{ id: 80, role: "ASSISTANT", content: "답" }] };
  const jumps: number[] = [];
  let received = 0;
  const { moveTo } = useMessagePages(
    withNoops({
      pages: { ranges: [{ low: 80, high: 80 }], hasOlder: true },
      conversationIdRef: { current: ID },
      selectionVersion: { current: 0 },
      turnsRef,
      tailLow: { current: 80 },
      setTurns: () => (received += 1),
      setJumpTarget: (id: number) => jumps.push(id),
    }),
  );
  return {
    moveTo,
    jumps,
    /** 받지 못했다고 알리면 그 안내를 거둘 타이머가 걸린다. */
    notices: () => waits.length,
    received: () => received,
    release: (id: number) => held.get(id)!(),
  };
}

for (const [name, first, second] of [
  ["답장 상자 뒤에 링크", 2, 38],
  ["링크 뒤에 답장 상자", 38, 2],
  ["링크 뒤에 다른 링크", 4, 38],
] as const) {
  test(`${name}를 누르면 앞의 기록이 늦게 와도 뒤에 누른 메시지로만 간다`, async (t) => {
    const { moveTo, jumps, release, received, notices } = conversation(t);
    const early = moveTo({ messageId: first });
    const late = moveTo({ messageId: second });
    release(second);
    assert.equal(await late, "moved");
    release(first);
    assert.equal(await early, "stale");
    assert.deepEqual(jumps, [second]);
    // 늦게 온 기록도 목록에는 붙는다.
    assert.equal(received(), 2);
    assert.equal(notices(), 0);
  });
}

test("원래 메시지를 받지 못하면 알리고 다시 누르면 간다", async (t) => {
  const failing = [38];
  const { moveTo, jumps, release, notices } = conversation(t, failing);
  const missing = moveTo({ messageId: 38 });
  release(38);
  assert.equal(await missing, "missing");
  assert.equal(notices(), 1);
  assert.deepEqual(jumps, []);
  failing.length = 0;
  const again = moveTo({ messageId: 38 });
  release(38);
  assert.equal(await again, "moved");
  assert.deepEqual(jumps, [38]);
});

test("알리지 않기로 한 이동은 받지 못해도 알리지 않는다", async (t) => {
  const { moveTo, release, notices } = conversation(t, [38]);
  const missing = moveTo({ messageId: 38 }, { notify: false });
  release(38);
  assert.equal(await missing, "missing");
  assert.equal(notices(), 0);
});

test("주소로 들어온 이동은 메시지만 가리킬 때 알리고 카드로 이어 가면 알리지 않는다", () => {
  const params = { current: new URLSearchParams() };
  const { useChatPlaceEntry } = loadChatHook<{
    useChatPlaceEntry(context: object): void;
  }>("use-chat-place-entry.ts", {
    "next/navigation": {
      useSearchParams: () => params.current,
      useRouter: () => ({ replace() {} }),
      usePathname: () => `/chat/${ID}`,
    },
    "./briefing-resume": { useCatalogResumeEntry() {} },
  });
  const moves: unknown[] = [];
  for (const query of ["atMessage=38", "atMessage=38&card=task:1"]) {
    params.current = new URLSearchParams(query);
    effects.length = 0;
    useChatPlaceEntry({
      ready: true,
      paging: {
        moveTo: async (...args: unknown[]) => {
          moves.push(args);
          return "stale";
        },
      },
    });
    for (const effect of effects) effect();
  }
  assert.deepEqual(moves, [
    [{ messageId: 38 }, { notify: true }],
    [{ messageId: 38 }, { notify: false }],
  ]);
});
