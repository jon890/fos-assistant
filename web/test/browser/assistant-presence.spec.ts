import { CONVERSATION_URL, expect, test } from "./fixtures.ts";
import { SCRIPT_PAUSE_EVENT } from "../../../test/e2e/fake-hermes.ts";
import {
  exchange,
  saveName,
  script,
  send,
  signInAsNewPerson,
} from "./new-person.ts";
import type {
  Locator,
  Page,
  TestInfo,
} from "../../node_modules/@playwright/test/index.js";

/**
 * 화면에서 잘 보이는 비서를 본다(docs/features/chat/assistant-presence/spec.md 의 REQ1 부터 REQ5, REQ8).
 *
 * <p>휴대폰은 스펙이 정한 360px 의 위 막대를, 넓은 화면은 머리 줄을 본다. 새 사용자로 들어와 다른 검사의 대화와 섞이지 않는다.
 * 답의 상태는 가짜 Hermes 대본의 사건과 멈춤으로 고정한다(rule-59).
 */

const APP_NAME = "검사용 비서";

function mobile(testInfo: TestInfo): boolean {
  return testInfo.project.name === "mobile";
}

async function open(
  page: Page,
  testInfo: TestInfo,
  name: string | null,
): Promise<void> {
  const code = await signInAsNewPerson(
    page,
    testInfo,
    "presence",
    "비서 보는 사람",
  );
  if (mobile(testInfo)) await page.setViewportSize({ width: 360, height: 780 });
  if (name !== null) {
    await page.goto(`/agents/${code}`);
    await saveName(page, name);
  }
  await page.goto("/");
  await expect(page).toHaveURL(CONVERSATION_URL);
  await expect(page.getByRole("textbox", { name: "메시지" })).toBeEnabled();
}

/** 보이는 쪽의 가운데 묶음이다. 휴대폰은 위 막대, 넓은 화면은 머리 줄이다 */
function presence(page: Page, testInfo: TestInfo): Locator {
  return mobile(testInfo)
    ? page.getByTestId("top-bar-presence")
    : page.getByTestId("header-presence");
}

/** 보이는 쪽의 큰 얼굴이다 */
function face(page: Page, testInfo: TestInfo): Locator {
  return page.getByTestId(
    mobile(testInfo) ? "assistant-face" : "header-assistant-face",
  );
}

/** 보이는 쪽의 이름이다 */
function title(page: Page, testInfo: TestInfo): Locator {
  return page.getByTestId(
    mobile(testInfo) ? "top-bar-title" : "header-assistant-name",
  );
}

/** 비서 묶음과 단추가 떠 있는 위쪽 자리다. 휴대폰은 위 막대 자리(`banner`), 넓은 화면은 머리 줄 자리다 */
function bar(page: Page, testInfo: TestInfo): Locator {
  return mobile(testInfo)
    ? page.getByRole("banner").first()
    : page.getByTestId("header-bar");
}

/** 이름 아래 지금 하는 일 줄 가운데 보이는 것이다. 위 막대와 머리 줄에 함께 그려지고 CSS 가 한쪽을 숨긴다 */
function liveLine(page: Page): Locator {
  return page.getByTestId("live-line").filter({ visible: true });
}

/** 대화 스크롤 상자의 위 끝이다. 이름 아래 줄이 생기고 사라져도 같아야 한다(REQ2) */
async function scrollTopOf(page: Page): Promise<number> {
  return Math.round(
    (await page.getByTestId("message-scroll").boundingBox())!.y,
  );
}

async function heightOf(locator: Locator): Promise<number> {
  return Math.round((await locator.boundingBox())!.height);
}

/** 화면을 라이트와 다크로 찍어 남긴다. 작성자와 verify 가 눈으로 본다(설계 「검증 전략」) */
async function shoot(page: Page, testInfo: TestInfo, name: string) {
  for (const theme of ["light", "dark"] as const) {
    await page.evaluate(
      (dark) => document.documentElement.classList.toggle("dark", dark),
      theme === "dark",
    );
    const path = testInfo.outputPath(
      `assistant-presence-${name}-${testInfo.project.name}-${theme}.png`,
    );
    await page.screenshot({ path, animations: "disabled" });
    await testInfo.attach(`${name}-${theme}`, {
      path,
      contentType: "image/png",
    });
  }
  await page.evaluate(() => document.documentElement.classList.remove("dark"));
}

/** 대본의 멈춤에 닿기 전에 풀면 아무 일도 없으므로, 답이 들어올 때까지 풀기를 되풀이한다 */
async function finish(
  page: Page,
  release: () => Promise<void>,
  answers: number,
) {
  await expect
    .poll(async () => {
      await release();
      return page.getByTestId("assistant-message").count();
    })
    .toBe(answers);
}

test("떠 있는 비서의 얼굴과 이름은 대화가 있는지와 이름을 지었는지, 화면 폭에 맞게 보인다 @both", async ({
  page,
}, testInfo) => {
  await test.step("이름을 지은 사용자는 새 대화 화면 인사 위에 96px 캐릭터와 이름이 있고, 첫 메시지 뒤 위쪽 묶음으로 옮겨 간다", async () => {
    await open(page, testInfo, "토리");
    // REQ5: 새 대화 화면에서는 인사 위에 96px 캐릭터와 이름이 있고 위 막대와 머리 줄 가운데는 비었다.
    const start = page.getByTestId("start-assistant");
    const jelly = start.locator("svg");
    await expect(jelly).toHaveAttribute("data-mood", "idle");
    await expect(jelly).toHaveAttribute("data-motion", "blink");
    expect(await heightOf(jelly)).toBe(96);
    await expect(page.getByTestId("start-assistant-name")).toHaveText("토리");
    const greeting = page.getByRole("heading", {
      level: 1,
      name: /무엇을 도와드릴까요\?$/,
    });
    expect((await start.boundingBox())!.y).toBeLessThan(
      (await greeting.boundingBox())!.y,
    );
    await expect(face(page, testInfo)).toHaveCount(0);
    // 「할 일」 단추는 메인 내비게이션으로 옮겨 위 막대에 없다(todo-screen spec REQ6).
    await expect(page.getByTestId("todo-entry")).toHaveCount(0);
    await shoot(page, testInfo, "start");

    // DECISION21: 첫 메시지를 보내면 큰 캐릭터가 사라지고 위쪽에 얼굴과 이름이 나타난다.
    await exchange(page, `큰 비서 검사 ${testInfo.project.name}`);
    await expect(start).toHaveCount(0);
    await expect(title(page, testInfo)).toHaveText("토리");
    // REQ1, REQ3: 얼굴은 60px 이다. 휴대폰은 묶음의 가로 가운데가 화면 가운데와 같고, 넓은 화면은 대화 화면 왼쪽 위다.
    const faceBox = (await face(page, testInfo).boundingBox())!;
    expect(Math.round(faceBox.width)).toBe(60);
    const box = (await presence(page, testInfo).boundingBox())!;
    const frame = mobile(testInfo)
      ? { x: 0, width: page.viewportSize()!.width }
      : (await bar(page, testInfo).boundingBox())!;
    if (mobile(testInfo))
      for (const item of [box, faceBox])
        expect(
          Math.abs(item.x + item.width / 2 - (frame.x + frame.width / 2)),
        ).toBeLessThanOrEqual(1);
    else
      for (const item of [box, faceBox]) {
        expect(item.x).toBeGreaterThanOrEqual(frame.x);
        expect(item.x + item.width).toBeLessThan(frame.x + frame.width / 4);
      }
    // REQ8: 캐릭터는 읽기 프로그램에 숨고 이름은 글로 읽힌다.
    await expect(face(page, testInfo)).toHaveAttribute("aria-hidden", "true");
    await expect(
      presence(page, testInfo).getByText("토리", { exact: true }),
    ).toBeVisible();
    await shoot(page, testInfo, "room");

    if (mobile(testInfo)) {
      // REQ1: 위로 스크롤해도 위 막대가 그대로 보인다.
      await page
        .getByTestId("message-scroll")
        .evaluate((node) => node.scrollTo({ top: 0 }));
      await expect(face(page, testInfo)).toBeInViewport();
    } else {
      // REQ3: 얼굴은 왼쪽 위 하나뿐이고 위쪽 가운데의 메뉴와 겹치지 않는다.
      await expect(page.getByTestId("header-assistant-face")).toHaveCount(1);
      const menu = (await page
        .getByRole("navigation", { name: "주요 화면" })
        .boundingBox())!;
      expect(box.x + box.width).toBeLessThan(menu.x);
    }
  });

  await test.step("위 막대 없이 대화가 위 끝까지 올라가고 비서는 그 위에 떠 있으며, 묶음의 빈 자리는 누르기를 통과시킨다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    await open(page, testInfo, "토리");
    await exchange(page, `겹침 검사 ${testInfo.project.name}`);
    await expect(title(page, testInfo)).toHaveText("토리");
    // DECISION26: 위 막대가 없어 대화 스크롤 상자가 위쪽 자리의 위 끝에서 시작하고, 위쪽 84px 만 옅게 덮는다.
    const barBox = (await bar(page, testInfo).boundingBox())!;
    expect(Math.round(barBox.height)).toBe(84);
    const scroll = page.getByTestId("message-scroll");
    expect(Math.round((await scroll.boundingBox())!.y)).toBe(
      Math.round(barBox.y),
    );
    const box = (await presence(page, testInfo).boundingBox())!;
    // 오른쪽 위에 떠 있던 「할 일」 단추는 없앴다. 할 일은 메인 내비게이션의 「할 일」 곳으로 간다(todo-screen spec REQ6, 사용자 2026-12-05).
    await expect(page.getByTestId("todo-entry")).toHaveCount(0);
    // rule-61: 묶음을 빼도 대화 스크롤 상자와 입력창 자리가 같다. 묶음이 레이아웃 흐름 밖에 있다.
    // 두 상태를 한 번의 동기 실행 안에서 재서, 그 사이 다른 갱신이 끼어 배치가 바뀌는 경우를 뺀다.
    const boxes = await presence(page, testInfo).evaluate((node) => {
      const element = node as HTMLElement;
      const read = () =>
        ['[data-testid="message-scroll"]', 'textarea[aria-label="메시지"]'].map(
          (selector) => {
            const rect = document
              .querySelector(selector)!
              .getBoundingClientRect();
            return {
              x: rect.x,
              y: rect.y,
              width: rect.width,
              height: rect.height,
            };
          },
        );
      const shown = read();
      element.style.display = "none";
      const hidden = read();
      element.style.display = "";
      return { shown, hidden };
    });
    expect(boxes.hidden).toEqual(boxes.shown);
    // 대화 첫 줄은 맨 위로 올려도 묶음 아래에서 시작해 얼굴과 이름에 가리지 않는다.
    await scroll.evaluate((node) => node.scrollTo({ top: 0 }));
    const first = (await page
      .getByTestId("user-message")
      .first()
      .boundingBox())!;
    expect(first.y).toBeGreaterThanOrEqual(box.y + box.height);
    // 묶음 안이라도 얼굴과 이름 판 밖의 빈 자리는 누르기가 아래로 지나간다. 얼굴은 누르기를 받는다.
    const faceBox = (await face(page, testInfo).boundingBox())!;
    const hit = (x: number, y: number) =>
      page.evaluate(
        ([px, py]) => {
          const target = document.elementFromPoint(px, py);
          return target?.closest('[data-testid$="presence"]')
            ? "presence"
            : "below";
        },
        [x, y] as const,
      );
    // 넓은 화면의 묶음은 얼굴과 이름에 꼭 맞아 빈 자리가 없으므로 얼굴 바로 오른쪽을 누른다.
    expect(
      mobile(testInfo)
        ? await hit(box.x + 2, box.y + box.height - 2)
        : await hit(box.x + box.width + 8, faceBox.y + 8),
    ).toBe("below");
    expect(
      await hit(faceBox.x + faceBox.width / 2, faceBox.y + faceBox.height / 2),
    ).toBe("presence");
    // 이름 알약은 얼굴 아래쪽에 8px 겹친다.
    const nameBox = (await title(page, testInfo).boundingBox())!;
    expect(Math.round(faceBox.y + faceBox.height - nameBox.y)).toBe(8);
    await shoot(page, testInfo, "overlay");
    // 얼굴과 이름을 누르면 메인 내비게이션의 「할 일」 화면으로 간다. 옆 패널은 없다(todo-screen spec REQ6).
    await presence(page, testInfo).getByTestId("presence-open").click();
    await expect(page).toHaveURL(/\/todo$/);
    await expect(page.getByTestId("todo-panel")).toHaveCount(0);
  });

  await test.step("대화가 없는 화면은 비서를 띄우지 않아 안내 제목이 가리지 않는다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    await open(page, testInfo, "토리");
    await exchange(page, `대화 없음 검사 ${testInfo.project.name}`);
    // 지워진 대화를 여는 것처럼 메시지 읽기가 「대화를 찾을 수 없어요」 로 답하게 한다.
    await page.route("**/api/chat/conversations/*/messages/page*", (route) =>
      route.fulfill({
        status: 404,
        json: { code: "CONVERSATION_NOT_FOUND", message: "대화가 없다" },
      }),
    );
    await page.reload();
    const heading = page.getByRole("heading", {
      name: "대화를 찾을 수 없어요",
    });
    await expect(heading).toBeVisible();
    const headingBox = (await heading.boundingBox())!;
    const hitsHeading = await heading.evaluate(
      (node, [x, y]) => node.contains(document.elementFromPoint(x, y)),
      [
        headingBox.x + headingBox.width / 2,
        headingBox.y + headingBox.height / 2,
      ] as const,
    );
    expect(hitsHeading).toBe(true);
    await expect(page.getByTestId("top-bar-presence")).toHaveCount(0);
  });

  await test.step("이름을 짓지 않은 사용자는 휴대폰 위 막대에 앱 이름, 넓은 화면 머리 줄에는 얼굴만 있고 새 대화 화면에는 캐릭터만 있다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    await open(page, testInfo, null);
    await expect(
      page.getByTestId("start-assistant").locator("svg"),
    ).toBeVisible();
    await expect(page.getByTestId("start-assistant-name")).toHaveCount(0);
    await exchange(page, `짓기 전 검사 ${testInfo.project.name}`);
    await expect(face(page, testInfo)).toBeVisible();
    if (mobile(testInfo))
      await expect(title(page, testInfo)).toHaveText(APP_NAME);
    else await expect(title(page, testInfo)).toHaveCount(0);
  });

  await test.step("휴대폰 위 막대의 긴 이름은 한 줄에서 말줄임이 된다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    // 넓은 화면은 agent-avatar-name.spec.ts 가 본다
    if (!mobile(testInfo)) return;
    const longName = "아주 긴 이름을 가진 우리 집 비서".repeat(5);
    await open(page, testInfo, longName);
    await exchange(page, `긴 이름 ${testInfo.project.name}`);
    const name = title(page, testInfo);
    await expect(name).toHaveText(longName);
    const shape = await name.evaluate((element) => ({
      lines: Math.round(
        element.getBoundingClientRect().height /
          parseFloat(getComputedStyle(element).lineHeight),
      ),
      clipped: element.scrollWidth > element.clientWidth,
      ellipsis: getComputedStyle(element).textOverflow,
    }));
    expect(shape).toEqual({ lines: 1, clipped: true, ellipsis: "ellipsis" });
  });
});

test.describe("움직임을 켠 브라우저", () => {
  test.use({ reducedMotion: "no-preference" });

  test("답이 도는 동안 이름 아래에 지금 하는 일이 알약과 같은 글로 보이고, 누르면 도는 답으로 가며, 끝나면 사라진다 @both", async ({
    page,
    hermes,
  }, testInfo) => {
    test.setTimeout(90_000);
    await open(page, testInfo, "토리");
    // 위로 스크롤할 거리가 있도록 긴 답을 먼저 받는다.
    const long = `긴 답 ${testInfo.project.name}`;
    await script(
      long,
      Array.from(
        { length: 60 },
        (_, index) => `${index + 1}번째 문단이에요.`,
      ).join("\n\n"),
    );
    await send(page, long);
    await expect(page.getByTestId("assistant-message")).toHaveCount(1, {
      timeout: 30_000,
    });
    await expect(liveLine(page)).toHaveCount(0);
    const idleTop = await scrollTopOf(page);
    // DECISION26: 대화를 맨 아래로 내려 봐도 접지 않고 60px 얼굴과 이름을 늘 펼친다. 대화가 비서 뒤로 지나간다.
    const scroll = page.getByTestId("message-scroll");
    await scroll.evaluate((node) => node.scrollTo({ top: node.scrollHeight }));
    await expect(title(page, testInfo)).toBeVisible();
    expect(await heightOf(face(page, testInfo))).toBe(60);
    await shoot(page, testInfo, "scrolled");

    const input = `지금 하는 일 ${testInfo.project.name}`;
    await script(input, "다 찾았어요.", [
      { event: "tool.started", tool: "web_search", preview: "서울 날씨" },
      { event: SCRIPT_PAUSE_EVENT },
      {
        event: "tool.completed",
        tool: "web_search",
        duration: 0.2,
        error: false,
      },
      { event: "tool.started", tool: "browser_page_read", preview: "" },
      { event: SCRIPT_PAUSE_EVENT },
      {
        event: "tool.completed",
        tool: "browser_page_read",
        duration: 0.2,
        error: false,
      },
      { event: SCRIPT_PAUSE_EVENT },
    ]);
    try {
      await send(page, input);
      // REQ2: 알약의 문장과 대상이 이름 아래에 보이고 걸린 시간은 없다.
      await expect(liveLine(page)).toHaveText("검색하고 있어요 서울 날씨");
      const pill = page.locator('[data-testid="activity-block"][data-pill]');
      await expect(pill).toContainText("검색하고 있어요");
      await expect(pill).toContainText("서울 날씨");
      // REQ8: 한 줄은 바뀔 때마다 따로 알리지 않는다.
      expect(
        await liveLine(page).evaluate((node) => node.closest("[aria-live]")),
      ).toBeNull();
      // 이름 아래 줄이 생겨도 대화 스크롤 상자 자리가 같다.
      expect(await scrollTopOf(page)).toBe(idleTop);
      await shoot(page, testInfo, "working");

      // DECISION17: 위로 스크롤한 뒤 누르면 도는 답 줄의 끝이 스크롤 상자 안에 보인다.
      await scroll.evaluate((node) => node.scrollTo({ top: 0 }));
      await expect(page.getByTestId("live-avatar")).not.toBeInViewport();
      await liveLine(page).click();
      await expect(page.getByTestId("live-avatar")).toBeInViewport();

      // REQ4: 답 자리가 보이는 채로 브라우저 도구가 돌면 큰 얼굴과 답 자리 캐릭터가 함께 브라우저 조작 모습이다.
      // DECISION11: 브라우저 카드가 생기면 상태 줄이 지금 하는 일보다 앞서 이름 아래 한 줄을 쓰고, 이름은 남는다.
      await hermes.releaseLongActivity();
      await expect(page.getByTestId("live-avatar")).toHaveAttribute(
        "data-mood",
        "browser",
      );
      await expect(page.getByTestId("live-avatar")).toBeInViewport();
      await expect(face(page, testInfo).locator("svg")).toHaveAttribute(
        "data-mood",
        "browser",
      );
      await expect(face(page, testInfo).locator("svg")).toHaveAttribute(
        "data-motion",
        "loop",
      );
      await expect(
        presence(page, testInfo).getByTestId("status-line"),
      ).toBeVisible();
      await expect(liveLine(page)).toHaveCount(0);
      await expect(title(page, testInfo)).toHaveText("토리");
      expect(await scrollTopOf(page)).toBe(idleTop);
    } finally {
      await finish(page, () => hermes.releaseLongActivity(), 2);
    }
    // 답이 끝나면 지금 하는 일 줄이 없고 대화 자리는 그대로다.
    await expect(liveLine(page)).toHaveCount(0);
    expect(await scrollTopOf(page)).toBe(idleTop);
  });
});

test("비서 캐릭터는 목록이 늦거나 화면이 낮거나 움직임을 줄여도 새 대화 화면을 흔들지 않는다 @both", async ({
  page,
  hermes,
}, testInfo) => {
  await test.step("기본 비서가 없거나 목록이 늦게 와도 새 대화 화면이 흔들리지 않는다", async () => {
    await open(page, testInfo, null);
    const composer = page.getByRole("textbox", { name: "메시지" });
    // 목록이 늦게 와도 캐릭터 자리를 미리 잡아 입력창이 밀리지 않는다(rule-61).
    let release = () => {};
    const gate = new Promise<void>((resolve) => {
      release = resolve;
    });
    await page.route("**/api/agents", async (route) => {
      await gate;
      await route.continue();
    });
    await page.reload();
    await expect(page.getByTestId("start-assistant")).toBeAttached();
    const before = (await composer.boundingBox())!.y;
    release();
    await expect(
      page.getByTestId("start-assistant").locator("svg"),
    ).toBeVisible();
    expect(Math.round((await composer.boundingBox())!.y)).toBe(
      Math.round(before),
    );
    await page.unroute("**/api/agents");

    // DECISION19: 기본 비서가 없으면 캐릭터 없이 지금 안내만 보인다.
    await page.route("**/api/agents", (route) =>
      route.fulfill({
        json: [
          {
            code: "other",
            name: "다른 에이전트",
            visibility: "PRIVATE",
            acceptsAttachments: true,
            primary: false,
          },
        ],
      }),
    );
    await page.reload();
    await expect(page.getByTestId("primary-unavailable")).toBeVisible();
    await expect(page.getByTestId("start-assistant")).toHaveCount(0);
  });

  await test.step("움직임 줄이기에서는 큰 얼굴과 새 대화 캐릭터가 멈춘 그림이다", async () => {
    if (testInfo.project.name !== "desktop") return;
    await page.unrouteAll({ behavior: "ignoreErrors" });
    await page.emulateMedia({ reducedMotion: "reduce" });
    await open(page, testInfo, "토리");
    const stopped = async (jelly: Locator) => {
      await expect(jelly).toHaveAttribute("aria-hidden", "true");
      const animations = await jelly.evaluate((svg) =>
        [svg, ...svg.querySelectorAll("*")].map(
          (node) => getComputedStyle(node).animationName,
        ),
      );
      expect(new Set(animations)).toEqual(new Set(["none"]));
    };
    await stopped(page.getByTestId("start-assistant").locator("svg"));
    const input = `멈춤 ${testInfo.project.name}`;
    await script(input, "다 했어요.", [
      { event: "tool.started", tool: "browser_page_read", preview: "" },
      { event: SCRIPT_PAUSE_EVENT },
    ]);
    try {
      await send(page, input);
      await expect(face(page, testInfo).locator("svg")).toHaveAttribute(
        "data-mood",
        "browser",
      );
      await stopped(face(page, testInfo).locator("svg"));
    } finally {
      await finish(page, () => hermes.releaseLongActivity(), 1);
    }
  });

  await test.step("휴대폰 키보드가 올라오거나 세로가 낮으면 새 대화 캐릭터가 숨고 입력창이 보이는 영역 안에 있다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    // 키보드는 휴대폰 폭에서 본다
    if (!mobile(testInfo)) return;
    await open(page, testInfo, "토리");
    const start = page.getByTestId("start-assistant");
    const composer = page.getByRole("textbox", { name: "메시지" });
    await expect(start).toBeVisible();
    await composer.focus();
    // 아이폰 Safari 는 창이 줄지 않아 키보드 표지로 안다(use-keyboard-viewport.ts). 키보드가 화면 아래를 가린 것처럼
    // 보이는 높이를 400px 로 줄이고, 그 안에 입력창 전체가 들어오는지 본다.
    await page.evaluate(() => {
      const root = document.documentElement;
      root.dataset.keyboard = "open";
      root.style.setProperty("--keyboard-viewport-height", "400px");
      root.style.setProperty("--keyboard-viewport-top", "0px");
    });
    await expect(start).toBeHidden();
    const visible = (await composer.boundingBox())!;
    expect(visible.y).toBeGreaterThanOrEqual(0);
    expect(visible.y + visible.height).toBeLessThanOrEqual(400);
    await page.evaluate(() => {
      const root = document.documentElement;
      delete root.dataset.keyboard;
      root.style.removeProperty("--keyboard-viewport-height");
      root.style.removeProperty("--keyboard-viewport-top");
    });
    await expect(start).toBeVisible();
    // 안드로이드 Chrome 은 창이 줄어 세로 높이로 안다.
    await page.setViewportSize({ width: 360, height: 420 });
    await expect(start).toBeHidden();
    await expect(composer).toBeInViewport({ ratio: 1 });
  });
});
