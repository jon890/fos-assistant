import { CONVERSATION_URL, expect, test } from "./fixtures.ts";
import { startNextCondition } from "./next-condition.ts";
import { waitForStartComposer } from "./helpers.ts";
import type {
  Locator,
  Page,
  TestInfo,
} from "../../node_modules/@playwright/test/index.js";

/**
 * 입력창 안 아래 줄과 새 대화 및 대화 화면의 머리 줄을 본다(docs/features/chat/app-shell/spec.md 의 REQ8-REQ10).
 *
 * <p>휴대폰 폭은 스펙이 정한 360px 로 줄여 본다. 프로젝트의 기본 폭은 그보다 넓다.
 */

/** 더하기 메뉴의 마지막 줄이다. 줄 끝에 지금 고른 값이 붙는다. */
const MODEL_ROW = [/^모델/];

async function narrowOnMobile(page: Page, testInfo: TestInfo) {
  if (testInfo.project.name === "mobile")
    await page.setViewportSize({ width: 360, height: 780 });
}

async function box(locator: Locator) {
  const found = await locator.boundingBox();
  expect(found).not.toBeNull();
  return found!;
}

test.describe("터치 기기", () => {
  test.use({ hasTouch: true });

  test("「＋」 메뉴에 「사진」 과 「카메라」 가 있고 「카메라」 는 사진을 찍는 입력을 열어 찍은 사진이 붙는다 @both", async ({
    page,
  }, testInfo) => {
    await narrowOnMobile(page, testInfo);
    await page.goto("/");
    await waitForStartComposer(page);
    expect(
      await page.evaluate(() => matchMedia("(pointer: coarse)").matches),
    ).toBe(true);

    await page
      .getByTestId("composer-shell")
      .getByRole("button", { name: "더하기" })
      .click();
    await expect(page.getByRole("menuitem")).toHaveText([
      "사진",
      "카메라",
      /^파일/,
      ...MODEL_ROW,
    ]);
    const camera = page.getByTestId("camera-input");
    await expect(camera).toHaveAttribute("capture", "environment");
    await expect(camera).toHaveAttribute("accept", "image/*");

    const [chooser] = await Promise.all([
      page.waitForEvent("filechooser"),
      page.getByRole("menuitem", { name: "카메라" }).click(),
    ]);
    expect(chooser.isMultiple()).toBe(false);
    expect(await chooser.element().getAttribute("data-testid")).toBe(
      "camera-input",
    );
    await chooser.setFiles([
      {
        name: "camera.png",
        mimeType: "image/png",
        buffer: Buffer.from(
          "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQDwAEhQGAhKmMIQAAAABJRU5ErkJggg==",
          "base64",
        ),
      },
    ]);
    await expect(
      page.getByTestId("attachment-previews").locator("> div"),
    ).toHaveCount(1);
    await expect(page.getByTestId("attachment-uploading")).toHaveCount(0);
    await expect(page.getByRole("menu")).toHaveCount(0);
  });
});

test("새 대화의 입력창 줄과 「＋」 메뉴, 비서 캐릭터가 자리에 맞고 기본 비서와 시작한다 @both", async ({
  page,
}, testInfo) => {
  await test.step("입력창 아래 줄에 더하기와 보내기만 테두리 안 한 줄에 겹치지 않게 있다", async () => {
    await narrowOnMobile(page, testInfo);
    await page.goto("/");
    await waitForStartComposer(page);

    const shell = page.getByTestId("composer-shell");
    const attach = shell.getByRole("button", { name: "더하기" });
    const sendButton = shell.getByRole("button", { name: "보내기" });
    await expect(attach).toBeVisible();
    await expect(sendButton).toBeVisible();

    // 중지는 답을 만드는 동안에만 나온다. 모델 단추는 더하기 메뉴로 옮겨 이 줄에 없다(ui-redesign 스펙의 REQ12).
    await expect(shell.getByRole("button")).toHaveCount(2);

    const shellBox = await box(shell);
    const boxes = [await box(attach), await box(sendButton)];
    for (const item of boxes) {
      expect(item.x).toBeGreaterThanOrEqual(shellBox.x);
      expect(item.x + item.width).toBeLessThanOrEqual(
        shellBox.x + shellBox.width,
      );
      expect(item.y + item.height).toBeLessThanOrEqual(
        shellBox.y + shellBox.height,
      );
    }
    // 한 줄이다. 두 단추의 세로 가운데가 같은 줄에 있고 왼쪽부터 차례로 겹치지 않는다.
    const middles = boxes.map((item) => item.y + item.height / 2);
    expect(Math.max(...middles) - Math.min(...middles)).toBeLessThan(4);
    expect(boxes[0]!.x + boxes[0]!.width).toBeLessThanOrEqual(boxes[1]!.x);
    // 글 칸은 위 줄이다.
    const textBox = await box(page.getByRole("textbox", { name: "메시지" }));
    expect(textBox.y + textBox.height).toBeLessThanOrEqual(boxes[1]!.y + 1);

    // 입력창 아래에 따로 떠 있는 줄이 없다. 폼의 마지막 요소가 입력창 테두리다.
    const lastChild = await page
      .locator("form")
      .filter({ has: shell })
      .evaluate((form) => form.lastElementChild?.getAttribute("data-testid"));
    expect(lastChild).toBe("composer-shell");
    expect(
      await page.evaluate(
        () => document.documentElement.scrollWidth <= window.innerWidth,
      ),
    ).toBe(true);
  });

  await test.step("비어 있는 기본 대화는 인사 위에 비서 캐릭터와 이름을 보이고 위 막대와 머리 줄 가운데는 비며 고르는 목록이 없다", async () => {
    await startNextCondition(page);
    await narrowOnMobile(page, testInfo);
    await page.goto("/");
    await waitForStartComposer(page);

    // 검사용 기본 비서는 이름을 지어 두어 새 대화 캐릭터 아래 그 이름이 보인다(assistant-presence spec REQ5, DECISION21).
    await expect(page.getByTestId("start-assistant-name")).toHaveText(
      "브라우저 비서",
    );
    await expect(page.getByTestId("assistant-face")).toHaveCount(0);
    await expect(page.getByTestId("header-assistant-face")).toHaveCount(0);
    await expect(page.getByTestId("top-bar-title")).toHaveCount(0);
    // 기본 대화의 머리 줄은 기본 비서의 이름표를 그리지 않는다(chat-service-connection spec REQ13).
    await expect(page.getByRole("main").locator(".agent-avatar")).toHaveCount(
      0,
    );
    await expect(page.getByRole("menuitemradio")).toHaveCount(0);
  });

  await test.step("새 대화에서 보내면 기본 비서의 대화가 시작되고 넓은 화면 머리 줄에 비서 이름표가 없다", async () => {
    await startNextCondition(page);
    await narrowOnMobile(page, testInfo);
    await page.goto("/");
    await waitForStartComposer(page);

    await page
      .getByRole("textbox", { name: "메시지" })
      .fill(`기본 비서 대화 ${testInfo.project.name}`);
    await page.getByRole("button", { name: "보내기" }).click();
    await expect(page).toHaveURL(CONVERSATION_URL);
    await expect(page.getByTestId("assistant-message").last()).toBeVisible({
      timeout: 30_000,
    });

    // 메시지가 있는 기본 대화는 머리 줄에 이름표도 목록을 여는 단추도 없다(app-shell 스펙의 REQ10, chat-service-connection 스펙의 REQ13).
    // 첫 메시지 뒤 새 대화 캐릭터는 사라지고 위 막대와 머리 줄 가운데에 얼굴과 이름이 나타난다(assistant-presence 스펙 DECISION21).
    await expect(page.getByTestId("start-assistant")).toHaveCount(0);
    if (testInfo.project.name === "mobile") {
      await expect(
        page.getByRole("banner").getByTestId("top-bar-title"),
      ).toHaveText("브라우저 비서");
    } else {
      await expect(page.getByTestId("header-assistant-name")).toHaveText(
        "브라우저 비서",
      );
      await expect(
        page.getByRole("main").getByTitle("브라우저 비서"),
      ).toBeHidden();
      await expect(page.getByRole("main").locator(".agent-avatar")).toHaveCount(
        0,
      );
      await expect(page.getByRole("menuitemradio")).toHaveCount(0);
    }
  });

  await test.step("「＋」 메뉴의 「사진」 을 누르면 사진을 고르는 창이 열리고 고른 사진이 붙는다", async () => {
    await startNextCondition(page);
    await narrowOnMobile(page, testInfo);
    await page.goto("/");
    await waitForStartComposer(page);

    await page
      .getByTestId("composer-shell")
      .getByRole("button", { name: "더하기" })
      .click();
    // 손가락으로 쓰지 않는 기기에는 「카메라」 가 없다(spec DECISION26). 「파일」 은 셸이 없는 에이전트면 막힌 까닭을 함께 보인다.
    await expect(page.getByRole("menuitem")).toHaveText([
      "사진",
      /^파일/,
      ...MODEL_ROW,
    ]);
    const [chooser] = await Promise.all([
      page.waitForEvent("filechooser"),
      page.getByRole("menuitem", { name: "사진" }).click(),
    ]);
    expect(chooser.isMultiple()).toBe(true);
    await chooser.setFiles([
      {
        name: "plus.png",
        mimeType: "image/png",
        buffer: Buffer.from(
          "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQDwAEhQGAhKmMIQAAAABJRU5ErkJggg==",
          "base64",
        ),
      },
    ]);
    await expect(
      page.getByTestId("attachment-previews").locator("> div"),
    ).toHaveCount(1);
    await expect(page.getByTestId("attachment-uploading")).toHaveCount(0);
    await expect(page.getByRole("menu")).toHaveCount(0);
    // 메뉴가 닫히며 초점이 「＋」 로 돌아와도 풀이는 열리지 않는다. 열리면 다음 Esc 를 풀이가 가져간다.
    await expect(
      page
        .getByTestId("composer-shell")
        .getByRole("button", { name: "더하기" }),
    ).toBeFocused();
    await expect(page.getByRole("tooltip")).toHaveCount(0);
  });

  await test.step("「＋」 메뉴를 연 채 글 칸을 누르면 메뉴가 닫히고 글 칸에 초점이 남는다", async () => {
    await startNextCondition(page);
    await narrowOnMobile(page, testInfo);
    await page.goto("/");
    await waitForStartComposer(page);

    await page
      .getByTestId("composer-shell")
      .getByRole("button", { name: "더하기" })
      .click();
    await expect(page.getByRole("menuitem", { name: "사진" })).toBeVisible();
    const input = page.getByRole("textbox", { name: "메시지" });
    await input.click();
    await expect(page.getByRole("menu")).toHaveCount(0);
    await expect(input).toBeFocused();
    await input.pressSequentially("바로 쓴다");
    await expect(input).toHaveValue("바로 쓴다");
  });

  await test.step("에이전트 목록을 읽지 못하면 새 대화 화면에 비서 캐릭터 없이 다시 읽기 안내만 있다", async () => {
    await startNextCondition(page);
    await narrowOnMobile(page, testInfo);
    await page.route("**/api/agents", async (route) => {
      await route.fulfill({ status: 500, body: "{}" });
    });
    await page.goto("/");

    await expect(page.getByRole("button", { name: "다시 읽기" })).toBeVisible();
    // 쓸 수 없는 비서의 캐릭터를 크게 두지 않는다(assistant-presence spec DECISION19). 새 대화 화면이라 위 막대 가운데도 빈다(DECISION21).
    await expect(page.getByTestId("start-assistant")).toHaveCount(0);
    await expect(page.getByTestId("assistant-face")).toHaveCount(0);
  });
});
