import type { Page } from "../../node_modules/@playwright/test/index.js";
import { expect, PERSONA_AGENT_CODE } from "./fixtures.ts";

/** 모양을 훑는 검사가 함께 여는 화면이다. 누르는 자리와 큰 글자의 잘림을 본다. */
export const SCREENS = {
  "대화와 할 일": [
    "/",
    "/now",
    "/todo",
    "/todo?tab=recommend",
    "/notifications",
  ],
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
    "/settings/appearance",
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

/** 화면을 열고 다 그려질 때까지 기다린다. 읽는 중의 뼈대만 재고 통과하지 않게, 뼈대가 없고 내용이 더 바뀌지 않을 때까지 기다린다. */
export async function openScreen(page: Page, url: string) {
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
}

/**
 * 화면이 가로로 넘치는 px 다. 화면 틀은 넘친 것을 잘라 내고 본문은 세로로 스크롤하는 상자라서, 문서의 폭만 보면 본문이 넘친 것을
 * 놓친다. 창 높이의 절반이 넘는 스크롤 상자를 본문으로 보고 함께 잰다. 옆으로 밀어 보는
 * 표의 상자는 뺀다.
 */
export function horizontalOverflow(page: Page): Promise<number> {
  return page.evaluate(() => {
    const bodies = [...document.querySelectorAll("main, main *")].filter(
      (element) =>
        element.getAttribute("data-slot") !== "table-container" &&
        element.clientHeight > window.innerHeight / 2 &&
        /auto|scroll/.test(getComputedStyle(element).overflowY),
    );
    return Math.max(
      document.documentElement.scrollWidth - window.innerWidth,
      ...bodies.map((element) => element.scrollWidth - element.clientWidth),
    );
  });
}
