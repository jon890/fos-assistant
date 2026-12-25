import { expect, test } from "./fixtures.ts";
import { startNextCondition } from "./next-condition.ts";
import { waitForStartComposer } from "./helpers.ts";
import {
  cleanupMemories,
  confirmDelete,
  createMemory,
  memoryRow,
  openRow,
  reloadMemoryListBySaving,
} from "./memory-page.ts";
import type {
  Locator,
  Page,
  TestInfo,
} from "../../node_modules/@playwright/test/index.js";

// 움직임 자체를 검사하므로 공통 fixture의 움직임 줄이기를 여기서는 쓰지 않는다.
test.use({ reducedMotion: "no-preference" });

/** 그 요소에 지금 걸린 animation 의 이름과 길이를 읽는다. */
function animationOf(element: Locator) {
  return element.evaluate((node) => {
    const style = getComputedStyle(node);
    return { name: style.animationName, duration: style.animationDuration };
  });
}

async function send(page: Page, text: string) {
  await waitForStartComposer(page);
  await page.getByRole("textbox", { name: "메시지" }).fill(text);
  await page.getByRole("button", { name: "보내기" }).click();
}

/** 보관함에서 그 대화로 가는 링크다. 대화상자가 열린 동안에는 목록이 접근성 트리에서 빠지므로 역할로 찾지 않는다. */
/**
 * 답을 받아 오는 요청을 붙잡아 둔다. 붙잡힌 동안 화면은 보낸 말풍선과 기다림 줄을 그대로 둔다.
 * 돌려준 함수를 부르면 요청이 나간다.
 */
async function holdChatStream(page: Page): Promise<() => void> {
  let release: () => void = () => {};
  const held = new Promise<void>((resolve) => {
    release = resolve;
  });
  await page.route("**/api/chat/stream", async (route) => {
    await held;
    await route.continue();
  });
  return release;
}

/** 화면을 연 뒤 시작한 CSS 전환의 속성 이름이다. */
function startedTransitions(page: Page) {
  return page.evaluate(() => [
    ...(window as unknown as { startedTransitions: Set<string> })
      .startedTransitions,
  ]);
}

/** `data-leaving` 이 붙은 대화 줄의 주소를 `window.leavingSeen` 에 적어 둔다. 줄은 곧 사라지므로 붙는 순간에 적는다. */
async function recordLeavingRows(page: Page) {
  await page.addInitScript(() => {
    const seen: string[] = [];
    (window as unknown as { leavingSeen: string[] }).leavingSeen = seen;
    new MutationObserver((records) => {
      for (const record of records) {
        const row = record.target as Element;
        if (row.getAttribute("data-leaving") !== "true") continue;
        seen.push(
          row.querySelector("a")?.getAttribute("href") ?? row.textContent ?? "",
        );
      }
    }).observe(document, {
      attributes: true,
      subtree: true,
      attributeFilter: ["data-leaving"],
    });
  });
}

function leavingSeen(page: Page) {
  return page.evaluate(
    () => (window as unknown as { leavingSeen: string[] }).leavingSeen,
  );
}

test("기억은 생기고 지워질 때만 움직이고 다시 읽지 못해도 남은 줄이 보인다", async ({
  page,
}, testInfo) => {
  await test.step("새 기억은 등장 움직임을 갖고 지운 기억은 나가는 움직임을 거쳐 사라진다", async () => {
    const title = `움직임 기억 ${testInfo.project.name} ${Date.now()}`;
    await recordLeavingRows(page);
    const refreshTitle = `목록 갱신 ${testInfo.project.name} ${Date.now()}`;
    await createMemory(page, {
      scope: "USER",
      title: refreshTitle,
      content: "목록 갱신용 기억",
    });
    await page.goto("/memory");
    // 화면을 연 뒤에 생긴 기억이 되도록 연 다음 만들고 목록을 다시 읽게 한다.
    await createMemory(page, {
      scope: "USER",
      title,
      content: "움직임을 검사하는 기억",
    });
    await reloadMemoryListBySaving(page, refreshTitle);
    const item = memoryRow(page, title);
    await expect(item).toBeVisible();
    expect(await animationOf(item), "화면을 연 뒤에 생긴 기억").toEqual({
      name: "message-assistant",
      duration: "0.2s",
    });

    await page.reload();
    await expect(item).toBeVisible();
    expect((await animationOf(item)).name, "처음부터 있던 기억").toBe("none");

    await openRow(page, title);
    await confirmDelete(page, title);
    await expect(item).toHaveCount(0);
    expect(
      (await leavingSeen(page)).length,
      "사라지기 전에 data-leaving 이 붙은 기억 수",
    ).toBe(1);
    await cleanupMemories(page, [title, refreshTitle]);
  });

  await test.step("기억을 지운 뒤 목록을 다시 읽지 못해도 남은 줄이 투명한 채로 있지 않다", async () => {
    await startNextCondition(page);
    const title = `움직임 다시 읽기 실패 ${testInfo.project.name} ${Date.now()}`;
    await recordLeavingRows(page);
    await createMemory(page, {
      scope: "USER",
      title,
      content: "다시 읽기가 실패하는 기억",
    });
    await page.goto("/memory");
    const item = memoryRow(page, title);
    await expect(item).toBeVisible();
    await openRow(page, title);

    try {
      // 지우기 요청은 그대로 보내 성공시키고, 뒤이어 목록을 다시 읽는 요청만 실패시킨다.
      await page.route("**/api/memories", (route) =>
        route.request().method() === "GET"
          ? route.fulfill({
              status: 500,
              contentType: "application/json",
              body: JSON.stringify({
                code: "INTERNAL_ERROR",
                message: "다시 읽기 실패",
              }),
            })
          : route.continue(),
      );
      const removed = page.waitForResponse(
        (response) =>
          response.request().method() === "DELETE" &&
          /\/api\/memories\/\d+$/.test(new URL(response.url()).pathname),
      );
      const reloaded = page.waitForResponse(
        (response) =>
          response.request().method() === "GET" &&
          new URL(response.url()).pathname === "/api/memories",
      );
      await item.getByRole("button", { name: "지우기" }).click();
      await page
        .getByRole("alertdialog")
        .getByRole("button", { name: "지우기" })
        .click();
      expect((await removed).ok(), "기억 지우기 요청의 성공 여부").toBe(true);
      expect((await reloaded).status(), "목록 다시 읽기의 상태 코드").toBe(500);

      await expect(item, "다시 읽지 못해 남은 줄").toBeVisible();
      await expect(item, "남은 줄의 data-leaving 속성").not.toHaveAttribute(
        "data-leaving",
      );
      expect(
        await item.evaluate((node) => getComputedStyle(node).opacity),
        "남은 줄의 불투명도",
      ).toBe("1");
      expect(
        (await leavingSeen(page)).length,
        "다시 읽기 전에 data-leaving 이 붙은 기억 수",
      ).toBe(1);
    } finally {
      await page.unroute("**/api/memories");
      await cleanupMemories(page, [title]);
    }
  });
});

/** 「설정」 을 거쳐 「예약 작업」 을 눌러 화면을 옮기고 그 화면의 제목이 보일 때까지 기다린다. 탭 바와 옆 막대는 그대로다. */
async function goToTasks(page: Page, _testInfo: TestInfo) {
  await page
    .getByRole("navigation", { name: "주요 화면" })
    .getByRole("link", { name: "설정", exact: true })
    .click();
  await expect(page).toHaveURL(/\/settings$/);
  await page
    .getByRole("navigation", { name: "설정 메뉴" })
    .getByRole("link", { name: "예약 작업", exact: true })
    .click();
  await expect(page).toHaveURL(/\/tasks$/);
  await expect(
    page.getByRole("heading", { name: "예약 작업", exact: true, level: 1 }),
  ).toBeVisible();
}

test("대화와 화면 틀은 새로 생긴 것만 움직이고 다시 만들어지지 않는다", async ({
  page,
}, testInfo) => {
  await test.step("새로 보낸 줄만 등장 움직임을 갖고 답이 저장된 뒤와 대화를 다시 연 뒤에는 움직이지 않는다", async () => {
    const release = await holdChatStream(page);
    try {
      await page.goto("/");
      await send(page, "등장 움직임 검사");

      const bubble = page.getByTestId("user-message");
      await expect(bubble).toBeVisible();
      expect(await animationOf(bubble), "보낸 직후의 내 말풍선").toEqual({
        name: "message-user",
        duration: "0.2s",
      });
      // transform-origin 의 계산값은 px 이다. 오른쪽 아래 모서리면 말풍선의 폭과 높이와 같다.
      const origin = await bubble.evaluate((node) => {
        const [x, y] = getComputedStyle(node)
          .transformOrigin.split(" ")
          .map(parseFloat);
        return {
          x,
          y,
          width: (node as HTMLElement).offsetWidth,
          height: (node as HTMLElement).offsetHeight,
        };
      });
      expect(
        Math.abs(origin.x - origin.width),
        "내 말풍선이 커지는 기준점의 가로",
      ).toBeLessThanOrEqual(1);
      expect(
        Math.abs(origin.y - origin.height),
        "내 말풍선이 커지는 기준점의 세로",
      ).toBeLessThanOrEqual(1);
      const pending = page.getByTestId("pending-assistant");
      await expect(pending).toBeVisible();
      expect(await animationOf(pending), "답을 기다리는 비서 줄").toEqual({
        name: "message-assistant",
        duration: "0.2s",
      });

      release();
      await expect(page.getByRole("button", { name: "답 복사" })).toBeVisible({
        timeout: 30_000,
      });
      // 답이 저장되면 줄이 숫자 id 로 바뀐다. 그 줄에는 걸린 animation 이 없어야 한다.
      await expect
        .poll(() => bubble.evaluate((node) => node.getAnimations().length), {
          message: "답이 저장된 뒤 내 말풍선에 걸린 animation 수",
        })
        .toBe(0);
      expect(
        (await animationOf(page.getByTestId("assistant-message"))).name,
        "저장된 비서 줄",
      ).toBe("none");
      expect(
        (await animationOf(page.getByTestId("assistant-body"))).name,
        "저장된 답 본문",
      ).toBe("none");

      await page.reload();
      await expect(bubble).toBeVisible();
      await expect(page.getByTestId("assistant-message")).toBeVisible();
      expect((await animationOf(bubble)).name, "다시 연 대화의 내 말풍선").toBe(
        "none",
      );
      expect(
        (await animationOf(page.getByTestId("assistant-message"))).name,
        "다시 연 대화의 비서 줄",
      ).toBe("none");
    } finally {
      release();
    }
  });

  await test.step("작업 과정 블록은 높이가 transition 으로 바뀌고 접힌 내용은 보이지 않는다", async () => {
    await startNextCondition(page);
    await page.goto("/");
    await send(page, "작업 과정 펼침 검사");
    const block = page
      .locator('[data-testid="activity-block"][data-mode="saved"]')
      .last();
    await expect(block).toBeVisible({ timeout: 30_000 });

    const collapsible = block.locator(".collapsible");
    const transition = await collapsible.evaluate((node) => {
      const style = getComputedStyle(node);
      return {
        property: style.transitionProperty,
        duration: style.transitionDuration,
      };
    });
    expect(transition.property).toContain("grid-template-rows");
    expect(transition.duration).toBe("0.26s");

    const toggle = block.getByTestId("activity-toggle");
    const openPanel = block.getByTestId("activity-open-panel");
    await expect(toggle).toHaveAttribute("aria-expanded", "false");
    await expect(openPanel).toBeHidden();
    expect(
      await collapsible.evaluate((node) => node.getBoundingClientRect().height),
      "접힌 내용의 높이",
    ).toBe(0);

    await toggle.click();
    await expect(openPanel).toBeVisible();
    await expect
      .poll(
        () =>
          collapsible.evaluate((node) => node.getBoundingClientRect().height),
        { message: "펼친 내용의 높이" },
      )
      .toBeGreaterThan(40);

    // 접으면 높이가 다 줄어든 뒤에 숨는다. 접힌 단추에는 초점이 가지 않는다.
    await toggle.click();
    await expect(openPanel).toBeHidden();
    await expect
      .poll(
        () =>
          collapsible.evaluate((node) => node.getBoundingClientRect().height),
        { message: "다시 접은 내용의 높이" },
      )
      .toBe(0);
    expect(
      await openPanel.evaluate((node) => node.closest("[inert]") !== null),
      "접힌 내용은 inert 다",
    ).toBe(true);
  });

  await test.step("화면을 옮기면 본문만 바뀌고 화면 틀은 같은 DOM 노드로 남는다", async () => {
    await startNextCondition(page);
    await page.goto("/");
    // 탭 바와 옆 막대는 네 곳을 오가도 그대로 남는다.
    const shell = page.getByRole("navigation", { name: "주요 화면" });
    await expect(shell).toBeVisible();
    await shell.evaluate((node) => node.setAttribute("data-probe", "shell"));

    await goToTasks(page, testInfo);
    await expect(
      shell,
      "옮긴 뒤에도 화면 틀이 다시 만들어지지 않는다",
    ).toHaveAttribute("data-probe", "shell");
    expect(
      await page.locator('[data-probe="shell"]').count(),
      "표시를 붙인 화면 틀의 수",
    ).toBe(1);
  });

  await test.step("첫 메시지를 보내 주소가 바뀌어도 대화가 다시 만들어지지 않는다", async () => {
    await startNextCondition(page);
    await page.goto("/");
    const composer = page.getByRole("textbox", { name: "메시지" });
    await expect(composer).toBeVisible();
    await composer.evaluate((node) =>
      node.setAttribute("data-probe", "composer"),
    );

    await send(page, "주소가 바뀌는 첫 메시지 검사");
    await expect(page).toHaveURL(/\/chat\/[^/]+$/);
    await expect(page.getByTestId("assistant-message")).toBeVisible({
      timeout: 30_000,
    });
    await expect(page.getByRole("button", { name: "답 복사" })).toBeVisible({
      timeout: 30_000,
    });
    await expect(
      composer,
      "주소가 바뀐 뒤에도 입력창이 같은 DOM 노드다",
    ).toHaveAttribute("data-probe", "composer");
  });
});

test("펼치는 내용은 밀리지 않고, 움직임을 줄이면 말풍선과 입력창, 새 메시지, 화면 이동이 바로 바뀐다 @both", async ({
  page,
}, testInfo) => {
  await test.step("작업 과정 블록을 펼치는 동안 단추를 화면에 맞춰도 안쪽 내용이 스크롤로 밀리지 않는다", async () => {
    await page.goto("/");
    await send(page, "펼치는 중 스크롤 검사");
    const block = page
      .locator('[data-testid="activity-block"][data-mode="saved"]')
      .last();
    await expect(block).toBeVisible({ timeout: 30_000 });

    // Playwright 의 click 은 누르기 전에 단추를 화면에 맞춘다(scrollIntoView). 펼치는 transition 이 처음일 때는 단추가 잘려 있다.
    // 안쪽 칸이 스크롤 상자면 내용이 위로 밀렸다가 다 펼쳐질 때 제자리로 튀어, 누른 자리와 단추의 자리가 어긋난다.
    // transition 을 처음에 세워 두고 한 번에 재서, 타이밍에 기대지 않고 같은 상황을 만든다.
    const probe = await block.evaluate(async (root) => {
      const collapsible = root.querySelector(".collapsible") as HTMLElement;
      const inner = collapsible.firstElementChild as HTMLElement;
      const button = root.querySelector(
        '[data-testid="activity-open-panel"]',
      ) as HTMLElement;
      (
        root.querySelector('[data-testid="activity-toggle"]') as HTMLElement
      ).click();
      // React 가 펼친 상태를 그리고 transition 이 걸릴 때까지 한 프레임 기다린다.
      await new Promise((resolve) => requestAnimationFrame(resolve));
      const animations = collapsible.getAnimations();
      for (const animation of animations) {
        animation.pause();
        animation.currentTime = 0;
      }
      const clipped = inner.clientHeight < button.offsetHeight;
      button.scrollIntoView({ block: "nearest" });
      const scrollTop = inner.scrollTop;
      for (const animation of animations) animation.finish();
      return { animations: animations.length, clipped, scrollTop };
    });
    expect(probe.animations, "펼치는 transition 이 걸려 있다").toBeGreaterThan(
      0,
    );
    expect(probe.clipped, "처음에는 단추가 잘려 있다").toBe(true);
    expect(probe.scrollTop, "안쪽 칸은 스크롤되지 않는다").toBe(0);
  });

  await test.step("줄인 움직임에서 첫 메시지를 보내면 입력창 칸의 크기가 바로 바뀐다", async () => {
    await startNextCondition(page);
    await page.emulateMedia({ reducedMotion: "reduce" });
    // 짧은 전환은 끝난 뒤 읽으면 놓친다. 시작한 전환의 속성을 모두 적어 둔다.
    await page.addInitScript(() => {
      const properties = new Set<string>();
      (
        window as unknown as { startedTransitions: Set<string> }
      ).startedTransitions = properties;
      document.addEventListener("transitionrun", (event) =>
        properties.add(event.propertyName),
      );
    });
    const release = await holdChatStream(page);
    try {
      await page.goto("/");
      await send(page, "줄인 움직임 입력창 검사");
      await expect(page.getByTestId("pending-assistant")).toBeVisible();
      // transitionrun 은 스타일이 바뀐 다음 그림에서 온다. 두 그림을 기다려 크기의 전환이 있었다면 적힌 뒤에 읽는다.
      await page.evaluate(
        () =>
          new Promise<void>((resolve) =>
            requestAnimationFrame(() => requestAnimationFrame(() => resolve())),
          ),
      );
      // 전환을 적는 수집기가 동작하는지 단추의 색 전환으로 확인한다.
      await expect
        .poll(() => startedTransitions(page))
        .toContain("background-color");
      const moved = (await startedTransitions(page)).filter((property) =>
        /^(flex|margin|padding|width|height|transform|translate|scale|grid|top|left|right|bottom)/.test(
          property,
        ),
      );
      expect(moved, "이동하거나 크기가 변하는 전환").toEqual([]);
    } finally {
      release();
    }
    await expect(page.getByRole("button", { name: "답 복사" })).toBeVisible({
      timeout: 30_000,
    });
  });

  await test.step("줄인 움직임에서 「새 메시지」 단추는 바로 내려간다", async () => {
    await startNextCondition(page);
    await page.addInitScript(() => {
      const behaviors: unknown[] = [];
      (window as unknown as { scrollBehaviors: unknown[] }).scrollBehaviors =
        behaviors;
      const original = Element.prototype.scrollTo;
      Element.prototype.scrollTo = function (
        this: Element,
        ...args: unknown[]
      ) {
        const options = args[0];
        if (typeof options === "object" && options !== null)
          behaviors.push((options as ScrollToOptions).behavior);
        return (original as (...rest: unknown[]) => void).apply(this, args);
      } as typeof Element.prototype.scrollTo;
    });
    await page.emulateMedia({ reducedMotion: "reduce" });
    await page.goto("/");
    const composer = page.getByRole("textbox", { name: "메시지" });
    await composer.fill("긴 답 스트림 검사");
    await page.getByRole("button", { name: "보내기" }).click();

    const scroll = page.getByTestId("message-scroll");
    await expect(page.getByTestId("assistant-message")).toHaveCount(1);
    await composer.fill("새 메시지 단추 검사");
    await expect(page.getByRole("button", { name: "보내기" })).toBeEnabled();
    await expect
      .poll(async () =>
        scroll.evaluate(
          (element) => element.scrollHeight - element.clientHeight,
        ),
      )
      .toBeGreaterThan(100);
    await scroll.evaluate((element) => {
      element.scrollTop = 0;
      element.dispatchEvent(new Event("scroll"));
    });
    await page.getByRole("button", { name: "보내기" }).click();
    const jump = page.getByRole("button", { name: "새 메시지" });
    await expect(jump).toBeVisible();
    await jump.click();
    await expect(jump).toHaveCount(0);
    const behaviors = await page.evaluate(
      () =>
        (window as unknown as { scrollBehaviors: unknown[] }).scrollBehaviors,
    );
    expect(behaviors, "단추가 부른 scrollTo 의 behavior").toContain("auto");
    expect(behaviors).not.toContain("smooth");
    await expect
      .poll(() =>
        scroll.evaluate(
          (element) =>
            element.scrollHeight - element.scrollTop - element.clientHeight,
        ),
      )
      .toBeLessThanOrEqual(1);
  });

  await test.step("줄인 움직임에서 말풍선은 이동하지 않고 흐려짐만 한다", async () => {
    if (testInfo.project.name !== "desktop") return;
    await startNextCondition(page);
    await page.emulateMedia({ reducedMotion: "reduce" });
    const release = await holdChatStream(page);
    try {
      await page.goto("/");
      await send(page, "줄인 움직임 말풍선 검사");
      const bubble = page.getByTestId("user-message");
      await expect(bubble).toBeVisible();
      expect(await animationOf(bubble)).toEqual({
        name: "fade-in",
        duration: "0.1s",
      });
      expect(await animationOf(page.getByTestId("pending-assistant"))).toEqual({
        name: "fade-in",
        duration: "0.1s",
      });
    } finally {
      release();
    }
    await expect(page.getByRole("button", { name: "답 복사" })).toBeVisible({
      timeout: 30_000,
    });
  });

  await test.step("줄인 움직임에서 화면을 옮겨도 본문 제목이 보인다", async () => {
    if (testInfo.project.name !== "desktop") return;
    await startNextCondition(page);
    await page.emulateMedia({ reducedMotion: "reduce" });
    await page.goto("/");
    await goToTasks(page, testInfo);
    // 본문 제목이 보이는 것은 goToUsage 가 단언한다.
    const wrapper = page.locator(".animate-screen-in");
    if ((await wrapper.count()) > 0) {
      // 화면 전환을 끈 빌드에서만 들어오는 화면을 감싼 요소가 있다. 오르며 나타나지 않고 짧게 흐려지기만 한다.
      expect(
        await animationOf(wrapper),
        "줄인 움직임에서 들어오는 화면",
      ).toEqual({ name: "fade-in", duration: "0.1s" });
    }
    // 화면 전환을 켠 빌드에는 감싼 요소가 없다. 줄인 움직임 규칙이 `::view-transition-new` 가상 요소에 걸리는데,
    // 그 요소는 전환이 도는 짧은 동안에만 있어 계산값을 읽을 방법이 없다. 그래서 이 분기에서는 단언하지 않는다.
  });
});
