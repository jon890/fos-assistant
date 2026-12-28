import {
  CONNECTION_DEFAULTS,
  CONNECTOR_DEFAULTS,
} from "./connector-fixture.ts";
import { expect, test } from "./fixtures.ts";
import { LARGE_TEXT_WAYS } from "./large-text.ts";

const SVG_ICON =
  "data:image/svg+xml;base64,PHN2ZyB4bWxucz0iaHR0cDovL3d3dy53My5vcmcvMjAwMC9zdmciLz4=";

function tool(name: string, risk: string) {
  return {
    name,
    title: null,
    risk,
    approval: "REQUIRED",
    grant: true,
    summary: null,
    guarded: false,
  };
}

function connector(id: string, change: Record<string, unknown> = {}) {
  return {
    ...CONNECTOR_DEFAULTS,
    id,
    title: `검사용 ${id}`,
    description: `${id} 플러그인의 설명이에요.`,
    icon: null,
    link: null,
    myStatus: "DISCONNECTED",
    available: true,
    bindings: [],
    fields: [],
    tools: [],
    ...change,
  };
}

const rich = connector("rich-card", {
  icon: SVG_ICON,
  link: "https://example.com/rich",
  readmeUrl: "https://example.com/rich/README.md",
  tools: [
    tool("read_one", "READ"),
    tool("write_one", "WRITE"),
    tool("purge_one", "DESTRUCTIVE"),
  ],
});

async function listConnectors(
  page: import("@playwright/test").Page,
  items: unknown[],
) {
  await page.route("**/api/connectors", (route) =>
    route.fulfill({ json: items }),
  );
}

test("연결 카드는 아이콘과 링크가 맞을 때만 그리고 빈 본문과 로그인 안내를 그리지 않는다", async ({
  page,
}) => {
  await test.step("아이콘과 링크가 있는 카드가 할 수 있는 일로 가는 링크와 함께 보인다", async () => {
    await listConnectors(page, [rich]);
    await page.goto("/connections");
    const card = page.getByTestId("connector-card");
    await expect(card.getByTestId("connector-icon")).toHaveAttribute(
      "src",
      SVG_ICON,
    );
    // 할 수 있는 일로 가는 링크와 서비스 링크는 「자세히」 안에 접혀 있다.
    await expect(card.getByTestId("connector-link")).toBeHidden();
    await card.getByTestId("connector-details").locator("summary").click();
    const link = card.getByTestId("connector-link");
    await expect(link).toHaveAttribute("href", "https://example.com/rich");
    await expect(link).toHaveAttribute("target", "_blank");
    await expect(link).toHaveAttribute("rel", "noopener noreferrer");
    // 연결 안 한 카드의 이름과 연결하기는 대화로 가는 단추라 링크는 펼친 세 링크뿐이다
    await expect(
      card.getByRole("link", { name: /검사용 rich-card/ }),
    ).toHaveCount(3);
    await expect(
      card.getByRole("button", { name: "검사용 rich-card", exact: true }),
    ).toBeVisible();
    await expect(link).toHaveAccessibleName(
      /공식 사이트.*검사용 rich-card.*새 탭/,
    );
    const readme = card.getByTestId("connector-readme-link");
    await expect(readme).toHaveAttribute(
      "href",
      "https://example.com/rich/README.md",
    );
    await expect(readme).toHaveAttribute("target", "_blank");
    await expect(readme).toHaveAttribute("rel", "noopener noreferrer");
    await expect(readme).toHaveAccessibleName(
      /플러그인 README.*검사용 rich-card.*새 탭/,
    );
    await expect(
      card.getByRole("link", {
        name: "할 수 있는 일 모두 보기 검사용 rich-card",
      }),
    ).toHaveAttribute("href", "/connections/rich-card");
    await expect(card.getByText(/도구 \d+개/)).toHaveCount(0);
  });

  await test.step("아이콘과 링크 칸이 없거나 모양이 틀리면 기본 아이콘과 링크 없음으로 그린다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    const missing = connector("no-fields");
    delete (missing as Record<string, unknown>).icon;
    delete (missing as Record<string, unknown>).link;
    const bad = connector("bad-fields", {
      icon: "data:text/html;base64,PHNjcmlwdD4=",
      link: "javascript:alert(1)",
    });
    await listConnectors(page, [missing, bad]);
    await page.goto("/connections");
    const cards = page.getByTestId("connector-card");
    await expect(cards).toHaveCount(2);
    for (let i = 0; i < 2; i += 1) {
      await expect(
        cards.nth(i).getByTestId("connector-icon-default"),
      ).toBeVisible();
      await expect(cards.nth(i).getByTestId("connector-icon")).toHaveCount(0);
      await expect(cards.nth(i).getByTestId("connector-link")).toHaveCount(0);
    }
  });

  await test.step("본문에 그릴 줄이 없는 카드는 빈 본문을 그리지 않는다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    // 도구, 링크, 아이콘이 없고 연결하지 않은 카드는 할 수 있는 일로 가는 링크, 붙인 에이전트 수, 링크가 모두 없다.
    const bare = connector("bare-card");
    await listConnectors(page, [bare, rich]);
    await page.goto("/connections");
    const cards = page.getByTestId("connector-card");
    await expect(cards).toHaveCount(2);
    // 구역 안은 서비스 이름 순이라 카드는 제목으로 고른다.
    await expect(
      cards.filter({ hasText: bare.title }).locator("[data-slot=card-content]"),
    ).toHaveCount(0);
    // 같은 선택자가 본문이 있는 카드에서는 잡힌다.
    await expect(
      cards.filter({ hasText: rich.title }).locator("[data-slot=card-content]"),
    ).toHaveCount(1);
  });

  await test.step("사이트 로그인 안내와 로그인 링크를 그리지 않는다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    // 로그인은 대화의 넘기기 카드와 로그인 카드가 맡는다. 계약에 없는 로그인 주소 칸이 와도 카드에 그리지 않는다.
    const loginUrl = "https://example.com/login";
    await listConnectors(page, [
      connector("site-new", { ownerBrowserLoginUrl: loginUrl }),
      connector("site-ready", {
        ownerBrowserLoginUrl: loginUrl,
        myStatus: "READY",
      }),
    ]);
    await page.goto("/connections");
    await expect(page.getByTestId("connector-card")).toHaveCount(2);
    await expect(page.getByText(/브라우저에서 먼저 로그인/)).toHaveCount(0);
    await expect(page.getByText(/로그인한 계정을 써요/)).toHaveCount(0);
    await expect(
      page.getByRole("link", { name: "내 브라우저에서 로그인" }),
    ).toHaveCount(0);
    // 본문에 그릴 줄이 없는 연결 전 카드는 로그인 주소가 있어도 빈 본문을 그리지 않는다.
    await expect(
      page
        .getByTestId("connector-card")
        .filter({ hasText: "검사용 site-new" })
        .locator("[data-slot=card-content]"),
    ).toHaveCount(0);
  });

  await test.step("외부 링크는 새 탭으로 열고 현재 주소는 그대로다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    await listConnectors(page, [rich]);
    // 새 탭의 요청은 page.route 에 걸리지 않아 context 에서 막아 밖으로 나가지 않게 한다.
    await page
      .context()
      .route("https://example.com/**", (route) =>
        route.fulfill({ body: "ok" }),
      );
    await page.goto("/connections");
    const before = page.url();
    const popup = page.waitForEvent("popup");
    await page.getByTestId("connector-details").locator("summary").click();
    await page.getByTestId("connector-link").click();
    const opened = await popup;
    await opened.waitForLoadState();
    expect(opened.url()).toBe("https://example.com/rich");
    expect(page.url()).toBe(before);
    await opened.close();
  });

  await test.step("상세 화면 머리에 아이콘과 링크가 보이고 이름은 화면 제목에만 있다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    await listConnectors(page, [rich]);
    await page.route("**/api/connections/rich-card", (route) =>
      route.fulfill({
        json: {
          ...CONNECTION_DEFAULTS,
          connectorId: "rich-card",
          status: "DISCONNECTED",
          secretPrefixes: {},
          values: {},
          checkedAt: null,
          bindings: [],
          undeclaredTools: 0,
        },
      }),
    );
    await page.goto("/connections/rich-card");
    await expect(page.getByTestId("connector-icon")).toHaveAttribute(
      "src",
      SVG_ICON,
    );
    await expect(
      page.getByRole("main").getByText("검사용 rich-card", { exact: true }),
    ).toHaveCount(1);
    await page.getByTestId("connector-details").locator("summary").click();
    await expect(page.getByTestId("connector-link")).toHaveAttribute(
      "href",
      "https://example.com/rich",
    );
    await expect(page.getByTestId("connector-readme-link")).toHaveAttribute(
      "href",
      "https://example.com/rich/README.md",
    );
  });
});

test("연결 카드는 두 폭에서 구역과 열을 맞추고 긴 글이 넘치거나 겹치지 않는다 @both", async ({
  page,
}, testInfo) => {
  await test.step("긴 설명은 잘리지 않고 모두 보이며 아래 요소를 겹치거나 밀어내지 않는다", async () => {
    const description =
      "네이버 블로그에 쓴 글을 읽고, 새 글의 초안을 임시 저장하고, 저장한 초안을 다시 고쳐 쓰는 플러그인이에요. ".repeat(
        3,
      );
    await listConnectors(page, [
      connector("long-description", {
        description,
        myStatus: "READY",
        tools: [tool("read_one", "READ")],
      }),
      connector("short-description", { myStatus: "READY" }),
    ]);
    await page.goto("/connections");
    const card = page
      .getByTestId("connector-card")
      .filter({ hasText: "검사용 long-description" });
    const text = card.getByTestId("connector-description");
    await expect(text).toHaveText(description.trim());
    await expect(text).toHaveCSS("-webkit-line-clamp", "none");
    // 설명이 상자 안에서 잘리지 않는다.
    const size = await text.evaluate((node) => ({
      scrollHeight: node.scrollHeight,
      clientHeight: node.clientHeight,
      lineHeight: parseFloat(getComputedStyle(node).lineHeight),
    }));
    expect(size.scrollHeight).toBeLessThanOrEqual(size.clientHeight);
    expect(size.clientHeight).toBeGreaterThan(size.lineHeight * 1.5);
    // 설명 아래의 상태 표시와 「자세히」 가 차례대로 놓이고 카드 안에 있다.
    const cardBox = (await card.boundingBox())!;
    const boxes = await Promise.all(
      [
        text,
        card.locator("[data-slot=badge]"),
        card.getByTestId("connector-details"),
      ].map(async (locator) => (await locator.boundingBox())!),
    );
    for (let i = 1; i < boxes.length; i += 1)
      expect(boxes[i].y).toBeGreaterThanOrEqual(
        boxes[i - 1].y + boxes[i - 1].height,
      );
    const last = boxes[boxes.length - 1];
    expect(last.y + last.height).toBeLessThanOrEqual(
      cardBox.y + cardBox.height,
    );
    expect(
      await page.evaluate(
        () => document.documentElement.scrollWidth <= window.innerWidth,
      ),
    ).toBe(true);
  });

  await test.step("연결한 카드의 설명 글을 눌러도 상세 화면으로 간다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    await listConnectors(page, [{ ...rich, myStatus: "READY" }]);
    await page.route("**/api/connections/rich-card", (route) =>
      route.fulfill({
        json: {
          ...CONNECTION_DEFAULTS,
          connectorId: "rich-card",
          status: "READY",
          secretPrefixes: {},
          values: {},
          checkedAt: null,
          bindings: [],
          undeclaredTools: 0,
        },
      }),
    );
    await page.goto("/connections");
    // 설명은 이름 링크의 덧씌움 아래에 있어 locator.click() 은 포인터 가로채기로 실패한다.
    const box = await page
      .getByText("rich-card 플러그인의 설명이에요.")
      .boundingBox();
    if (!box) throw new Error("설명 요소의 상자를 찾지 못했어요");
    await page.mouse.click(box.x + box.width / 2, box.y + box.height / 2);
    await expect(page).toHaveURL(/\/connections\/rich-card$/);
  });

  await test.step("두 화면 폭에서 각 등급 구역의 열 수를 맞추고, 같은 줄의 카드는 높이와 주 단추 위치가 같으며 넘치지 않는다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    await listConnectors(page, [
      connector("long-grid", {
        title: "긴서비스".repeat(30),
        description: "공백없는긴설명".repeat(60),
        icon: SVG_ICON,
        myStatus: "READY",
        tier: "stable",
      }),
      { ...rich, tier: "stable" },
      connector("ready-grid", { myStatus: "READY", tier: "stable" }),
      connector("pending-grid", {
        myStatus: "PENDING",
        description: "",
      }),
      connector("unavailable-grid", { available: false, myStatus: "READY" }),
      connector("bare-grid", {
        description: "",
      }),
      connector("extra-grid"),
    ]);
    await page.goto("/connections");
    await expect(page.getByTestId("connector-card")).toHaveCount(7);
    // 본문 폭에서 세 열은 설명이 잘려 두 열까지만 둔다(app-shell spec DECISION26).
    const expectedColumns = page.viewportSize()!.width >= 768 ? 2 : 1;
    const stable = page.getByRole("region", { name: "안정", exact: true });
    const experimental = page.getByRole("region", {
      name: "실험",
      exact: true,
    });
    for (const section of [stable, experimental]) {
      const cards = section.getByTestId("connector-card");
      expect(
        await section
          .getByTestId("connector-grid")
          .evaluate(
            (node) =>
              getComputedStyle(node).gridTemplateColumns.split(" ").length,
          ),
      ).toBe(expectedColumns);
      const layout = await cards.evaluateAll((nodes) =>
        nodes.map((node) => {
          const card = node.getBoundingClientRect();
          const top = (selector: string) =>
            node.querySelector(selector)!.getBoundingClientRect().top -
            card.top;
          return {
            height: card.height,
            title: top("[data-slot=card-title]"),
            description: top("[data-slot=card-description]"),
            // 주 단추는 카드 아래에서 잰다. 설명이 길면 카드가 길어져도 단추는 카드 바닥에 붙는다.
            // 연결한 카드에는 주 단추가 없다. 연결 확인은 카드를 눌러 들어간 화면에서 한다.
            action: (() => {
              const button = node.querySelector(
                "[data-testid=connector-action]",
              );
              return button
                ? card.bottom - button.getBoundingClientRect().bottom
                : null;
            })(),
            left: card.left,
            top: card.top,
          };
        }),
      );
      // 설명이 전부 보여 카드 높이는 줄마다 다를 수 있다. 같은 줄의 카드는 grid 가 같은 높이로 늘린다.
      for (const item of layout) {
        const row = layout.filter((other) => other.top === item.top);
        for (const other of row)
          expect(other.height).toBeCloseTo(item.height, 0);
        expect(item.title).toBeCloseTo(layout[0].title, 0);
        expect(item.description).toBeCloseTo(layout[0].description, 0);
        const withAction = layout.find((other) => other.action !== null);
        if (item.action !== null && withAction)
          expect(item.action).toBeCloseTo(withAction.action!, 0);
      }
      expect(new Set(layout.map((item) => item.left)).size).toBe(
        expectedColumns,
      );
      expect(layout.filter((item) => item.top === layout[0].top)).toHaveLength(
        expectedColumns,
      );
    }
    // 손가락으로 누르는 폭은 44px 이상, 넓은 화면은 36px 이고 폭은 글자만큼이다(ui-redesign 설계 PR 11c).
    for (const id of ["connector-action", "connector-disconnect"]) {
      const button = page.getByTestId(id).first();
      const box = (await button.boundingBox())!;
      const cardWidth = (await page
        .getByTestId("connector-card")
        .first()
        .boundingBox())!.width;
      if (testInfo.project.name === "mobile")
        expect(box.height).toBeGreaterThanOrEqual(44);
      else expect(box.height).toBe(36);
      expect(box.width).toBeLessThan(cardWidth / 2);
    }
    // 넓은 화면에서도 큰 글자 팩의 단추는 다른 팩보다 크다. 높이를 팩의 값에서 계산하지 않으면 깨진다.
    if (testInfo.project.name === "desktop") {
      const html = page.locator("html");
      const pack = await html.getAttribute("data-theme-pack");
      await html.evaluate(LARGE_TEXT_WAYS["큰 글자 팩"]);
      await expect(page.getByTestId("connector-action").first()).toHaveCSS(
        "height",
        "44px",
      );
      await html.evaluate((element, pack) => {
        element.dataset.themePack = pack!;
      }, pack);
    }
    // 연결한 카드에는 주 단추가 없고, 연결하지 않은 카드의 주 단추는 연결하기다.
    // 구역 안은 서비스 이름 순이라 카드는 제목으로 고른다.
    await expect(
      stable
        .getByTestId("connector-card")
        .filter({ hasText: "검사용 ready-grid" })
        .getByTestId("connector-action"),
    ).toHaveCount(0);
    await expect(
      experimental
        .getByTestId("connector-card")
        .filter({ hasText: "검사용 extra-grid" })
        .getByTestId("connector-action"),
    ).toHaveAccessibleName(/^연결하기/);
    await expect(
      stable.locator("[data-slot=card-description]").first(),
    ).toHaveCSS("-webkit-line-clamp", "none");
    expect(
      await page.evaluate(
        () => document.documentElement.scrollWidth <= window.innerWidth,
      ),
    ).toBe(true);
  });

  await test.step("안정 구역을 먼저, 실험 구역을 뒤에 두고 구역 안은 서비스 이름 순으로 두며 세 상태를 글자와 의미 색으로 구분한다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    await listConnectors(page, [
      connector("stable-new", { tier: "stable" }),
      connector("trial-new"),
      connector("trial-ready", { myStatus: "READY", tier: "experimental" }),
      connector("stable-pending", { myStatus: "PENDING", tier: "stable" }),
      // 운영 목록에서 빠진 연결은 Control Plane 이 실험으로 낸다.
      connector("trial-gone", { available: false, myStatus: "READY" }),
      connector("odd-tier", { tier: "beta" }),
    ]);
    await page.goto("/connections");
    const stable = page.getByRole("region", { name: "안정", exact: true });
    const experimental = page.getByRole("region", {
      name: "실험",
      exact: true,
    });
    await expect(stable.getByTestId("connector-card")).toHaveCount(2);
    await expect(experimental.getByTestId("connector-card")).toHaveCount(4);
    expect((await stable.boundingBox())!.y).toBeLessThan(
      (await experimental.boundingBox())!.y,
    );
    await expect(stable.getByRole("heading", { level: 2 })).toHaveText("안정");
    await expect(stable.locator("[data-slot=card-title]")).toHaveText([
      "검사용 stable-new",
      "검사용 stable-pending",
    ]);
    await expect(experimental.locator("[data-slot=card-title]")).toHaveText([
      "검사용 odd-tier",
      "검사용 trial-gone",
      "검사용 trial-new",
      "검사용 trial-ready",
    ]);
    for (const [section, label, variant] of [
      [stable, "준비 중", "warning"],
      [experimental, "연결됨", "success"],
      [stable, "연결 안 됨", "outline"],
    ] as const) {
      const badge = section
        .locator("[data-slot=badge]")
        .filter({ hasText: label })
        .first();
      await expect(badge).toHaveText(label);
      await expect(badge).toHaveAttribute("data-variant", variant);
    }
    // 연결한 카드는 연결 확인 단추 없이 끊기만 두고, 연결하지 않은 것은 연결하기를 보인다.
    const cards = experimental.getByTestId("connector-card");
    const ready = cards.filter({ hasText: "trial-ready" });
    const gone = cards.filter({ hasText: "trial-gone" });
    const fresh = cards.filter({ hasText: "trial-new" });
    await expect(ready.getByTestId("connector-action")).toHaveCount(0);
    await expect(ready.getByTestId("connector-disconnect")).toBeVisible();
    await expect(ready.getByTestId("connector-binding-count")).toHaveCount(0);
    await expect(gone).toContainText("지금은 쓸 수 없어요.");
    await expect(gone.getByTestId("connector-action")).toHaveCount(0);
    await expect(fresh.getByTestId("connector-disconnect")).toHaveCount(0);
    await expect(fresh.getByTestId("connector-action")).toHaveAccessibleName(
      /^연결하기/,
    );
    // 연결하기는 연결 화면이 아니라 대화로 가는 단추다(connections-list.spec.ts)
    await expect(fresh.getByTestId("connector-action")).not.toHaveAttribute(
      "href",
      /.*/,
    );
  });

  await test.step("폭 360 에서 공백 없는 긴 이름과 설명이 카드 밖으로 넘치지 않는다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    const title = "가".repeat(80);
    const description = "나".repeat(80);
    await page.setViewportSize({ width: 360, height: 800 });
    await listConnectors(page, [
      connector("long-card", {
        title,
        description,
        icon: SVG_ICON,
        link: "https://example.com/long",
        tools: [tool("read_one", "READ")],
      }),
    ]);
    await page.goto("/connections");
    const card = page.getByTestId("connector-card");
    await expect(card).toContainText(title);
    const cardBox = await card.boundingBox();
    if (!cardBox) throw new Error("카드의 상자를 찾지 못했어요");
    // 이름은 인라인 링크가 아니라 블록 요소(card-title)로 잡아야 clientWidth 가 0 이 아니다.
    for (const slot of ["card-title", "card-description"]) {
      const element = card.locator(`[data-slot=${slot}]`);
      const box = await element.boundingBox();
      if (!box) throw new Error(`${slot} 의 상자를 찾지 못했어요`);
      expect(box.x + box.width, `${slot} 오른쪽 끝`).toBeLessThanOrEqual(
        cardBox.x + cardBox.width,
      );
      const overflow = await element.evaluate((node) => ({
        scroll: node.scrollWidth,
        client: node.clientWidth,
      }));
      expect(overflow.client, `${slot} clientWidth`).toBeGreaterThan(0);
      if (slot === "card-title") {
        await expect(element.locator("span")).toHaveCSS(
          "text-overflow",
          "ellipsis",
        );
      } else {
        expect(overflow.scroll, `${slot} scrollWidth`).toBeLessThanOrEqual(
          overflow.client,
        );
      }
    }
    expect(
      await page.evaluate(
        () => document.documentElement.scrollWidth <= window.innerWidth,
      ),
    ).toBe(true);
  });
});

test("연결 목록의 탭과 상세의 버전, 바뀐 점은 있는 것만 보인다", async ({
  page,
}) => {
  await test.step("항목이 없는 등급은 구역을 그리지 않고, 구역이 하나면 옮길 탭도 없다", async () => {
    await listConnectors(page, [connector("trial-a"), connector("trial-b")]);
    await page.goto("/connections");
    await expect(
      page.getByRole("region", { name: "실험", exact: true }),
    ).toBeVisible();
    await expect(
      page.getByRole("region", { name: "안정", exact: true }),
    ).toHaveCount(0);
    await expect(page.getByTestId("connector-tier-tab")).toHaveCount(0);
  });

  await test.step("직접 만든 서비스만 카드에 서비스 열기가 보이고, 잘 아는 서비스의 링크는 자세히 안에 둔다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    await listConnectors(page, [
      connector("own-card", {
        link: "https://example.com/own",
        linkKind: "own",
        readmeUrl: "https://example.com/own/README.md",
        myStatus: "READY",
      }),
      connector("own-new", {
        link: "https://example.com/own-new",
        linkKind: "own",
      }),
      connector("known-card", {
        link: "https://example.com/known",
        linkKind: "service",
        myStatus: "READY",
      }),
    ]);
    await page.goto("/connections");
    const cards = page.getByTestId("connector-card");
    const own = cards.filter({ hasText: "검사용 own-card" });
    const service = own.getByTestId("connector-service-link");
    await expect(service).toBeVisible();
    await expect(service).toHaveAttribute("href", "https://example.com/own");
    await expect(service).toHaveAttribute("target", "_blank");
    await expect(service).toHaveAccessibleName(
      /서비스 열기.*검사용 own-card.*새 탭/,
    );
    // 같은 주소를 「자세히」 에 다시 두지 않고 README 만 남긴다.
    await own.getByTestId("connector-details").locator("summary").click();
    await expect(own.getByTestId("connector-link")).toHaveCount(0);
    await expect(own.getByTestId("connector-readme-link")).toBeVisible();
    // 연결하지 않은 직접 만든 서비스는 서비스 열기와 연결하기를 함께 보인다.
    const ownNew = cards.filter({ hasText: "검사용 own-new" });
    await expect(ownNew.getByTestId("connector-service-link")).toBeVisible();
    await expect(ownNew.getByTestId("connector-action")).toHaveAccessibleName(
      /^연결하기/,
    );
    const known = cards.filter({ hasText: "검사용 known-card" });
    await expect(known.getByTestId("connector-service-link")).toHaveCount(0);
    await known.getByTestId("connector-details").locator("summary").click();
    await expect(known.getByTestId("connector-link")).toHaveAccessibleName(
      /공식 사이트/,
    );
  });

  await test.step("연결 화면은 설명 아래 버전과 최근 바뀐 점, 전체 기록 링크를 보인다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    await openConnection(
      page,
      connector("release-card", {
        version: "0.3.0",
        changes: CHANGES,
        changelogUrl: "https://example.com/release/CHANGELOG.md",
      }),
    );
    // 버전은 펼치지 않아도 보인다.
    await expect(page.getByTestId("connector-version")).toBeVisible();
    await expect(page.getByTestId("connector-version")).toHaveText(
      "버전 0.3.0",
    );
    const section = page.getByTestId("connector-changes");
    await expect(
      section.getByRole("heading", { name: "바뀐 점" }),
    ).toBeVisible();
    const entries = section.getByTestId("connector-change");
    await expect(entries).toHaveCount(3);
    await expect(entries.nth(0)).toContainText("0.3.0 · 2026. 12. 3.");
    await expect(entries.nth(2)).toContainText("0.1.0 · 2026. 12. 1.");
    // 서식을 풀지 않고 글자 그대로 보인다.
    await expect(entries.nth(0).locator("li")).toHaveText([
      "셋째 바뀐 점",
      "**굵게** 그대로",
    ]);
    await expect(entries.nth(0).locator("strong")).toHaveCount(0);
    const link = section.getByTestId("connector-changelog-link");
    await expect(link).toHaveAttribute(
      "href",
      "https://example.com/release/CHANGELOG.md",
    );
    await expect(link).toHaveAttribute("target", "_blank");
    await expect(link).toHaveAttribute("rel", "noopener noreferrer");
    await expect(link).toHaveAccessibleName(
      /전체 기록.*검사용 release-card.*새 탭/,
    );
  });

  await test.step("버전이나 바뀐 점이 없으면 연결 화면에 그 줄과 절을 그리지 않는다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    await openConnection(page, connector("plain-card"));
    await expect(
      page.getByRole("heading", { name: "할 수 있는 일" }),
    ).toBeVisible();
    await expect(page.getByTestId("connector-version")).toHaveCount(0);
    await expect(page.getByTestId("connector-changes")).toHaveCount(0);
  });

  await test.step("버전만 있고 바뀐 점이 없으면 버전 줄만 보이고 바뀐 점 절은 없다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    await openConnection(page, connector("version-only", { version: "0.2.0" }));
    await expect(page.getByTestId("connector-version")).toHaveText(
      "버전 0.2.0",
    );
    await expect(page.getByTestId("connector-changes")).toHaveCount(0);
  });

  await test.step("위쪽 탭은 주소를 바꾸지 않고 같은 화면의 구역 제목으로 옮기고 초점을 준다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    await page.setViewportSize({ width: 900, height: 500 });
    await listConnectors(page, [
      ...["a", "b", "c", "d", "e", "f"].map((id) =>
        connector(`stable-${id}`, { tier: "stable" }),
      ),
      connector("trial-only"),
    ]);
    await page.goto("/connections?filter=all");
    const tabs = page
      .getByRole("navigation", { name: "플러그인 구역" })
      .getByTestId("connector-tier-tab");
    await expect(tabs).toHaveText(["안정", "실험"]);
    await expect(page.getByRole("tablist")).toHaveCount(0);
    const before = page.url();
    const heading = page.getByRole("heading", { name: "실험", exact: true });
    await expect(heading).not.toBeInViewport();
    await tabs.filter({ hasText: "실험" }).click();
    await expect(heading).toBeInViewport();
    await expect(heading).toBeFocused();
    expect(page.url()).toBe(before);
    await tabs.filter({ hasText: "안정" }).click();
    await expect(
      page.getByRole("heading", { name: "안정", exact: true }),
    ).toBeFocused();
    expect(page.url()).toBe(before);
  });
});

const CHANGES = [
  {
    version: "0.3.0",
    date: "2026-12-03",
    items: ["셋째 바뀐 점", "**굵게** 그대로"],
  },
  { version: "0.2.0", date: "2026-12-02", items: ["둘째 바뀐 점"] },
  { version: "0.1.0", date: "2026-12-01", items: ["버전 기록을 시작했어요"] },
];

async function openConnection(
  page: import("@playwright/test").Page,
  item: ReturnType<typeof connector>,
) {
  await listConnectors(page, [item]);
  await page.route(`**/api/connections/${item.id}`, (route) =>
    route.fulfill({
      json: {
        ...CONNECTION_DEFAULTS,
        connectorId: item.id,
        status: "DISCONNECTED",
        secretPrefixes: {},
        values: {},
        checkedAt: null,
        bindings: [],
        undeclaredTools: 0,
      },
    }),
  );
  await page.goto(`/connections/${item.id}`);
}

test("연결 카드의 버전과 도구 요약, 링크는 폭마다 넘치지 않고 키보드로도 열린다 @both", async ({
  page,
}) => {
  await test.step("중간 폭에서는 두 열로 보인다", async () => {
    await page.setViewportSize({ width: 900, height: 900 });
    await listConnectors(page, [connector("first"), connector("second"), rich]);
    await page.goto("/connections");
    await expect(page.getByTestId("connector-card")).toHaveCount(3);
    expect(
      await page
        .getByTestId("connector-grid")
        .evaluate(
          (node) =>
            getComputedStyle(node).gridTemplateColumns.split(" ").length,
        ),
    ).toBe(2);
    expect(
      await page.evaluate(
        () => document.documentElement.scrollWidth <= window.innerWidth,
      ),
    ).toBe(true);
  });

  await test.step("README만 있는 카드와 프로젝트 링크는 키보드로 새 탭을 연다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    await page.setViewportSize({ width: 360, height: 800 });
    const longUrl =
      "https://example.com/" + "a".repeat(500 - "https://example.com/".length);
    await listConnectors(page, [
      connector("readme-only", { readmeUrl: longUrl }),
      connector("project", {
        link: "https://example.com/project",
        linkKind: "project",
        readmeUrl: longUrl,
      }),
    ]);
    await page
      .context()
      .route("https://example.com/**", (route) =>
        route.fulfill({ body: "ok" }),
      );
    await page.goto("/connections");
    // 구역 안은 이름 순이라 project 가 먼저다. 순서에 기대지 않고 이름으로 고른다
    const cards = page.getByTestId("connector-card");
    const readmeOnly = cards.filter({ hasText: "검사용 readme-only" });
    const project = cards.filter({ hasText: "검사용 project" });
    for (const card of [readmeOnly, project]) {
      await card.getByTestId("connector-details").locator("summary").click();
    }
    await expect(readmeOnly.getByTestId("connector-link")).toHaveCount(0);
    await expect(readmeOnly.getByTestId("connector-readme-link")).toBeVisible();
    await expect(project.getByTestId("connector-link")).toHaveAccessibleName(
      /프로젝트 GitHub.*project.*새 탭/,
    );
    const readme = readmeOnly.getByTestId("connector-readme-link");
    await readme.focus();
    await page.keyboard.press("Shift+Tab");
    await page.keyboard.press("Tab");
    await expect(readme).toBeFocused();
    const popup = page.waitForEvent("popup");
    await page.keyboard.press("Enter");
    const opened = await popup;
    await opened.waitForLoadState();
    expect(opened.url()).toBe(longUrl);
    await opened.close();
    expect(
      await page.evaluate(
        () => document.documentElement.scrollWidth <= window.innerWidth,
      ),
    ).toBe(true);
  });

  for (const viewport of [
    { width: 390, height: 844 },
    { width: 1280, height: 900 },
  ]) {
    await test.step(`상세 도구 요약은 평문과 개행을 보존하고 실제 이름 없이 폭 ${viewport.width}에서 넘치지 않는다`, async () => {
      await page.unrouteAll({ behavior: "ignoreErrors" });
      await page.setViewportSize(viewport);
      const summary =
        "<img src=x onerror=alert(1)> **요약**\n" + "가".repeat(1900);
      await listConnectors(page, [
        connector("description-card", {
          tools: [
            { ...tool("write_one", "WRITE"), title: "쓰기 하나", summary },
            { ...tool("old_one", "READ"), approval: "NONE", grant: false },
            { ...tool("bad_one", "WRITE"), summary: "글\u202e" },
            {
              ...tool("empty_one", "READ"),
              title: " ",
              approval: "NONE",
              grant: false,
              summary: " ",
              description: "모델만 읽는 설명이에요.",
            },
          ],
        }),
      ]);
      await page.route("**/api/connections/description-card", (route) =>
        route.fulfill({
          json: {
            ...CONNECTION_DEFAULTS,
            connectorId: "description-card",
            status: "DISCONNECTED",
            secretPrefixes: {},
            values: {},
            checkedAt: null,
            bindings: [],
            undeclaredTools: 0,
          },
        }),
      );
      await page.goto("/connections/description-card");
      const tools = page.getByTestId("connector-tools");
      await expect(tools.getByTestId("connector-tool")).toHaveCount(4);
      const text = tools.getByTestId("connector-tool-caption");
      await expect(text).toHaveCount(1);
      expect(await text.textContent()).toBe(summary);
      // 요약은 이름을 눌러야 펼쳐진다
      await expect(text).toBeHidden();
      await tools.getByText("쓰기 하나", { exact: true }).click();
      await expect(text).toBeVisible();
      await expect(tools.getByText("쓰기 하나", { exact: true })).toHaveCount(
        1,
      );
      await expect(
        tools.getByText("이름 없는 도구", { exact: true }),
      ).toHaveCount(3);
      const shown = await page.locator("body").innerText();
      for (const hidden of [
        "write_one",
        "old_one",
        "bad_one",
        "empty_one",
        "모델만 읽는 설명이에요.",
      ])
        expect(shown).not.toContain(hidden);
      await expect(text.locator("img")).toHaveCount(0);
      await expect(tools.getByTestId("connector-tool-group-title")).toHaveText([
        "볼 수 있는 것",
        "부탁하면 바로 하는 일",
      ]);
      await expect(text).toHaveCSS("white-space", "pre-wrap");
      expect(
        await page.evaluate(
          () => document.documentElement.scrollWidth <= window.innerWidth,
        ),
      ).toBe(true);
      const firstLink = page.getByRole("link").first();
      await firstLink.focus();
      await expect(firstLink).toBeFocused();
      await page.keyboard.press("Tab");
      expect(
        await page.evaluate(() => document.activeElement?.tagName),
      ).not.toBe("BODY");
    });
  }

  await test.step("넓은 화면에서도 두 열까지만 보인다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    await page.setViewportSize({ width: 1440, height: 900 });
    await listConnectors(page, [connector("first"), connector("second"), rich]);
    await page.goto("/connections");
    await expect(page.getByTestId("connector-card")).toHaveCount(3);
    expect(
      await page
        .getByTestId("connector-grid")
        .evaluate(
          (node) =>
            getComputedStyle(node).gridTemplateColumns.split(" ").length,
        ),
    ).toBe(2);
    expect(
      await page.evaluate(
        () => document.documentElement.scrollWidth <= window.innerWidth,
      ),
    ).toBe(true);
  });

  for (const viewport of [
    { width: 390, height: 844 },
    { width: 1280, height: 900 },
  ]) {
    await test.step(`폭 ${viewport.width}에서 버전이 제목 옆에 늘 보이고, 누르면 바뀐 점이 카드 안에 펼쳐진다`, async () => {
      await page.unrouteAll({ behavior: "ignoreErrors" });
      await page.setViewportSize(viewport);
      const released = connector("released-card", {
        title: "긴서비스이름".repeat(20),
        version: "0.3.0",
        changes: CHANGES,
        changelogUrl: "https://example.com/release/CHANGELOG.md",
      });
      const versionOnly = connector("version-only-card", { version: "0.2.0" });
      const bare = connector("bare-card");
      await listConnectors(page, [released, versionOnly, bare]);
      await page.goto("/connections");
      // 구역 안은 이름 순이라 긴 제목의 released 가 맨 뒤다. 순서에 기대지 않고 제목과 버전으로 고른다
      const cards = page.getByTestId("connector-card");
      const releasedCard = cards.filter({ hasText: "v0.3.0" });
      const versionCard = cards.filter({ hasText: "검사용 version-only-card" });
      const bareCard = cards.filter({ hasText: "검사용 bare-card" });
      await expect(cards).toHaveCount(3);
      const version = releasedCard.getByTestId("connector-version");
      // 펼치지 않아도 제목과 같은 줄에 보인다. 긴 제목은 잘리고 버전은 밀려나지 않는다.
      await expect(version).toBeVisible();
      await expect(version).toHaveText(/^v0\.3\.0/);
      const titleBox = (await releasedCard
        .locator("[data-slot=card-title]")
        .boundingBox())!;
      const versionBox = (await version.boundingBox())!;
      const cardBox = (await releasedCard.boundingBox())!;
      expect(versionBox.x).toBeGreaterThanOrEqual(titleBox.x + titleBox.width);
      expect(versionBox.x + versionBox.width).toBeLessThanOrEqual(
        cardBox.x + cardBox.width,
      );
      expect(Math.abs(versionBox.y - titleBox.y)).toBeLessThan(titleBox.height);
      // 버전을 누르면 상세 화면으로 가지 않고 최근 바뀐 점이 펼쳐진다.
      await expect(version).toHaveAttribute("aria-expanded", "false");
      await expect(
        releasedCard.getByTestId("connector-card-changes"),
      ).toHaveCount(0);
      await version.click();
      await expect(page).toHaveURL(/\/connections$/);
      await expect(version).toHaveAttribute("aria-expanded", "true");
      const panel = releasedCard.getByTestId("connector-card-changes");
      await expect(panel.getByTestId("connector-change")).toHaveCount(3);
      await expect(panel.getByTestId("connector-change").nth(0)).toContainText(
        "0.3.0 · 2026. 12. 3.",
      );
      await expect(
        panel.getByTestId("connector-changelog-link"),
      ).toHaveAttribute("href", "https://example.com/release/CHANGELOG.md");
      // 펼친 목록을 눌러도 상세 화면으로 가지 않는다.
      await panel.getByTestId("connector-change").nth(0).click();
      await expect(page).toHaveURL(/\/connections$/);
      expect(
        await page.evaluate(
          () => document.documentElement.scrollWidth <= window.innerWidth,
        ),
      ).toBe(true);
      await version.click();
      await expect(panel).toHaveCount(0);
      // 바뀐 점이 없으면 버전은 누를 수 없는 글자다. 버전이 없으면 그리지 않는다.
      const plain = versionCard.getByTestId("connector-version");
      await expect(plain).toHaveText("v0.2.0");
      await expect(plain).not.toHaveAttribute("aria-expanded", /.*/);
      await expect(versionCard.getByTestId("connector-details")).toHaveCount(0);
      await expect(bareCard.getByTestId("connector-version")).toHaveCount(0);
    });
  }
});
