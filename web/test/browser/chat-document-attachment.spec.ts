import { expect, test } from "./fixtures.ts";
import { openStart } from "./helpers.ts";
import type { Page } from "../../node_modules/@playwright/test/index.js";

/** 머리가 맞는 작은 PDF 다. 서버는 확장자로 형식을 정하고 `%PDF-` 머리를 확인한다. */
const PDF = Buffer.from("%PDF-1.7\n1 0 obj\n<<>>\nendobj\n", "ascii");

async function paste(page: Page, text: string) {
  const input = page.getByRole("textbox", { name: "메시지" });
  await input.focus();
  // 브라우저 기본 붙여넣기까지 거쳐 입력값이 남는지 확인한다.
  await page.evaluate((value) => navigator.clipboard.writeText(value), text);
  await page.keyboard.press("ControlOrMeta+V");
}

/** 대화 에이전트의 도구 응답을 정한다. 문서를 읽을 수 있는지는 `shellOrFileEnabled` 로 정한다. */
async function agentTools(page: Page, shellOrFileEnabled: boolean) {
  await page.route("**/api/agents/*/tools", async (route) => {
    if (route.request().method() !== "GET") {
      await route.continue();
      return;
    }
    await route.fulfill({
      json: {
        toolsets: [],
        unclassifiedEnabled: [],
        shellOrFileEnabled,
        skillsEnabled: false,
      },
    });
  });
}

test("문서는 칩으로 붙고 파일을 읽을 도구가 없으면 까닭을 보이며 좁은 화면을 덮지 않는다 @both", async ({
  page,
}, testInfo) => {
  await test.step("셸이나 파일 도구가 없는 에이전트는 파일 고르기를 막고 까닭을 보인다", async () => {
    if (testInfo.project.name !== "desktop") return;
    await agentTools(page, false);
    await openStart(page);

    await page
      .getByTestId("composer-shell")
      .getByRole("button", { name: "더하기" })
      .click();

    const item = page.getByTestId("attach-document");
    await expect(item).toHaveAttribute("data-disabled", "");
    await expect(item).toContainText("파일");
    await expect(page.getByTestId("document-blocked-notice")).toContainText(
      "파일을 읽을 수 없어요",
    );
    await expect(page.getByTestId("document-input")).toBeDisabled();
    await page.keyboard.press("Escape");

    // 사진 고르기 창에서 모든 파일로 문서를 골라도 올리기 전에 막는다
    await page
      .getByTestId("attachment-input")
      .setInputFiles([
        { name: "이력서.pdf", mimeType: "application/pdf", buffer: PDF },
      ]);
    await expect(page.getByTestId("attachment-previews")).toHaveCount(0);
    await expect(page.getByTestId("attachment-notice")).toContainText(
      "파일 1개는 올리지 못했어요",
    );
  });

  await test.step("문서를 고르면 파일 이름 칩으로 붙고, 보낸 메시지에는 펼치지 않고 내려받기 칩으로 보인다", async () => {
    if (testInfo.project.name !== "desktop") return;
    await page.unrouteAll({ behavior: "ignoreErrors" });
    await agentTools(page, true);
    await openStart(page);

    await page
      .getByTestId("composer-shell")
      .getByRole("button", { name: "더하기" })
      .click();
    await expect(page.getByTestId("attach-document")).not.toHaveAttribute(
      "data-disabled",
    );
    await page.keyboard.press("Escape");

    await page
      .getByTestId("document-input")
      .setInputFiles([
        { name: "이력서.pdf", mimeType: "application/pdf", buffer: PDF },
      ]);
    const chip = page.getByTestId("attachment-document");
    await expect(chip).toContainText("이력서.pdf");
    await expect(chip).toContainText("PDF");
    await expect(page.getByTestId("attachment-uploading")).toHaveCount(0);

    await page.getByRole("textbox", { name: "메시지" }).fill("문서 첨부 검사");
    await page.getByRole("button", { name: "보내기" }).click();

    const sent = page.getByTestId("message-document").first();
    await expect(sent).toContainText("이력서.pdf");
    await expect(sent).toHaveAttribute(
      "href",
      /\/api\/chat\/conversations\/[^/]+\/attachments\/\d+$/,
    );
    await expect(page.getByTestId("message-attachment")).toHaveCount(0);

    // 화면 서버가 Control Plane 의 내려받기 머리를 그대로 넘긴다
    const download = await page.request.get(
      (await sent.getAttribute("href")) ?? "",
    );
    expect(download.status()).toBe(200);
    expect(download.headers()["content-disposition"]).toMatch(/^attachment;/);
    expect(download.headers()["x-content-type-options"]).toBe("nosniff");
  });

  await test.step("메뉴의 「파일」 로 CSV 를 고르면 서버가 받아 형식 칩으로 붙는다", async () => {
    if (testInfo.project.name !== "desktop") return;
    await page.unrouteAll({ behavior: "ignoreErrors" });
    await agentTools(page, true);
    await openStart(page);

    await page
      .getByTestId("composer-shell")
      .getByRole("button", { name: "더하기" })
      .click();
    await expect(page.getByTestId("attach-document")).toContainText("파일");
    await page.keyboard.press("Escape");

    await page.getByTestId("document-input").setInputFiles([
      {
        name: "거래내역.csv",
        mimeType: "text/csv",
        buffer: Buffer.from("날짜,금액\n2026-12-01,1200\n", "utf8"),
      },
    ]);
    const chip = page.getByTestId("attachment-document");
    await expect(chip).toContainText("거래내역.csv");
    await expect(page.getByTestId("attachment-uploading")).toHaveCount(0);
    // 서버가 거절하면 칩 대신 실패 문구가 남는다. 올리기가 끝난 뒤에도 칩이 남아야 받은 것이다
    await expect(chip).toContainText("CSV");
    await expect(page.getByTestId("attachment-notice")).toHaveCount(0);
  });

  await test.step("파일을 막은 까닭이 보이는 메뉴도 360px 에서 글 칸을 다 덮지 않아, 글 칸을 누르면 닫히고 초점이 글 칸에 남는다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    if (testInfo.project.name === "mobile")
      await page.setViewportSize({ width: 360, height: 780 });
    await agentTools(page, false);
    await openStart(page);
    await page
      .getByTestId("composer-shell")
      .getByRole("button", { name: "더하기" })
      .click();
    await expect(page.getByTestId("document-blocked-notice")).toBeInViewport({
      ratio: 1,
    });
    const input = page.getByRole("textbox", { name: "메시지" });
    // 메뉴는 글 칸의 왼쪽을 덮는다. 덮이지 않은 오른쪽을 누른다.
    const { width, height } = (await input.boundingBox())!;
    await input.click({ position: { x: width - 16, y: height / 2 } });
    await expect(page.getByRole("menu")).toHaveCount(0);
    await expect(input).toBeFocused();
    await input.pressSequentially("바로 쓴다");
    await expect(input).toHaveValue("바로 쓴다");
  });
});

test("붙여넣은 긴 글은 TXT 첨부가 되고 읽지 못하면 글을 그대로 둔다", async ({
  page,
  context,
}) => {
  await test.step("4,000자까지는 입력에 남기고 넘으면 글을 확인하고 지울 수 있는 TXT로 붙인다", async () => {
    await context.grantPermissions(["clipboard-read", "clipboard-write"]);
    await agentTools(page, true);
    await openStart(page);
    const input = page.getByRole("textbox", { name: "메시지" });
    const short = "가".repeat(4_000);
    await paste(page, short);
    await expect(input).toHaveValue(short);
    await expect(page.getByTestId("attachment-document")).toHaveCount(0);

    await input.fill("기존 질문");
    const long = "나".repeat(4_001) + "\n끝";
    await paste(page, long);
    const chip = page.getByRole("button", { name: /붙여넣은 글\.txt/ });
    await expect(input).toHaveValue("기존 질문");
    await chip.click();
    const preview = page.getByRole("dialog", { name: "붙여넣은 글.txt" });
    await expect(preview).toContainText(long);
    await preview.getByRole("button", { name: "닫기" }).click();
    await page.getByRole("button", { name: "파일 지우기" }).click();
    await expect(chip).toHaveCount(0);
  });

  await test.step("붙여넣은 글 첨부만 보내도 대화에 파일과 비서의 답이 남는다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    await context.grantPermissions(["clipboard-read", "clipboard-write"]);
    await agentTools(page, true);
    await openStart(page);
    const long = "기억할 글\n".repeat(2_000);
    await paste(page, long);
    await expect(page.getByTestId("attachment-document")).toContainText(
      "붙여넣은 글.txt",
    );
    await expect(page.getByRole("textbox", { name: "메시지" })).toHaveValue("");
    await page.getByRole("button", { name: "보내기" }).click();
    const sent = page.getByTestId("message-document");
    await expect(sent).toContainText("붙여넣은 글.txt");
    await expect(page.getByTestId("assistant-message")).toBeVisible();
    const download = await page.request.get((await sent.getAttribute("href"))!);
    expect(await download.text()).toBe(long);
  });

  await test.step("문서를 읽지 못하면 붙여넣은 글을 그대로 두고 8,000자까지 보내도록 안내한다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    await context.grantPermissions(["clipboard-read", "clipboard-write"]);
    await agentTools(page, false);
    await openStart(page);
    await page.getByRole("button", { name: "더하기" }).click();
    await expect(page.getByTestId("attach-document")).toHaveAttribute(
      "data-disabled",
      "",
    );
    await page.keyboard.press("Escape");
    const input = page.getByRole("textbox", { name: "메시지" });
    await paste(page, "가".repeat(4_001));
    await expect(input).toHaveValue("가".repeat(4_001));
    await expect(page.getByText("3,999자 더 쓸 수 있어요")).toBeVisible();
    await expect(page.getByTestId("attachment-document")).toHaveCount(0);
    await input.fill("가".repeat(8_001));
    await expect(
      page.getByText("메시지는 8,000자까지 보낼 수 있어요."),
    ).toBeVisible();
    await expect(page.getByRole("button", { name: "보내기" })).toBeDisabled();
  });
});
