import type {
  Locator,
  Page,
} from "../../node_modules/@playwright/test/index.js";
import { contrast, parseRgb, readDrawnPair } from "./color.ts";
import { expect, test } from "./fixtures.ts";
import { openStart, waitForStartComposer } from "./helpers.ts";
import { asPage } from "./message-pages.ts";

/** 두 밝기 모드에서 모두 값을 가져야 하는 색 토큰이다. 값과 대비는 단위 테스트(`theme-packs.test.ts`)가 팩마다 본다. */
const TOKENS = [
  "--background",
  "--foreground",
  "--muted",
  "--muted-foreground",
  "--accent",
  "--accent-foreground",
  "--secondary",
  "--secondary-foreground",
  "--card",
  "--card-foreground",
  "--popover",
  "--popover-foreground",
  "--border",
  "--input",
  "--ring",
  "--primary",
  "--primary-foreground",
  "--primary-strong",
  "--primary-soft",
  "--destructive",
  "--destructive-foreground",
  "--foreground-soft",
  "--primary-soft-foreground",
  "--signal",
  "--pill",
  "--pill-foreground",
  "--destructive-soft",
  "--success",
  "--success-soft",
  "--warning",
  "--warning-soft",
  "--info",
  "--info-soft",
];

/** 옮기기 전의 이름이다. 새 이름의 별칭으로도 남기지 않는다. */
const RETIRED_TOKENS = [
  "--brand",
  "--brand-strong",
  "--brand-soft",
  "--on-brand",
  "--surface",
  "--surface-raised",
  "--danger",
];

type Theme = "light" | "dark";

/** `html` 의 `dark` 클래스를 바꿔 그 밝기 모드의 변수 값을 읽는다. 끝나면 밝음으로 돌려 둔다. */
async function readVariables(
  page: Page,
  names: string[],
): Promise<Record<Theme, Record<string, string>>> {
  return page.locator("html").evaluate((html, variableNames) => {
    const read = () => {
      const styles = getComputedStyle(html);
      return Object.fromEntries(
        variableNames.map((name) => [
          name,
          styles.getPropertyValue(name).trim(),
        ]),
      );
    };
    html.classList.remove("dark");
    const light = read();
    html.classList.add("dark");
    const dark = read();
    html.classList.remove("dark");
    return { light, dark };
  }, names);
}

/** 그 밝기로 바꾼 뒤 body 바탕과 두 토큰을 읽는다. 색 바뀜의 transition 을 끄고 읽는다. */
async function readPageColors(page: Page, theme: Theme) {
  return page.locator("html").evaluate((html, dark) => {
    html.classList.toggle("dark", dark);
    document.body.style.transition = "none";
    const root = getComputedStyle(html);
    return {
      body: getComputedStyle(document.body).backgroundColor,
      background: root.getPropertyValue("--background").trim(),
      primary: root.getPropertyValue("--primary").trim(),
    };
  }, theme === "dark");
}

test("두 밝기 모드에서 색 토큰이 모두 값과 대비를 갖고, 다섯 화면의 바탕과 주 단추, 주요 화면 메뉴가 그 값으로 그려진다 @both", async ({
  page,
}, testInfo) => {
  await test.step("새 토큰은 모두 값이 있고 옛 이름은 남지 않는다", async () => {
    await openStart(page);
    const values = await readVariables(page, [...TOKENS, ...RETIRED_TOKENS]);

    for (const theme of ["light", "dark"] as const) {
      const empty = TOKENS.filter((name) => values[theme][name] === "");
      expect(empty, `${theme} 에서 값이 빈 토큰`).toEqual([]);
      const retired = RETIRED_TOKENS.filter(
        (name) => values[theme][name] !== "",
      );
      expect(retired, `${theme} 에서 남아 있는 옛 토큰`).toEqual([]);
    }
  });

  await test.step("destructive 가 그 위 글자와 화면 바탕 모두와 대비 4.5 이상이다", async () => {
    const values = await readVariables(page, [
      "--destructive",
      "--destructive-foreground",
      "--background",
    ]);

    for (const theme of ["light", "dark"] as const) {
      const {
        "--destructive": destructive,
        "--destructive-foreground": foreground,
        "--background": background,
      } = values[theme];
      expect(
        contrast(foreground, destructive),
        `${theme}: ${foreground} 글자 / ${destructive} 바탕`,
      ).toBeGreaterThanOrEqual(4.5);
      expect(
        contrast(destructive, background),
        `${theme}: ${destructive} 글자 / ${background} 바탕`,
      ).toBeGreaterThanOrEqual(4.5);
    }
  });

  await test.step("다섯 화면의 바탕과 주 단추가 그 밝기의 토큰 값이다", async () => {
    // 값을 박지 않고 토큰과 비교한다. 밝기를 바꾸면 화면과 토큰이 함께 바뀌어야 한다(docs/features/chat/warm-companion/spec.md REQ1).
    for (const path of ["/", "/settings", "/connections", "/todo", "/admin"]) {
      await page.goto(path);
      // 휴대폰 폭의 설정 첫 화면은 묶음 목록만 보이고 본문 main 을 숨긴다. 그려짐만 기다린다.
      await expect(page.locator("main").first()).toHaveAttribute(
        "aria-busy",
        "false",
      );
      const light = await readPageColors(page, "light");
      const dark = await readPageColors(page, "dark");
      expect(
        parseRgb(light.background),
        `${path}: 두 밝기의 --background 가 달라야 한다`,
      ).not.toEqual(parseRgb(dark.background));
      for (const [theme, colors] of [
        ["light", light],
        ["dark", dark],
      ] as const) {
        expect(
          parseRgb(colors.body),
          `${path} ${theme} 화면 바탕이 --background(${colors.background}) 이어야 한다`,
        ).toEqual(parseRgb(colors.background));
      }
    }

    await openStart(page);
    await page.getByRole("textbox", { name: "메시지" }).fill("주색 확인");
    const send = page.getByRole("button", { name: "보내기" });
    await expect(send).toBeEnabled();
    // 앞 화면에서 남은 포인터가 단추 위에 있으면 마우스 올림 색을 읽는다.
    await page.mouse.move(0, 0);
    const sendColors = await send.evaluate((button) => {
      const html = document.documentElement;
      (button as HTMLElement).style.transition = "none";
      const read = () => ({
        background: getComputedStyle(button).backgroundColor,
        primary: getComputedStyle(html).getPropertyValue("--primary").trim(),
      });
      html.classList.remove("dark");
      const light = read();
      html.classList.add("dark");
      const dark = read();
      html.classList.remove("dark");
      return { light, dark };
    });
    expect(
      parseRgb(sendColors.light.primary),
      "두 밝기의 --primary 가 달라야 한다",
    ).not.toEqual(parseRgb(sendColors.dark.primary));
    for (const theme of ["light", "dark"] as const) {
      const { background, primary } = sendColors[theme];
      expect(
        parseRgb(background),
        `${theme} 보내기 단추 바탕이 --primary(${primary}) 이어야 한다`,
      ).toEqual(parseRgb(primary));
    }

    // 모양 증거로 두 밝기의 대화 시작 화면을 남긴다. CI 가 warm- 으로 시작하는 사진을 통과해도 올린다.
    for (const theme of ["light", "dark"] as const) {
      await page
        .locator("html")
        .evaluate(
          (html, dark) => html.classList.toggle("dark", dark),
          theme === "dark",
        );
      await page.screenshot({
        path: testInfo.outputPath(`warm-palette-${theme}.png`),
        animations: "disabled",
      });
    }
  });

  await test.step("밝음에서 떠 있는 메뉴의 글자가 뒤에 무엇이 지나가도 바탕과 대비 4.5 이상이다", async () => {
    await page.addInitScript(() => localStorage.setItem("theme", "light"));
    await openStart(page);

    const surface = page.getByRole("navigation", { name: "주요 화면" });
    const links = surface.getByRole("link");
    await expect(links.first()).toBeVisible();

    const texts = await links.evaluateAll((elements) =>
      elements.map((element) => ({
        label: element.textContent ?? "",
        color: getComputedStyle(element).color,
      })),
    );
    expect(texts.length, "메뉴 링크 수").toBe(4);
    // 메뉴의 면은 비친다. 그려진 색을 얻으려고 가장 어두운 바탕과 가장 밝은 바탕에 겹쳐 칠한 화소를 읽는다.
    const backgrounds = await surface.evaluate((element) => {
      const context = document.createElement("canvas").getContext("2d")!;
      return ["black", "white"].map((behind) => {
        for (const color of [
          behind,
          getComputedStyle(element).backgroundColor,
        ]) {
          context.fillStyle = color;
          context.fillRect(0, 0, 1, 1);
        }
        const [red, green, blue] = context.getImageData(0, 0, 1, 1).data;
        return `rgb(${red}, ${green}, ${blue})`;
      });
    });
    for (const background of backgrounds)
      for (const { label, color } of texts)
        expect(
          contrast(color, background),
          `「${label}」 글자 ${color} / 메뉴 바탕 ${background}`,
        ).toBeGreaterThanOrEqual(4.5);
  });
});

test("흐린 글자와 바탕, 대화 입력창 테두리, 보내기 단추의 비활성과 마우스 올림, outline 단추가 정한 토큰 색이다", async ({
  page,
}) => {
  await test.step("설정 묶음 목록의 바탕은 muted, 글자는 muted-foreground 다", async () => {
    await page.addInitScript(() => localStorage.setItem("theme", "light"));
    // 목록만 보이는 `/settings` 는 면을 칠하지 않는다. 옆 기둥이 있는 화면에서 본다.
    await page.goto("/settings/appearance");

    const sidebar = page.getByRole("navigation", { name: "설정 메뉴" });
    const displayName = sidebar.getByText("계정", { exact: true });
    await expect(displayName).toBeVisible();

    const colors = await sidebar.evaluate(
      (element, nameElement) => {
        const root = getComputedStyle(document.documentElement);
        return {
          sidebarBackground: getComputedStyle(element).backgroundColor,
          mutedText: getComputedStyle(nameElement!).color,
          muted: root.getPropertyValue("--muted").trim(),
          mutedForeground: root.getPropertyValue("--muted-foreground").trim(),
        };
      },
      await displayName.elementHandle(),
    );

    expect(colors.muted).not.toBe(colors.mutedForeground);
    expect(parseRgb(colors.sidebarBackground), "설정 묶음 목록 바탕").toEqual(
      parseRgb(colors.muted),
    );
    expect(parseRgb(colors.mutedText), "설정 묶음 이름 글자").toEqual(
      parseRgb(colors.mutedForeground),
    );
  });

  await test.step("대화 입력창의 테두리는 input 색이다", async () => {
    await openStart(page);
    const shell = page.getByTestId("composer-shell");
    await expect(shell).toBeVisible();

    const colors = await shell.evaluate((node) => {
      const html = document.documentElement;
      // 초점이 안에 있으면 테두리가 초점 색이 된다. 초점을 빼고 색 바뀜의 transition 을 끈 뒤 읽는다.
      if (document.activeElement instanceof HTMLElement)
        document.activeElement.blur();
      (node as HTMLElement).style.transition = "none";
      const read = () => ({
        width: getComputedStyle(node).borderTopWidth,
        color: getComputedStyle(node).borderTopColor,
        token: getComputedStyle(html).getPropertyValue("--input").trim(),
        border: getComputedStyle(html).getPropertyValue("--border").trim(),
      });
      html.classList.remove("dark");
      const light = read();
      html.classList.add("dark");
      const dark = read();
      html.classList.remove("dark");
      return { light, dark };
    });

    for (const theme of ["light", "dark"] as const) {
      const { width, color, token, border } = colors[theme];
      expect(
        parseRgb(token),
        `${theme}: --input 과 --border 는 다른 색이어야 이 검사가 뜻이 있다`,
      ).not.toEqual(parseRgb(border));
      expect(width, `${theme} 대화 입력창 테두리 두께`).toBe("1px");
      expect(
        parseRgb(color),
        `${theme} 대화 입력창 테두리가 --input(${token}) 이어야 한다`,
      ).toEqual(parseRgb(token));
    }
  });

  await test.step("비활성 보내기 단추는 accent 바탕이고 투명도를 쓰지 않는다", async () => {
    await openStart(page);
    await expect(page.getByRole("textbox", { name: "메시지" })).toHaveValue("");
    const send = page.getByRole("button", { name: "보내기" });
    await expect(send).toBeDisabled();

    const colors = await send.evaluate((button) => {
      const html = document.documentElement;
      // Button 은 색 바뀜을 transition 으로 보인다. 밝기를 바꾼 바로 뒤에 읽으면 바뀌는 중의 색이 나오므로 끈다.
      (button as HTMLElement).style.transition = "none";
      const read = () => {
        const root = getComputedStyle(html);
        const own = getComputedStyle(button);
        return {
          background: own.backgroundColor,
          color: own.color,
          opacity: own.opacity,
          accent: root.getPropertyValue("--accent").trim(),
          mutedForeground: root.getPropertyValue("--muted-foreground").trim(),
          primary: root.getPropertyValue("--primary").trim(),
        };
      };
      html.classList.remove("dark");
      const light = read();
      html.classList.add("dark");
      const dark = read();
      html.classList.remove("dark");
      return { light, dark };
    });

    for (const theme of ["light", "dark"] as const) {
      const { background, color, opacity, accent, mutedForeground, primary } =
        colors[theme];
      expect(
        parseRgb(accent),
        `${theme}: --accent 와 --primary 는 다른 색이어야 이 검사가 뜻이 있다`,
      ).not.toEqual(parseRgb(primary));
      // 새 muted 는 밝음 바탕과 거의 같아 비활성 단추가 보이지 않으므로 accent 를 쓴다(docs/features/chat/warm-companion/design.md).
      expect(
        parseRgb(background),
        `${theme} 비활성 보내기 단추 바탕이 --accent(${accent}) 이어야 한다`,
      ).toEqual(parseRgb(accent));
      expect(
        parseRgb(color),
        `${theme} 비활성 보내기 단추 글자가 --muted-foreground(${mutedForeground}) 이어야 한다`,
      ).toEqual(parseRgb(mutedForeground));
      expect(opacity, `${theme} 비활성 보내기 단추의 opacity`).toBe("1");
    }
  });

  await test.step("보내기 단추에 마우스를 올리면 primary-strong 이다", async () => {
    await page.addInitScript(() => localStorage.setItem("theme", "light"));
    await openStart(page);
    // 빈 입력이면 보내기가 잠겨 마우스 올림 모양이 그려지지 않는다.
    await page
      .getByRole("textbox", { name: "메시지" })
      .fill("마우스 올림 확인");
    const send = page.getByRole("button", { name: "보내기" });
    await expect(send).toBeEnabled();

    const primaryStrong = await page
      .locator("html")
      .evaluate((html) =>
        getComputedStyle(html).getPropertyValue("--primary-strong").trim(),
      );
    const primary = await page
      .locator("html")
      .evaluate((html) =>
        getComputedStyle(html).getPropertyValue("--primary").trim(),
      );
    expect(
      parseRgb(primaryStrong),
      "primary-strong 과 primary 는 다른 색이어야 이 검사가 뜻이 있다",
    ).not.toEqual(parseRgb(primary));

    await send.hover();
    // 단추의 색 전환 효과가 끝날 때까지 기다린다.
    await expect
      .poll(
        async () =>
          parseRgb(
            await send.evaluate(
              (button) => getComputedStyle(button).backgroundColor,
            ),
          ),
        {
          message: `보내기 단추 마우스 올림 바탕이 --primary-strong(${primaryStrong}) 이어야 한다`,
        },
      )
      .toEqual(parseRgb(primaryStrong));
  });

  // 저장한 밝기를 어두움으로 바꾸므로 맨 뒤에 둔다
  await test.step("어두움의 outline 단추는 테두리가 border 색이고 바탕이 비어 있다", async () => {
    await page.addInitScript(() => localStorage.setItem("theme", "dark"));
    await openStart(page);
    await expect(page.locator("html")).toHaveClass(/\bdark\b/);
    const attach = page.getByRole("button", { name: "더하기" });
    await expect(attach).toHaveAttribute("data-variant", "outline");

    const colors = await attach.evaluate((button) => {
      const own = getComputedStyle(button);
      return {
        border: own.borderTopColor,
        borderWidth: own.borderTopWidth,
        background: own.backgroundColor,
        token: getComputedStyle(document.documentElement)
          .getPropertyValue("--border")
          .trim(),
      };
    });

    expect(colors.borderWidth, "outline 단추 테두리 두께").toBe("1px");
    expect(
      parseRgb(colors.border),
      `outline 단추 테두리가 --border(${colors.token}) 이어야 한다`,
    ).toEqual(parseRgb(colors.token));
    expect(colors.background, "outline 단추 바탕은 투명해야 한다").toBe(
      "rgba(0, 0, 0, 0)",
    );
  });
});

type BorderSide = "left";

/**
 * 두 밝기 모드에서 그 요소의 한쪽 테두리 색과 `--border` 를 읽는다. 끝나면 처음 밝기로 돌려 둔다.
 *
 * <p>Sheet 는 색 바뀜을 transition 으로 보인다. 밝기를 바꾼 바로 뒤에 읽으면 바뀌는 중의 색이 나오므로 끈다.
 */
async function readBorder(element: Locator, side: BorderSide) {
  return element.evaluate((node, borderSide) => {
    const html = document.documentElement;
    const wasDark = html.classList.contains("dark");
    (node as HTMLElement).style.transition = "none";
    const read = () => {
      const own = getComputedStyle(node);
      return {
        width: own.getPropertyValue(`border-${borderSide}-width`),
        color: own.getPropertyValue(`border-${borderSide}-color`),
        token: getComputedStyle(html).getPropertyValue("--border").trim(),
      };
    };
    html.classList.remove("dark");
    const light = read();
    html.classList.add("dark");
    const dark = read();
    html.classList.toggle("dark", wasDark);
    return { light, dark };
  }, side);
}

function expectBorderToken(
  colors: Awaited<ReturnType<typeof readBorder>>,
  name: string,
) {
  for (const theme of ["light", "dark"] as const) {
    const { width, color, token } = colors[theme];
    expect(width, `${theme} ${name} 테두리 두께`).toBe("1px");
    expect(
      parseRgb(color),
      `${theme} ${name} 테두리가 --border(${token}) 이어야 한다`,
    ).toEqual(parseRgb(token));
  }
}

/** 그 요소의 글자색과 바탕, 견줄 두 토큰의 값을 함께 읽는다. */
async function readSemanticColors(element: Locator, name: string) {
  return element.evaluate((node, tokenName) => {
    const own = getComputedStyle(node);
    const root = getComputedStyle(document.documentElement);
    return {
      color: own.color,
      background: own.backgroundColor,
      token: root.getPropertyValue(`--${tokenName}`).trim(),
      softToken: root.getPropertyValue(`--${tokenName}-soft`).trim(),
    };
  }, name);
}

test("작업 과정 패널의 테두리는 border 색이고 실행 기록의 성공 배지는 success 색이다 @both", async ({
  page,
}, testInfo) => {
  await test.step("두 밝기 모드에서 테두리가 border 색이다", async () => {
    await openStart(page);
    await waitForStartComposer(page);
    await page.getByRole("textbox", { name: "메시지" }).fill("테두리 색 검사");
    await page.getByRole("button", { name: "보내기" }).click();
    const block = page
      .locator('[data-testid="activity-block"][data-mode="saved"]')
      .last();
    await expect(block).toBeVisible({ timeout: 30_000 });
    await block.getByTestId("activity-toggle").click();
    await block.getByTestId("activity-open-panel").click();
    const panel = page.getByTestId("activity-panel");
    await expect(panel).toBeVisible();
    // 좁은 폭은 Sheet, 넓은 폭은 대화 옆에 붙는 aside 다. 어느 쪽이든 왼쪽 테두리를 가진다.
    expectBorderToken(await readBorder(panel, "left"), "작업 과정 패널");
  });

  await test.step("성공 배지는 글자가 success, 바탕이 success-soft 다", async () => {
    await page.addInitScript(() => localStorage.setItem("theme", "light"));
    const response = await page.request.post("/api/chat", {
      data: { text: "성공 배지 색 검사", agentCode: "browser" },
    });
    expect(response.ok()).toBeTruthy();
    await page.goto("/admin/usage?tab=executions");

    const records = page.getByTestId(
      testInfo.project.name === "mobile"
        ? "execution-cards"
        : "execution-table",
    );
    const badge = records
      .locator('[data-slot="badge"]')
      .filter({ hasText: /^성공$/ })
      .first();
    await expect(badge).toBeVisible();
    await expect(badge).toHaveAttribute("data-variant", "success");

    const colors = await readSemanticColors(badge, "success");
    expect(
      parseRgb(colors.color),
      `성공 배지 글자가 --success(${colors.token}) 이어야 한다`,
    ).toEqual(parseRgb(colors.token));
    expect(
      parseRgb(colors.background),
      `성공 배지 바탕이 --success-soft(${colors.softToken}) 이어야 한다`,
    ).toEqual(parseRgb(colors.softToken));
  });
});

test("실패한 turn 의 알림 상자는 destructive 색이고, 360px 의 답 본문 링크는 밑줄과 대비 4.5 이상을 갖는다", async ({
  page,
}) => {
  await test.step("알림 상자는 destructive 색이고 아이콘이 하나다", async () => {
    await page.addInitScript(() => localStorage.setItem("theme", "light"));
    await openStart(page);
    // 시작 사건 뒤에 실패 사건을 넣어 그 turn 을 실패로 끝낸다.
    await page.route("**/api/chat/stream", async (route) => {
      const response = await route.fetch();
      const raw = await response.text();
      const started = raw
        .split("\n")
        .find(
          (line) =>
            line.startsWith("data:") &&
            JSON.parse(line.slice(5).trim()).type === "started",
        );
      if (!started) throw new Error("started 사건을 찾지 못했다");
      await route.fulfill({
        status: 200,
        contentType: "text/event-stream",
        body: `${started}\n\ndata: {"type":"error","code":"HERMES_RUN_FAILED","message":"failed"}\n\n`,
      });
    });
    await page
      .getByRole("textbox", { name: "메시지" })
      .fill(`알림 상자 색 검사 ${Date.now()}`);
    await page.getByRole("button", { name: "보내기" }).click();

    const notice = page
      .getByTestId("turn-error")
      .locator('[data-slot="notice"][data-variant="error"]');
    await expect(notice).toBeVisible();
    await expect(notice.locator("svg"), "알림 상자의 아이콘").toHaveCount(1);
    await expect(notice.locator("svg")).toHaveAttribute("aria-hidden", "true");

    const colors = await readSemanticColors(notice, "destructive");
    expect(
      parseRgb(colors.color),
      `알림 상자 글자가 --destructive(${colors.token}) 이어야 한다`,
    ).toEqual(parseRgb(colors.token));
    expect(
      parseRgb(colors.background),
      `알림 상자 바탕이 --destructive-soft(${colors.softToken}) 이어야 한다`,
    ).toEqual(parseRgb(colors.softToken));
  });

  await test.step("답 본문 링크는 링크 색에 밑줄이 있고, 소제목과 굵은 글, 목록 표시는 주색이다", async () => {
    // 색의 규칙은 docs/features/platform/ui-redesign/README.md 의 "정한 규칙" 이 갖는다.
    await page.setViewportSize({ width: 360, height: 780 });
    const created = await page.request.post("/api/chat", {
      data: { text: "링크 색 검사", agentCode: "browser" },
    });
    expect(created.ok()).toBeTruthy();
    const { conversationId } = (await created.json()) as {
      conversationId: string;
    };
    await page.route(
      `**/api/chat/conversations/${conversationId}/messages/page*`,
      async (route) => {
        const response = await route.fetch();
        const messages = (await response.json()).messages as {
          role: string;
          content: string;
        }[];
        const answer = messages.findLast(
          (message) => message.role === "ASSISTANT",
        );
        expect(answer).toBeTruthy();
        answer!.content =
          "## 확인한 내용\n\n자세한 내용은 [안내 문서](https://example.com/guide) 에 **모두** 있어요.\n\n- 첫째 [**굵은 링크**](https://example.com/bold)";
        await route.fulfill({ response, json: asPage(messages) });
      },
    );

    for (const theme of ["light", "dark"] as const) {
      await page.addInitScript(
        (value) => localStorage.setItem("theme", value),
        theme,
      );
      await page.goto(`/chat/${conversationId}`);
      if (theme === "dark")
        await expect(page.locator("html")).toHaveClass(/\bdark\b/);
      else await expect(page.locator("html")).not.toHaveClass(/\bdark\b/);
      const link = page
        .getByTestId("assistant-message")
        .last()
        .getByRole("link", { name: "안내 문서" });
      await expect(link).toBeVisible();
      await expect(link).toHaveCSS("text-decoration-line", "underline");
      const { color, background } = await readDrawnPair(link);
      const tokens = await link.evaluate((node) => {
        const root = getComputedStyle(document.documentElement);
        const own = getComputedStyle(node);
        return {
          link: root.getPropertyValue("--link").trim(),
          underline: root.getPropertyValue("--link-underline").trim(),
          primary: root.getPropertyValue("--primary").trim(),
          foreground: root.getPropertyValue("--foreground").trim(),
          drawnUnderline: own.textDecorationColor,
          weight: own.fontWeight,
          paragraph: getComputedStyle(node.parentElement!).color,
        };
      });
      expect(parseRgb(color), `${theme} 링크 글자색`).toEqual(
        parseRgb(tokens.link),
      );
      expect(parseRgb(tokens.drawnUnderline), `${theme} 밑줄 색`).toEqual(
        parseRgb(tokens.underline),
      );
      expect(tokens.weight).toBe("500");
      expect(parseRgb(tokens.paragraph), `${theme} 본문 글자색`).toEqual(
        parseRgb(tokens.foreground),
      );
      const answer = page.getByTestId("assistant-message").last();
      const accents = {
        소제목: await answer
          .getByRole("heading", { name: "확인한 내용" })
          .evaluate((node) => getComputedStyle(node).color),
        "굵은 글": await answer
          .locator("strong", { hasText: "모두" })
          .evaluate((node) => getComputedStyle(node).color),
        "목록 표시": await answer
          .getByRole("listitem")
          .evaluate((node) => getComputedStyle(node, "::marker").color),
      };
      for (const [name, drawn] of Object.entries(accents))
        expect(parseRgb(drawn), `${theme} ${name} 색`).toEqual(
          parseRgb(tokens.primary),
        );
      expect(
        parseRgb(
          await answer
            .locator("strong", { hasText: "굵은 링크" })
            .evaluate((node) => getComputedStyle(node).color),
        ),
        `${theme} 링크 안의 굵은 글은 링크 색이다`,
      ).toEqual(parseRgb(tokens.link));
      expect(
        contrast(color, background),
        `${theme}: 링크 글자 ${color} / 바탕 ${background}`,
      ).toBeGreaterThanOrEqual(4.5);
    }
  });
});
