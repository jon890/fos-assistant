import { FAKE_STARTER_PROMPTS } from "../../../test/e2e/fake-hermes.ts";
import { surfaceAlpha } from "./color.ts";
import {
  CONVERSATION_URL,
  expect,
  PERSONA_AGENT_CODE,
  test,
} from "./fixtures.ts";
import { startNextCondition } from "./next-condition.ts";
import { readRoom, waitForStartComposer } from "./helpers.ts";
import type {
  Locator,
  Page,
} from "../../node_modules/@playwright/test/index.js";

/** 실제로 디코딩되는 1x1 PNG 다. 저장소에 이미지를 넣지 않으려고 바이트로 만들어 쓴다. */
const PNG_1X1 = Buffer.from(
  "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII=",
  "base64",
);

/** 가짜 Hermes 는 모든 profile 에 같은 네 추천을 답한다. 그 가운데 첫 번째다. */
const PROMPT = FAKE_STARTER_PROMPTS[0];

function composer(page: Page): Locator {
  return page.getByRole("textbox", { name: "메시지" });
}

async function expectNoHorizontalScroll(page: Page): Promise<void> {
  const overflow = await page.evaluate(
    () =>
      document.documentElement.scrollWidth -
      document.documentElement.clientWidth,
  );
  expect(overflow, "페이지가 가로로 밀린 폭(px)").toBeLessThanOrEqual(0);
}

/** 사진이 실제로 읽혔는지 본다. `toBeVisible` 만으로는 깨진 이미지도 통과한다. */
async function expectImageLoaded(locator: Locator): Promise<void> {
  await expect(locator).toBeVisible();
  await expect
    .poll(() =>
      locator.evaluate((img) => (img as HTMLImageElement).naturalWidth),
    )
    .toBeGreaterThan(0);
}

test("새 대화 화면은 인사와 추천 질문만 보이고 에이전트를 고르지 않는다 @both", async ({
  page,
}, testInfo) => {
  await test.step("새 대화 화면에 인사와 추천 질문이 보이고 에이전트 카드는 없다", async () => {
    await page.goto("/");

    await expect(
      page.getByRole("heading", {
        level: 1,
        name: /님, 무엇을 도와드릴까요\?$/,
      }),
    ).toBeVisible();
    await waitForStartComposer(page);
    // 에이전트 카드(radio 묶음)가 없다. 새 대화는 늘 기본 비서다(스펙 assistant-hub REQ4).
    await expect(page.getByRole("radio")).toHaveCount(0);
    await expect(
      page.getByRole("button", { name: PROMPT, exact: true }),
    ).toBeVisible({ timeout: 15_000 });
    await expect(composer(page)).toHaveAttribute(
      "placeholder",
      "무엇이든 물어보세요",
    );
    await composer(page).focus();
    const gap = await page.getByTestId("composer-shell").evaluate((shell) => {
      const bounds = shell.getBoundingClientRect();
      let space = Math.min(bounds.left, window.innerWidth - bounds.right);
      for (
        let parent = shell.parentElement;
        parent;
        parent = parent.parentElement
      ) {
        if (getComputedStyle(parent).overflowX === "visible") continue;
        const clip = parent.getBoundingClientRect();
        space = Math.min(
          space,
          bounds.left - clip.left,
          clip.right - bounds.right,
        );
      }
      return space;
    });
    expect(
      gap,
      "스크롤 영역이 입력창 양옆의 키보드 초점 선을 자르지 않는다",
    ).toBeGreaterThanOrEqual(4);
    await expectNoHorizontalScroll(page);
  });

  await test.step("추천 질문을 누르면 그 글로 바로 보내고 입력창의 글은 그대로 둔다", async () => {
    if (testInfo.project.name !== "desktop") return;
    await startNextCondition(page);
    await page.goto("/");
    await composer(page).fill("쓰던 글");

    await page
      .getByRole("button", { name: PROMPT, exact: true })
      .click({ timeout: 15_000 });

    await expect(page.getByTestId("user-message").last()).toContainText(PROMPT);
    await expect(page).toHaveURL(CONVERSATION_URL);
    await expect(page.getByTestId("assistant-message").last()).toBeVisible({
      timeout: 30_000,
    });
    await expect(composer(page)).toHaveValue("쓰던 글");
    // 첫 메시지 뒤에는 새 대화 화면이 사라지고 입력창이 아래로 간다.
    await expect(
      page.getByRole("button", { name: PROMPT, exact: true }),
    ).toHaveCount(0);
  });

  await test.step("주소에 다른 에이전트를 붙여 열어도 기본 비서의 새 대화다", async () => {
    if (testInfo.project.name !== "desktop") return;
    await startNextCondition(page);
    await page.goto(`/?agent=${PERSONA_AGENT_CODE}`);
    await waitForStartComposer(page);

    await composer(page).fill("주소의 에이전트 검사");
    await page.getByRole("button", { name: "보내기" }).click();
    await expect(page).toHaveURL(CONVERSATION_URL);
    await expect(page.getByTestId("assistant-message").last()).toBeVisible({
      timeout: 30_000,
    });
    const conversationId = new URL(page.url()).pathname.split("/").at(-1);
    // 보낸 대화는 기본 대화다. 대화 목록은 기본 대화를 빼므로 기본 대화를 따로 읽는다.
    const room = await readRoom();
    expect(room?.id).toBe(conversationId);
    expect(room?.agentCode).toBe("browser");
  });

  await test.step("새 대화 화면에서 @ 를 쳐도 에이전트를 고르는 목록이 뜨지 않는다", async () => {
    if (testInfo.project.name !== "desktop") return;
    await startNextCondition(page);
    await page.goto("/");

    await composer(page).fill("@빈");

    await expect(composer(page)).toHaveValue("@빈");
    await expect(
      page.getByRole("listbox", { name: "에이전트 고르기" }),
    ).toHaveCount(0);
    await waitForStartComposer(page);
  });
});

test("unmount 뒤 도착한 목록 응답은 새 화면의 선택을 덮어쓰지 않는다", async ({
  page,
}) => {
  // 이전 ChatPanel의 unmount 격리를 본다. 요청 번호 가드는 아래 Strict Mode 검사로 검증한다.
  // 요청을 제거하면 Playwright가 이미 처리된 route를 해제하므로 fetch의 응답만 보류한다.
  await page.addInitScript(() => {
    const original = window.fetch.bind(window);
    let hold = true;
    const queued: Array<(response: Response) => void> = [];
    Object.assign(window, {
      agentReads: queued,
      resumeAgentReads: () => {
        hold = false;
      },
      releaseAgentReads: () =>
        queued.forEach((resolve) => resolve(Response.json([]))),
    });
    window.fetch = (input, init) => {
      const url =
        typeof input === "string"
          ? input
          : input instanceof URL
            ? input.href
            : input.url;
      if (hold && new URL(url, location.href).pathname === "/api/agents") {
        return new Promise<Response>((resolve) => queued.push(resolve));
      }
      return original(input, init);
    };
  });
  await page.goto("/");
  await expect
    .poll(() =>
      page.evaluate(
        () =>
          (window as unknown as { agentReads: unknown[] }).agentReads.length,
      ),
    )
    .toBeGreaterThan(0);
  const places = page.getByRole("navigation", { name: "주요 화면" });
  // 다른 곳으로 떠나 ChatPanel 을 내린다.
  await places.getByRole("link", { name: "연결" }).click();
  await expect(page).toHaveURL(/\/connections$/);
  await page.evaluate(() =>
    (window as unknown as { resumeAgentReads(): void }).resumeAgentReads(),
  );
  // 「대화」 로 돌아오면 비어 있는 기본 대화가 시작 화면으로 열린다.
  await places.getByRole("link", { name: "대화" }).click();
  await waitForStartComposer(page);
  await page.evaluate(async () => {
    (window as unknown as { releaseAgentReads(): void }).releaseAgentReads();
    await new Promise(requestAnimationFrame);
  });
  await waitForStartComposer(page);
  await expect(page.getByTestId("primary-unavailable")).toHaveCount(0);
});

test("Strict Mode의 이전 요청과 finally는 다음 요청의 읽는 중 상태를 풀지 않는다", async ({
  page,
}) => {
  test.skip(
    process.env.BROWSER_WEB_SERVER !== "dev",
    "Strict Mode의 effect 재실행은 개발 서버에서 확인한다",
  );
  await page.addInitScript(() => {
    const original = window.fetch.bind(window);
    const queued: Array<(response: Response) => void> = [];
    Object.assign(window, { agentReads: queued });
    window.fetch = (input, init) => {
      const url =
        typeof input === "string"
          ? input
          : input instanceof URL
            ? input.href
            : input.url;
      if (new URL(url, location.href).pathname === "/api/agents") {
        return new Promise<Response>((resolve) => queued.push(resolve));
      }
      return original(input, init);
    };
  });
  await page.goto("/");
  const reads = () =>
    page.evaluate(
      () => (window as unknown as { agentReads: unknown[] }).agentReads.length,
    );
  await expect.poll(reads).toBe(2);
  // 이전 응답은 성공이어도 선택과 loading을 바꾸지 못한다.
  await page.evaluate(() => {
    (
      window as unknown as { agentReads: Array<(response: Response) => void> }
    ).agentReads[0](Response.json([{ code: "old", name: "이전 비서" }]));
  });
  await expect(composer(page)).toBeDisabled();
  await expect(page.getByRole("button", { name: "다시 읽기" })).toHaveCount(0);
  await expect(page.getByTestId("primary-unavailable")).toHaveCount(0);
  await page.evaluate(() => {
    (
      window as unknown as { agentReads: Array<(response: Response) => void> }
    ).agentReads[1](new Response("{}", { status: 500 }));
  });
  await expect(page.getByRole("button", { name: "다시 읽기" })).toBeVisible();
  await page.getByRole("button", { name: "다시 읽기" }).click();
  await expect.poll(reads).toBe(3);
  await page.evaluate(() => {
    (
      window as unknown as { agentReads: Array<(response: Response) => void> }
    ).agentReads[2](
      Response.json([
        {
          code: "browser",
          name: "최신 비서",
          acceptsAttachments: true,
          primary: true,
        },
      ]),
    );
  });
  await waitForStartComposer(page);
});

test("새 대화에 올린 사진은 인사를 지우지 않고 보내거나 화면을 벗어나도 남는다 @both", async ({
  page,
}, testInfo) => {
  await test.step("새 대화 화면에서 사진과 글을 보내면 입력창이 아래로 가도 사진이 메시지에 남는다", async () => {
    await page.goto("/");
    await waitForStartComposer(page);

    await page
      .getByTestId("attachment-input")
      .setInputFiles([
        { name: "start.png", mimeType: "image/png", buffer: PNG_1X1 },
      ]);
    await expect(
      page.getByTestId("attachment-previews").locator("> div"),
    ).toHaveCount(1);
    await expect(page.getByTestId("attachment-uploading")).toHaveCount(0);

    await composer(page).fill(
      `새 대화 화면 사진 검사 ${testInfo.project.name}`,
    );
    await page.getByRole("button", { name: "보내기" }).click();

    const userMessage = page.getByTestId("user-message").last();
    await expectImageLoaded(userMessage.getByTestId("message-attachment"));
    await expect(page.getByTestId("assistant-message").last()).toBeVisible({
      timeout: 30_000,
    });
    await expect(page.getByTestId("attachment-previews")).toHaveCount(0);

    // 새로 읽어도 사진이 남아 있어야 한다. 입력창이 새로 만들어졌다면 정리가 그 사진을 서버에서 지운다.
    await page.reload();
    await expectImageLoaded(
      page.getByTestId("user-message").last().getByTestId("message-attachment"),
    );
  });

  await test.step("새 대화에서 사진을 먼저 올려 빈 대화가 생겨도 인사가 그대로 보인다", async () => {
    if (testInfo.project.name !== "desktop") return;
    await startNextCondition(page);
    await page.goto("/");
    await waitForStartComposer(page);

    await page
      .getByTestId("attachment-input")
      .setInputFiles([
        { name: "lock.png", mimeType: "image/png", buffer: PNG_1X1 },
      ]);
    await expect(
      page.getByTestId("attachment-previews").locator("> div"),
    ).toHaveCount(1);
    await expect(page.getByTestId("attachment-uploading")).toHaveCount(0);

    // 빈 대화가 생겨도 메시지가 없는 동안은 새 대화 화면 모양 그대로다.
    await expect(page).toHaveURL(CONVERSATION_URL);
    await expect(
      page.getByRole("heading", { level: 1, name: /무엇을 도와드릴까요\?$/ }),
    ).toBeVisible();
    await waitForStartComposer(page);
  });

  await test.step("사진을 올려 두고 추천 질문으로 새 대화 화면을 벗어나도 사진이 입력창에 남는다", async () => {
    if (testInfo.project.name !== "desktop") return;
    await startNextCondition(page);
    await page.goto("/");
    await expect(
      page.getByRole("button", { name: PROMPT, exact: true }),
    ).toBeVisible({ timeout: 15_000 });

    await page
      .getByTestId("attachment-input")
      .setInputFiles([
        { name: "kept.png", mimeType: "image/png", buffer: PNG_1X1 },
      ]);
    const previews = page.getByTestId("attachment-previews").locator("> div");
    await expect(previews).toHaveCount(1);
    await expect(page.getByTestId("attachment-uploading")).toHaveCount(0);

    // 추천 질문은 첨부를 싣지 않는다. 새 대화 화면이 사라질 때 입력창이 새로 만들어지면 정리가 사진을 지운다.
    await page.getByRole("button", { name: PROMPT, exact: true }).click();
    await expect(page.getByTestId("assistant-message").last()).toBeVisible({
      timeout: 30_000,
    });
    await expect(
      page
        .getByTestId("user-message")
        .first()
        .getByTestId("message-attachment"),
    ).toHaveCount(0);
    await expect(previews).toHaveCount(1);

    await composer(page).fill(`남은 사진 검사 ${testInfo.project.name}`);
    await page.getByRole("button", { name: "보내기" }).click();
    await expectImageLoaded(
      page.getByTestId("user-message").last().getByTestId("message-attachment"),
    );
    await expect(page.getByTestId("attachment-previews")).toHaveCount(0);

    await page.reload();
    await expect(page.getByTestId("user-message")).toHaveCount(2);
    await expectImageLoaded(
      page.getByTestId("user-message").last().getByTestId("message-attachment"),
    );
  });
});

test("새 대화 화면의 추천 질문과 실패 안내는 바탕 그림이 비치지 않는 면에 둔다 @both", async ({
  page,
}) => {
  // 물유리의 카드 면은 두 밝기 모두 88% 이상이다. 밝기는 열기 전에 정해 색이 바뀌는 도중의 값을 재지 않는다
  const schemes = ["light", "dark"] as const;
  const expectOpaque = async (surface: Locator) => {
    await expect(surface).toBeVisible({ timeout: 15_000 });
    expect(await surfaceAlpha(surface)).toBeGreaterThan(0.85);
    await expectNoHorizontalScroll(page);
  };

  await test.step("추천 질문 칩의 면은 거의 불투명하다", async () => {
    for (const scheme of schemes) {
      await page.emulateMedia({ colorScheme: scheme });
      await page.goto("/");
      await expect(page.locator("html")).toHaveClass(
        new RegExp(`\\b${scheme}\\b`),
      );
      await expectOpaque(
        page.getByRole("button", { name: PROMPT, exact: true }),
      );
    }
  });

  await test.step("에이전트 목록을 읽지 못한 안내의 면도 거의 불투명하다", async () => {
    await page.route(
      (url) => url.pathname === "/api/agents",
      (route) => route.fulfill({ status: 500, json: {} }),
    );
    for (const scheme of schemes) {
      await page.emulateMedia({ colorScheme: scheme });
      await page.reload();
      await expect(page.locator("html")).toHaveClass(
        new RegExp(`\\b${scheme}\\b`),
      );
      await expectOpaque(
        page
          .getByRole("alert")
          .filter({ hasText: "에이전트 목록을 읽지 못했어요" }),
      );
    }
  });
});
