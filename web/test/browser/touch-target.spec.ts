import type { Page } from "../../node_modules/@playwright/test/index.js";
import { expect, PERSONA_AGENT_CODE, test } from "./fixtures.ts";
import { touchProblems } from "./touch-targets.ts";

// 누르는 자리가 44px 이상이고 넓힌 자리가 이웃 단추를 덮지 않는지 본다(docs/features/platform/ui-redesign/spec.md 의 REQ2).
// 실패하면 보이는 모양을 둘 단추에는 `touch-area` 를, 줄로 쌓인 메뉴에는 `min-h-11` 을 준다. `covered` 는 간격을 벌린다.
// 넓힐 수 없는 자리는 touch-targets.ts 의 TOUCH_EXCEPTIONS 에 이유와 함께 적는다.

const SCREENS = {
  "대화와 할 일": ["/", "/now", "/todo", "/todo?tab=recommend"],
  "작업, 기억, 파일, 연결": [
    "/tasks",
    "/tasks/new",
    "/memory",
    "/files",
    "/files/workspace",
    "/connections",
    "/connections/demo-notes",
    "/dev-docs",
  ],
  "설정과 에이전트": [
    "/settings",
    "/settings/profile",
    "/settings/notifications",
    "/settings/briefing",
    "/settings/work-log",
    "/settings/ai-subscription",
    "/agents",
    `/agents/${PERSONA_AGENT_CODE}`,
  ],
  관리자: [
    "/admin",
    "/admin/agents",
    `/admin/agents/${PERSONA_AGENT_CODE}`,
    "/admin/connections",
    "/admin/people",
    "/admin/models",
    "/admin/usage",
    "/admin/quality",
    "/admin/instructions",
    "/admin/tools",
    "/admin/secrets",
    "/admin/task-knowledge",
  ],
};

/** 화면이 다 그려진 뒤 잰다. 읽는 중의 뼈대만 재고 통과하지 않게, 뼈대가 없고 내용이 더 바뀌지 않을 때까지 기다린다. */
async function measure(page: Page, url: string) {
  await page.goto(url);
  await expect(page.locator("main").first()).toBeAttached();
  let before = -1;
  await expect
    .poll(
      async () => {
        const [skeletons, size] = await page.evaluate(() => [
          document.querySelectorAll('[data-slot="skeleton"]').length,
          document.body.innerHTML.length,
        ]);
        const settled = skeletons === 0 && size === before;
        before = size;
        return settled;
      },
      { intervals: [400], message: `${url} 가 다 그려지지 않았다` },
    )
    .toBe(true);
  const overflow = await page.evaluate(
    () => document.documentElement.scrollWidth - window.innerWidth,
  );
  expect.soft(overflow, `${url} 가 가로로 넘친다`).toBeLessThanOrEqual(0);
  expect.soft(await touchProblems(page), `${url} 의 누르는 자리`).toEqual([]);
}

for (const [name, urls] of Object.entries(SCREENS))
  test(`${name} 화면에서 누르는 자리가 44px 이상이고 이웃 단추를 덮지 않는다 @both`, async ({
    page,
  }, testInfo) => {
    test.setTimeout(120_000);
    if (testInfo.project.name === "mobile")
      await page.setViewportSize({ width: 360, height: 800 });
    for (const url of urls) await measure(page, url);
  });

test("답을 받지 못한 질문 아래의 다시 시도와 복사, 답장 단추는 누르는 자리가 44px 이상이고 서로 덮지 않는다 @both", async ({
  page,
}, testInfo) => {
  if (testInfo.project.name === "mobile")
    await page.setViewportSize({ width: 360, height: 800 });
  await page.goto("/");
  await page.getByRole("textbox", { name: "메시지" }).fill("빈 답 두 번 검사");
  await page.getByRole("button", { name: "보내기" }).click();
  const noAnswer = page.getByTestId("no-answer");
  await expect(noAnswer).toBeVisible({ timeout: 30_000 });
  await expect(
    page.getByTestId("composer-shell").getByRole("button", { name: "중지" }),
  ).toHaveCount(0, { timeout: 30_000 });
  // 넓은 화면의 복사, 답장 단추는 말풍선에 마우스를 올려야 보인다. 보이는 상태로 함께 잰다.
  await page.getByTestId("user-message").hover();

  expect(await touchProblems(page), "답 없음 줄의 누르는 자리").toEqual([]);
});
