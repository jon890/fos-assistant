import assert from "node:assert/strict";
import { test } from "node:test";
import {
  answersFailure,
  newestAnswerId,
} from "../../src/components/chat/newest-answer.ts";
import { readEventStream, StreamSilentError } from "../../src/lib/stream.ts";

const SILENT_MS = 40;
/** 조용한 시간에 읽는 쪽이 더 기다리는 1초를 더한 것보다 긴 시간이다. 이만큼 이어져야 타이머를 새로 걸지 않는 결함이 드러난다. */
const PAST_GRACE_MS = SILENT_MS + 1_200;

/** 시험이 조각을 넣고 닫는 스트림이다. 읽는 쪽이 그만두면 `cancelled` 가 참이 된다. */
function openStream() {
  let controller!: ReadableStreamDefaultController<Uint8Array>;
  const state = { cancelled: false };
  const body = new ReadableStream<Uint8Array>({
    start(created) {
      controller = created;
    },
    cancel() {
      state.cancelled = true;
    },
  });
  return {
    state,
    response: new Response(body),
    send: (text: string) => controller.enqueue(new TextEncoder().encode(text)),
    close: () => controller.close(),
  };
}

const wait = (ms: number) => new Promise((resolve) => setTimeout(resolve, ms));

test("주석 줄도 오지 않는 스트림은 정한 시간 뒤 끊긴 것으로 보고 읽기를 그만둔다", async () => {
  const stream = openStream();
  const received: unknown[] = [];
  stream.send('data: {"type":"started"}\n\n');
  await assert.rejects(
    readEventStream(stream.response, (event) => void received.push(event), {
      silentMs: SILENT_MS,
    }),
    StreamSilentError,
  );
  assert.deepEqual(received, [{ type: "started" }]);
  assert.equal(stream.state.cancelled, true);
});

test("조용한 시간이 막 지난 뒤에 쌓인 조각이 들어오면 끊긴 것으로 보지 않는다", async () => {
  const stream = openStream();
  const received: unknown[] = [];
  const reading = readEventStream(
    stream.response,
    (event) => void received.push(event),
    { silentMs: SILENT_MS },
  );
  await wait(SILENT_MS * 3);
  stream.send('data: {"type":"done"}\n\n');
  stream.close();
  await reading;
  assert.deepEqual(received, [{ type: "done" }]);
  assert.equal(stream.state.cancelled, false);
});

test("주석 줄이 오는 동안에는 사건이 없어도 끊긴 것으로 보지 않는다", async () => {
  const stream = openStream();
  let chunks = 0;
  const reading = readEventStream(stream.response, () => {}, {
    silentMs: SILENT_MS * 5,
    onChunk: () => {
      chunks += 1;
    },
  });
  const until = Date.now() + SILENT_MS * 4 + PAST_GRACE_MS;
  let sent = 0;
  while (Date.now() < until) {
    stream.send(": ping\n\n");
    sent += 1;
    await wait(SILENT_MS);
  }
  stream.close();
  await reading;
  assert.ok(chunks >= sent);
});

test("사건을 처리하는 시간은 조용한 시간으로 세지 않는다", async () => {
  const stream = openStream();
  stream.send('data: {"type":"started"}\n\n');
  let handled!: () => void;
  const handling = new Promise<void>((resolve) => (handled = resolve));
  const reading = readEventStream(
    stream.response,
    async () => {
      await wait(PAST_GRACE_MS);
      handled();
    },
    { silentMs: SILENT_MS },
  );
  // 처리가 끝난 뒤에도 스트림을 잠시 열어 둬, 다음 읽기가 실제로 기다리게 한다
  await handling;
  await wait(SILENT_MS * 2);
  stream.close();
  await reading;
});

test("가장 새 답은 저장된 답만 세고 질문과 알림 줄, 흐르는 임시 답은 세지 않는다", () => {
  assert.equal(newestAnswerId([]), 0);
  assert.equal(
    newestAnswerId([
      { id: 3, role: "ASSISTANT" },
      { id: 7, role: "ASSISTANT" },
      { id: 8, role: "USER" },
      { id: 9, role: "SYSTEM" },
      { id: "assistant-auto-1", role: "ASSISTANT" },
    ]),
    7,
  );
});

test("실패한 turn 의 답은 실행, 질문, 오류 뒤에 읽은 이력의 순서로 아는 것을 써서 가린다", () => {
  const answer = (id: number, executionId: number) => ({
    id,
    role: "ASSISTANT" as const,
    executionId,
  });
  const missed = [answer(100, 10), answer(105, 11)];
  const continued = [...missed, answer(108, 12)];
  const cases = [
    { failure: { executionId: 12, answeredUpTo: 100 }, name: "실행" },
    { failure: { questionId: 106, answeredUpTo: 100 }, name: "질문" },
    { failure: { answeredUpTo: 105 }, name: "이력" },
  ];
  for (const { failure, name } of cases) {
    assert.equal(answersFailure(missed, failure), false, `${name}: 앞 답`);
    assert.equal(
      answersFailure(continued, failure),
      true,
      `${name}: 이어진 답`,
    );
  }
  assert.equal(
    answersFailure(continued, { answeredUpTo: null }),
    false,
    "오류 뒤에 이력을 읽지 않았으면 판단하지 않는다",
  );
});
