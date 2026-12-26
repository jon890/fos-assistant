import { expect, PERSONA_AGENT_CODE, test } from "./fixtures.ts";
import type {
  Page,
  Request,
  Route,
} from "../../node_modules/@playwright/test/index.js";

/** RSC 요청이면 참이다. 화면을 옮기는 요청과 미리 읽기가 모두 해당하고 정적 자원과 API 호출은 걸러진다. */
function isRscRequest(request: Request): boolean {
  return (
    request.headers()["rsc"] === "1" ||
    new URL(request.url()).searchParams.has("_rsc")
  );
}

/** RSC 로 화면을 옮기는 요청만 참이다. 정적 자원과 API 호출, 미리 읽기는 걸러진다. */
function isRscNavigationRequest(request: Request): boolean {
  if (request.headers()["next-router-prefetch"]) return false;
  return isRscRequest(request);
}

/** 탭 바나 옆 막대의 네 곳 링크다. 정확한 이름으로 찾는다. */
function mainNavLink(page: Page, name: string) {
  return page
    .getByRole("navigation", { name: "주요 화면" })
    .getByRole("link", { name, exact: true });
}

/** 화면 틀에 하나뿐인 「이동하는 중」 낭독기 안내 영역이다. */
function sidebarStatus(page: Page) {
  return page.getByTestId("nav-status");
}

test("화면을 옮기거나 조회하는 동안 내용과 같은 폭의 뼈대나 대기 표시를 바로 보인다 @both", async ({
  page,
  hermes,
}, testInfo) => {
  await test.step("네 곳 사이를 옮기는 동안 단추는 그대로이고 본문 자리에 대기 표시가 보인다", async () => {
    let releaseRequest: () => void = () => {};
    const heldUntilReleased = new Promise<void>((resolve) => {
      releaseRequest = resolve;
    });
    const isTargetPath = (url: URL) => url.pathname === "/connections";
    // 미리 읽기까지 붙잡아 목적지를 아직 받지 못한 상태로 누른다. 빌드한 서버는 화면에 보이는 링크를 미리
    // 읽는데, 그 결과에 loading 화면이 들어 있으면 누르자마자 그 화면으로 옮겨 이동하는 중 표시가 켜지지
    // 않는다. 표시는 목적지를 아직 받지 못했을 때를 위한 것이다. 링크가 보이기 전에 붙잡도록 먼저 건다.
    await page.route(isTargetPath, async (route: Route) => {
      if (isRscRequest(route.request())) await heldUntilReleased;
      await route.continue();
    });
    await page.goto("/");

    const status = sidebarStatus(page);
    const pendingBody = page.getByTestId("nav-pending-body");
    try {
      const link = mainNavLink(page, "연결");
      await expect(link).toBeVisible();
      const before = await link.boundingBox();
      const mainBox = await page.locator("main").boundingBox();
      await link.click();

      // 이동하는 중인 것을 낭독기 안내로 확인한 뒤에 단추와 본문을 본다. 시간을 기다리지 않는다.
      await expect(status).toHaveText("이동하는 중");
      await expect(pendingBody).toBeVisible();
      const during = await link.boundingBox();
      expect(during).toEqual(before);
      // 대기 표시는 본문 자리를 덮는다. 탭 바나 옆 막대 위에 놓이지 않는다.
      const pendingBox = await pendingBody.boundingBox();
      expect(pendingBox).toEqual(mainBox);
      await expect(link.locator("svg")).toHaveCount(1);

      releaseRequest();
      await expect(
        page.getByRole("heading", { name: "외부 서비스 연결", exact: true }),
      ).toBeVisible();
      await expect(pendingBody).toHaveCount(0);
      await expect(status).toHaveText("");
    } finally {
      releaseRequest();
      await page.unroute(isTargetPath);
    }
  });

  await test.step("설정 목록에서 묶음 링크를 누르면 대기 표시가 목록 화면에서도 보인다", async () => {
    if (testInfo.project.name !== "desktop") return;
    await page.unrouteAll({ behavior: "ignoreErrors" });
    let releaseRequest: () => void = () => {};
    const heldUntilReleased = new Promise<void>((resolve) => {
      releaseRequest = resolve;
    });
    const isTargetPath = (url: URL) => url.pathname === "/settings/appearance";
    // `/settings` 는 본문을 숨기고 묶음 목록만 보인다. 본문만 덮으면 대기 표시가 함께 숨는다.
    await page.route(isTargetPath, async (route: Route) => {
      if (isRscRequest(route.request())) await heldUntilReleased;
      await route.continue();
    });
    await page.goto("/settings");

    const pendingBody = page.getByTestId("nav-pending-body");
    try {
      await page
        .getByRole("navigation", { name: "설정 메뉴" })
        .getByRole("link", { name: "화면 모양" })
        .click();
      await expect(sidebarStatus(page)).toHaveText("이동하는 중");
      await expect(pendingBody).toBeVisible();

      releaseRequest();
      await expect(page).toHaveURL(isTargetPath);
      await expect(pendingBody).toHaveCount(0);
    } finally {
      releaseRequest();
      await page.unroute(isTargetPath);
    }
  });

  await test.step("뼈대의 폭이 내용이 온 뒤 바깥 틀의 폭과 같다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    await page.goto("/agents");

    await hermes.holdNextSoul();
    try {
      await page.locator(`a[href="/agents/${PERSONA_AGENT_CODE}"]`).click();

      // 같은 자리(main 바로 아래 첫 칸)가 뼈대에서 내용으로 바뀐다. 로딩 중에는 뼈대의 바깥 틀이고,
      // 내용이 오면 PersonaEditor 의 바깥 틀이다.
      const container = page.locator("main > div").first();
      await expect(container).toHaveAttribute("data-testid", "page-skeleton");
      const skeletonBox = await container.boundingBox();

      await hermes.releaseHeldSoul();

      await expect(
        page.getByRole("textbox", { name: "성격 비서 성격" }),
      ).toBeVisible();
      const editorBox = await container.boundingBox();

      expect(skeletonBox).not.toBeNull();
      expect(editorBox).not.toBeNull();
      expect(
        Math.abs((skeletonBox?.width ?? 0) - (editorBox?.width ?? 0)),
      ).toBeLessThanOrEqual(1);
    } finally {
      await hermes.releaseHeldSoul();
    }
  });

  await test.step("에이전트 목록은 조회 중에도 화면에 맞는 뼈대를 곧바로 보인다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    await page.addInitScript(() => {
      const record = () => {
        const skeleton = document.querySelector<HTMLElement>(
          'main [data-testid="page-skeleton"]',
        );
        if (skeleton) {
          (window as Window & { agentSkeleton?: string }).agentSkeleton =
            skeleton.outerHTML;
        }
      };
      new MutationObserver(record).observe(document, {
        childList: true,
        subtree: true,
      });
    });

    await page.goto("/admin/agents");
    await expect(
      page.getByRole("heading", { name: "에이전트", exact: true }),
    ).toBeVisible();
    const skeleton = await page.evaluate(
      () => (window as Window & { agentSkeleton?: string }).agentSkeleton,
    );
    expect(skeleton).toContain("max-w-4xl");
    expect(skeleton).toContain("h-[46.875rem]");

    // 일반 화면은 ADMIN 에게도 같은 크기의 뼈대를 보인다.
    await page.goto("/agents");
    await expect(
      page.getByRole("heading", { name: "에이전트", exact: true }),
    ).toBeVisible();
    const memberSkeleton = await page.evaluate(
      () => (window as Window & { agentSkeleton?: string }).agentSkeleton,
    );
    // 일반 화면의 뼈대는 화면 머리 틀이 그린다. 제목이 그대로 보이고 폭이 다른 화면과 같다.
    expect(memberSkeleton).toContain("max-w-4xl");
    expect(memberSkeleton).toContain(">에이전트</h1>");
    expect(memberSkeleton).not.toContain("h-[46.875rem]");
  });
});

test("화면을 옮기면 이전 제목이 사라지고 네 곳 링크는 이름과 자리를 지킨다", async ({
  page,
  hermes,
}, testInfo) => {
  await test.step("화면을 옮기면 뼈대가 먼저 보이고 이전 화면의 제목은 사라진다", async () => {
    await page.goto("/agents");
    await expect(
      page.getByRole("heading", { name: "에이전트", exact: true }),
    ).toBeVisible();

    await hermes.holdNextSoul();
    try {
      await page.locator(`a[href="/agents/${PERSONA_AGENT_CODE}"]`).click();

      await expect(page.getByTestId("page-skeleton")).toBeVisible();
      await expect(page.getByRole("heading", { name: "에이전트" })).toHaveCount(
        0,
      );

      await hermes.releaseHeldSoul();

      await expect(page.getByTestId("page-skeleton")).toHaveCount(0);
      await expect(
        page.getByRole("textbox", { name: "성격 비서 성격" }),
      ).toBeVisible();
    } finally {
      await hermes.releaseHeldSoul();
    }
  });

  await test.step("기본 대화에서 「대화」 를 다시 누르면 옮기지 않는다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    const response = await page.request.post("/api/chat", {
      data: {
        text: `같은 대화 재클릭 검사 ${testInfo.project.name} ${Date.now()}`,
        agentCode: "browser",
      },
    });
    expect(response.ok()).toBeTruthy();
    const { conversationId } = (await response.json()) as {
      conversationId: string;
    };

    await page.goto(`/chat/${conversationId}`);
    await expect(page.getByTestId("assistant-message").first()).toBeVisible({
      timeout: 30_000,
    });

    const rscPaths: string[] = [];
    const recordRsc = (request: Request) => {
      if (isRscNavigationRequest(request))
        rscPaths.push(new URL(request.url()).pathname);
    };
    page.on("request", recordRsc);

    try {
      const chatLink = mainNavLink(page, "대화");
      await chatLink.click();
      await expect(page.getByTestId("nav-pending-body")).toHaveCount(0);
      await expect(page).toHaveURL(new RegExp(`/chat/${conversationId}$`));
      await expect(sidebarStatus(page)).toHaveText("");

      // 기준점: 뒤이어 다른 화면으로 옮기는 요청이 나간 것을 본 뒤에 판정한다.
      // 같은 대화로 가는 요청이 나갔다면 그보다 먼저 나갔을 것이다.
      const nextRequest = page.waitForRequest(
        (request) =>
          isRscNavigationRequest(request) &&
          new URL(request.url()).pathname === "/connections",
      );
      await mainNavLink(page, "연결").click();
      await nextRequest;

      expect(rscPaths).not.toContain(`/chat/${conversationId}`);
      expect(rscPaths).not.toContain("/");
    } finally {
      page.off("request", recordRsc);
    }
  });

  await test.step("네 곳 링크의 이름이 그대로 맞는다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    await page.goto("/");
    // 링크 안에는 아이콘과 이름만 있다. 지금 검사들이 쓰는 이름이 그대로 맞아야 한다.
    for (const name of ["대화", "보관함", "연결"])
      await expect(mainNavLink(page, name)).toBeVisible();
    // 「할 일」 은 열린 할 일이 있으면 점과 함께 이름에도 알린다(todo-screen spec DECISION9).
    await expect(
      page
        .getByRole("navigation", { name: "주요 화면" })
        .getByRole("link", { name: /^할 일(, 볼 것이 있어요)?$/ }),
    ).toBeVisible();
    await expect(mainNavLink(page, "에이전트 관리")).toHaveCount(0);
  });
});
