import { conversationIdOf, expect, setSession, test } from "./fixtures.ts";
import {
  advanceClockUntil,
  clearPrimary,
  openRoom,
  usePrimary,
} from "./helpers.ts";
import type { Page } from "../../node_modules/@playwright/test/index.js";

/** 서버가 받기 전에 잃거나 거절하는 세 방식과, 받은 뒤 잃는 두 방식이다. 나머지 조합의 판단은 chat-send-loss.test.ts 가 본다. */
type Loss = "refused" | "status" | "updating" | "accepted" | "started";
/** 손실 뒤 화면은 실행 상태를 이 주기로 다시 읽는다. 가상 시계로 앞당겨 실제 주기를 기다리지 않는다. */
const OBSERVE_INTERVAL_MS = 3_000;
type Probe = {
  loss: Loss | null;
  stream: number;
  fallback: number;
  acceptedId: string | null;
  executionId: number | null;
};

/** 송신 훅에만 손실을 전달한다. 실제 응답은 끝까지 읽어 원 실행을 유지한다. 잃는 방식은 `setLoss` 로 정한다. */
async function installLoss(page: Page) {
  await page.evaluate(() => {
    const probe: Probe = {
      loss: null,
      stream: 0,
      fallback: 0,
      acceptedId: null,
      executionId: null,
    };
    Object.assign(window, { sendProbe: probe });
    const original = window.fetch.bind(window);
    window.fetch = async (input, init) => {
      const url =
        typeof input === "string"
          ? input
          : input instanceof URL
            ? input.href
            : input.url;
      const pathname = new URL(url, location.href).pathname;
      if (pathname === "/api/chat" && init?.method === "POST") probe.fallback++;
      if (pathname !== "/api/chat/stream" || init?.method !== "POST")
        return original(input, init);
      probe.stream++;
      if (probe.loss === "refused")
        throw new TypeError("시험의 수락 전 연결 실패");
      if (probe.loss === "status")
        return Response.json(
          { code: "INTERNAL_ERROR", message: "시험이 전달한 서버 오류예요." },
          { status: 502 },
        );
      if (probe.loss === "updating")
        return Response.json(
          { code: "SERVICE_UPDATING", message: "the service is updating" },
          { status: 409 },
        );
      const response = await original(input, init);
      const reader = response.body!.getReader();
      const decoder = new TextDecoder();
      let raw = "";
      while (!raw.includes('"type":"started"') || !raw.includes("\n\n")) {
        const part = await reader.read();
        if (part.done) throw new Error("started 사건이 없다");
        raw += decoder.decode(part.value, { stream: true });
      }
      const started = raw
        .split("\n")
        .filter((line) => line.startsWith("data:"))
        .map((line) => JSON.parse(line.slice(5)))
        .find((event) => event.type === "started");
      probe.acceptedId = started.conversationId;
      probe.executionId = started.executionId;
      void (async () => {
        while (!(await reader.read()).done) {
          /* 원 응답을 소비한다. */
        }
      })();
      if (probe.loss === "accepted")
        throw new TypeError("시험의 수락 후 응답 유실");
      let emitted = false;
      const body = new ReadableStream<Uint8Array>({
        pull(controller) {
          if (emitted) {
            controller.error(new TypeError("시험의 본문 유실"));
            return;
          }
          emitted = true;
          controller.enqueue(new TextEncoder().encode(raw));
        },
      });
      return new Response(body, {
        status: response.status,
        headers: response.headers,
      });
    };
  });
}

/** 다음 보내기부터 이 방식으로 잃는다. 앞에서 센 요청 수와 실행 번호를 비운다. */
async function setLoss(page: Page, loss: Loss) {
  await page.evaluate((next) => {
    Object.assign((window as unknown as { sendProbe: Probe }).sendProbe, {
      loss: next,
      stream: 0,
      fallback: 0,
      acceptedId: null,
      executionId: null,
    });
  }, loss);
}

async function probe(page: Page): Promise<Probe> {
  return page.evaluate(
    () => (window as unknown as { sendProbe: Probe }).sendProbe,
  );
}

function messageBox(page: Page) {
  return page.getByRole("textbox", { name: "메시지" });
}

function composerButton(page: Page, name: string) {
  return page.getByTestId("composer-shell").getByRole("button", { name });
}

/** 저장된 메시지 번호와 실행 번호를 센다. 본문이나 시각으로 대화를 추측하지 않는다. */
async function stored(page: Page, id: string) {
  const response = await page.request.get(
    `/api/chat/conversations/${id}/messages/page`,
  );
  expect(response.ok()).toBeTruthy();
  const { messages } = (await response.json()) as {
    messages: Array<{
      id: number;
      role: string;
      executionId: number | null;
    }>;
  };
  const pending = await page.request.get(
    `/api/chat/conversations/${id}/pending`,
  );
  expect(pending.ok()).toBeTruthy();
  return {
    questions: messages
      .filter((message) => message.role === "USER")
      .map((message) => message.id),
    executions: [
      ...new Set(
        messages
          .map((message) => message.executionId)
          .filter((id) => id !== null),
      ),
    ],
    answers: messages.filter((message) => message.role === "ASSISTANT").length,
    pending: (await pending.json()).items.length,
  };
}

/**
 * 검사 사용자가 만든 에이전트를 그 사용자의 기본 비서로 둔다. 새 대화는 기본 비서로만 열리고(스펙 assistant-hub REQ4), 검사
 * 사용자는 허용 목록 없이 들어와 기본 비서가 없다.
 */
let ownAgent = "";
test.beforeEach(async ({ context, page, isolatedMember }) => {
  await setSession(context, isolatedMember);
  const created = await page.request.post("/api/agents", {
    data: { name: "전송 안전 비서" },
  });
  expect(created.status()).toBe(201);
  ownAgent = ((await created.json()) as { code: string }).code;
  await usePrimary(isolatedMember.email, ownAgent);
});
test.afterEach(async ({ context, page, isolatedMember }) => {
  await setSession(context, isolatedMember);
  await clearPrimary(isolatedMember.email);
  expect((await page.request.delete(`/api/agents/${ownAgent}`)).status()).toBe(
    204,
  );
});

test("서버가 받기 전에 끊기거나 거절하면 다시 보내거나 대기시키지 않고 글과 까닭을 남긴다", async ({
  page,
}) => {
  await page.goto("/");
  await installLoss(page);
  const losses: [Loss, string | RegExp][] = [
    ["refused", /응답 연결이 끊겼어요/],
    ["status", "시험이 전달한 서버 오류예요."],
    // 무중단 배포 스펙 REQ1. 대화 잠금(`CONVERSATION_BUSY`)과 달리 업데이트 중 거절은 대기 메시지로 넣지 않는다.
    ["updating", "업데이트 중이에요. 잠시 뒤 다시 보내 주세요."],
  ];
  for (const [loss, message] of losses)
    await test.step(loss, async () => {
      const text = `수락 전 손실 ${loss}`;
      await setLoss(page, loss);
      await messageBox(page).fill(text);
      await composerButton(page, "보내기").click();
      await expect(page.getByText(message)).toBeVisible();
      await expect(messageBox(page)).toHaveValue(text);
      await expect(page.getByTestId("queued-bubble")).toHaveCount(0);
      expect(await probe(page)).toMatchObject({ stream: 1, fallback: 0 });
      expect(await stored(page, conversationIdOf(page.url()))).toEqual({
        questions: [],
        executions: [],
        answers: 0,
        pending: 0,
      });
    });
});

test("서버가 받은 뒤 응답을 잃으면 다시 보내지 않고 도는 실행을 이어 보아 답 하나를 보인다", async ({
  page,
  isolatedMember,
  hermes,
}) => {
  const id = await openRoom(isolatedMember.email);
  await page.clock.install();
  await page.goto(`/chat/${id}`);
  await installLoss(page);
  let before = await stored(page, id);
  expect(before.questions).toEqual([]);
  for (const loss of ["accepted", "started"] as const)
    await test.step(loss, async () => {
      const turns = before.questions.length + 1;
      await setLoss(page, loss);
      await hermes.holdNextRun();
      try {
        await messageBox(page).fill(`수락 뒤 손실 ${loss}`);
        await composerButton(page, "보내기").click();
        await hermes.waitForHeldRun();
        await expect(composerButton(page, "중지")).toBeEnabled();
        await expect.poll(async () => (await probe(page)).acceptedId).toBe(id);
        const { executionId } = await probe(page);
        // 별도 POST 를 보내면 질문이나 대기 행이 하나 더 생긴다.
        const held = await stored(page, id);
        expect(held.questions).toHaveLength(turns);
        expect(held.pending).toBe(0);
        const running = await page.request.get(
          `/api/chat/conversations/${id}/running`,
        );
        expect(await running.json()).toMatchObject({
          running: true,
          executionId,
        });
        await messageBox(page).fill("이어 쓸 글");
        await hermes.releaseHeldRun();
        await advanceClockUntil(
          page,
          OBSERVE_INTERVAL_MS,
          async () =>
            (await page.getByTestId("assistant-message").count()) === turns,
          "서버 실행이 끝난 뒤 다시 읽은 답",
        );
        await expect(composerButton(page, "중지")).toHaveCount(0);
        const after = await stored(page, id);
        expect(after).toEqual({
          questions: held.questions,
          executions: [...before.executions, executionId],
          answers: turns,
          pending: 0,
        });
        expect(await probe(page)).toMatchObject({ stream: 1, fallback: 0 });
        expect(conversationIdOf(page.url())).toBe(id);
        await expect(messageBox(page)).toHaveValue("이어 쓸 글");
        await expect(page.getByTestId("user-message")).toHaveCount(turns);
        before = after;
      } finally {
        await hermes.releaseHeldRun();
      }
    });
});

test("같은 화면 사건에서 두 번 보내도 송신을 한 번만 하고 빈 대화를 새로 만들지 않는다", async ({
  page,
}) => {
  await page.goto("/");
  const counts = { creates: 0, stream: 0, fallback: 0 };
  let requestedId: string | null = null;
  page.on("request", (request) => {
    if (request.method() !== "POST") return;
    const pathname = new URL(request.url()).pathname;
    if (pathname === "/api/chat/conversations") counts.creates++;
    if (pathname === "/api/chat") counts.fallback++;
    if (pathname === "/api/chat/stream") {
      counts.stream++;
      requestedId = request.postDataJSON().conversationId;
    }
  });
  await page.getByRole("textbox", { name: "메시지" }).fill("한 번 보내는 질문");
  await page.getByTestId("composer-shell").evaluate((shell) => {
    const form = shell.closest("form")!;
    form.requestSubmit();
    form.requestSubmit();
  });
  await expect(page.getByTestId("assistant-message")).toHaveCount(1);
  // 기본 대화에는 이미 대화 식별자가 있어 빈 대화를 만들지 않는다.
  expect(counts).toEqual({ creates: 0, stream: 1, fallback: 0 });
  expect(requestedId).toBe(conversationIdOf(page.url()));
  // 답은 저장되기 전에 화면에 먼저 보인다. 서버 실행이 끝난 뒤에 저장된 것을 읽는다.
  await expect
    .poll(async () => {
      const response = await page.request.get(
        `/api/chat/conversations/${requestedId}/running`,
      );
      expect(response.ok()).toBeTruthy();
      return (await response.json()).running;
    })
    .toBe(false);
  const result = await stored(page, requestedId!);
  expect(result.questions).toHaveLength(1);
  expect(result.executions).toHaveLength(1);
  expect(result.pending).toBe(0);
});
