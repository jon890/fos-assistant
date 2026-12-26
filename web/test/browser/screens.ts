import type {
  Frame,
  Page,
  Request,
} from "../../node_modules/@playwright/test/index.js";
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
    "/admin/quality/runs",
    "/admin/quality/questions",
    "/admin/quality/deploy-checks",
    "/admin/quality/operations",
    "/admin/instructions",
    "/admin/tools",
    "/admin/secrets",
    "/admin/task-knowledge",
    "/admin/browsers",
    "/admin/workspaces",
  ],
};

/** 화면을 열고 다 그려질 때까지 기다린다. */
export async function openScreen(page: Page, url: string) {
  await untilSettled(page, url, () => page.goto(url));
}

/** 연 화면의 폭을 바꾸고 다 그려질 때까지 기다린다. 화면을 다시 열지 않고 다른 폭의 모양을 잴 때 쓴다. */
export async function resizeScreen(
  page: Page,
  size: { width: number; height: number },
) {
  await untilSettled(page, `${size.width}px 화면`, () =>
    page.setViewportSize(size),
  );
}

/**
 * 화면을 바꾸고 다 그려질 때까지 기다린다. 읽는 중의 뼈대만 재고 통과하지 않게, 받는 중인 요청과 뼈대가 없고 그림을 두 번 그려도 내용이
 * 그대로인 때까지 기다린다. 끝나지 않는 사건 스트림(`/events`)은 요청으로 세지 않는다.
 */
async function untilSettled(
  page: Page,
  name: string,
  change: () => Promise<unknown>,
) {
  const loading = new Set<Request>();
  let opening: Request | null = null;
  const started = (request: Request) => {
    if (request.isNavigationRequest() && request.frame() === page.mainFrame())
      opening = request;
    if (!new URL(request.url()).pathname.endsWith("/events"))
      loading.add(request);
  };
  const ended = (request: Request) => void loading.delete(request);
  // 새 문서로 바뀌면 앞 문서가 보내던 요청은 끝났다는 사건 없이 버려진다. 새 문서를 받는 요청만 남긴다
  const moved = (frame: Frame) => {
    if (frame !== page.mainFrame() || opening === null) return;
    for (const request of loading)
      if (request !== opening) loading.delete(request);
    opening = null;
  };
  page.on("framenavigated", moved);
  page.on("request", started);
  page.on("requestfinished", ended);
  page.on("requestfailed", ended);
  try {
    await change();
    await expect(page.locator("main").first()).toBeAttached();
    let before = -1;
    await expect
      .poll(
        async () => {
          const [skeletons, size] = await page.evaluate(async () => {
            for (let frame = 0; frame < 2; frame += 1)
              await new Promise(requestAnimationFrame);
            return [
              document.querySelectorAll('[data-slot="skeleton"]').length,
              document.body.innerHTML.length,
            ];
          });
          const quiet = skeletons === 0 && loading.size === 0;
          const settled = quiet && size === before;
          // 받는 중에 잰 내용은 다음 번의 기준으로 쓰지 않는다
          before = quiet ? size! : -1;
          return settled;
        },
        { intervals: [50], message: `${name} 가 다 그려지지 않았다` },
      )
      .toBe(true);
  } finally {
    page.off("framenavigated", moved);
    page.off("request", started);
    page.off("requestfinished", ended);
    page.off("requestfailed", ended);
  }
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
