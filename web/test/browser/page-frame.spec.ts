import {
  expect,
  hideOnboarding,
  PERSONA_AGENT_CODE,
  setSession,
  test,
  waitForStreamedContentAfterLoad,
} from "./fixtures.ts";
import { TEST_EMAIL } from "./settings.ts";
import type { Page, Route } from "../../node_modules/@playwright/test/index.js";

// 메뉴에서 여는 화면이 같은 머리 틀과 같은 안내를 쓰는지 본다(docs/features/chat/app-shell/spec.md 의 REQ19, REQ20).

/** 메뉴의 할 일, 보관함, 연결에서 여는 화면이다. */
const SCREENS = [
  { url: "/agents", title: "에이전트", action: true },
  {
    url: "/connections",
    title: "외부 서비스 연결",
    action: false,
  },
  { url: "/todo", title: "할 일", action: false },
  { url: "/files", title: "파일 공간", action: true },
  { url: "/memory", title: "기억", action: true },
] as const;

type Box = { x: number; y: number; width: number; height: number };

function frame(page: Page) {
  return page.locator('main [data-slot="page-frame"]');
}

/** 요소의 자리를 잰다. 본문이 갈아 끼워지는 사이에는 자리가 없으므로 읽힐 때까지 기다린다. */
async function boxOf(page: Page, selector: string): Promise<Box> {
  const target = frame(page).locator(selector).first();
  let box: Box | null = null;
  await expect
    .poll(async () => (box = await target.boundingBox()), {
      message: `${selector} 의 자리를 읽지 못했다`,
    })
    .not.toBeNull();
  return box!;
}

function overlaps(a: Box, b: Box): boolean {
  return (
    a.x < b.x + b.width &&
    b.x < a.x + a.width &&
    a.y < b.y + b.height &&
    b.y < a.y + a.height
  );
}

/** 화면을 열어 제목, 본문, 주 단추의 자리를 잰다. 페이지가 가로로 넘치지 않는지도 함께 본다. */
async function measure(page: Page, screen: (typeof SCREENS)[number]) {
  await page.goto(screen.url);
  await expect(
    frame(page).getByRole("heading", {
      level: 1,
      name: screen.title,
      exact: true,
    }),
  ).toBeVisible();
  // 기억 화면은 승인한 시안의 제목과 옮겨 오기 단추만 둔다.
  if (screen.url !== "/memory") {
    await expect(
      frame(page).locator('[data-slot="page-description"]'),
      `${screen.title} 에 한 줄 설명이 없다`,
    ).toBeVisible();
  }
  // 불러오는 중에도 같은 제목이 단추 없이 보인다. 단추가 뜬 뒤에 재야 같은 화면의 자리를 견준다
  const actionSlot = frame(page).locator('[data-slot="page-action"]');
  await expect(actionSlot, `${screen.title} 의 주 단추 자리`).toHaveCount(
    screen.action ? 1 : 0,
  );
  const title = await boxOf(page, "h1");
  const body = await boxOf(page, '[data-slot="page-body"]');
  const action = screen.action
    ? await boxOf(page, '[data-slot="page-action"]')
    : null;
  const overflow = await page.evaluate(
    () =>
      document.documentElement.scrollWidth -
      document.documentElement.clientWidth,
  );
  expect(overflow, `${screen.title} 화면이 가로로 넘친다`).toBeLessThanOrEqual(
    0,
  );
  return { title, body, action };
}

test("읽는 중, 실패, 빈 목록에도 제목과 안내가 같은 모양이고 좁은 폭에서 겹치지 않는다 @both", async ({
  page,
}, testInfo) => {
  for (const list of CLIENT_LISTS) {
    await test.step(`${list.url} 은 읽는 중, 불러오기 실패, 빈 목록에 같은 모양의 안내를 보인다`, async () => {
      await page.unrouteAll({ behavior: "ignoreErrors" });
      let mode: "hold" | "fail" | "ok" = "hold";
      let release: () => void = () => {};
      const held = new Promise<void>((resolve) => {
        release = resolve;
      });
      const matches = (url: URL) => url.pathname === list.api;
      await page.route(matches, async (route: Route) => {
        if (route.request().method() !== "GET") return route.fallback();
        if (mode === "hold") await held;
        if (mode === "fail")
          return route.fulfill({
            status: 500,
            json: { code: "INTERNAL", message: "x" },
          });
        return route.fulfill({ json: list.empty });
      });
      try {
        await page.goto(list.url);
        const heading = frame(page).getByRole("heading", {
          level: 1,
          name: list.title,
          exact: true,
        });
        const area =
          "area" in list ? frame(page).getByTestId(list.area) : frame(page);
        // 읽는 중: 머리는 그대로이고 본문에 뼈대가 보인다.
        await expect(heading).toBeVisible();
        await expect(
          area.getByRole("status").filter({ hasText: "불러오는 중이에요" }),
        ).toBeVisible();
        const body = await boxOf(page, '[data-slot="page-body"]');

        mode = "fail";
        release();
        const failure = area.locator('[data-slot="load-failure"]');
        await expect(failure).toBeVisible();
        await expect(failure).toHaveAttribute("role", "alert");
        await expect(heading).toBeVisible();
        await expect(
          area.getByRole("status").filter({ hasText: "불러오는 중이에요" }),
        ).toHaveCount(0);
        const failureBox = (await failure.boundingBox())!;
        expect(
          Math.abs(failureBox.x - body.x),
          "실패 안내의 왼쪽 끝",
        ).toBeLessThanOrEqual(1);
        expect(
          Math.abs(failureBox.width - body.width),
          "실패 안내의 폭",
        ).toBeLessThanOrEqual(1);

        mode = "ok";
        await failure.getByRole("button", { name: "다시 읽기" }).click();
        await expect(area.getByText(list.emptyText)).toBeVisible();
        await expect(failure).toHaveCount(0);
        await expect(heading).toBeVisible();
      } finally {
        release();
        await page.unroute(matches);
      }
    });
  }

  await test.step("서버가 읽는 화면은 읽는 중에도 머리의 제목을 그대로 보인다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    await page.addInitScript(() => {
      const record = () => {
        const skeleton = document.querySelector<HTMLElement>(
          'main [data-testid="page-skeleton"]',
        );
        if (skeleton)
          (window as Window & { frameSkeleton?: string }).frameSkeleton =
            skeleton.outerHTML;
      };
      new MutationObserver(record).observe(document, {
        childList: true,
        subtree: true,
      });
    });
    for (const screen of SCREENS.filter((item) =>
      ["/agents", "/memory"].includes(item.url),
    )) {
      await page.goto(screen.url);
      await expect(
        frame(page).getByRole("heading", {
          level: 1,
          name: screen.title,
          exact: true,
        }),
      ).toBeVisible();
      const skeleton = await page.evaluate(
        () => (window as Window & { frameSkeleton?: string }).frameSkeleton,
      );
      expect(skeleton, `${screen.title} 의 뼈대를 보지 못했다`).toBeTruthy();
      expect(skeleton).toContain(`>${screen.title}</h1>`);
      expect(skeleton).toContain('data-slot="list-skeleton"');
      expect(skeleton).toContain("max-w-4xl");
    }
  });

  await test.step("360px 에서 제목과 주 단추가 겹치지 않고 화면이 가로로 넘치지 않는다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    // 좁은 폭만 본다
    if (testInfo.project.name !== "mobile") return;
    test.slow();
    await page.setViewportSize({ width: 360, height: 740 });
    for (const screen of SCREENS) {
      const measured = await measure(page, screen);
      expect(
        measured.body.width,
        `${screen.title} 의 본문이 화면보다 넓다`,
      ).toBeLessThanOrEqual(360);
      if (measured.action) {
        expect(
          overlaps(measured.title, measured.action),
          `${screen.title} 의 제목과 주 단추가 겹친다`,
        ).toBe(false);
      }
    }
  });
});

const GIB = 1024 ** 3;

/** 브라우저가 목록을 읽는 화면이다. 요청을 가로채 읽는 중, 실패, 빈 목록을 차례로 만든다. */
const CLIENT_LISTS = [
  {
    // 할 일 화면의 예약 묶음이다. 보드의 안내와 섞이지 않게 묶음 안에서 본다.
    title: "할 일",
    area: "todo-tasks",
    url: "/tasks",
    api: "/api/tasks",
    empty: { tasks: [], dailyUsed: 0, dailyLimit: 48 },
    emptyText: "아직 예약 작업이 없어요.",
  },
  {
    title: "외부 서비스 연결",
    url: "/connections",
    api: "/api/connectors",
    empty: [],
    emptyText: "연결할 수 있는 서비스가 없어요",
  },
  {
    title: "파일 공간",
    url: "/files",
    api: "/api/artifact-vault",
    empty: {
      items: [],
      nextCursor: null,
      usedBytes: 0,
      quotaBytes: 5 * GIB,
      full: false,
      agents: [],
    },
    // 사진과 파일 묶음이 저마다 안내를 보인다(스펙 workspace DECISION43).
    emptyText: "아직 사진이 없어요",
  },
] as const;

test("목록과 상세 화면은 같은 틀을 쓰고 긴 에이전트 이름도 화면 안에 놓인다 @both", async ({
  page,
  context,
}, testInfo) => {
  // 뒤의 화면들이 견줄 첫 목록 화면의 자리다.
  let list: Awaited<ReturnType<typeof measure>>;
  await test.step("같은 틀의 화면을 차례로 열면 제목의 왼쪽 끝과 본문의 폭이 모두 같고 주 단추가 같은 자리에 있다", async () => {
    test.slow();
    list = await measure(page, SCREENS[0]);
    const first = list;
    for (const screen of SCREENS) {
      const measured =
        screen === SCREENS[0] ? first : await measure(page, screen);
      expect(
        Math.abs(measured.title.x - first.title.x),
        `${screen.title} 의 제목 왼쪽 끝`,
      ).toBeLessThanOrEqual(1);
      expect(
        Math.abs(measured.body.width - first.body.width),
        `${screen.title} 의 본문 폭`,
      ).toBeLessThanOrEqual(1);
      expect(
        Math.abs(measured.body.x - first.body.x),
        `${screen.title} 의 본문 왼쪽 끝`,
      ).toBeLessThanOrEqual(1);
      if (measured.action) {
        const right = measured.action.x + measured.action.width;
        expect(
          Math.abs(right - (measured.body.x + measured.body.width)),
          `${screen.title} 의 주 단추 오른쪽 끝`,
        ).toBeLessThanOrEqual(1);
        expect(
          overlaps(measured.title, measured.action),
          `${screen.title} 의 제목과 주 단추가 겹친다`,
        ).toBe(false);
      }
    }
  });

  await test.step("상세 화면은 목록 화면과 같은 폭에 뒤로 가기와 제목이 같은 자리에 있다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    const created = await page.request.post("/api/tasks", {
      data: {
        title: `머리 틀 검사 ${Date.now()}`,
        agentCode: "browser",
        instruction: "오늘 할 일을 정리해 줘",
        schedule: { type: "CRON", cron: "0 9 * * *", timeZone: "Asia/Seoul" },
      },
    });
    expect(created.ok()).toBeTruthy();
    const taskId = ((await created.json()) as { id: string }).id;
    try {
      const details = [
        {
          url: `/agents/${PERSONA_AGENT_CODE}`,
          back: "에이전트",
          listUrl: /\/agents$/,
        },
        { url: `/tasks/${taskId}`, back: "예약 작업", listUrl: /\/tasks$/ },
        { url: "/tasks/new", back: "예약 작업", listUrl: /\/tasks$/ },
        // 형식이 틀린 id 는 서버를 부르지 않고 「찾을 수 없는 서비스예요」 를 같은 틀로 그린다.
        {
          url: "/connections/Bad_Id",
          back: "외부 서비스 연결",
          listUrl: /\/connections$/,
        },
        {
          url: "/files/workspace",
          back: "내 파일",
          listUrl: /\/files$/,
        },
      ];
      // 읽기만 하는 화면이라 탭 둘이 나눠 연다.
      const visit = async (tab: Page, part: typeof details) => {
        for (const detail of part) {
          await tab.goto(detail.url);
          const back = frame(tab).locator('[data-slot="page-back"]');
          await expect(back, `${detail.url} 의 뒤로 가기`).toHaveText(
            detail.back,
          );
          await expect(
            frame(tab).getByRole("heading", { level: 1 }),
          ).toBeVisible();
          const backBox = await boxOf(tab, '[data-slot="page-back"]');
          const title = await boxOf(tab, "h1");
          const body = await boxOf(tab, '[data-slot="page-body"]');
          expect(
            Math.abs(backBox.x - list.title.x),
            `${detail.url} 의 뒤로 가기 왼쪽 끝`,
          ).toBeLessThanOrEqual(1);
          expect(
            Math.abs(title.x - list.title.x),
            `${detail.url} 의 제목 왼쪽 끝`,
          ).toBeLessThanOrEqual(1);
          expect(
            backBox.y,
            `${detail.url} 의 뒤로 가기는 제목 위다`,
          ).toBeLessThan(title.y);
          expect(
            Math.abs(body.width - list.body.width),
            `${detail.url} 의 본문 폭`,
          ).toBeLessThanOrEqual(1);
          await back.click();
          await expect(tab).toHaveURL(detail.listUrl);
        }
      };
      const second = await context.newPage();
      waitForStreamedContentAfterLoad(second);
      await Promise.all([
        visit(page, details.slice(0, 3)),
        visit(second, details.slice(3)),
      ]);
      await second.close();
    } finally {
      await page.request.delete(`/api/tasks/${taskId}`);
    }
  });

  await test.step("에이전트 목록은 이름과 소개가 길어도 360, 390, 1440 폭에서 가로로 넘치지 않는다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    // 열을 정하지 않은 grid 는 칸이 말줄임 글자의 전체 길이만큼 넓어져 휴대폰에서 main 이 넘쳤다.
    await setSession(context, {
      email: `frame-long-agent-${testInfo.project.name}@example.com`,
      name: "긴 이름 사용자",
    });
    const created = await page.request.post("/api/agents", {
      data: { name: "긴 이름 에이전트" },
    });
    expect(created.status()).toBe(201);
    const { code } = (await created.json()) as { code: string };
    try {
      const renamed = await page.request.patch(
        `/api/agents/${code}/introduction`,
        {
          data: {
            name: "가".repeat(100),
            description: "나".repeat(60),
            icon: null,
            color: null,
          },
        },
      );
      expect(renamed.ok()).toBeTruthy();
      await page.goto("/agents");
      for (const width of [360, 390, 1440]) {
        await page.setViewportSize({ width, height: 800 });
        const card = page
          .getByRole("list", { name: "쓸 수 있는 에이전트" })
          .getByRole("link")
          .filter({ hasText: "나".repeat(60) });
        await expect(card).toBeVisible();
        const box = (await card.boundingBox())!;
        expect(
          box.x + box.width,
          `${width}px 에서 카드가 화면 밖으로 나간다`,
        ).toBeLessThanOrEqual(width);
        const overflow = await page.evaluate(() =>
          [document.documentElement, document.querySelector("main")!].map(
            (node) => node.scrollWidth - node.clientWidth,
          ),
        );
        expect(overflow, `${width}px 에서 화면이 가로로 넘친다`).toEqual([
          0, 0,
        ]);
      }
    } finally {
      expect((await page.request.delete(`/api/agents/${code}`)).status()).toBe(
        204,
      );
    }
  });
});

test("본문을 받는 중에 화면 틀이 준비돼도 에이전트 상세의 뼈대를 새로 만들지 않는다", async ({
  context,
  hermes,
}) => {
  await setSession(context, { email: TEST_EMAIL, name: "브라우저 테스트" });
  await hideOnboarding(context);
  // 본문이 다 오기 전의 화면을 보므로 스트리밍이 끝나기를 기다리는 `page` 대신 새 탭을 쓴다.
  const tab = await context.newPage();
  await tab.addInitScript(() => {
    const skeletons = new Set<Element>();
    (window as Window & { skeletons?: Set<Element> }).skeletons = skeletons;
    new MutationObserver(() => {
      for (const node of document.querySelectorAll(
        'main [data-testid="page-skeleton"]',
      ))
        skeletons.add(node);
    }).observe(document, { childList: true, subtree: true });
  });
  await hermes.holdNextSoul();
  try {
    await tab.goto(`/agents/${PERSONA_AGENT_CODE}`, { waitUntil: "commit" });
    await expect(
      tab.locator('main [data-testid="page-skeleton"]').first(),
    ).toBeVisible();
    // 본문은 아직 오지 않았고 화면 틀만 준비됐다.
    await expect(tab.locator('main[aria-busy="false"]')).toBeAttached();
  } finally {
    await hermes.releaseHeldSoul();
  }
  await expect(
    frame(tab).getByRole("heading", { level: 1, name: "성격 비서" }),
  ).toBeVisible();
  // 새로 만들면 목록 화면의 뼈대가 끼어들거나 뒤로 가기가 새 요소로 바뀌어 누르기가 사라진다.
  expect(
    await tab.evaluate(
      () => (window as Window & { skeletons?: Set<Element> }).skeletons?.size,
    ),
    "화면에 나온 뼈대의 수",
  ).toBe(1);
  await tab.close();
});
