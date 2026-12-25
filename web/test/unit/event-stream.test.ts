import assert from "node:assert/strict";
import { test } from "node:test";
import { newestAnswerId } from "../../src/components/chat/newest-answer.ts";
import { readEventStream, StreamSilentError } from "../../src/lib/stream.ts";

const SILENT_MS = 40;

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

test("주석 줄이 오는 동안에는 사건이 없어도 끊긴 것으로 보지 않는다", async () => {
  const stream = openStream();
  let chunks = 0;
  const reading = readEventStream(stream.response, () => {}, {
    silentMs: SILENT_MS * 5,
    onChunk: () => {
      chunks += 1;
    },
  });
  for (let sent = 0; sent < 8; sent += 1) {
    stream.send(": ping\n\n");
    await wait(SILENT_MS);
  }
  stream.close();
  await reading;
  assert.ok(chunks >= 8);
});

test("사건을 처리하는 시간은 조용한 시간으로 세지 않는다", async () => {
  const stream = openStream();
  stream.send('data: {"type":"done"}\n\n');
  stream.close();
  await readEventStream(stream.response, () => wait(SILENT_MS * 3), {
    silentMs: SILENT_MS,
  });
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
