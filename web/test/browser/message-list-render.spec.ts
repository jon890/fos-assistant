import type { Page } from "../../node_modules/@playwright/test/index.js";
import { conversationIdOf, expect, test } from "./fixtures.ts";
import { openStart } from "./helpers.ts";
import { asPage } from "./message-pages.ts";

/**
 * 긴 대화에서 답을 받는 동안 이미 그린 메시지 줄을 다시 그리지 않는지 본다.
 *
 * <p>React 개발 도구가 쓰는 전역 hook 으로 커밋마다 메시지 줄(`data-message-id`)을 다시 그렸는지 센다. 빌드한 서버에서도
 * 커밋 알림은 오므로 화면 코드를 바꾸지 않고 잰다. `CHAT_RENDER_MEASURE=1` 이면 CPU 를 4배 느리게 하고 스크롤과 답 받기의
 * 처리 시간을 출력한다. 수치는 비교용이라 단언하지 않는다(rule-59).
 */

const MEASURE = process.env.CHAT_RENDER_MEASURE === "1";
// 다시 그리는지는 줄 수와 무관하게 드러나므로 일반 실행은 80행으로 줄이고, 처리 시간을 재는 측정 실행만 240행을 쓴다.
const HISTORY_SIZE = MEASURE ? 240 : 80;

type CounterWindow = {
  __rowRenders: { commits: number; rows: number; ids: Set<string> };
  __push(text: string): void;
};

/** 커밋마다 메시지 줄을 다시 그렸는지 센다. 목록(`ol`) 아래에서 그 줄까지 함수 컴포넌트가 다시 돌았으면 다시 그린 줄이다. */
async function installRenderCounter(page: Page) {
  await page.addInitScript(() => {
    const counter = { commits: 0, rows: 0, ids: new Set<string>() };
    (window as unknown as CounterWindow).__rowRenders = counter;
    type Fiber = {
      tag: number;
      flags: number;
      stateNode: unknown;
      child: Fiber | null;
      sibling: Fiber | null;
      alternate: Fiber | null;
    };
    const PERFORMED_WORK = 1;
    const FUNCTION_TAGS = new Set([0, 11, 14, 15]);
    const visit = (start: Fiber) => {
      const stack: [Fiber, boolean][] = [[start, false]];
      while (stack.length > 0) {
        const [fiber, rendered] = stack.pop()!;
        let next = rendered;
        const node = fiber.stateNode;
        if (fiber.tag === 5 && node instanceof Element) {
          if (node.tagName === "OL") next = false;
          const id = node.getAttribute("data-message-id");
          if (id !== null && rendered) {
            counter.rows++;
            counter.ids.add(id);
          }
        }
        if (
          FUNCTION_TAGS.has(fiber.tag) &&
          (fiber.flags & PERFORMED_WORK) !== 0
        )
          next = true;
        // 이번 커밋에서 손대지 않은 하위 트리는 지난 커밋의 표시를 갖고 있으므로 내려가지 않는다.
        if (fiber.child && fiber.child !== fiber.alternate?.child) {
          for (
            let child: Fiber | null = fiber.child;
            child;
            child = child.sibling
          )
            stack.push([child, next]);
        }
      }
    };
    (
      window as unknown as { __REACT_DEVTOOLS_GLOBAL_HOOK__: unknown }
    ).__REACT_DEVTOOLS_GLOBAL_HOOK__ = {
      renderers: new Map(),
      supportsFiber: true,
      isDisabled: false,
      inject() {
        return 1;
      },
      checkDCE() {},
      onScheduleFiberRoot() {},
      onCommitFiberUnmount() {},
      onPostCommitFiberRoot() {},
      onCommitFiberRoot(_id: number, root: { current: Fiber }) {
        counter.commits++;
        visit(root.current);
      },
    };
  });
}

/** 질문과 답이 번갈아 오는 저장된 이력이다. 답은 목록과 코드가 든 마크다운이다. */
function history(conversationId: string) {
  const start = Date.parse("2026-11-01T00:00:00Z");
  return Array.from({ length: HISTORY_SIZE }, (_, index) => {
    const id = index + 1;
    const user = index % 2 === 0;
    return {
      id,
      role: user ? "USER" : "ASSISTANT",
      content: user
        ? `${id}번째 질문이에요. 지난번 이야기 이어서 알려 주세요.`
        : `## ${id}번째 답\n\n첫 문단이에요. **굵은 글**과 \`코드\`가 섞여 있어요.\n\n- 항목 하나\n- 항목 둘\n- 항목 셋\n\n\`\`\`ts\nconst value = ${id};\n\`\`\`\n\n마지막 문단이에요.`,
      senderName: null,
      createdAt: new Date(start + index * 60_000).toISOString(),
      executionId: user ? null : 500_000 + id,
      conversationId,
    };
  });
}

test("긴 대화에서 답을 받는 동안 이미 그린 메시지 줄을 다시 그리지 않는다 @both", async ({
  page,
}) => {
  test.setTimeout(MEASURE ? 240_000 : 90_000);
  await openStart(page);
  const composer = page.getByRole("textbox", { name: "메시지" });
  await composer.fill("첫 질문");
  await page.getByRole("button", { name: "보내기", exact: true }).click();
  await expect(
    page.getByTestId("assistant-message").locator("time"),
  ).toHaveCount(1, { timeout: 30_000 });
  const conversationId = conversationIdOf(page.url());

  // 저장된 이력을 긴 대화로 바꾸고, 답 스트림은 검사가 조각을 밀어 넣을 때까지 열어 둔다.
  await page.route(
    `**/conversations/${conversationId}/messages/page*`,
    (route) => route.fulfill({ json: asPage(history(conversationId)) }),
  );
  await installRenderCounter(page);
  await page.addInitScript((conversationId) => {
    const original = window.fetch.bind(window);
    window.fetch = (input, init) => {
      if (
        typeof input === "string" &&
        input === "/api/chat/stream" &&
        init?.method === "POST"
      ) {
        const encoder = new TextEncoder();
        const body = new ReadableStream<Uint8Array>({
          start(controller) {
            const send = (event: unknown) =>
              controller.enqueue(
                encoder.encode(`data: ${JSON.stringify(event)}\n\n`),
              );
            send({ type: "started", conversationId, executionId: 987_654 });
            (window as unknown as CounterWindow).__push = (text) =>
              send({ type: "delta", text });
          },
        });
        return Promise.resolve(
          new Response(body, {
            headers: { "Content-Type": "text/event-stream" },
          }),
        );
      }
      return original(input, init);
    };
  }, conversationId);
  await page.reload();
  await expect(page.getByTestId("assistant-message")).toHaveCount(
    HISTORY_SIZE / 2,
  );
  await expect(page.locator("main")).toHaveAttribute("aria-busy", "false");

  const cdp = await page.context().newCDPSession(page);
  if (MEASURE) {
    await cdp.send("Emulation.setCPUThrottlingRate", { rate: 4 });
    await cdp.send("Performance.enable");
  }
  const metrics = async () => {
    const { metrics } = await cdp.send("Performance.getMetrics");
    const value = (name: string) =>
      metrics.find((metric) => metric.name === name)?.value ?? 0;
    return {
      script: value("ScriptDuration"),
      layout: value("LayoutDuration") + value("RecalcStyleDuration"),
      task: value("TaskDuration"),
    };
  };
  const diff = (
    before: Awaited<ReturnType<typeof metrics>>,
    after: Awaited<ReturnType<typeof metrics>>,
  ) => ({
    scriptMs: Math.round((after.script - before.script) * 1000),
    layoutMs: Math.round((after.layout - before.layout) * 1000),
    taskMs: Math.round((after.task - before.task) * 1000),
  });
  const resetCounter = () =>
    page.evaluate(() => {
      const counter = (window as unknown as CounterWindow).__rowRenders;
      counter.commits = 0;
      counter.rows = 0;
      counter.ids.clear();
    });
  const readCounter = () =>
    page.evaluate(() => {
      const counter = (window as unknown as CounterWindow).__rowRenders;
      return {
        commits: counter.commits,
        rows: counter.rows,
        ids: [...counter.ids],
      };
    });

  // 스크롤만 하는 동안의 처리 시간과 프레임 간격이다.
  if (MEASURE) {
    await resetCounter();
    const before = await metrics();
    const frames = await page
      .getByTestId("message-scroll")
      .evaluate(async (element) => {
        const gaps: number[] = [];
        let last = performance.now();
        element.scrollTop = element.scrollHeight;
        for (let step = 0; step < 120; step++) {
          element.scrollTop -= 250;
          await new Promise(requestAnimationFrame);
          const now = performance.now();
          gaps.push(now - last);
          last = now;
        }
        gaps.sort((left, right) => left - right);
        return {
          p50: Math.round(gaps[Math.floor(gaps.length * 0.5)]),
          p95: Math.round(gaps[Math.floor(gaps.length * 0.95)]),
          over50: gaps.filter((gap) => gap > 50).length,
        };
      });
    const scroll = {
      ...diff(before, await metrics()),
      frames,
      renders: await readCounter(),
    };
    console.log(
      `[측정] 스크롤 120걸음: ${JSON.stringify({ ...scroll, renders: { commits: scroll.renders.commits, rows: scroll.renders.rows } })}`,
    );
    await page.getByTestId("message-scroll").evaluate((element) => {
      element.scrollTop = element.scrollHeight;
    });
  }

  await composer.fill("긴 답 받기 검사");
  await page.getByRole("button", { name: "보내기", exact: true }).click();
  await expect
    .poll(() =>
      page.evaluate(() => typeof (window as unknown as CounterWindow).__push),
    )
    .toBe("function");
  await expect(page.getByTestId("user-message").last()).toContainText(
    "긴 답 받기 검사",
  );
  await resetCounter();
  const before = MEASURE ? await metrics() : null;
  const DELTAS = 40;
  for (let index = 1; index <= DELTAS; index++) {
    await page.evaluate(
      (text) => (window as unknown as CounterWindow).__push(text),
      `${index}번째 조각이에요. `,
    );
  }
  await expect(page.getByTestId("assistant-message").last()).toContainText(
    `${DELTAS}번째 조각이에요.`,
  );
  const renders = await readCounter();
  if (MEASURE && before) {
    console.log(
      `[측정] 답 조각 ${DELTAS}개: ${JSON.stringify({ ...diff(before, await metrics()), commits: renders.commits, rows: renders.rows, distinctRows: renders.ids.length })}`,
    );
  }
  // 다시 그린 줄은 아직 저장되지 않은 줄(임시 문자열 id)뿐이어야 한다. 저장된 줄은 숫자 id 를 갖는다.
  expect(renders.commits).toBeGreaterThan(0);
  expect(renders.ids.filter((id) => /^\d+$/.test(id))).toEqual([]);
});
