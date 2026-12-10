import type {
  Locator,
  Page,
} from "../../node_modules/@playwright/test/index.js";
import { expect, test } from "./fixtures.ts";
import { FRAME, fakeScreen, type Input } from "./fake-screen.ts";

/** 서버가 알리는 지금 화면이다. 브라우저에는 화면이 하나뿐이라 탭 목록이 없다. */
const SCREEN = { title: "로그인", url: "https://example.com/login", attached: false };
const AGENT_OWNER = { owner: "AGENT", human: null, work: null, more: 0 };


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

test("화면 폭을 넓히고 전체 화면에서 크기를 맞춘 뒤 닫는다", async ({
  page,
}) => {
  const fake = await fakeScreen(page);
  const screen = await openScreen(page, fake);
  const initial = (await screen.boundingBox())!;
  expect(initial.width).toBeGreaterThan(
    page.viewportSize()!.width > 700 ? 672 : 300,
  );
  expect(initial.height).toBeLessThan(page.viewportSize()!.height);
  await page.getByRole("button", { name: "전체 화면", exact: true }).click();
  await expect(page.getByRole("dialog", { name: "로그인 화면" })).toBeVisible();
  await waitForScreenSize(screen, fake);
  await page.getByRole("button", { name: "전체 화면 닫기" }).click();
  await expect(page.getByRole("dialog", { name: "로그인 화면" })).toHaveCount(
    0,
  );
  await expect(
    page.getByRole("button", { name: "전체 화면", exact: true }),
  ).toBeFocused();
});

test("전체 화면 API 가 막혀도 오버레이를 열고 Escape 로 닫는다", async ({
  page,
}) => {
  await page.addInitScript(() => {
    Element.prototype.requestFullscreen = () =>
      Promise.reject(new Error("unsupported"));
  });
  const fake = await fakeScreen(page);
  await openScreen(page, fake);
  await page.getByRole("button", { name: "전체 화면", exact: true }).click();
  const dialog = page.getByRole("dialog", { name: "로그인 화면" });
  await expect(dialog).toBeVisible();
  const box = (await dialog.boundingBox())!;
  expect(box.x).toBe(0);
  expect(box.width).toBe(page.viewportSize()!.width);
  expect(box.height).toBe(page.viewportSize()!.height);
  await page.keyboard.press("Escape");
  await expect(dialog).toHaveCount(0);
  await expect
    .poll(() =>
      page.locator("dialog").evaluate((element) => element.matches(":modal")),
    )
    .toBe(false);
  await page.getByRole("button", { name: "전체 화면", exact: true }).click();
  await expect(dialog).toBeVisible();
  await page.getByRole("button", { name: "전체 화면 닫기" }).click();
  await expect(dialog).toHaveCount(0);
});

test("1920 폭과 크기 상한 밖에서도 프레임 비율과 클릭 좌표를 지킨다", async ({
  page,
}) => {
  await page.setViewportSize({ width: 1920, height: 1080 });
  await page.addInitScript(() => {
    Element.prototype.requestFullscreen = () =>
      Promise.reject(new Error("unsupported"));
  });
  const fake = await fakeScreen(page);
  const screen = await openScreen(page, fake);
  await page.getByRole("button", { name: "전체 화면", exact: true }).click();
  await expect(page.getByRole("dialog", { name: "로그인 화면" })).toBeVisible();
  const area = screen.locator("..");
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

test("휠은 본문을 움직이지 않고 단추와 페이지 키도 원격으로 간다", async ({
  page,
}) => {
  const fake = await fakeScreen(page);
  const screen = await openScreen(page, fake);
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
  await page.getByRole("button", { name: "아래로", exact: true }).click();
  await page.getByRole("button", { name: "위로", exact: true }).click();
  await expect
    .poll(() => ofType(fake.inputs, "wheel").map((input) => input.deltaY))
    .toEqual([120, 600, -600]);
  await page.getByRole("button", { name: "처음으로" }).click();
  await page.getByRole("button", { name: "끝으로" }).click();
  await expect
    .poll(() => ofType(fake.inputs, "scroll"))
    .toEqual([
      { type: "scroll", action: "top" },
      { type: "scroll", action: "bottom" },
    ]);
  await page.getByLabel("화면에 글자 넣기").focus();
  await page.keyboard.press("PageUp");
  await page.keyboard.press("PageDown");
  await page.keyboard.press("Space");
  await expect
    .poll(() => ofType(fake.inputs, "key").map((input) => input.key))
    .toEqual(["PageUp", "PageDown", "Space"]);
  const down = page.getByRole("button", { name: "아래로", exact: true });
  await down.hover();
  await page.mouse.down();
  await expect
    .poll(() => ofType(fake.inputs, "wheel").length)
    .toBeGreaterThanOrEqual(6);
  await page.mouse.up();
  const count = ofType(fake.inputs, "wheel").length;
  await page.waitForTimeout(450);
  expect(ofType(fake.inputs, "wheel")).toHaveLength(count);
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

async function openScreen(page: Page, fake: Fake, path = "/browser") {
  await page.goto(path);
  await page.getByRole("button", { name: "화면 열기" }).click();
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

test("화면을 열어 누르고 글자를 넣고 굴리면 입력이 가고, 탭 고르기 없이 지금 화면의 제목과 주소를 따라가며 닫힘을 알린다", async ({
  page,
}) => {
  const fake = await fakeScreen(page);
  const screen = await openScreen(
    page,
    fake,
    "/browser?url=https%3A%2F%2FEXAMPLE.com%2Flogin",
  );

  // 시작 주소는 정규화해 첫 연결에만 넘긴다.
  expect(new URL((await fake.opens())[0]!).searchParams.get("url")).toBe(
    "https://example.com/login",
  );
  await expect(page.getByRole("textbox", { name: "주소" })).toHaveValue(
    "https://example.com/login",
  );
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

  // 탭을 고르는 칸이 없다. 제목과 주소는 서버가 알린 지금 화면을 따라간다.
  await expect(page.getByRole("combobox", { name: "탭" })).toHaveCount(0);
  await expect(page.getByTestId("screen-title")).toHaveText("로그인");
  await fake.push([
    ["screen", { title: "간편 로그인", url: "https://sso.example.com/popup", attached: true }],
  ]);
  await expect(page.getByTestId("screen-title")).toHaveText("간편 로그인");
  await expect(page.getByRole("textbox", { name: "주소" })).toHaveValue(
    "https://sso.example.com/popup",
  );
  expect(ofType(fake.inputs, "tab")).toEqual([]);

  await fake.push([["closed", { reason: "stopped" }]]);
  await expect(page.getByText("브라우저가 꺼졌어요.")).toBeVisible();
  await page.getByRole("button", { name: "다시 열기" }).click();
  await expect.poll(fake.opens).toHaveLength(2);
  expect(new URL((await fake.opens())[1]!).searchParams.get("url")).toBeNull();
  await fake.push([["frame", { data: FRAME, width: 400, height: 600 }]]);
  await expect(screen).toBeVisible();
  await fake.push([["closed", { reason: "timeout" }]]);
  await expect(page.getByText("오래 쓰지 않아 화면을 닫았어요.")).toBeVisible();
});

test("터치로 누르면 누르기로, 세로로 끌면 휠로 간다", async ({ page }) => {
  const fake = await fakeScreen(page);
  const screen = await openScreen(page, fake);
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

test("말없이 끊기면 다시 열고, 입력이 닫힌 화면에 닿으면 닫힘을 알린다", async ({
  page,
}) => {
  const fake = await fakeScreen(page);
  const screen = await openScreen(page, fake);

  // 첫 재시도는 Control Plane 이 잠깐 닿지 않아 502 다. 닫지 않고 다음 대기 뒤 다시 연다.
  await fake.fail(502, { code: "INTERNAL_ERROR", message: "unreachable" });
  await fake.end();
  await expect.poll(fake.opens, { timeout: 10_000 }).toHaveLength(3);
  await expect(page.getByText("다시 열어 주세요.")).toHaveCount(0);
  await fake.push([["frame", { data: FRAME, width: 400, height: 600 }]]);
  await expect(page.getByText("다시 열어 주세요.")).toHaveCount(0);

  fake.state.reply = {
    status: 409,
    body: { code: "BROWSER_SCREEN_CLOSED", message: "no open browser screen" },
  };
  await screen.click();
  await expect(
    page.getByText("화면이 닫혔어요. 다시 열어 주세요."),
  ).toBeVisible();
  await expect(page.getByRole("button", { name: "다시 열기" })).toBeVisible();
  await expect(page.getByText("BROWSER_SCREEN_CLOSED")).toHaveCount(0);
});

test("화면을 열지 못하면 할 일만 알리고 다시 열 수 있다", async ({ page }) => {
  const fake = await fakeScreen(page);
  await page.goto("/browser");
  await fake.fail(502, {
    code: "BROWSER_START_FAILED",
    message: "browser did not answer",
  });
  await page.getByRole("button", { name: "화면 열기" }).click();

  await expect(
    page.getByText("브라우저를 켜지 못했어요. 잠시 뒤 다시 켜 주세요."),
  ).toBeVisible();
  await expect(page.getByText("BROWSER_START_FAILED")).toHaveCount(0);
  await page.getByRole("button", { name: "다시 열기" }).click();
  await expect.poll(fake.opens).toHaveLength(2);
});

// CDP 로 입력기를 흉내 내므로 chromium 에서만 돈다. 두 프로젝트 모두 chromium 이다.
test("한글은 조합이 끝난 뒤 한 번 보내고, 빈 입력칸의 지우기는 Backspace 다", async ({
  page,
}) => {
  const fake = await fakeScreen(page);
  const screen = await openScreen(page, fake);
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

test("옛 링크의 tab 인자와 옛 서버의 tabs 사건은 무시하고 탭 입력을 보내지 않는다", async ({
  page,
}) => {
  const fake = await fakeScreen(page);
  await openScreen(page, fake, "/browser?tab=B2");

  await fake.push([
    ["tabs", [{ id: "B2", title: "팝업", url: "https://example.com/popup", active: false }]],
  ]);
  // 사건은 온 순서대로 처리된다. 뒤따른 확인 창에 답한 입력이 닿은 뒤에 탭 입력을 센다.
  await fake.push([["dialog", { open: true, type: "alert", message: "" }]]);
  await page
    .getByRole("alertdialog", { name: "사이트 확인 창" })
    .getByRole("button", { name: "확인" })
    .click();
  await expect
    .poll(() => ofType(fake.inputs, "dialog"))
    .toEqual([{ type: "dialog", action: "accept" }]);
  expect(ofType(fake.inputs, "tab")).toEqual([]);
  await expect(page.getByTestId("screen-title")).toHaveText("로그인");
});

test("사이트의 확인 창을 보이고 고른 답을 보내며, 창이 닫히면 거둔다", async ({
  page,
}) => {
  const fake = await fakeScreen(page);
  await openScreen(page, fake);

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

test("에이전트가 쓰는 화면은 띠의 「직접 할게요」 로 넘겨받고, 화면 누르기와 Esc 는 확인 띠만 띄우며, 「돌려주기」 는 잠금만 푼다", async ({
  page,
}) => {
  const fake = await fakeScreen(page);
  const calls: { path: string; body: string | null }[] = [];
  for (const path of ["takeover", "give-back"])
    await page.route(`**/api/browser/${path}`, (route) => {
      calls.push({ path, body: route.request().postData() });
      return route.fulfill({ status: 204 });
    });
  const screen = await openScreen(page, fake);
  await fake.push([["owner", { ...AGENT_OWNER, owner: "APPROVED" }]]);
  // 승인한 실행 중이면 단추가 없고 눌러도 묻지 않는다.
  await expect(page.getByTestId("agent-band")).toHaveText(
    "승인한 작업을 마무리하는 중이에요.",
  );
  await screen.click();
  await expect(page.getByTestId("takeover-confirm")).toHaveCount(0);

  await fake.push([["owner", AGENT_OWNER]]);
  const band = page.getByTestId("agent-band");
  await expect(band).toContainText("에이전트가 쓰는 중이에요.");
  await screen.click();
  const confirm = page.getByTestId("takeover-confirm");
  await expect(confirm).toContainText("직접 하시겠어요?");
  await confirm.getByRole("button", { name: "계속 볼게요" }).click();
  await expect(confirm).toHaveCount(0);
  await page.getByRole("dialog", { name: "내 브라우저 크게 보기" }).press("Escape");
  await expect(confirm).toBeVisible();
  expect(ofType(fake.inputs, "mouse")).toEqual([]);
  expect(calls).toEqual([]);

  await confirm.getByRole("button", { name: "직접 할게요" }).click();
  await expect(page.getByTestId("human-band")).toContainText("직접 하는 중이에요.");
  // /browser 에는 대화가 없어 대화 번호를 싣지 않는다.
  expect(calls).toEqual([{ path: "takeover", body: "{}" }]);
  const box = await drawnBox(screen);
  await page.mouse.click(box.x + box.width / 2, box.y + box.height / 2);
  await expect.poll(() => ofType(fake.inputs, "mouse").length).toBeGreaterThan(0);

  await page.getByRole("button", { name: "돌려주기" }).click();
  await expect(page.getByTestId("human-band")).toHaveCount(0);
  expect(calls.map((call) => call.path)).toEqual(["takeover", "give-back"]);
  await expect(page.getByTestId("user-message")).toHaveCount(0);
});

const CHAT = "11111111-1111-4111-8111-111111111111";
const CARD = "22222222-2222-4222-8222-222222222222";

test("owner 사건으로 다섯 띠를 2초 안에 바꿔 그리고, 일 이름은 대화로 가며 사람이 아닐 때는 보기 전용이다", async ({
  page,
}) => {
  const fake = await fakeScreen(page);
  const finished: string[] = [];
  await page.route("**/api/handoffs/*/finish", (route) => {
    finished.push(new URL(route.request().url()).pathname);
    // 두 번째는 다른 곳에서 먼저 마쳐 없는 카드다
    return finished.length > 1
      ? route.fulfill({
          status: 404,
          json: { code: "CONVERSATION_NOT_FOUND", message: "" },
        })
      : route.fulfill({ json: { result: "CONTINUE", siteName: null } });
  });
  const screen = await openScreen(page, fake);
  const quick = { timeout: 2_000 };

  await fake.push([
    [
      "owner",
      {
        owner: "AGENT",
        human: null,
        work: { label: "깃허브 이슈 등록", conversationId: CHAT, handoffId: null },
        more: 0,
      },
    ],
  ]);
  const agent = page.getByTestId("agent-band");
  await expect(agent).toHaveText(/에이전트가 쓰는 중이에요: 깃허브 이슈 등록/, quick);
  await expect(agent.getByRole("link", { name: "깃허브 이슈 등록" })).toHaveAttribute(
    "href",
    `/chat/${CHAT}`,
  );

  await fake.push([
    ["owner", { owner: "APPROVED", human: null, work: { label: "결제", conversationId: null, handoffId: null }, more: 0 }],
  ]);
  await expect(agent).toHaveText("승인한 작업을 마무리하는 중이에요: 결제", quick);
  await expect(agent.getByRole("button")).toHaveCount(0);
  await screen.click();
  await expect(page.getByTestId("takeover-confirm")).toHaveCount(0);

  await fake.push([["owner", { owner: "NONE", human: null, work: null, more: 0 }]]);
  const idle = page.getByTestId("idle-band");
  await expect(idle).toContainText("보기 전용이에요.", quick);
  await expect(idle.getByRole("button", { name: "직접 할게요" })).toBeVisible();
  await expect(page.getByRole("textbox", { name: "주소" })).toBeDisabled();
  await screen.click();
  await expect(page.getByTestId("takeover-confirm")).toContainText("직접 하시겠어요?");
  await page.getByRole("button", { name: "계속 볼게요" }).click();
  expect(ofType(fake.inputs, "mouse")).toEqual([]);

  await fake.push([
    [
      "owner",
      {
        owner: "HUMAN",
        human: "HANDED",
        work: { label: "쿠팡 로그인", conversationId: CHAT, handoffId: CARD },
        more: 1,
      },
    ],
  ]);
  const human = page.getByTestId("human-band");
  await expect(human).toHaveText(/비서가 부탁한 일을 하는 중이에요: 쿠팡 로그인 외 1건/, quick);
  await human.getByRole("button", { name: "다 했어요" }).click();
  await expect.poll(() => finished).toEqual([`/api/handoffs/${CARD}/finish`]);
  await human.getByRole("button", { name: "다 했어요" }).click();
  await expect(
    page.getByRole("region", { name: "로그인 화면" }).getByRole("alert"),
  ).toContainText("이미 마친 일이에요.");

  await fake.push([["owner", { owner: "HUMAN", human: "TAKEN", work: null, more: 0 }]]);
  await expect(human).toContainText("직접 하는 중이에요.", quick);
  await expect(human.getByRole("button", { name: "돌려주기" })).toBeVisible();
  const box = await drawnBox(screen);
  await page.mouse.click(box.x + box.width / 2, box.y + box.height / 2);
  await expect.poll(() => ofType(fake.inputs, "mouse").length).toBeGreaterThan(0);
});

test("가져오기 응답보다 사람 차지 owner 사건이 먼저 와도 보기 전용이라 열지 못한 시작 주소를 응답 뒤에 연다", async ({
  page,
}) => {
  const fake = await fakeScreen(page);
  let release: () => void = () => {};
  const answered = new Promise<void>((resolve) => (release = resolve));
  await page.route("**/api/browser/takeover", async (route) => {
    await answered;
    await route.fulfill({ status: 204 });
  });
  await openScreen(page, fake, "/browser?url=https%3A%2F%2Fexample.com%2Flogin");
  await fake.push([["owner", { owner: "NONE", human: null, work: null, more: 0 }]]);
  await page.getByTestId("idle-band").getByRole("button", { name: "직접 할게요" }).click();

  await fake.push([["owner", { owner: "HUMAN", human: "TAKEN", work: null, more: 0 }]]);
  await expect(page.getByTestId("human-band")).toContainText("직접 하는 중이에요.");
  release();

  await expect
    .poll(() => ofType(fake.inputs, "navigate"))
    .toEqual([{ type: "navigate", url: "https://example.com/login" }]);
});

test("돌려주기 응답보다 이어 간 일의 owner 사건이 먼저 오면 그 사건의 띠를 그대로 둔다", async ({
  page,
}) => {
  const fake = await fakeScreen(page);
  let release: () => void = () => {};
  const answered = new Promise<void>((resolve) => (release = resolve));
  await page.route("**/api/browser/give-back", async (route) => {
    await answered;
    await route.fulfill({ status: 204 });
  });
  await openScreen(page, fake);
  await fake.push([["owner", { owner: "HUMAN", human: "TAKEN", work: null, more: 0 }]]);
  await page.getByTestId("human-band").getByRole("button", { name: "돌려주기" }).click();

  await fake.push([
    [
      "owner",
      {
        owner: "AGENT",
        human: null,
        work: { label: "깃허브 이슈 등록", conversationId: CHAT, handoffId: null },
        more: 0,
      },
    ],
  ]);
  await expect(page.getByTestId("agent-band")).toContainText("깃허브 이슈 등록");
  release();
  await expect(page.getByTestId("agent-band").getByRole("button", { name: "직접 할게요" })).toBeEnabled();
  await expect(page.getByTestId("agent-band")).toContainText("에이전트가 쓰는 중이에요: 깃허브 이슈 등록");
  await expect(page.getByTestId("idle-band")).toHaveCount(0);
});

test("아무도 쓰지 않아 시작 주소로 가지 못한 화면은 「직접 할게요」 뒤에 그 주소를 연다", async ({
  page,
}) => {
  const fake = await fakeScreen(page);
  await page.route("**/api/browser/takeover", (route) => route.fulfill({ status: 204 }));
  await openScreen(page, fake, "/browser?url=https%3A%2F%2Fexample.com%2Flogin");
  await fake.push([["owner", { owner: "NONE", human: null, work: null, more: 0 }]]);

  await page.getByTestId("idle-band").getByRole("button", { name: "직접 할게요" }).click();

  await expect(page.getByTestId("human-band")).toContainText("직접 하는 중이에요.");
  await expect
    .poll(() => ofType(fake.inputs, "navigate"))
    .toEqual([{ type: "navigate", url: "https://example.com/login" }]);
});


/** 터치 포인터 사건의 값이다. 첫 손가락(7)이 기본 포인터다. */
function touchAt(clientX: number, clientY: number, pointerId = 7) {
  return { pointerType: "touch", pointerId, isPrimary: pointerId === 7, button: 0, clientX, clientY };
}

/** 그림에 건 확대 변환(`translate(x, y) scale(s)`)과 영역 안쪽의 원점, 크기다. */
async function zoomOf(screen: Locator) {
  return screen.evaluate((img: HTMLImageElement) => {
    const match = /translate\((-?[\d.]+)px, (-?[\d.]+)px\) scale\(([\d.]+)\)/.exec(img.style.transform);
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
  return fake.inputs.filter((input) => ["mouse", "wheel", "resize", "text"].includes(input.type)).length;
}

test.describe("휴대폰에서 붙여넣기와 두 손가락 확대", () => {
  test.beforeEach(async ({ page }, testInfo) => {
    if (testInfo.project.name === "mobile") await page.setViewportSize({ width: 360, height: 780 });
  });

  test("클립보드의 글은 「휴대폰에서 붙여넣기」 한 번에 글자 입력 하나로 간다", async ({ page }) => {
    await page.addInitScript(() => {
      Object.defineProperty(navigator, "clipboard", {
        configurable: true,
        value: { readText: () => Promise.resolve("123456") },
      });
    });
    const fake = await fakeScreen(page);
    await openScreen(page, fake);

    await page.getByRole("button", { name: "휴대폰에서 붙여넣기" }).click();

    await expect.poll(() => ofType(fake.inputs, "text")).toEqual([{ type: "text", text: "123456" }]);
    await expect(page.getByRole("textbox", { name: "붙여넣을 글" })).toHaveCount(0);
  });

  test("클립보드를 읽지 못하면 붙여 넣을 칸이 뜨고 「넣기」 로 같은 길로 보내며, 글이 다른 요청에 실리지 않는다", async ({ page }) => {
    await page.addInitScript(() => {
      Object.defineProperty(navigator, "clipboard", {
        configurable: true,
        value: { readText: () => Promise.reject(new DOMException("denied", "NotAllowedError")) },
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

    await expect.poll(() => ofType(fake.inputs, "text")).toEqual([{ type: "text", text: "654321" }]);
    await expect(field).toHaveCount(0);
    expect(urls.filter((url) => url.includes("654321"))).toEqual([]);
  });

  test("에이전트가 쓰는 화면에서는 붙여넣기 단추가 꺼지고, 두 손가락 확대는 되며 원격에 아무것도 가지 않는다", async ({ page }) => {
    const fake = await fakeScreen(page);
    const screen = await openScreen(page, fake);
    await fake.push([["owner", AGENT_OWNER]]);
    await expect(page.getByRole("button", { name: "휴대폰에서 붙여넣기" })).toBeDisabled();
    await waitForScreenSize(screen, fake);
    const before = remoteInputs(fake);

    await pinchOpen(screen);

    await expect.poll(async () => (await zoomOf(screen)).scale).toBeGreaterThan(1);
    expect(remoteInputs(fake)).toBe(before);
  });

  test("두 손가락으로 벌리면 그림만 커지고, 커진 동안 끌기는 이동이며, 옮긴 뒤 누른 자리는 변환을 푼 원격 좌표로 간다", async ({ page }) => {
    const fake = await fakeScreen(page);
    const screen = await openScreen(page, fake);
    await waitForScreenSize(screen, fake);
    const before = remoteInputs(fake);

    await pinchOpen(screen);
    await expect.poll(async () => (await zoomOf(screen)).scale).toBeCloseTo(2, 1);
    expect(remoteInputs(fake)).toBe(before);

    const zoomed = await zoomOf(screen);
    const startX = zoomed.left + zoomed.width / 2;
    const startY = zoomed.top + zoomed.height / 2;
    await screen.dispatchEvent("pointerdown", touchAt(startX, startY));
    await screen.dispatchEvent("pointermove", touchAt(startX + 30, startY + 40));
    await screen.dispatchEvent("pointerup", touchAt(startX + 30, startY + 40));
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
