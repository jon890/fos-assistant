import { expect, PERSONA_AGENT_CODE, setSession, test } from "./fixtures.ts";
import type { Page, Route } from "../../node_modules/@playwright/test/index.js";

// 탭과 설정에서 여는 화면이 같은 머리 틀과 같은 안내를 쓰는지 본다(docs/features/chat/app-shell/spec.md 의 REQ19, REQ20).

/** 대상 화면이다. 「외부 서비스 연결」 은 「연결」 곳, 「할 일」 은 「할 일」 곳, 나머지는 설정 틀에서 보인다. */
const SCREENS = [
  { url: "/agents", title: "에이전트", action: true, settings: true },
  {
    url: "/connections",
    title: "외부 서비스 연결",
    action: false,
    settings: false,
  },
  { url: "/todo", title: "할 일", action: false, settings: false },
  { url: "/files", title: "파일 공간", action: true, settings: true },
  { url: "/dev-docs", title: "개발 문서", action: false, settings: true },
  { url: "/tasks", title: "예약 작업", action: true, settings: true },
  { url: "/memory", title: "기억", action: true, settings: true },
] as const;

type Box = { x: number; y: number; width: number; height: number };

function frame(page: Page) {
  return page.locator('main [data-slot="page-frame"]');
}

async function boxOf(page: Page, selector: string): Promise<Box> {
  const box = await frame(page).locator(selector).first().boundingBox();
  if (!box) throw new Error(`${selector} 의 자리를 읽지 못했다`);
  return box;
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
  const title = await boxOf(page, "h1");
  const body = await boxOf(page, '[data-slot="page-body"]');
  const actionSlot = frame(page).locator('[data-slot="page-action"]');
  await expect(actionSlot, `${screen.title} 의 주 단추 자리`).toHaveCount(
    screen.action ? 1 : 0,
  );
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
        // 읽는 중: 머리는 그대로이고 본문에 뼈대가 보인다.
        await expect(heading).toBeVisible();
        await expect(
          frame(page)
            .getByRole("status")
            .filter({ hasText: "불러오는 중이에요" }),
        ).toBeVisible();
        const body = await boxOf(page, '[data-slot="page-body"]');

        mode = "fail";
        release();
        const failure = frame(page).locator('[data-slot="load-failure"]');
        await expect(failure).toBeVisible();
        await expect(failure).toHaveAttribute("role", "alert");
        await expect(heading).toBeVisible();
        await expect(
          frame(page)
            .getByRole("status")
            .filter({ hasText: "불러오는 중이에요" }),
        ).toHaveCount(0);
        const failureBox = await boxOf(page, '[data-slot="load-failure"]');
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
        await expect(frame(page).getByText(list.emptyText)).toBeVisible();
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
    title: "예약 작업",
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
    },
    // 처음 여는 기기는 사진 탭이다(스펙 workspace DECISION39, DECISION43).
    emptyText: "아직 사진이 없어요",
  },
] as const;

test("목록과 상세 화면은 같은 틀을 쓰고 긴 에이전트 이름도 화면 안에 놓인다 @both", async ({
  page,
  context,
}, testInfo) => {
  await test.step("같은 틀의 화면을 차례로 열면 제목의 왼쪽 끝과 본문의 폭이 모두 같고 주 단추가 같은 자리에 있다", async () => {
    test.slow();
    // 설정 틀은 묶음 목록이 왼쪽에 더 있어 「연결」, 「할 일」 곳의 화면과는 왼쪽 끝이 다르다. 틀마다 첫 화면에 맞춘다.
    const firsts = {
      true: await measure(page, SCREENS[0]),
      false: await measure(page, SCREENS[1]),
    };
    for (const screen of SCREENS) {
      const first = firsts[`${screen.settings}`];
      const measured = await measure(page, screen);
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
      // 설정 틀의 화면과 「연결」 곳의 화면은 왼쪽 끝이 달라 각자의 목록 화면에 맞춘다.
      const lists = {
        true: await measure(page, SCREENS[0]),
        false: await measure(page, SCREENS[1]),
      };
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
          settings: false,
        },
        // 「내 파일」 은 탭을 정해 주소에 `view` 를 붙인다(스펙 workspace REQ22).
        {
          url: "/files/workspace",
          back: "내 파일",
          listUrl: /\/files(\?view=(photos|files))?$/,
        },
      ];
      for (const detail of details) {
        const list =
          lists[`${!("settings" in detail && detail.settings === false)}`];
        await page.goto(detail.url);
        const back = frame(page).locator('[data-slot="page-back"]');
        await expect(back, `${detail.url} 의 뒤로 가기`).toHaveText(
          detail.back,
        );
        await expect(
          frame(page).getByRole("heading", { level: 1 }),
        ).toBeVisible();
        const backBox = await boxOf(page, '[data-slot="page-back"]');
        const title = await boxOf(page, "h1");
        const body = await boxOf(page, '[data-slot="page-body"]');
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
        await expect(page).toHaveURL(detail.listUrl);
      }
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
      for (const width of [360, 390, 1440]) {
        await page.setViewportSize({ width, height: 800 });
        await page.goto("/agents");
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
