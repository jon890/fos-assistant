import type {
  Locator,
  Page,
} from "../../node_modules/@playwright/test/index.js";
import { expect, test } from "./fixtures.ts";
import { FRAME, fakeScreen, type Input } from "./fake-screen.ts";
import { advanceClockUntil } from "./helpers.ts";

/**
 * 원격 화면의 입력 변환과 연결 수명이다(docs/features/browser/user-browser/flow.md 의 「로그인 화면」). 「내 브라우저」 화면을 없앤 뒤로는
 * 넘기기 카드의 「화면 열기」 로 연 화면에서 본다(handoff-screen 스펙 REQ9). 얇은 줄과 잠금 상태는 `handoff-card.spec.ts`,
 * `browser-card.spec.ts` 가 본다.
 */

/** 서버가 알리는 지금 화면이다. 브라우저에는 화면이 하나뿐이라 탭 목록이 없다. */
const SCREEN = {
  title: "로그인",
  url: "https://example.com/login",
  attached: false,
};
const AGENT_OWNER = { owner: "AGENT", human: null, work: null, more: 0 };

/** 화면을 열 넘기기 카드 하나다. 모양은 `handoff-card.spec.ts` 와 같다. */
const HANDOFF = {
  handoffId: "0190f5b4-0000-7000-8000-0000000000aa",
  connectorId: "naver-shopping",
  connectorTitle: "네이버 쇼핑",
  need: "DEVICE_CHECK",
  tab: "ABCDEF0123456789",
  createdAt: "2026-11-10T00:00:00Z",
};

type Fake = Awaited<ReturnType<typeof fakeScreen>>;

/** CSS가 가운데 그린 이미지 영역이다. 입력은 이 영역 안의 자리를 누른다. */
async function drawnBox(screen: Locator) {
  await expect
    .poll(() => screen.evaluate((img: HTMLImageElement) => img.naturalWidth))
    .toBeGreaterThan(0);
  return screen.evaluate((img: HTMLImageElement) => {
    const rect = img.getBoundingClientRect();
    const scale = Math.min(
      rect.width / img.naturalWidth,
      rect.height / img.naturalHeight,
    );
    const width = img.naturalWidth * scale;
    const height = img.naturalHeight * scale;
    return {
      x: rect.x + (rect.width - width) / 2,
      y: rect.y + (rect.height - height) / 2,
      width,
      height,
    };
  });
}

test("그림 칸이 크기 상한보다 커도 프레임 비율과 클릭 좌표를 지킨다 @both", async ({
  page,
}) => {
  await page.setViewportSize({ width: 1023, height: 1080 });
  const fake = await fakeScreen(page);
  const screen = await openScreen(page, fake);
  // 그림 칸을 상한보다 넓게 늘려 원격 크기가 1600 에서 멈추는지 본다.
  const area = screen.locator("..");
  await area.evaluate((el) => {
    el.style.width = "1700px";
    el.style.maxWidth = "none";
  });
  await expect
    .poll(() => area.evaluate((el) => el.clientWidth))
    .toBeGreaterThan(1600);
  await expect
    .poll(() => ofType(fake.inputs, "resize").at(-1)?.width)
    .toBe(1600);

  // 원격 크기 변경을 기다리는 동안 이전 400x600 프레임도 늘어나지 않는다.
  await expect(screen).toHaveCSS("object-fit", "contain");
  await expect(screen).toHaveCSS("object-position", "50% 50%");
  let drawn = await drawnBox(screen);
  expect(drawn.width / drawn.height).toBeCloseTo(400 / 600, 6);
  const element = (await screen.boundingBox())!;
  expect(drawn.x - element.x).toBeCloseTo((element.width - drawn.width) / 2, 6);
  await page.mouse.click(element.x + 2, element.y + element.height / 2);
  await page.mouse.click(
    drawn.x + drawn.width / 4,
    drawn.y + drawn.height * 0.75,
  );
  await expect.poll(() => ofType(fake.inputs, "mouse").length).toBe(2);

  // 실제 JPEG도 바꿔 디코딩된 프레임의 비율과 좌표를 확인한다.
  const data = await page.evaluate(() => {
    const canvas = document.createElement("canvas");
    canvas.width = 1600;
    canvas.height = 900;
    canvas.getContext("2d")!.fillRect(0, 0, 1600, 900);
    return canvas.toDataURL("image/jpeg").split(",")[1];
  });
  await fake.push([["frame", { data, width: 1600, height: 900 }]]);
  await expect
    .poll(() => screen.evaluate((img: HTMLImageElement) => img.naturalWidth))
    .toBe(1600);
  drawn = await drawnBox(screen);
  expect(drawn.width / drawn.height).toBeCloseTo(1600 / 900, 6);
  await page.mouse.click(
    drawn.x + drawn.width / 4,
    drawn.y + drawn.height * 0.75,
  );
  await expect.poll(() => ofType(fake.inputs, "mouse").length).toBe(4);

  // 높이도 상한을 넘는 칸에서 위아래 여백을 뺀 좌표를 확인한다.
  await area.evaluate((el) => {
    el.style.height = "2400px";
    el.style.flex = "none";
  });
  await expect
    .poll(() => ofType(fake.inputs, "resize").at(-1)?.height)
    .toBe(2000);
  drawn = await drawnBox(screen);
  expect(drawn.width / drawn.height).toBeCloseTo(1600 / 900, 6);
  const tall = (await screen.boundingBox())!;
  expect(drawn.y - tall.y).toBeGreaterThan(0);
  const event = {
    pointerType: "mouse",
    pointerId: 9,
    button: 0,
    clientX: drawn.x + drawn.width / 4,
    clientY: drawn.y + drawn.height * 0.75,
  };
  await screen.dispatchEvent("pointerdown", event);
  await screen.dispatchEvent("pointerup", event);
  await expect.poll(() => ofType(fake.inputs, "mouse").length).toBe(6);
  for (const input of ofType(fake.inputs, "mouse")) {
    expect(input.x).toBeCloseTo(0.25, 2);
    expect(input.y).toBeCloseTo(0.75, 2);
  }
});

test("휠과 터치 드래그는 실제 CDP 페이지의 스크롤 위치를 바꾼다", async ({
  page,
}) => {
  const remote = await page.context().newPage();
  await remote.setViewportSize({ width: 400, height: 600 });
  await remote.setContent(
    '<html><body><p>스크롤 시험</p><div style="height:10000px"></div></body></html>',
  );
  const cdp = await remote.context().newCDPSession(remote);
  const fake = await fakeScreen(page, async (input) => {
    if (input.type === "wheel")
      await cdp.send("Input.dispatchMouseEvent", {
        type: "mouseWheel",
        x: Number(input.x) * 400,
        y: Number(input.y) * 600,
        deltaX: 0,
        deltaY: Number(input.deltaY),
      });
  });
  const screen = await openScreen(page, fake);
  const box = await drawnBox(screen);
  await page.mouse.move(box.x + box.width / 2, box.y + 20);
  await page.mouse.wheel(0, 120);
  await expect
    .poll(() => remote.evaluate(() => window.scrollY))
    .toBeGreaterThan(0);
  const before = await remote.evaluate(() => window.scrollY);
  const touch = (clientY: number) => ({
    pointerType: "touch",
    pointerId: 7,
    button: 0,
    clientX: box.x + box.width / 2,
    clientY,
  });
  await screen.dispatchEvent("pointerdown", touch(box.y + 140));
  await screen.dispatchEvent("pointermove", touch(box.y + 40));
  await screen.dispatchEvent("pointerup", touch(box.y + 40));
  await expect
    .poll(() => remote.evaluate(() => window.scrollY))
    .toBeGreaterThan(before);
  await remote.close();
});

function ofType(inputs: Input[], type: string): Input[] {
  return inputs.filter((input) => input.type === type);
}

/** 화면의 현재 크기를 원격에 보낼 때까지 기다린다. 첫 프레임이 오면 화면 높이가 달라질 수 있다. */
async function waitForScreenSize(screen: Locator, fake: Fake) {
  await expect
    .poll(async () => {
      const size = await screen.evaluate((img) => ({
        width: img.parentElement!.clientWidth,
        height: img.parentElement!.clientHeight,
      }));
      const resize = ofType(fake.inputs, "resize").at(-1);
      return (
        resize?.width === Math.min(1600, Math.max(320, size.width)) &&
        resize?.height === Math.min(2000, Math.max(320, size.height))
      );
    })
    .toBe(true);
}

/**
 * 새 대화에 넘기기 카드 하나를 두고 연다. 화면은 아직 펼치지 않는다. 입력 변환만 보므로 넓은 화면도 1023px 로 줄여 원격 화면이
 * 화면 전체를 덮게 한다. 카드 자리에서는 답 목록이 따라 내려가며 그림 자리가 움직인다. 카드 자리 배치는 `handoff-card.spec.ts` 가 본다.
 */
async function openCard(page: Page) {
  const size = page.viewportSize()!;
  if (size.width >= 1024)
    await page.setViewportSize({ width: 1023, height: size.height });
  const created = await page.request.post("/api/chat", {
    data: { text: `원격 화면 ${Date.now()}`, agentCode: "browser" },
  });
  expect(created.ok()).toBeTruthy();
  const { conversationId } = (await created.json()) as {
    conversationId: string;
  };
  await page.route(
    `**/api/chat/conversations/${conversationId}/handoffs`,
    (route) => route.fulfill({ json: [HANDOFF] }),
  );
  await page.goto(`/chat/${conversationId}`);
  return page
    .getByTestId("handoff-card")
    .getByRole("button", { name: "화면 열기" });
}

/** 넘기기 카드의 화면을 펼치고 첫 프레임과 지금 화면을 밀어 넣은 뒤 그 그림을 돌려준다. */
async function openScreen(page: Page, fake: Fake) {
  await (await openCard(page)).click();
  await expect.poll(fake.opens).toHaveLength(1);
  await fake.push([
    ["frame", { data: FRAME, width: 400, height: 600 }],
    ["screen", SCREEN],
  ]);
  const screen = page.getByRole("img", { name: "내 브라우저 화면" });
  await expect(screen).toBeVisible();
  await expect
    .poll(() => ofType(fake.inputs, "resize").length)
    .toBeGreaterThan(0);
  return screen;
}

test("누르기, 글자, 휠, 터치, 한글 조합, 확인 창의 답이 원격으로 가고, 시작 주소와 탭 입력 없이 지금 화면을 따라가며 닫힘을 알린다 @both", async ({
  page,
}) => {
  // CDP 로 입력기를 흉내 내므로 chromium 에서만 돈다. 두 프로젝트 모두 chromium 이다.
  const fake = await fakeScreen(page);
  const screen = await openScreen(page, fake);
  await test.step("누르고 글자를 넣고 굴리면 입력이 가고 탭 입력은 없다", async () => {
    // 넘겨받은 화면은 시작 주소 없이 그 카드의 번호로 지금 화면을 연다.
    expect(new URL((await fake.opens())[0]!).search).toBe(
      "?handoffId=0190f5b4-0000-7000-8000-0000000000aa",
    );
    // 입력도 화면을 연 카드의 번호를 붙인다. 서버는 다른 카드의 입력을 받지 않는다.
    expect(fake.cards()).toEqual(["0190f5b4-0000-7000-8000-0000000000aa"]);
    const resize = ofType(fake.inputs, "resize")[0]!;
    expect(resize.height).toBeGreaterThanOrEqual(320);
    expect(resize.height).toBeLessThanOrEqual(page.viewportSize()!.height);

    // 클릭 전에 Playwright가 위치 안정과 스크롤을 기다린다. 가운데는 여백과 관계없이 같다.
    await screen.click();
    await expect
      .poll(() => ofType(fake.inputs, "mouse").map((input) => input.action))
      .toEqual(["down", "up"]);
    for (const input of ofType(fake.inputs, "mouse")) {
      expect(input.x as number).toBeCloseTo(0.5, 1);
      expect(input.y as number).toBeCloseTo(0.5, 2);
    }

    await page.keyboard.insertText("안녕하세요");
    await page.keyboard.press("Enter");
    await page.keyboard.insertText("가".repeat(501));
    await expect
      .poll(() =>
        fake.inputs
          .filter((input) => input.type === "text" || input.type === "key")
          .map((input) => input.key ?? (input.text as string).length),
      )
      .toEqual([5, "Enter", 500, 1]);

    const wheelBox = await drawnBox(screen);
    await page.mouse.move(wheelBox.x + wheelBox.width / 2, wheelBox.y + 20);
    await page.mouse.wheel(0, 120);
    await expect
      .poll(() => ofType(fake.inputs, "wheel").map((input) => input.deltaY))
      .toEqual([120]);

    // 주소 칸과 탭 고르기가 없다. 딸린 창이 떠도 탭 입력을 보내지 않는다.
    await expect(page.getByRole("textbox", { name: "주소" })).toHaveCount(0);
    await expect(page.getByRole("combobox", { name: "탭" })).toHaveCount(0);
    await fake.push([
      [
        "screen",
        {
          title: "간편 로그인",
          url: "https://sso.example.com/popup",
          attached: true,
        },
      ],
    ]);
    expect(ofType(fake.inputs, "tab")).toEqual([]);
  });

  await test.step("휠은 본문을 움직이지 않고 페이지 키도 원격으로 간다", async () => {
    fake.inputs.length = 0;
    await screen.click();
    const scrollTop = await page
      .locator("main")
      .evaluate((main) => main.scrollTop);
    const box = await drawnBox(screen);
    await page.mouse.move(box.x + box.width / 2, box.y + 20);
    await page.mouse.wheel(0, 120);
    await expect.poll(() => ofType(fake.inputs, "wheel").length).toBe(1);
    expect(await page.locator("main").evaluate((main) => main.scrollTop)).toBe(
      scrollTop,
    );
    await page.getByLabel("화면에 글자 넣기").focus();
    await page.keyboard.press("PageUp");
    await page.keyboard.press("PageDown");
    await page.keyboard.press("Space");
    await expect
      .poll(() => ofType(fake.inputs, "key").map((input) => input.key))
      .toEqual(["PageUp", "PageDown", "Space"]);
  });

  await test.step("터치로 누르면 누르기로, 세로로 끌면 휠로 간다", async () => {
    fake.inputs.length = 0;
    const box = await drawnBox(screen);
    const x = box.x + box.width / 2;
    const y = box.y + box.height / 2;
    const touch = (clientX: number, clientY: number, pointerId = 7) => ({
      pointerType: "touch",
      pointerId,
      isPrimary: pointerId === 7,
      button: 0,
      clientX,
      clientY,
    });

    // 두 손가락은 확대라 누르기를 보내지 않는다.
    await screen.dispatchEvent("pointerdown", touch(x, y));
    await screen.dispatchEvent("pointerdown", touch(x - 50, y - 50, 8));
    await screen.dispatchEvent("pointerup", touch(x - 50, y - 50, 8));
    await screen.dispatchEvent("pointerup", touch(x + 2, y + 2));
    await screen.dispatchEvent("pointerdown", touch(x, y));
    await screen.dispatchEvent("pointerup", touch(x + 2, y + 2));
    await expect
      .poll(() => ofType(fake.inputs, "mouse").map((input) => input.action))
      .toEqual(["down", "up"]);
    for (const input of ofType(fake.inputs, "mouse")) {
      expect(input.x as number).toBeCloseTo(0.5, 1);
      expect(input.y as number).toBeCloseTo(0.5, 1);
    }

    await screen.dispatchEvent("pointerdown", touch(x, y + 100));
    await screen.dispatchEvent("pointermove", touch(x, y));
    await screen.dispatchEvent("pointerup", touch(x, y));
    await expect.poll(() => ofType(fake.inputs, "wheel").length).toBe(1);
    const scroll = ofType(fake.inputs, "wheel")[0]!;
    // 위로 끌었으므로 아래로 굴린다. 끈 거리를 프레임 높이(600)의 CSS 픽셀로 바꾼다.
    expect(
      Math.abs((scroll.deltaY as number) - (100 * 600) / box.height),
    ).toBeLessThanOrEqual(1);
    expect(ofType(fake.inputs, "mouse")).toHaveLength(2);
  });

  await test.step("한글은 조합이 끝난 뒤 한 번 보내고 빈 칸의 지우기는 Backspace 다", async () => {
    fake.inputs.length = 0;
    await screen.click();
    const cdp = await page.context().newCDPSession(page);

    for (const syllable of [
      ["ㅎ", "하", "한"],
      ["ㄱ", "그", "글"],
    ]) {
      for (const text of syllable) {
        await cdp.send("Input.imeSetComposition", {
          text,
          selectionStart: text.length,
          selectionEnd: text.length,
        });
      }
      await cdp.send("Input.insertText", { text: syllable.at(-1)! });
    }
    // 조합 중 글자(ㅎ, 하, ㄱ, 그)는 보내지 않는다. 이어 조합한 음절은 한 번에 갈 수 있다.
    await expect
      .poll(() =>
        ofType(fake.inputs, "text")
          .map((input) => input.text)
          .join(""),
      )
      .toBe("한글");
    const keys = page.getByLabel("화면에 글자 넣기");
    await expect(keys).toHaveValue("");

    await keys.evaluate((element) =>
      element.dispatchEvent(
        new InputEvent("beforeinput", {
          inputType: "deleteContentBackward",
          bubbles: true,
          cancelable: true,
        }),
      ),
    );
    await expect
      .poll(() => ofType(fake.inputs, "key"))
      .toEqual([{ type: "key", key: "Backspace" }]);
  });

  await test.step("사이트의 확인 창을 보이고 고른 답을 보낸다", async () => {
    fake.inputs.length = 0;

    await fake.push([
      ["dialog", { open: true, type: "confirm", message: "삭제하시겠습니까?" }],
    ]);
    const dialog = page.getByRole("alertdialog", { name: "사이트 확인 창" });
    await expect(dialog).toContainText("사이트가 확인을 묻고 있어요");
    await expect(dialog).toContainText("삭제하시겠습니까?");
    await dialog.getByRole("button", { name: "취소" }).click();
    await expect
      .poll(() => ofType(fake.inputs, "dialog"))
      .toEqual([{ type: "dialog", action: "dismiss" }]);
    await fake.push([["dialog", { open: false }]]);
    await expect(dialog).toHaveCount(0);

    await fake.push([["dialog", { open: true, type: "alert", message: "" }]]);
    await expect(dialog.getByRole("button", { name: "취소" })).toHaveCount(0);
    await dialog.getByRole("button", { name: "확인" }).click();
    await expect
      .poll(() => ofType(fake.inputs, "dialog").map((input) => input.action))
      .toEqual(["dismiss", "accept"]);
  });

  await test.step("닫힌 까닭을 알리고 다시 연다", async () => {
    await fake.push([["closed", { reason: "stopped" }]]);
    await expect(page.getByText("브라우저가 꺼졌어요.")).toBeVisible();
    await page.getByRole("button", { name: "다시 열기" }).click();
    await expect.poll(fake.opens).toHaveLength(2);
    expect(
      new URL((await fake.opens())[1]!).searchParams.get("url"),
    ).toBeNull();
    await fake.push([["frame", { data: FRAME, width: 400, height: 600 }]]);
    await expect(screen).toBeVisible();
    // 연결만 끊기면 스스로 다시 잇고, 사람이 연 것으로 세지 않게 표시한다
    await fake.end();
    await expect.poll(fake.opens).toHaveLength(3);
    expect(
      (await fake.opens()).map((url) =>
        new URL(url).searchParams.get("reconnect"),
      ),
    ).toEqual([null, null, "true"]);
    await fake.push([["frame", { data: FRAME, width: 400, height: 600 }]]);
    await fake.push([["closed", { reason: "timeout" }]]);
    await expect(
      page.getByText("오래 쓰지 않아 화면을 닫았어요."),
    ).toBeVisible();
  });
});

test("화면을 열지 못하거나 말없이 끊기면 할 일만 알리고 다시 열며, 입력이 닫힌 화면에 닿으면 닫힘을 알린다", async ({
  page,
}) => {
  await test.step("열지 못하면 할 일만 알리고 다시 열 수 있다", async () => {
    const fake = await fakeScreen(page);
    const opener = await openCard(page);
    await fake.fail(502, {
      code: "BROWSER_START_FAILED",
      message: "browser did not answer",
    });
    await opener.click();

    await expect(
      page.getByText("브라우저를 켜지 못했어요. 잠시 뒤 다시 켜 주세요."),
    ).toBeVisible();
    await expect(page.getByText("BROWSER_START_FAILED")).toHaveCount(0);
    await page.getByRole("button", { name: "다시 열기" }).click();
    await expect.poll(fake.opens).toHaveLength(2);
  });

  // 시계를 가상으로 바꾸므로 뒤에 둔다
  await test.step("끊기면 다시 열고 닫힌 화면은 닫힘을 알린다", async () => {
    // 다시 열기 전의 1초, 2초 대기는 가상 시계로 앞당긴다. 연결 수와 입력 거절, 안내는 그대로 본다.
    await page.clock.install();
    const fake = await fakeScreen(page);
    const screen = await openScreen(page, fake);

    // 첫 재시도는 Control Plane 이 잠깐 닿지 않아 502 다. 닫지 않고 다음 대기 뒤 다시 연다.
    await fake.fail(502, { code: "INTERNAL_ERROR", message: "unreachable" });
    await fake.end();
    await advanceClockUntil(
      page,
      1_000,
      async () => (await fake.opens()).length >= 3,
      "502 뒤 두 번 다시 연 화면 연결",
    );
    expect(await fake.opens()).toHaveLength(3);
    await expect(page.getByText("다시 열어 주세요.")).toHaveCount(0);
    await fake.push([["frame", { data: FRAME, width: 400, height: 600 }]]);
    await expect(page.getByText("다시 열어 주세요.")).toHaveCount(0);

    fake.state.reply = {
      status: 409,
      body: {
        code: "BROWSER_SCREEN_CLOSED",
        message: "no open browser screen",
      },
    };
    await screen.click();
    await expect(
      page.getByText("화면이 닫혔어요. 다시 열어 주세요."),
    ).toBeVisible();
    await expect(page.getByRole("button", { name: "다시 열기" })).toBeVisible();
    await expect(page.getByText("BROWSER_SCREEN_CLOSED")).toHaveCount(0);
  });
});

for (const [code, expected] of [
  [
    "BROWSER_UNAVAILABLE",
    "지금은 브라우저를 쓸 수 없어요. 잠시 뒤 다시 시도해 주세요.",
  ],
  ["BROWSER_START_FAILED", "브라우저를 켜지 못했어요. 잠시 뒤 다시 켜 주세요."],
  ["INTERNAL_ERROR", "화면 연결이 끊겼어요. 다시 열어 주세요."],
] as const) {
  test(`화면 연결을 다시 열지 못하면 마지막으로 확인된 브라우저 오류를 보여 준다 (${code})`, async ({
    page,
  }) => {
    await page.clock.install();
    const fake = await fakeScreen(page);
    await openScreen(page, fake);
    await fake.end();

    for (const [delay, failure] of [
      [1_000, "BROWSER_START_FAILED"],
      [2_000, "BROWSER_START_FAILED"],
      [4_000, code],
    ] as const) {
      const opens = (await fake.opens()).length;
      await fake.fail(503, { code: failure, message: "private diagnostic" });
      await advanceClockUntil(
        page,
        delay,
        async () => (await fake.opens()).length > opens,
        "화면 연결 다시 열기",
      );
    }
    await expect.poll(fake.opens).toHaveLength(4);
    await expect(page.getByText(expected, { exact: true })).toBeVisible();
    if (code !== "BROWSER_START_FAILED")
      await expect(
        page.getByText("브라우저를 켜지 못했어요. 잠시 뒤 다시 켜 주세요."),
      ).toHaveCount(0);
    await expect(page.getByText("private diagnostic")).toHaveCount(0);
    await page.getByRole("button", { name: "다시 열기" }).click();
    await expect.poll(fake.opens).toHaveLength(5);
    expect(
      new URL((await fake.opens())[4]!).searchParams.has("reconnect"),
    ).toBe(false);
  });
}

test("브라우저를 켜는 동안은 여는 중이라고 하고, 화면이 열린 뒤 첫 그림이 10초 동안 오지 않으면 받지 못했다고 알리며, 다시 열면 새로 이어 그림을 보인다", async ({
  page,
}) => {
  await page.clock.install();
  const fake = await fakeScreen(page);
  const opener = await openCard(page);
  await fake.holdStart();
  await opener.click();
  await expect.poll(fake.opens).toHaveLength(1);
  // 브라우저를 켜는 시간은 세지 않는다
  await page.clock.runFor(15_000);
  await expect(page.getByText("화면을 여는 중이에요…")).toBeVisible();
  await expect(page.getByText("화면을 아직 받지 못했어요.")).toHaveCount(0);

  await fake.started();
  await fake.push([["owner", AGENT_OWNER]]);
  await expect(page.getByTestId("screen-bar-view-only")).toBeVisible();
  await page.clock.runFor(10_000);

  await expect(page.getByText("화면을 아직 받지 못했어요.")).toBeVisible();
  await page.getByRole("button", { name: "다시 열기" }).click();
  await expect.poll(fake.opens).toHaveLength(2);
  // 사람이 연 것이라 스스로 다시 잇는 요청으로 보내지 않는다
  expect(new URL((await fake.opens())[1]!).searchParams.has("reconnect")).toBe(
    false,
  );
  await expect(page.getByText("화면을 여는 중이에요…")).toBeVisible();
  await fake.push([["frame", { data: FRAME, width: 400, height: 600 }]]);
  await expect(
    page.getByRole("img", { name: "내 브라우저 화면" }),
  ).toBeVisible();
});

/** 터치 포인터 사건의 값이다. 첫 손가락(7)이 기본 포인터다. */
function touchAt(clientX: number, clientY: number, pointerId = 7) {
  return {
    pointerType: "touch",
    pointerId,
    isPrimary: pointerId === 7,
    button: 0,
    clientX,
    clientY,
  };
}

/** 그림에 건 확대 변환(`translate(x, y) scale(s)`)과 영역 안쪽의 원점, 크기다. */
async function zoomOf(screen: Locator) {
  return screen.evaluate((img: HTMLImageElement) => {
    const match =
      /translate\((-?[\d.]+)px, (-?[\d.]+)px\) scale\(([\d.]+)\)/.exec(
        img.style.transform,
      );
    const area = img.parentElement!;
    const rect = area.getBoundingClientRect();
    return {
      x: Number(match?.[1] ?? 0),
      y: Number(match?.[2] ?? 0),
      scale: Number(match?.[3] ?? 1),
      left: rect.left + area.clientLeft,
      top: rect.top + area.clientTop,
      width: area.clientWidth,
      height: area.clientHeight,
    };
  });
}

/** 그림 가운데에서 두 손가락을 40px 에서 80px 로 벌린다. */
async function pinchOpen(screen: Locator) {
  const box = await drawnBox(screen);
  const x = box.x + box.width / 2;
  const y = box.y + box.height / 2;
  await screen.dispatchEvent("pointerdown", touchAt(x - 20, y));
  await screen.dispatchEvent("pointerdown", touchAt(x + 20, y, 8));
  await screen.dispatchEvent("pointermove", touchAt(x - 40, y));
  await screen.dispatchEvent("pointermove", touchAt(x + 40, y, 8));
  await screen.dispatchEvent("pointerup", touchAt(x + 40, y, 8));
  await screen.dispatchEvent("pointerup", touchAt(x - 40, y));
}

function remoteInputs(fake: Fake) {
  return fake.inputs.filter((input) =>
    ["mouse", "wheel", "resize", "text"].includes(input.type),
  ).length;
}

test.describe("휴대폰에서 붙여넣기와 두 손가락 확대", () => {
  test.beforeEach(async ({ page }, testInfo) => {
    if (testInfo.project.name === "mobile")
      await page.setViewportSize({ width: 360, height: 780 });
  });

  /** 붙여넣기 그림 단추는 휴대폰 폭의 얇은 줄에만 있다(handoff-screen 스펙 REQ1). */
  function phoneOnly(testInfo: { project: { name: string } }) {
    test.skip(
      testInfo.project.name !== "mobile",
      "붙여넣기 그림 단추는 휴대폰 폭에만 있다",
    );
  }

  test("「휴대폰에서 붙여넣기」 는 글을 글자 입력 하나로 보내고, 클립보드를 읽지 못하면 붙여 넣을 칸으로 보내며, 글이 다른 요청에 실리지 않는다 @both", async ({
    page,
  }, testInfo) => {
    phoneOnly(testInfo);
    await test.step("한 번에 글자 입력 하나로 간다", async () => {
      await page.addInitScript(() => {
        Object.defineProperty(navigator, "clipboard", {
          configurable: true,
          value: { readText: () => Promise.resolve("123456") },
        });
      });
      const fake = await fakeScreen(page);
      await openScreen(page, fake);

      await page.getByRole("button", { name: "휴대폰에서 붙여넣기" }).click();

      await expect
        .poll(() => ofType(fake.inputs, "text"))
        .toEqual([{ type: "text", text: "123456" }]);
      await expect(
        page.getByRole("textbox", { name: "붙여넣을 글" }),
      ).toHaveCount(0);
    });

    await test.step("읽지 못하면 붙여 넣을 칸이 뜬다", async () => {
      await page.addInitScript(() => {
        Object.defineProperty(navigator, "clipboard", {
          configurable: true,
          value: {
            readText: () =>
              Promise.reject(new DOMException("denied", "NotAllowedError")),
          },
        });
      });
      const urls: string[] = [];
      page.on("request", (request) => urls.push(request.url()));
      const fake = await fakeScreen(page);
      await openScreen(page, fake);

      await page.getByRole("button", { name: "휴대폰에서 붙여넣기" }).click();
      const field = page.getByRole("textbox", { name: "붙여넣을 글" });
      await field.fill("654321");
      await page.getByRole("button", { name: "넣기", exact: true }).click();

      await expect
        .poll(() => ofType(fake.inputs, "text"))
        .toEqual([{ type: "text", text: "654321" }]);
      await expect(field).toHaveCount(0);
      expect(urls.filter((url) => url.includes("654321"))).toEqual([]);
    });
  });

  test("두 손가락 확대는 그림만 키우고 원격에 가지 않으며, 커진 뒤 누른 자리는 변환을 푼 원격 좌표로 간다 @both", async ({
    page,
  }, testInfo) => {
    await test.step("에이전트가 쓰는 화면에서도 확대는 되고 붙여넣기 단추는 꺼진다", async () => {
      const fake = await fakeScreen(page);
      const screen = await openScreen(page, fake);
      await fake.push([["owner", AGENT_OWNER]]);
      if (testInfo.project.name === "mobile")
        await expect(
          page.getByRole("button", { name: "휴대폰에서 붙여넣기" }),
        ).toBeDisabled();
      await waitForScreenSize(screen, fake);
      const before = remoteInputs(fake);

      await pinchOpen(screen);

      await expect
        .poll(async () => (await zoomOf(screen)).scale)
        .toBeGreaterThan(1);
      expect(remoteInputs(fake)).toBe(before);
    });

    await test.step("커진 동안 끌기는 이동이고 누른 자리는 원격 좌표다", async () => {
      const fake = await fakeScreen(page);
      const screen = await openScreen(page, fake);
      await waitForScreenSize(screen, fake);
      const before = remoteInputs(fake);

      await pinchOpen(screen);
      await expect
        .poll(async () => (await zoomOf(screen)).scale)
        .toBeCloseTo(2, 1);
      expect(remoteInputs(fake)).toBe(before);

      const zoomed = await zoomOf(screen);
      const startX = zoomed.left + zoomed.width / 2;
      const startY = zoomed.top + zoomed.height / 2;
      await screen.dispatchEvent("pointerdown", touchAt(startX, startY));
      await screen.dispatchEvent(
        "pointermove",
        touchAt(startX + 30, startY + 40),
      );
      await screen.dispatchEvent(
        "pointerup",
        touchAt(startX + 30, startY + 40),
      );
      const moved = await zoomOf(screen);
      expect(moved.x).not.toBe(zoomed.x);
      expect(moved.y).not.toBe(zoomed.y);
      expect(ofType(fake.inputs, "wheel")).toEqual([]);

      // 가운데를 누르면 변환을 무시해도 0.5 라, 영역의 1/4 지점을 누른다.
      const tapX = moved.left + moved.width / 4;
      const tapY = moved.top + moved.height / 4;
      await screen.dispatchEvent("pointerdown", touchAt(tapX, tapY));
      await screen.dispatchEvent("pointerup", touchAt(tapX, tapY));
      await expect.poll(() => ofType(fake.inputs, "mouse").length).toBe(2);
      // 변환을 걸기 전 그림은 영역 안에 400x600 비율로 가운데 그려진다.
      const fit = Math.min(moved.width / 400, moved.height / 600);
      const drawnWidth = 400 * fit;
      const drawnHeight = 600 * fit;
      const imageX = (tapX - moved.left - moved.x) / moved.scale;
      const imageY = (tapY - moved.top - moved.y) / moved.scale;
      const expected = {
        x: (imageX - (moved.width - drawnWidth) / 2) / drawnWidth,
        y: (imageY - (moved.height - drawnHeight) / 2) / drawnHeight,
      };
      for (const input of ofType(fake.inputs, "mouse")) {
        expect(Math.abs((input.x as number) - expected.x)).toBeLessThan(0.02);
        expect(Math.abs((input.y as number) - expected.y)).toBeLessThan(0.02);
      }
    });
  });
});
