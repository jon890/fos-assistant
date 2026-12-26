import assert from "node:assert/strict";
import test, { type TestContext } from "node:test";
import {
  answerFetch,
  effects,
  loadChatHook,
  settleUntil,
  skipTimers,
  withNoops,
} from "./screen-hooks.ts";

/**
 * 도는 turn 을 언제 다시 묻고 언제 그만두는지, 스트림이 끊기면 무엇으로 끝내는지를 화면의 hook 을 직접 불러 본다
 * (docs/features/chat/chat/flow.md). 두 창과 실제 실행이 걸린 흐름은 observe-running.spec.ts 가 본다.
 */

const ID = "11111111-2222-4333-8444-555555555555";
const RUNNING = {
  running: true,
  executionId: 7,
  startedAt: "2026-12-01T00:00:00Z",
};
const NOT_RUNNING = { running: false, executionId: null, startedAt: null };
const OBSERVE_INTERVAL_MS = 3_000;
/** 끊긴 뒤 상태를 묻는 상한이다. 화면의 값과 같아야 한다. */
const RECHECK_ATTEMPTS = 40;

type Row = { id: number; role: string; content: string; executionId?: number };
const QUESTION: Row = { id: 1, role: "USER", content: "질문" };
const ANSWER: Row = {
  id: 2,
  role: "ASSISTANT",
  content: "저장된 답",
  executionId: 7,
};

const running = (body: object) => () => Response.json(body);
const failed = (status: number, code: string) => () =>
  Response.json({ code, message: "실패" }, { status });
const unreachable = (): Response => {
  throw new TypeError("닿지 못했다");
};
const page = (rows: Row[]) => () =>
  Response.json({ messages: rows, hasOlder: false, hasNewer: false });
type Answer = () => Response;

/** 물을 때마다 다음 답을 준다. 다 쓰면 마지막 답을 되풀이한다. */
function server(
  t: TestContext,
  answers: { running: Answer[]; page?: Answer[] },
) {
  const asked = { running: 0, page: 0 };
  const take = (kind: "running" | "page") => {
    const list = answers[kind] ?? [page([QUESTION])];
    return list[Math.min(asked[kind]++, list.length - 1)]!();
  };
  answerFetch(t, (path) => {
    if (path.endsWith("/running")) return take("running");
    if (path.includes("/messages/page")) return take("page");
    return Response.json({}, { status: 500 });
  });
  return asked;
}

const { useConversationObservation } = loadChatHook<{
  useConversationObservation(context: object): object;
}>("use-conversation-observation.ts");
const { useConversationHistory } = loadChatHook<{
  useConversationHistory(context: object): {
    settleInterruptedStream(
      version: number,
      savedBefore: ReadonlySet<number>,
      streamedId: string,
      handlers: object,
    ): Promise<string>;
  };
}>("use-conversation-history.ts");
const { followServerTurnOf } = loadChatHook<{
  followServerTurnOf(context: object): {
    followWhenReachable(id: string): Promise<void>;
  };
}>("follow-server-turn.ts");
const { useConversationSend } = loadChatHook<{
  useConversationSend(context: object): {
    send(ids: number[], text?: string): Promise<boolean>;
  };
}>("use-conversation-send.ts");

/** 보는 창의 hook 을 부르고 대화를 열 때의 effect 와 주기마다 묻는 effect 를 돌려준다. */
function observer(t: TestContext, observing: boolean) {
  const seen: string[] = [];
  const note =
    (name: string) =>
    (value?: unknown): void =>
      void seen.push(typeof value === "boolean" ? `${name}:${value}` : name);
  effects.length = 0;
  useConversationObservation(
    withNoops({
      initialConversationId: ID,
      selectionVersion: { current: 0 },
      turnsRef: { current: [] },
      tailLow: { current: null },
      historyReadAt: { current: 0 },
      currentExecutionId: { current: null },
      observing: observing ? { conversationId: ID, version: 0 } : null,
      setNotFound: note("setNotFound"),
      setMessagesLoading: note("setMessagesLoading"),
      beginObserving: note("beginObserving"),
      releaseObserving: note("releaseObserving"),
      reportHistoryError: note("reportHistoryError"),
      followWhenReachable: note("followWhenReachable"),
      refreshMessages: async () => {
        seen.push("refreshMessages");
        return [];
      },
    }),
  );
  const [open, poll] = effects;
  return {
    seen,
    open: () => void open!(),
    poll: () => {
      const stop = poll!();
      if (stop) t.after(stop);
    },
  };
}

test("도는 turn 이 없는 대화를 열면 한 번만 묻고 보기를 시작하지 않는다", async (t) => {
  const waits = skipTimers();
  const asked = server(t, {
    running: [running(NOT_RUNNING)],
    page: [page([QUESTION, ANSWER])],
  });
  const { seen, open, poll } = observer(t, false);
  open();
  poll();
  await settleUntil(
    () => seen.includes("setMessagesLoading:false"),
    "이력을 읽지 않았다",
  );
  assert.deepEqual(asked, { running: 1, page: 1 });
  assert.deepEqual(waits, []);
  assert.equal(seen.includes("beginObserving"), false);
});

test("도는 turn 조회가 세 번 이어 실패하면 오류 없이 보기를 거두고 다시 닿기를 기다린다", async (t) => {
  const waits = skipTimers();
  const asked = server(t, {
    running: [failed(503, "HERMES_UNAVAILABLE")],
  });
  const { seen, poll } = observer(t, true);
  poll();
  await settleUntil(
    () => seen.includes("followWhenReachable"),
    "이어 실패했는데 보기를 거두지 않았다",
  );
  assert.equal(asked.running, 3);
  assert.deepEqual(waits, [
    OBSERVE_INTERVAL_MS,
    OBSERVE_INTERVAL_MS,
    OBSERVE_INTERVAL_MS,
  ]);
  assert.deepEqual(seen, [
    "refreshMessages",
    "releaseObserving",
    "followWhenReachable",
  ]);
});

test("사이에 한 번이라도 닿으면 실패를 처음부터 센다", async (t) => {
  skipTimers();
  const down = failed(503, "HERMES_UNAVAILABLE");
  const asked = server(t, {
    running: [down, down, running({ ...RUNNING, executionId: null }), down],
  });
  const { seen, poll } = observer(t, true);
  poll();
  await settleUntil(
    () => seen.includes("releaseObserving"),
    "이어 실패했는데 보기를 거두지 않았다",
  );
  assert.equal(asked.running, 6);
});

test("보는 동안 대화가 지워지면 더 묻지 않고 대화를 찾을 수 없다는 화면으로 간다", async (t) => {
  const waits = skipTimers();
  const asked = server(t, { running: [failed(404, "CONVERSATION_NOT_FOUND")] });
  const { seen, poll } = observer(t, true);
  poll();
  await settleUntil(
    () => seen.includes("setNotFound:true"),
    "찾을 수 없다는 화면으로 가지 않았다",
  );
  assert.deepEqual(seen, ["releaseObserving", "setNotFound:true"]);
  assert.equal(asked.running, 1);
  assert.equal(waits.length, 1);
});

/** 조회가 닿지 않아 보기를 거둔 화면이다. `sending` 은 보낸 글의 응답을 기다리는 중인지다. */
function follower(sending: boolean) {
  const sentTurnToken = { current: sending ? "pending-1" : null };
  const observed: number[] = [];
  const { followWhenReachable } = followServerTurnOf(
    withNoops({
      conversationIdRef: { current: ID },
      sentTurnToken,
      autoTurn: { current: null },
      observedTurnFilter: { current: null },
      followAttempt: { current: 0 },
      selectionVersion: { current: 0 },
      turnsRef: { current: [] },
      tailLow: { current: null },
      beginObserving: (
        _id: string,
        _version: number,
        turn: { executionId: number },
      ) => observed.push(turn.executionId),
    }),
  );
  return { sentTurnToken, observed, followWhenReachable };
}

test("보기를 거둔 뒤 조회가 다시 닿으면 도는 답을 다시 본다", async (t) => {
  skipTimers();
  const asked = server(t, {
    running: [unreachable, failed(503, "SERVICE_UPDATING"), running(RUNNING)],
  });
  const { observed, followWhenReachable } = follower(false);
  await followWhenReachable(ID);
  assert.deepEqual(observed, [7]);
  assert.equal(asked.running, 3);
});

test("보낸 글의 응답을 기다리는 동안은 묻지 않다가 거절되면 도는 답을 다시 본다", async (t) => {
  const waits = skipTimers();
  const asked = server(t, { running: [running(RUNNING)] });
  const { sentTurnToken, observed, followWhenReachable } = follower(true);
  const following = followWhenReachable(ID);
  await settleUntil(() => waits.length >= 4, "주기가 지나지 않았다");
  assert.equal(asked.running, 0);
  assert.deepEqual(observed, []);
  sentTurnToken.current = null;
  await following;
  assert.deepEqual(observed, [7]);
});

/** 스트림이 끊긴 창이다. 끝낸 방식과 답이 없다고 알린 횟수를 돌려준다. */
async function interrupt() {
  const missing: unknown[] = [];
  const notFound: boolean[] = [];
  const history = useConversationHistory(
    withNoops({
      disposed: { current: false },
      conversationIdRef: { current: ID },
      currentExecutionId: { current: null },
      observedTurnFilter: { current: null },
      selectionVersion: { current: 0 },
      turnsRef: { current: [] },
      tailLow: { current: null },
      liveExpandedRef: { current: false },
      setNotFound: (value: boolean) => notFound.push(value),
    }),
  );
  const kind = await history.settleInterruptedStream(0, new Set(), "답 조각", {
    onMissing: async (rows: Row[] | null) => missing.push(rows),
  });
  return { kind, missing, notFound };
}

test("끊긴 뒤 상태 조회가 한동안 닿지 않아도 답이 저장됐으면 답으로 끝낸다", async (t) => {
  const waits = skipTimers();
  const asked = server(t, {
    running: [
      unreachable,
      unreachable,
      failed(503, "SERVICE_UPDATING"),
      running(NOT_RUNNING),
    ],
    page: [page([QUESTION, ANSWER])],
  });
  const { kind, missing } = await interrupt();
  assert.equal(kind, "answered");
  assert.deepEqual(missing, []);
  assert.deepEqual(asked, { running: 4, page: 1 });
  assert.deepEqual(waits, Array(3).fill(OBSERVE_INTERVAL_MS));
});

test("끊긴 뒤 이력 읽기가 재기동 중 오류면 다시 읽어 저장된 답으로 끝낸다", async (t) => {
  skipTimers();
  const updating = failed(503, "SERVICE_UPDATING");
  const asked = server(t, {
    running: [running(NOT_RUNNING)],
    page: [updating, updating, page([QUESTION, ANSWER])],
  });
  const { kind, missing } = await interrupt();
  assert.equal(kind, "answered");
  assert.deepEqual(missing, []);
  assert.equal(asked.page, 3);
});

test("끊긴 뒤 서버 turn 이 답 없이 끝났을 때만 답이 없다고 하고 더 묻지 않는다", async (t) => {
  skipTimers();
  const asked = server(t, {
    running: [unreachable, unreachable, running(NOT_RUNNING)],
    page: [page([QUESTION])],
  });
  const { kind, missing } = await interrupt();
  assert.equal(kind, "missing");
  assert.deepEqual(
    missing.map((rows) => (rows as Row[]).map((row) => row.id)),
    [[QUESTION.id]],
  );
  assert.equal(asked.running, 3);
});

test("끊긴 뒤 상태 조회가 끝내 닿지 않으면 상한까지만 묻고 답이 없다고 한다", async (t) => {
  skipTimers();
  const asked = server(t, { running: [unreachable] });
  const { kind, missing } = await interrupt();
  assert.equal(kind, "missing");
  assert.deepEqual(missing, [null]);
  assert.deepEqual(asked, { running: RECHECK_ATTEMPTS, page: 0 });
});

test("끊긴 뒤 대화가 지워졌으면 답이 없다고 하지 않고 대화를 찾을 수 없다는 화면으로 간다", async (t) => {
  skipTimers();
  server(t, { running: [failed(404, "CONVERSATION_NOT_FOUND")] });
  const { kind, missing, notFound } = await interrupt();
  assert.equal(kind, "gone");
  assert.deepEqual(missing, []);
  assert.deepEqual(notFound, [true]);
});

test("상태도 이력도 끝내 읽지 못하면 끊김 문구를 목록 끝에 보이고 보내기를 푼다", async (t) => {
  skipTimers();
  answerFetch(t, () => new Response("", { status: 200 }));
  const errors: string[] = [];
  const sending: boolean[] = [];
  const { send } = useConversationSend(
    withNoops({
      draft: "질문",
      sending: false,
      turns: [],
      conversationId: ID,
      agentCode: "browser",
      selectionVersion: { current: 0 },
      sentTurnToken: { current: null },
      liveExpandedRef: { current: false },
      currentExecutionId: { current: null },
      conversationIdRef: { current: ID },
      ensureConversation: async () => ID,
      setSending: (value: boolean) => sending.push(value),
      reportTurnError: (message: string) => errors.push(message),
      refreshMessages: async () => {
        throw new Error("이력을 읽지 못했다");
      },
      consumeTurnStream: async (
        _response: Response,
        _version: number,
        stream: { started: boolean },
      ) => {
        stream.started = true;
        throw new TypeError("끊긴 연결");
      },
      settleInterruptedStream: async (
        _version: number,
        _saved: unknown,
        _id: string,
        handlers: { onMissing(history: null): Promise<void> },
      ) => {
        await handlers.onMissing(null);
        return "missing";
      },
    }),
  );
  assert.equal(await send([]), true);
  assert.equal(errors.length, 1);
  assert.match(errors[0]!, /응답 연결이 끊겼어요/);
  assert.deepEqual(sending, [true, false]);
});
