import { conversationIdOf, expect, hermesBaseUrl, test } from "./fixtures.ts";
import { startNextCondition } from "./next-condition.ts";
import { openStart, waitForStartComposer } from "./helpers.ts";
import { LONG_ACTIVITY_PROBE } from "../../../test/e2e/fake-hermes.ts";
import type { Locator } from "../../node_modules/@playwright/test/index.js";
import { asPage } from "./message-pages.ts";

async function pausedToolScript(input: string) {
  const response = await fetch((await hermesBaseUrl()) + "/__test/script", {
    method: "POST",
    body: JSON.stringify({
      input,
      output: "자리 고정 검사 답",
      events: [
        { event: "tool.started", tool: "fake-tool", preview: "started" },
        {
          event: "tool.completed",
          tool: "fake-tool",
          duration: 0.1,
          error: false,
          preview: "",
        },
      ],
      pause: true,
    }),
  });
  expect(response.ok).toBeTruthy();
}

test("진행 중인 작업 과정은 답 맨 위에서 움직이지 않고 연결이 끊기면 결과 누락을 보인다 @both", async ({
  page,
  hermes,
}, testInfo) => {
  await test.step("진행 중 블록은 답이 없을 때도 답이 흘러나올 때도 답 줄 맨 위에 있고 기본 비서 이름은 없다", async () => {
    // 답이 아직 없을 때다. 일반 실행의 도구 사건만 먼저 보내고 완료를 멈춘다.
    const pendingInput = "자리 고정 검사";
    await pausedToolScript(pendingInput);
    await hermes.holdNextRun();
    let released = false;
    try {
      await openStart(page);
      await waitForStartComposer(page);
      await page.getByRole("textbox", { name: "메시지" }).fill(pendingInput);
      await page.getByRole("button", { name: "보내기" }).click();
      await hermes.waitForHeldRun();
      const pending = page.getByTestId("pending-assistant");
      await expect(
        pending.locator('[data-testid="activity-block"][data-mode="live"]'),
      ).toBeVisible();
      await expect(pending.getByTestId("activity-signal")).toBeVisible();
      await expect(page.getByTestId("assistant-message")).toHaveCount(0);
      await expectBlockAtTop(pending);
      await hermes.releaseLongActivity();
      await hermes.releaseHeldRun();
      released = true;
      await expect(
        page
          .locator('[data-testid="activity-block"][data-mode="saved"]')
          .last(),
      ).toBeVisible({ timeout: 30_000 });
      await expect(page.getByTestId("pending-assistant")).toHaveCount(0);
    } finally {
      if (!released) {
        await hermes.releaseLongActivity();
        await hermes.releaseHeldRun();
      }
    }

    // 답이 흘러나오는 중이다. 이 입력은 첫 조각을 보낸 뒤 도구 줄을 남기고 기다린다.
    try {
      await openStart(page);
      await waitForStartComposer(page);
      await page
        .getByRole("textbox", { name: "메시지" })
        .fill(LONG_ACTIVITY_PROBE);
      await page.getByRole("button", { name: "보내기" }).click();
      const answer = page.getByTestId("assistant-message").last();
      await expect(answer.getByTestId("assistant-body")).toContainText(
        "긴 작업 과정",
      );
      await expect(
        answer.locator('[data-testid="activity-block"][data-mode="live"]'),
      ).toBeVisible();
      await expect(page.getByTestId("pending-assistant")).toHaveCount(0);
      await expectBlockAtTop(answer);
      const block = await answer
        .locator('[data-testid="activity-block"]')
        .boundingBox();
      const body = await answer.getByTestId("assistant-body").boundingBox();
      expect(body!.y, "답 본문의 top 과 블록의 bottom").toBeGreaterThanOrEqual(
        block!.y + block!.height,
      );
    } finally {
      await hermes.releaseLongActivity();
      await hermes.releaseLongActivity();
    }
  });

  await test.step("기다림 점이 있던 자리에 답이 들어와 얼굴과 첫 줄이 움직이지 않는다", async () => {
    await startNextCondition(page);
    // 도구를 쓰지 않은 답으로 만든다. 스트림에서 도구와 도우미 사건을 빼고, 저장된 답의 요약도 비운다.
    await page.route("**/api/chat/stream", async (route) => {
      const response = await route.fetch();
      const body = (await response.text())
        .split("\n\n")
        .filter((chunk) => {
          const line = chunk
            .split("\n")
            .find((candidate) => candidate.startsWith("data:"));
          if (line === undefined) return true;
          const type = (
            JSON.parse(line.slice("data:".length)) as { type?: string }
          ).type;
          return type !== "tool" && type !== "subagent";
        })
        .join("\n\n");
      await route.fulfill({ response, body });
    });
    await page.route(
      "**/api/chat/conversations/*/messages/page*",
      async (route) => {
        const response = await route.fetch();
        const turns = (await response.json()).messages as {
          role: string;
          activity: unknown;
        }[];
        for (const turn of turns)
          if (turn.role === "ASSISTANT") turn.activity = null;
        await route.fulfill({ response, json: asPage(turns) });
      },
    );
    await hermes.holdNextRun();
    let released = false;
    try {
      await openStart(page);
      await waitForStartComposer(page);
      await page.getByRole("textbox", { name: "메시지" }).fill("짧은 답");
      await page.getByRole("button", { name: "보내기" }).click();
      await hermes.waitForHeldRun();

      const pending = page.getByTestId("pending-assistant");
      const dots = pending.getByRole("status", {
        name: /답을 준비하고 있어요/,
      });
      await expect(dots).toBeVisible();
      // 기다림 줄은 4px 올라오며 등장한다. 다 올라온 뒤의 자리를 측정한다.
      await pending.evaluate((element) =>
        Promise.all(
          element.getAnimations().map((animation) => animation.finished),
        ),
      );
      // 좁은 폭에서는 답이 오면 대화 위의 에이전트 줄이 숨어 대화 영역이 통째로 올라간다. 그래서 자리는
      // 대화 영역의 위쪽에서부터 측정한다. 그 안에서 얼굴이 움직이면 이 값이 달라진다.
      const scrollTop = () =>
        page
          .getByTestId("message-scroll")
          .evaluate((element) => element.getBoundingClientRect().top);
      // 기본 대화는 기본 비서의 얼굴을 그리지 않으므로(chat-service-connection spec REQ13) 줄의 첫 요소로 잰다.
      const avatarTop = (locator: Locator) =>
        locator
          .locator("> *")
          .first()
          .evaluate((element) => element.getBoundingClientRect().top);
      const pendingBase = await scrollTop();
      const pendingAvatarOffset = (await avatarTop(pending)) - pendingBase;
      const dotsOffset =
        (await dots.evaluate(
          (element) => element.getBoundingClientRect().top,
        )) - pendingBase;

      await hermes.releaseHeldRun();
      released = true;
      const answer = page.getByTestId("assistant-message");
      await expect(answer).toHaveCount(1, { timeout: 30_000 });
      await expect(page.getByTestId("pending-assistant")).toHaveCount(0);
      // 흐르던 답은 임시 turn 으로 먼저 보이고, 끝나면 이력을 다시 읽어 저장된 turn 으로 바뀐다. 둘은 React key 가
      // 달라 요소가 통째로 새로 만들어진다. 바뀌는 동안 재면 떨어져 나가는 요소의 좌표(0)를 읽거나 이력 조회가
      // 끝나기 전에 검사가 끝난다. 시각(`time`)은 저장된 turn 에만 있으므로 그것이 뜬 뒤에 잰다.
      await expect(answer.locator("time")).toHaveCount(1);
      await expect(answer.getByTestId("activity-block")).toHaveCount(0);
      // 한 화면에 들어오는 짧은 대화라 스크롤이 움직이지 않는다.
      expect(
        await page
          .getByTestId("message-scroll")
          .evaluate((element) => element.scrollHeight <= element.clientHeight),
        "대화가 한 화면에 들어온다",
      ).toBe(true);
      const answerBase = await scrollTop();
      expect(
        (await avatarTop(answer)) - answerBase,
        "대화 영역 위에서 답 줄 얼굴까지",
      ).toBe(pendingAvatarOffset);
      const bodyOffset =
        (await answer
          .getByTestId("assistant-body")
          .evaluate((element) => element.getBoundingClientRect().top)) -
        answerBase;
      expect(
        Math.abs(bodyOffset - dotsOffset),
        `기다림 점 ${dotsOffset} 과 답 첫 줄 ${bodyOffset} 의 차이`,
      ).toBeLessThanOrEqual(4);
    } finally {
      if (!released) await hermes.releaseHeldRun();
    }
  });

  await test.step("연결이 끊기면 실패 줄은 남고 자식의 결과 누락을 보인다", async () => {
    if (testInfo.project.name !== "desktop") return;
    await startNextCondition(page);
    // 끝난 줄의 시간이 멈췄는지는 가상 시계를 넘겨 본다.
    await page.clock.install();
    await openStart(page);
    await waitForStartComposer(page);
    await page.getByRole("textbox", { name: "메시지" }).fill("첫 답");
    await page.getByRole("button", { name: "보내기" }).click();
    await expect(
      page.locator('[data-testid="activity-block"][data-mode="saved"]').last(),
    ).toBeVisible();
    // 첫 답이 끝난 뒤에 보낸다. 답이 오는 동안 보내면 대기 메시지로 쌓여 아래에서 꾸민 스트림을 지나지 않는다.
    await expect(
      page.getByTestId("composer-shell").getByRole("button", { name: "중지" }),
    ).toHaveCount(0);
    const conversationId = conversationIdOf(page.url());
    const events = [
      { type: "started", conversationId, executionId: 1 },
      { type: "tool", phase: "started", toolName: "실패 도구" },
      { type: "tool", phase: "completed", toolName: "실패 도구", failed: true },
      {
        type: "subagent",
        phase: "started",
        goal: "끝나지 않은 조사",
        subagentId: "pending",
        model: "숨길 모델",
      },
    ];
    await page.route("**/api/chat/stream", (route) =>
      route.fulfill({
        status: 200,
        contentType: "text/event-stream",
        body: events
          .map((event) => `data: ${JSON.stringify(event)}\n\n`)
          .join(""),
      }),
    );
    await page.getByRole("textbox", { name: "메시지" }).fill("연결 중단 검사");
    await page.getByRole("button", { name: "보내기" }).click();
    const block = page.locator(
      '[data-testid="activity-block"][data-mode="live"]',
    );
    await expect(page.getByTestId("turn-error")).toBeVisible();
    await expect(block.getByTestId("activity-toggle")).toHaveAttribute(
      "aria-expanded",
      "false",
    );
    const stoppedTitle = await block
      .getByTestId("activity-toggle")
      .textContent();
    await page.clock.runFor(1_200);
    expect(await block.getByTestId("activity-toggle").textContent()).toBe(
      stoppedTitle,
    );
    await block.getByTestId("activity-toggle").click();
    await expect(
      block.locator('[data-kind="tool"][data-state="failed"]'),
    ).toHaveCount(1);
    const child = block.locator(
      '[data-kind="subagent"][data-state="result-missing"]',
    );
    await expect(child).toContainText("결과를 받지 못함");
    await expect(child).not.toContainText("숨길 모델");
    await expect(child).not.toContainText("입력 ");
    await expect(child).not.toContainText("출력 ");
    await expect(block.getByTestId("activity-toggle")).toContainText(
      "끝까지 하지 못했어요",
    );
    await expect(
      block.locator('[data-kind="tool"][data-state="failed"]'),
    ).toContainText("실패");
    await page.reload();
    await expect(
      page.locator('[data-testid="activity-block"][data-mode="live"]'),
    ).toHaveCount(0);
  });
});

test("저장된 작업 과정은 걸린 시간과 도우미를 맞게 보이고 읽기 실패 뒤 다시 읽는다 @both", async ({
  page,
}, testInfo) => {
  await test.step("병렬 도우미가 거꾸로 끝나도 저장된 줄의 시간이 맞고 모델과 토큰은 보이지 않는다", async () => {
    await openStart(page);
    await waitForStartComposer(page);
    await page
      .getByRole("textbox", { name: "메시지" })
      .fill("병렬 하위 에이전트 검사");
    await page.getByRole("button", { name: "보내기" }).click();
    const block = page
      .locator('[data-testid="activity-block"][data-mode="saved"]')
      .last();
    await expect(block).toBeVisible({ timeout: 30_000 });
    await expect(block.getByTestId("activity-toggle")).toContainText(
      "그 밖의 도구 · 도우미",
    );
    await block.getByTestId("activity-toggle").click();
    await block.getByTestId("activity-group-toggle").click();
    const agents = block.locator('[data-kind="subagent"]');
    await expect(agents).toHaveCount(2);
    await expect(agents.nth(0)).toContainText("첫째 조사");
    await expect(agents.nth(0)).not.toContainText("model-first");
    await expect(agents.nth(0)).not.toContainText("입력 ");
    await expect(agents.nth(0)).not.toContainText("100");
    await expect(agents.nth(0)).toContainText("1초");
    await expect(agents.nth(1)).toContainText("둘째 조사");
    await expect(agents.nth(1)).not.toContainText("model-second");
    await expect(agents.nth(1)).not.toContainText("입력 ");
    await expect(agents.nth(1)).not.toContainText("200");
    await expect(agents.nth(1)).toContainText("2초");
    await expect(block).not.toContainText("model-first");
    await expect(block).not.toContainText("model-second");
    await expect(block).not.toContainText("입력");
    await expect(block).not.toContainText("출력");
    await expect(
      block.locator('[data-kind="tool"][data-state="failed"]'),
    ).toHaveCount(1);
  });

  await test.step("일반 대화에는 단계 없이 도구 줄이 남고 읽기 실패를 다시 시도할 수 있다", async () => {
    await startNextCondition(page);
    await openStart(page);
    await waitForStartComposer(page);
    await page.getByRole("textbox", { name: "메시지" }).fill("그냥 대화");
    await page.getByRole("button", { name: "보내기" }).click();

    const block = page
      .locator('[data-testid="activity-block"][data-mode="saved"]')
      .last();
    await expect(block).toBeVisible({ timeout: 30_000 });
    await page.route("**/api/usage/executions/*/tree", (route) =>
      route.fulfill({ status: 500, body: "{}" }),
    );
    await block.getByTestId("activity-toggle").click();
    await expect(block.getByTestId("activity-load-error")).toBeVisible();
    await page.unroute("**/api/usage/executions/*/tree");
    await block.getByRole("button", { name: "다시 읽기" }).click();
    await expect(block.locator('[data-kind="tool"]')).toHaveCount(2);
    expect(
      await page.evaluate(
        () =>
          document.documentElement.scrollWidth -
          document.documentElement.clientWidth,
      ),
    ).toBeLessThanOrEqual(0);
  });

  for (const { durationMs, duration } of [
    { durationMs: 72_000, duration: "걸린 시간 1분 12초" },
    { durationMs: 999, duration: null },
  ]) {
    await test.step(`끝난 답의 작업 과정은 수와 모델과 토큰 없이 한 줄로 접히고 펼치면 걸린 시간 ${durationMs}ms 를 ${duration ?? "그리지 않는다"}`, async () => {
      await startNextCondition(page);
      // 걸린 시간은 실행마다 달라, 저장된 답의 요약에서 그 값만 고정한다.
      await page.route(
        "**/api/chat/conversations/*/messages/page*",
        async (route) => {
          const response = await route.fetch();
          const turns = (await response.json()).messages as {
            activity: { durationMs: number | null } | null;
          }[];
          for (const turn of turns)
            if (turn.activity) turn.activity.durationMs = durationMs;
          await route.fulfill({ response, json: asPage(turns) });
        },
      );
      await openStart(page);
      await waitForStartComposer(page);
      // 이 입력의 도우미는 모델 이름과 토큰 수를 싣고 끝난다. 그 값이 대화에 나오지 않는지 본다.
      await page
        .getByRole("textbox", { name: "메시지" })
        .fill("하위 에이전트 칸 검사");
      await page.getByRole("button", { name: "보내기" }).click();

      const block = page
        .locator('[data-testid="activity-block"][data-mode="saved"]')
        .last();
      await expect(block).toBeVisible({ timeout: 30_000 });
      const toggle = block.getByTestId("activity-toggle");
      await expect(toggle).toHaveAttribute("aria-expanded", "false");
      await expect(toggle).toHaveText(
        durationMs === 72_000
          ? "작업 과정: 1분 12초 동안 작업했어요 · 그 밖의 도구 · 도우미"
          : "작업 과정: 작업했어요 · 그 밖의 도구 · 도우미",
      );
      // 접힌 내용은 높이가 움직이도록 그려 두고 숨긴다. 걸린 시간이 없는 경우에는 그 줄이 아예 없다.
      await expect(block.getByTestId("activity-duration")).toBeHidden();
      await expectNoInternalValues(block);
      expect((await toggle.boundingBox())?.height).toBeGreaterThanOrEqual(44);

      await toggle.click();
      await expect(block.locator('[data-kind="tool"]')).toHaveCount(2);
      // 저장된 줄은 목표를 보인다. 이름 칸에 온 Hermes 의 id 는 대화에 그리지 않는다.
      await expect(block.locator('[data-kind="subagent"]')).toHaveText(
        /^끝남도우미숙소 후보를 조사한다1초$/,
      );
      await expect(block.locator('[data-kind="subagent"]')).not.toContainText(
        "sa-1",
      );
      if (duration === null)
        await expect(block.getByTestId("activity-duration")).toHaveCount(0);
      else
        await expect(block.getByTestId("activity-duration")).toHaveText(
          duration,
        );
      await expect(block.getByTestId("activity-open-panel")).toHaveText(
        "자세히 보기",
      );
      await expectNoInternalValues(block);
    });
  }

  await test.step("사건 없는 자식은 저장된 줄에서 빼고 머리는 수 없이 한 줄로 보인다", async () => {
    if (testInfo.project.name !== "desktop") return;
    await startNextCondition(page);
    await openStart(page);
    await waitForStartComposer(page);
    await page
      .getByRole("textbox", { name: "메시지" })
      .fill("사건 없는 자식 검사");
    await page.getByRole("button", { name: "보내기" }).click();
    const block = page
      .locator('[data-testid="activity-block"][data-mode="saved"]')
      .last();
    await expect(block).toBeVisible({ timeout: 30_000 });
    await page.route("**/api/usage/executions/*/tree", async (route) => {
      const response = await route.fetch();
      const tree = await response.json();
      tree.root.children.push({
        ...tree.root,
        executionId: -1,
        events: [],
        children: [],
      });
      await route.fulfill({ response, json: tree });
    });
    await block.getByTestId("activity-toggle").click();
    await expect(block.locator('[data-kind="subagent"]')).toHaveCount(1);
    // 펼치면 같은 종류를 센다. 도우미는 하나라 숫자를 붙이지 않는다.
    await expect(block.getByTestId("activity-toggle")).toContainText(
      "다른 작업 2",
    );
    await expect(block.getByTestId("activity-toggle")).not.toContainText(
      "도우미 2",
    );
  });

  await test.step("작업 과정의 첫 읽기만 실패하면 누르지 않아도 다시 읽어 보인다", async () => {
    if (testInfo.project.name !== "desktop") return;
    await startNextCondition(page);
    await openStart(page);
    await waitForStartComposer(page);
    await page.getByRole("textbox", { name: "메시지" }).fill("첫 읽기 실패");
    await page.getByRole("button", { name: "보내기" }).click();

    const block = page
      .locator('[data-testid="activity-block"][data-mode="saved"]')
      .last();
    await expect(block).toBeVisible({ timeout: 30_000 });
    let calls = 0;
    await page.route("**/api/usage/executions/*/tree", (route) => {
      calls += 1;
      return calls === 1
        ? route.fulfill({ status: 502, body: "{}" })
        : route.continue();
    });
    await block.getByTestId("activity-toggle").click();
    await expect(block.locator('[data-kind="tool"]')).toHaveCount(2);
    await expect(block.getByTestId("activity-load-error")).toHaveCount(0);
    expect(calls).toBe(2);
  });
});

/**
 * 접힌 줄과 펼친 목록 어디에도 수와 모델과 토큰이 글자로 나오지 않는다.
 *
 * <p>`toContainText` 는 찾는 글의 끝 공백을 지우므로 「도구 」 같은 글은 정규식으로 찾는다.
 */
async function expectNoInternalValues(block: Locator): Promise<void> {
  for (const text of [
    /도구 [0-9]/,
    /입력 /,
    /출력 /,
    "하위 에이전트",
    "example-model",
    "z-ai/glm-5.2",
    "12,300",
  ]) {
    await expect(block).not.toContainText(text);
  }
}

/**
 * 블록이 답 줄의 맨 위에 있다. 기본 대화는 기본 비서의 이름을 그리지 않으므로(chat-service-connection spec REQ13) 이름 대신 줄의 위쪽과 비교한다.
 */
async function expectBlockAtTop(row: Locator): Promise<void> {
  await expect(row.getByTestId("answer-agent-name")).toHaveCount(0);
  // 답이 흘러나오는 동안 대화가 아래로 저절로 내려가므로, 두 자리를 따로 재면 그 사이 스크롤이 끼어 어긋난다. 한 번에 잰다.
  const places = await row.evaluate((element) => {
    const block = element.querySelector(
      '[data-testid="activity-block"][data-mode="live"]',
    );
    if (!block) return null;
    return {
      rowTop: element.getBoundingClientRect().top,
      blockTop: block.getBoundingClientRect().top,
    };
  });
  expect(places, "답 줄과 진행 중 블록의 자리").not.toBeNull();
  expect(
    places!.blockTop,
    "진행 중 블록의 top 과 답 줄의 top",
  ).toBeGreaterThanOrEqual(places!.rowTop);
}
