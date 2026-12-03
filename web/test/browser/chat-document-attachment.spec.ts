import { expect, test } from "./fixtures.ts";
import type { Page } from "../../node_modules/@playwright/test/index.js";

/** 머리가 맞는 작은 PDF 다. 서버는 확장자로 형식을 정하고 `%PDF-` 머리를 확인한다. */
const PDF = Buffer.from("%PDF-1.7\n1 0 obj\n<<>>\nendobj\n", "ascii");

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

test("셸이나 파일 도구가 없는 에이전트는 파일 고르기를 막고 까닭을 보인다", async ({
  page,
}) => {
  await agentTools(page, false);
  await page.goto("/new");

  await page
    .getByTestId("composer-shell")
    .getByRole("button", { name: "사진 첨부" })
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

test("문서를 고르면 파일 이름 칩으로 붙고, 보낸 메시지에는 펼치지 않고 내려받기 칩으로 보인다", async ({
  page,
}) => {
  await agentTools(page, true);
  await page.goto("/new");

  await page
    .getByTestId("composer-shell")
    .getByRole("button", { name: "사진 첨부" })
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

test("메뉴의 「파일」 로 CSV 를 고르면 서버가 받아 형식 칩으로 붙는다", async ({
  page,
}) => {
  await agentTools(page, true);
  await page.goto("/new");

  await page
    .getByTestId("composer-shell")
    .getByRole("button", { name: "사진 첨부" })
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
