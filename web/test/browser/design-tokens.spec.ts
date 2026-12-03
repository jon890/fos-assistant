import type { Locator, Page } from "../../node_modules/@playwright/test/index.js";
import { contrast, parseRgb, readDrawnPair } from "./color.ts";
import { expect, test } from "./fixtures.ts";
import { seedArchived, waitForStartComposer } from "./helpers.ts";
import { asPage } from "./message-pages.ts";

/** `globals.css` 가 두 밝기 모드에서 모두 값을 가져야 하는 색 토큰이다. 이름은 ADR-023 과 ADR-20261203 / warm-palette 의 표를 따른다. */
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
const RETIRED_TOKENS = ["--brand", "--brand-strong", "--brand-soft", "--on-brand", "--surface", "--surface-raised", "--danger"];

type Theme = "light" | "dark";

/** `html` 의 `dark` 클래스를 바꿔 그 밝기 모드의 변수 값을 읽는다. 끝나면 밝음으로 돌려 둔다. */
async function readVariables(page: Page, names: string[]): Promise<Record<Theme, Record<string, string>>> {
  return page.locator("html").evaluate((html, variableNames) => {
    const read = () => {
      const styles = getComputedStyle(html);
      return Object.fromEntries(variableNames.map((name) => [name, styles.getPropertyValue(name).trim()]));
    };
    html.classList.remove("dark");
    const light = read();
    html.classList.add("dark");
    const dark = read();
    html.classList.remove("dark");
    return { light, dark };
  }, names);
}

test("두 밝기 모드에서 새 색 토큰이 모두 값을 갖고 옛 이름은 남지 않는다", async ({ page }) => {
  await page.goto("/new");
  const values = await readVariables(page, [...TOKENS, ...RETIRED_TOKENS]);

  for (const theme of ["light", "dark"] as const) {
    const empty = TOKENS.filter((name) => values[theme][name] === "");
    expect(empty, `${theme} 에서 값이 빈 토큰`).toEqual([]);
    const retired = RETIRED_TOKENS.filter((name) => values[theme][name] !== "");
    expect(retired, `${theme} 에서 남아 있는 옛 토큰`).toEqual([]);
  }
});

test("흐린 바탕은 muted, 흐린 글자는 muted-foreground 로 그린다", async ({ page }) => {
  await page.addInitScript(() => localStorage.setItem("theme", "light"));
  await page.goto("/settings");

  const sidebar = page.getByRole("navigation", { name: "설정 메뉴" });
  const displayName = sidebar.getByText("계정", { exact: true });
  await expect(displayName).toBeVisible();

  const colors = await sidebar.evaluate((element, nameElement) => {
    const root = getComputedStyle(document.documentElement);
    return {
      sidebarBackground: getComputedStyle(element).backgroundColor,
      mutedText: getComputedStyle(nameElement!).color,
      muted: root.getPropertyValue("--muted").trim(),
      mutedForeground: root.getPropertyValue("--muted-foreground").trim(),
    };
  }, await displayName.elementHandle());

  expect(colors.muted).not.toBe(colors.mutedForeground);
  expect(parseRgb(colors.sidebarBackground), "설정 묶음 목록 바탕").toEqual(parseRgb(colors.muted));
  expect(parseRgb(colors.mutedText), "설정 묶음 이름 글자").toEqual(parseRgb(colors.mutedForeground));
});

test("두 밝기 모드에서 destructive 가 그 위 글자와 화면 바탕 모두와 대비 4.5 이상이다", async ({ page }) => {
  await page.goto("/new");
  const values = await readVariables(page, ["--destructive", "--destructive-foreground", "--background"]);

  for (const theme of ["light", "dark"] as const) {
    const { "--destructive": destructive, "--destructive-foreground": foreground, "--background": background } = values[theme];
    expect(contrast(foreground, destructive), `${theme}: ${foreground} 글자 / ${destructive} 바탕`).toBeGreaterThanOrEqual(4.5);
    expect(contrast(destructive, background), `${theme}: ${destructive} 글자 / ${background} 바탕`).toBeGreaterThanOrEqual(4.5);
  }
});

/**
 * 글자나 선, 그것이 놓이는 바탕, 넘어야 하는 대비다. 본문 글자는 7, 그 밖의 글자는 4.5, 입력칸 테두리와 초점 테두리는 3 이다.
 * 짝은 docs/features/chat/warm-companion/design.md 의 색 토큰 표가 정한다.
 */
const CONTRAST_PAIRS: { foregrounds: string[]; backgrounds: string[]; minimum: number }[] = [
  {
    foregrounds: ["--foreground"],
    backgrounds: ["--background", "--card", "--muted", "--primary-soft", "--accent"],
    minimum: 7,
  },
  {
    foregrounds: ["--foreground-soft", "--muted-foreground"],
    backgrounds: ["--background", "--card", "--muted"],
    minimum: 4.5,
  },
  // 옅은 바탕(옅은 주색, 알약, 마우스를 올린 자리) 위의 설명과 시각은 foreground-soft 로 쓴다.
  { foregrounds: ["--foreground-soft"], backgrounds: ["--primary-soft", "--pill", "--accent"], minimum: 4.5 },
  { foregrounds: ["--accent-foreground", "--secondary-foreground"], backgrounds: ["--accent", "--secondary"], minimum: 4.5 },
  { foregrounds: ["--primary-foreground"], backgrounds: ["--primary", "--primary-strong"], minimum: 4.5 },
  { foregrounds: ["--destructive-foreground"], backgrounds: ["--destructive"], minimum: 4.5 },
  { foregrounds: ["--primary-soft-foreground"], backgrounds: ["--primary-soft"], minimum: 4.5 },
  ...["--success", "--warning", "--info", "--destructive"].map((name) => ({
    foregrounds: [name],
    backgrounds: [`${name}-soft`, "--background", "--card"],
    minimum: 4.5,
  })),
  { foregrounds: ["--pill-foreground"], backgrounds: ["--pill"], minimum: 4.5 },
  // 보조색은 진행 중을 알리는 점과 회전 표시다. 바탕과 면 위에 그린다.
  { foregrounds: ["--signal"], backgrounds: ["--background", "--card"], minimum: 4.5 },
  { foregrounds: ["--input", "--ring"], backgrounds: ["--background", "--card"], minimum: 3 },
];

test("두 밝기 모드에서 글자와 선이 제 바탕과 기준 대비를 넘는다", async ({ page }) => {
  await page.goto("/new");
  const values = await readVariables(page, TOKENS);

  for (const theme of ["light", "dark"] as const) {
    const low = CONTRAST_PAIRS.flatMap(({ foregrounds, backgrounds, minimum }) =>
      foregrounds.flatMap((foreground) =>
        backgrounds
          .map((background) => ({ foreground, background, ratio: contrast(values[theme][foreground], values[theme][background]) }))
          .filter(({ ratio }) => ratio < minimum)
          .map(({ foreground, background, ratio }) => `${foreground} / ${background} = ${ratio.toFixed(2)} (기준 ${minimum})`),
      ),
    );
    expect(low, `${theme} 에서 대비가 모자란 짝`).toEqual([]);
  }
});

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

test("다섯 화면의 바탕과 주 단추가 그 밝기의 토큰 값이다", async ({ page }, testInfo) => {
  // 값을 박지 않고 토큰과 비교한다. 밝기를 바꾸면 화면과 토큰이 함께 바뀌어야 한다(docs/features/chat/warm-companion/spec.md REQ1).
  for (const path of ["/new", "/settings", "/connections", "/use-cases", "/admin"]) {
    await page.goto(path);
    // 휴대폰 폭의 설정 첫 화면은 묶음 목록만 보이고 본문 main 을 숨긴다. 그려짐만 기다린다.
    await expect(page.locator("main").first()).toHaveAttribute("aria-busy", "false");
    const light = await readPageColors(page, "light");
    const dark = await readPageColors(page, "dark");
    expect(parseRgb(light.background), `${path}: 두 밝기의 --background 가 달라야 한다`).not.toEqual(parseRgb(dark.background));
    for (const [theme, colors] of [["light", light], ["dark", dark]] as const) {
      expect(parseRgb(colors.body), `${path} ${theme} 화면 바탕이 --background(${colors.background}) 이어야 한다`).toEqual(
        parseRgb(colors.background),
      );
    }
  }

  await page.goto("/new");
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
  expect(parseRgb(sendColors.light.primary), "두 밝기의 --primary 가 달라야 한다").not.toEqual(parseRgb(sendColors.dark.primary));
  for (const theme of ["light", "dark"] as const) {
    const { background, primary } = sendColors[theme];
    expect(parseRgb(background), `${theme} 보내기 단추 바탕이 --primary(${primary}) 이어야 한다`).toEqual(parseRgb(primary));
  }

  // 모양 증거로 두 밝기의 대화 시작 화면을 남긴다. CI 가 warm- 으로 시작하는 사진을 통과해도 올린다.
  for (const theme of ["light", "dark"] as const) {
    await page.locator("html").evaluate((html, dark) => html.classList.toggle("dark", dark), theme === "dark");
    await page.screenshot({ path: testInfo.outputPath(`warm-palette-${theme}.png`), animations: "disabled" });
  }
});

test("밝음에서 탭 바와 옆 막대의 글자가 그 바탕과 대비 4.5 이상이다", async ({ page }) => {
  await page.addInitScript(() => localStorage.setItem("theme", "light"));
  await page.goto("/");

  // 좁은 폭은 아래 탭 바, 넓은 폭은 옆 막대다. 숨긴 쪽은 접근성 트리에 없다.
  const surface = page.getByRole("navigation", { name: "주요 화면" });
  const links = surface.getByRole("link");
  await expect(links.first()).toBeVisible();

  const background = await surface.evaluate((element) => getComputedStyle(element).backgroundColor);
  expect(background, "탭 바 바탕이 칠해져 있어야 한다").not.toBe("rgba(0, 0, 0, 0)");
  const texts = await links.evaluateAll((elements) =>
    elements.map((element) => ({ label: element.textContent ?? "", color: getComputedStyle(element).color })),
  );
  expect(texts.length, "탭 링크 수").toBeGreaterThan(0);
  for (const { label, color } of texts) {
    expect(contrast(color, background), `「${label}」 글자 ${color} / 탭 바탕 ${background}`).toBeGreaterThanOrEqual(4.5);
  }
});

test("두 밝기 모드에서 대화 입력창의 테두리는 input 색이다", async ({ page }) => {
  await page.goto("/new");
  const shell = page.getByTestId("composer-shell");
  await expect(shell).toBeVisible();

  const colors = await shell.evaluate((node) => {
    const html = document.documentElement;
    // 초점이 안에 있으면 테두리가 초점 색이 된다. 초점을 빼고 색 바뀜의 transition 을 끈 뒤 읽는다.
    if (document.activeElement instanceof HTMLElement) document.activeElement.blur();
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
    expect(parseRgb(token), `${theme}: --input 과 --border 는 다른 색이어야 이 검사가 뜻이 있다`).not.toEqual(parseRgb(border));
    expect(width, `${theme} 대화 입력창 테두리 두께`).toBe("1px");
    expect(parseRgb(color), `${theme} 대화 입력창 테두리가 --input(${token}) 이어야 한다`).toEqual(parseRgb(token));
  }
});

test("대화 지우기 확인 창의 지우기 단추는 destructive 바탕에 destructive-foreground 글자다", async ({ page }, testInfo) => {
  const title = `색 토큰 지우기 ${testInfo.project.name} ${Date.now()}`;
  await seedArchived(title);
  await page.goto("/settings/history");
  const nav = page.getByRole("navigation", { name: "지난 대화" });
  await nav.getByRole("button", { name: `${title} 메뉴` }).click();
  await page.getByRole("menuitem", { name: "지우기" }).click();
  const confirm = page.getByRole("alertdialog", { name: "대화 지우기" }).getByRole("button", { name: "지우기" });
  await expect(confirm).toBeVisible();
  // 앞에서 누른 메뉴 줄의 자리가 확인 단추와 겹치면 hover 색을 읽는다. 바탕 색만 보도록 포인터를 치운다.
  await page.mouse.move(0, 0);

  const colors = await confirm.evaluate((button) => {
    const html = document.documentElement;
    // Button 은 색 바뀜을 transition 으로 보인다. 밝기를 바꾼 바로 뒤에 읽으면 바뀌는 중의 색이 나오므로 끈다.
    (button as HTMLElement).style.transition = "none";
    const read = () => {
      const root = getComputedStyle(html);
      const own = getComputedStyle(button);
      return {
        background: own.backgroundColor,
        color: own.color,
        destructive: root.getPropertyValue("--destructive").trim(),
        destructiveForeground: root.getPropertyValue("--destructive-foreground").trim(),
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
    const { background, color, destructive, destructiveForeground } = colors[theme];
    expect(parseRgb(background), `${theme} 지우기 단추 바탕`).toEqual(parseRgb(destructive));
    expect(parseRgb(color), `${theme} 지우기 단추 글자`).toEqual(parseRgb(destructiveForeground));
  }
});

test("보내기 단추에 마우스를 올리면 바탕이 primary-strong 이다", async ({ page }) => {
  await page.addInitScript(() => localStorage.setItem("theme", "light"));
  await page.goto("/new");
  // 빈 입력이면 보내기가 잠겨 마우스 올림 모양이 그려지지 않는다.
  await page.getByRole("textbox", { name: "메시지" }).fill("마우스 올림 확인");
  const send = page.getByRole("button", { name: "보내기" });
  await expect(send).toBeEnabled();

  const primaryStrong = await page.locator("html").evaluate((html) => getComputedStyle(html).getPropertyValue("--primary-strong").trim());
  const primary = await page.locator("html").evaluate((html) => getComputedStyle(html).getPropertyValue("--primary").trim());
  expect(parseRgb(primaryStrong), "primary-strong 과 primary 는 다른 색이어야 이 검사가 뜻이 있다").not.toEqual(parseRgb(primary));

  await send.hover();
  // 단추의 색 전환 효과가 끝날 때까지 기다린다.
  await expect
    .poll(async () => parseRgb(await send.evaluate((button) => getComputedStyle(button).backgroundColor)), {
      message: `보내기 단추 마우스 올림 바탕이 --primary-strong(${primaryStrong}) 이어야 한다`,
    })
    .toEqual(parseRgb(primaryStrong));
});

test("두 밝기 모드에서 비활성 보내기 단추는 accent 바탕에 muted-foreground 글자이고 투명도를 쓰지 않는다", async ({ page }) => {
  await page.goto("/new");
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
    const { background, color, opacity, accent, mutedForeground, primary } = colors[theme];
    expect(parseRgb(accent), `${theme}: --accent 와 --primary 는 다른 색이어야 이 검사가 뜻이 있다`).not.toEqual(parseRgb(primary));
    // 새 muted 는 밝음 바탕과 거의 같아 비활성 단추가 보이지 않으므로 accent 를 쓴다(docs/features/chat/warm-companion/design.md).
    expect(parseRgb(background), `${theme} 비활성 보내기 단추 바탕이 --accent(${accent}) 이어야 한다`).toEqual(parseRgb(accent));
    expect(parseRgb(color), `${theme} 비활성 보내기 단추 글자가 --muted-foreground(${mutedForeground}) 이어야 한다`).toEqual(
      parseRgb(mutedForeground),
    );
    expect(opacity, `${theme} 비활성 보내기 단추의 opacity`).toBe("1");
  }
});

test("어두움 모드의 outline 단추는 테두리가 border 색이고 바탕이 비어 있다", async ({ page }) => {
  await page.addInitScript(() => localStorage.setItem("theme", "dark"));
  await page.goto("/new");
  await expect(page.locator("html")).toHaveClass(/\bdark\b/);
  const attach = page.getByRole("button", { name: "사진 첨부" });
  await expect(attach).toHaveAttribute("data-variant", "outline");

  const colors = await attach.evaluate((button) => {
    const own = getComputedStyle(button);
    return {
      border: own.borderTopColor,
      borderWidth: own.borderTopWidth,
      background: own.backgroundColor,
      token: getComputedStyle(document.documentElement).getPropertyValue("--border").trim(),
    };
  });

  expect(colors.borderWidth, "outline 단추 테두리 두께").toBe("1px");
  expect(parseRgb(colors.border), `outline 단추 테두리가 --border(${colors.token}) 이어야 한다`).toEqual(parseRgb(colors.token));
  expect(colors.background, "outline 단추 바탕은 투명해야 한다").toBe("rgba(0, 0, 0, 0)");
});

type BorderSide = "left" | "right" | "top";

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

function expectBorderToken(colors: Awaited<ReturnType<typeof readBorder>>, name: string) {
  for (const theme of ["light", "dark"] as const) {
    const { width, color, token } = colors[theme];
    expect(width, `${theme} ${name} 테두리 두께`).toBe("1px");
    expect(parseRgb(color), `${theme} ${name} 테두리가 --border(${token}) 이어야 한다`).toEqual(parseRgb(token));
  }
}

test("두 밝기 모드에서 탭 바와 옆 막대, 작업 과정 패널의 테두리는 border 색이다", async ({ page }, testInfo) => {
  await page.goto("/new");
  await waitForStartComposer(page);
  await page.getByRole("textbox", { name: "메시지" }).fill("테두리 색 검사");
  await page.getByRole("button", { name: "보내기" }).click();
  const block = page.locator('[data-testid="activity-block"][data-mode="saved"]').last();
  await expect(block).toBeVisible({ timeout: 30_000 });
  await block.getByTestId("activity-toggle").click();
  await block.getByTestId("activity-open-panel").click();
  const panel = page.getByTestId("activity-panel");
  await expect(panel).toBeVisible();
  // 좁은 폭은 Sheet, 넓은 폭은 대화 옆에 붙는 aside 다. 어느 쪽이든 왼쪽 테두리를 가진다.
  expectBorderToken(await readBorder(panel, "left"), "작업 과정 패널");

  if (testInfo.project.name === "mobile") {
    await panel.getByRole("button", { name: "작업 과정 닫기" }).click();
    await expect(panel).toHaveCount(0);
    expectBorderToken(await readBorder(page.getByRole("navigation", { name: "주요 화면" }), "top"), "아래 탭 바");
  } else {
    expectBorderToken(await readBorder(page.getByRole("navigation", { name: "주요 화면" }), "right"), "옆 막대");
  }
});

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

test("실행 기록의 성공 배지는 글자가 success 색이고 바탕이 success-soft 다", async ({ page }, testInfo) => {
  await page.addInitScript(() => localStorage.setItem("theme", "light"));
  const response = await page.request.post("/api/chat", {
    data: { text: "성공 배지 색 검사", agentCode: "browser" },
  });
  expect(response.ok()).toBeTruthy();
  await page.goto("/admin/usage?tab=executions");

  const records = page.getByTestId(testInfo.project.name === "mobile" ? "execution-cards" : "execution-table");
  const badge = records.locator('[data-slot="badge"]').filter({ hasText: /^성공$/ }).first();
  await expect(badge).toBeVisible();
  await expect(badge).toHaveAttribute("data-variant", "success");

  const colors = await readSemanticColors(badge, "success");
  expect(parseRgb(colors.color), `성공 배지 글자가 --success(${colors.token}) 이어야 한다`).toEqual(parseRgb(colors.token));
  expect(parseRgb(colors.background), `성공 배지 바탕이 --success-soft(${colors.softToken}) 이어야 한다`).toEqual(
    parseRgb(colors.softToken),
  );
});

test("실패한 turn 의 알림 상자는 destructive 색이고 아이콘을 하나 갖는다", async ({ page }) => {
  await page.addInitScript(() => localStorage.setItem("theme", "light"));
  await page.goto("/new");
  // 시작 사건 뒤에 실패 사건을 넣어 그 turn 을 실패로 끝낸다.
  await page.route("**/api/chat/stream", async (route) => {
    const response = await route.fetch();
    const raw = await response.text();
    const started = raw
      .split("\n")
      .find((line) => line.startsWith("data:") && JSON.parse(line.slice(5).trim()).type === "started");
    if (!started) throw new Error("started 사건을 찾지 못했다");
    await route.fulfill({
      status: 200,
      contentType: "text/event-stream",
      body: `${started}\n\ndata: {"type":"error","code":"HERMES_RUN_FAILED","message":"failed"}\n\n`,
    });
  });
  await page.getByRole("textbox", { name: "메시지" }).fill(`알림 상자 색 검사 ${Date.now()}`);
  await page.getByRole("button", { name: "보내기" }).click();

  const notice = page.getByTestId("turn-error").locator('[data-slot="notice"][data-variant="error"]');
  await expect(notice).toBeVisible();
  await expect(notice.locator("svg"), "알림 상자의 아이콘").toHaveCount(1);
  await expect(notice.locator("svg")).toHaveAttribute("aria-hidden", "true");

  const colors = await readSemanticColors(notice, "destructive");
  expect(parseRgb(colors.color), `알림 상자 글자가 --destructive(${colors.token}) 이어야 한다`).toEqual(parseRgb(colors.token));
  expect(parseRgb(colors.background), `알림 상자 바탕이 --destructive-soft(${colors.softToken}) 이어야 한다`).toEqual(
    parseRgb(colors.softToken),
  );
});

test("360px 에서 답 본문 링크는 밑줄이 있고 칠해진 바탕과 대비 4.5 이상이다", async ({ page }) => {
  // 안내 색이 본문 글자와 색으로 구분되지 않아 링크는 글자색에 늘 밑줄이다(docs/features/chat/warm-companion/design.md 의 「링크」).
  await page.setViewportSize({ width: 360, height: 780 });
  const created = await page.request.post("/api/chat", { data: { text: "링크 색 검사", agentCode: "browser" } });
  expect(created.ok()).toBeTruthy();
  const { conversationId } = (await created.json()) as { conversationId: string };
  await page.route(`**/api/chat/conversations/${conversationId}/messages/page*`, async (route) => {
    const response = await route.fetch();
    const messages = (await response.json()).messages as { role: string; content: string }[];
    const answer = messages.findLast((message) => message.role === "ASSISTANT");
    expect(answer).toBeTruthy();
    answer!.content = "자세한 내용은 [안내 문서](https://example.com/guide) 에 있어요.";
    await route.fulfill({ response, json: asPage(messages) });
  });

  for (const theme of ["light", "dark"] as const) {
    await page.addInitScript((value) => localStorage.setItem("theme", value), theme);
    await page.goto(`/chat/${conversationId}`);
    if (theme === "dark") await expect(page.locator("html")).toHaveClass(/\bdark\b/);
    else await expect(page.locator("html")).not.toHaveClass(/\bdark\b/);
    const link = page.getByTestId("assistant-message").last().getByRole("link", { name: "안내 문서" });
    await expect(link).toBeVisible();
    await expect(link).toHaveCSS("text-decoration-line", "underline");
    const { color, background } = await readDrawnPair(link);
    // 링크는 안내 색이 아니라 둘러싼 본문 글자색을 쓴다.
    const parentColor = await link.evaluate((node) => getComputedStyle(node.parentElement!).color);
    expect(parseRgb(color), `${theme} 링크 글자색이 둘러싼 글자색이어야 한다`).toEqual(parseRgb(parentColor));
    expect(contrast(color, background), `${theme}: 링크 글자 ${color} / 바탕 ${background}`).toBeGreaterThanOrEqual(4.5);
  }
});
