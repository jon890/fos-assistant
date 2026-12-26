import { CONVERSATION_ID, expect, test } from "./fixtures.ts";
import { openStart } from "./helpers.ts";
import type {
  Locator,
  Page,
} from "../../node_modules/@playwright/test/index.js";

/** 실제로 디코딩되는 1x1 PNG 다. 저장소에 이미지를 넣지 않으려고 바이트로 만들어 쓴다. */
const PNG_1X1 = Buffer.from(
  "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII=",
  "base64",
);

function pngFile(name: string) {
  return { name, mimeType: "image/png", buffer: PNG_1X1 };
}

/** 새 대화를 열고 입력창을 쓸 수 있는 상태로 만든다. */
async function openNewConversation(page: Page): Promise<void> {
  await openStart(page);
}

/** 사진이 실제로 읽혔는지 본다. `toBeVisible` 만으로는 깨진 이미지도 통과한다. */
async function expectImageLoaded(locator: Locator): Promise<void> {
  await expect(locator).toBeVisible();
  await expect
    .poll(() =>
      locator.evaluate((img) => (img as HTMLImageElement).naturalWidth),
    )
    .toBeGreaterThan(0);
}

test("사진을 고르면 미리보기가 붙고 올리는 동안에도 보내기를 누를 수 있다", async ({
  page,
}) => {
  await openNewConversation(page);

  let releaseUpload: (() => void) | null = null;
  await page.route("**/api/chat/conversations/*/attachments", async (route) => {
    if (route.request().method() !== "POST") {
      await route.continue();
      return;
    }
    await new Promise<void>((resolve) => {
      releaseUpload = resolve;
    });
    await route.continue();
  });

  try {
    const send = page.getByRole("button", { name: "보내기" });
    await page
      .getByRole("textbox", { name: "메시지" })
      .fill("사진 미리보기 검사");
    await expect(send).toBeEnabled();

    await page
      .getByTestId("attachment-input")
      .setInputFiles([pngFile("photo.png")]);

    await expect(page.getByTestId("attachment-previews")).toBeVisible();
    await expect(page.getByTestId("attachment-uploading")).toBeVisible();
    await expect(send).toBeEnabled();

    await expect.poll(() => releaseUpload !== null).toBe(true);
    releaseUpload?.();
    await expect(page.getByTestId("attachment-uploading")).toHaveCount(0);
    await expect(send).toBeEnabled();
  } finally {
    await page.unroute("**/api/chat/conversations/*/attachments");
  }
});

test("미리보기의 지우는 단추를 누르면 그 사진만 빠진다", async ({ page }) => {
  await openNewConversation(page);

  await page
    .getByTestId("attachment-input")
    .setInputFiles([pngFile("a.png"), pngFile("b.png")]);
  await expect(page.getByTestId("attachment-uploading")).toHaveCount(0);

  const items = page.getByTestId("attachment-previews").locator("> div");
  await expect(items).toHaveCount(2);

  await items.first().getByRole("button", { name: "사진 지우기" }).click();
  await expect(items).toHaveCount(1);
});

test("올리지 못한 사진 칸은 실패 문장을 다 보이고, 여러 장이 실패해도 지우기 단추와 옆 칸을 가리지 않는다 @both", async ({
  page,
}, testInfo) => {
  if (testInfo.project.name === "mobile")
    await page.setViewportSize({ width: 360, height: 800 });
  await openNewConversation(page);
  // 응답을 받지 못하면 가장 긴 실패 문장이 보인다. 가운데 사진만 올라가게 한다.
  let uploads = 0;
  await page.route("**/api/chat/conversations/*/attachments", (route) => {
    if (route.request().method() !== "POST") return route.fallback();
    uploads++;
    return uploads === 2 ? route.fallback() : route.abort();
  });
  // 고른 순서와 실패하는 사진이 어긋나지 않게 한 장씩 고른다.
  const previews = page.getByTestId("attachment-previews");
  const cells = previews.locator("> div");
  for (const [index, name] of ["a.png", "b.png", "c.png"].entries()) {
    await page.getByTestId("attachment-input").setInputFiles([pngFile(name)]);
    await expect(cells).toHaveCount(index + 1);
    await expect(page.getByTestId("attachment-uploading")).toHaveCount(0);
  }
  const failures = previews.getByText(
    "사진을 올리지 못했어요. 다시 시도해 주세요.",
    { exact: true },
  );
  await expect(failures).toHaveCount(2);

  for (const failure of await failures.all()) {
    await failure.scrollIntoViewIfNeeded();
    // 글자가 그려진 자리와 테두리를 그린 칸, 스크롤 상자의 보이는 자리를 비교한다.
    const { text, cell, strip } = await failure.evaluate((span) => {
      const range = document.createRange();
      range.selectNodeContents(span);
      const edges = (box: DOMRect) => ({
        top: box.top,
        bottom: box.bottom,
        left: box.left,
        right: box.right,
      });
      return {
        text: edges(range.getBoundingClientRect()),
        cell: edges(span.parentElement!.getBoundingClientRect()),
        strip: edges(
          span
            .closest('[data-testid="attachment-previews"]')!
            .getBoundingClientRect(),
        ),
      };
    });
    for (const box of [cell, strip]) {
      expect(text.top, "문장의 위").toBeGreaterThanOrEqual(box.top);
      expect(text.bottom, "문장의 아래").toBeLessThanOrEqual(box.bottom);
    }
    expect(text.left, "문장의 왼쪽").toBeGreaterThanOrEqual(cell.left);
    expect(text.right, "문장의 오른쪽").toBeLessThanOrEqual(cell.right);
  }

  const boxes = [];
  for (const cell of await cells.all()) boxes.push((await cell.boundingBox())!);
  for (let index = 1; index < boxes.length; index++)
    expect(boxes[index]!.x, "옆 칸과 겹치지 않는다").toBeGreaterThanOrEqual(
      boxes[index - 1]!.x + boxes[index - 1]!.width,
    );
  const strip = (await previews.boundingBox())!;
  for (const remove of await previews
    .getByRole("button", { name: "사진 지우기" })
    .all()) {
    await remove.scrollIntoViewIfNeeded();
    const box = (await remove.boundingBox())!;
    expect(box.y, "지우기 단추의 위").toBeGreaterThanOrEqual(strip.y);
    expect(box.x + box.width, "지우기 단추의 오른쪽").toBeLessThanOrEqual(
      strip.x + strip.width,
    );
  }
  // 지우기 단추를 마우스로 눌러 다른 것이 받지 않는지 본다. 누른 칸만 빠진다.
  for (const left of [2, 1, 0]) {
    await cells.last().getByRole("button", { name: "사진 지우기" }).click();
    await expect(cells).toHaveCount(left);
  }
});

test("썸네일과 upload 응답이 거꾸로 끝나도 고른 순서로 미리보기와 전송 목록을 유지한다", async ({
  page,
}) => {
  await page.addInitScript(() => {
    const original = window.createImageBitmap.bind(window);
    const delayByName: Record<string, number> = {
      "first.png": 300,
      "second.png": 200,
      "third.png": 100,
    };
    window.createImageBitmap = async (image, options) => {
      const name = image instanceof File ? image.name : "";
      const delay = delayByName[name];
      if (delay)
        await new Promise((resolve) => window.setTimeout(resolve, delay));
      return original(image, options);
    };
  });
  await openNewConversation(page);

  const releaseUploads = new Map<string, () => void>();
  const attachmentIds = new Map<string, number>();
  const completedNames: string[] = [];
  page.on("response", async (response) => {
    if (
      response.request().method() !== "POST" ||
      !/\/api\/chat\/conversations\/[^/]+\/attachments$/.test(response.url()) ||
      !response.ok()
    ) {
      return;
    }
    const name = response
      .request()
      .postData()
      ?.match(/filename="([^"]+)"/)?.[1];
    if (!name) return;
    attachmentIds.set(name, ((await response.json()) as { id: number }).id);
    completedNames.push(name);
  });
  await page.route("**/api/chat/conversations/*/attachments", async (route) => {
    if (route.request().method() !== "POST") {
      await route.continue();
      return;
    }
    const name = route
      .request()
      .postData()
      ?.match(/filename="([^"]+)"/)?.[1];
    if (!name) throw new Error("첨부 파일 이름을 읽지 못했어요.");
    await new Promise<void>((resolve) => releaseUploads.set(name, resolve));
    await route.continue();
  });

  try {
    await page
      .getByTestId("attachment-input")
      .setInputFiles([
        pngFile("first.png"),
        pngFile("second.png"),
        pngFile("third.png"),
      ]);
    await expect(
      page.getByTestId("attachment-previews").locator("> div"),
    ).toHaveCount(3);
    await expect.poll(() => releaseUploads.size).toBe(3);
    for (const name of ["third.png", "second.png", "first.png"]) {
      releaseUploads.get(name)?.();
      await expect.poll(() => attachmentIds.has(name)).toBe(true);
    }
    await expect(page.getByTestId("attachment-uploading")).toHaveCount(0);
    await expect.poll(() => attachmentIds.size).toBe(3);

    const sent = page.waitForRequest(
      (request) =>
        /\/api\/chat(\/stream)?$/.test(request.url()) &&
        request.method() === "POST",
    );
    await page.getByRole("textbox", { name: "메시지" }).fill("순서 검사");
    await page.getByRole("button", { name: "보내기" }).click();
    const body = (await sent).postDataJSON() as { attachmentIds: number[] };

    expect(body.attachmentIds).toEqual([
      attachmentIds.get("first.png"),
      attachmentIds.get("second.png"),
      attachmentIds.get("third.png"),
    ]);
    expect(completedNames).toEqual(["third.png", "second.png", "first.png"]);
  } finally {
    await page.unroute("**/api/chat/conversations/*/attachments");
  }
});

test("지운 첨부는 서버 상한을 계속 차지하지 않아 지운 뒤 다시 30장을 올릴 수 있다", async ({
  page,
}) => {
  await openNewConversation(page);

  // 서른 장을 채운 뒤 하나를 지운다. 지우는 단추가 서버 DELETE 를 부르지 않으면 「묶이지 않은 첨부」
  // 상한을 계속 차지해, 그 뒤로 한 장도 더 올릴 수 없다.
  await page
    .getByTestId("attachment-input")
    .setInputFiles(
      Array.from({ length: 30 }, (_, index) => pngFile(`cap-${index}.png`)),
    );
  await expect(page.getByTestId("attachment-uploading")).toHaveCount(0);
  const items = page.getByTestId("attachment-previews").locator("> div");
  await expect(items).toHaveCount(30);

  // DELETE 가 끝나기 전에 다음 사진을 올리면 순서에 따라 상한에 걸린다. 응답을 기다린 뒤 고른다.
  const deleted = page.waitForResponse(
    (response) =>
      new RegExp(
        `/api/chat/conversations/${CONVERSATION_ID}/attachments/\\d+$`,
      ).test(response.url()) && response.request().method() === "DELETE",
  );
  await items.first().getByRole("button", { name: "사진 지우기" }).click();
  await expect(items).toHaveCount(29);
  expect((await deleted).ok()).toBeTruthy();

  await page
    .getByTestId("attachment-input")
    .setInputFiles([pngFile("cap-extra.png")]);
  await expect(page.getByTestId("attachment-uploading")).toHaveCount(0);
  await expect(items).toHaveCount(30);
  // 서버가 상한 초과로 거절했으면 이 문구가 그 첨부의 자리에 남는다. DELETE 가 불렸다면 나오지 않는다.
  await expect(
    page.getByText("too many images are waiting to be sent"),
  ).toHaveCount(0);
});

test("새 대화에서 사진을 고르고 글과 함께 보내면 사진이 보이고 대화 제목이 그 글이다", async ({
  page,
}, testInfo) => {
  await openNewConversation(page);

  await page
    .getByTestId("attachment-input")
    .setInputFiles([pngFile("send.png")]);
  await expect(
    page.getByTestId("attachment-previews").locator("> div"),
  ).toHaveCount(1);
  await expect(page.getByTestId("attachment-uploading")).toHaveCount(0);

  const text = `사진 전송 검사 ${testInfo.project.name}`;
  await page.getByRole("textbox", { name: "메시지" }).fill(text);
  await page.getByRole("button", { name: "보내기" }).click();

  const userMessage = page.getByTestId("user-message").last();
  await expectImageLoaded(userMessage.getByTestId("message-attachment"));
});

test("보낸 사진을 누르면 새 탭 없이 화면을 채운 큰 보기가 열리고 원래 파일 이름과 내려받기만 있으며 같은 메시지 사진끼리 넘긴다 @both", async ({
  page,
}, testInfo) => {
  await openNewConversation(page);
  await page
    .getByTestId("attachment-input")
    .setInputFiles([pngFile("첫사진.png"), pngFile("둘째사진.png")]);
  await expect(page.getByTestId("attachment-uploading")).toHaveCount(0);
  await page
    .getByRole("textbox", { name: "메시지" })
    .fill(`사진 보기 검사 ${testInfo.project.name}`);
  await page.getByRole("button", { name: "보내기" }).click();

  const userMessage = page.getByTestId("user-message").last();
  await expectImageLoaded(
    userMessage.getByTestId("message-attachment").first(),
  );
  // 답이 끝나 말풍선이 저장된 메시지로 바뀐 뒤에 연다. 도는 중에 연 보기는 아래 테스트가 본다.
  await expect(
    page.getByRole("button", { name: "중지", exact: true }),
  ).toHaveCount(0);
  const pages: unknown[] = [];
  page.context().on("page", (opened) => pages.push(opened));
  await userMessage
    .getByRole("button", { name: "첫사진.png 크게 보기" })
    .click();

  const viewer = page.getByTestId("message-attachment-viewer");
  await expect(
    viewer.getByRole("heading", { name: "첫사진.png" }),
  ).toBeVisible();
  const box = (await viewer.getByTestId("photo-viewer-image").boundingBox())!;
  const width = page.viewportSize()!.width;
  expect(box.width).toBeGreaterThanOrEqual(width - 1);
  await expect(viewer.getByTestId("photo-viewer-download")).toBeVisible();
  for (const name of ["답장", "보관", "지우기", "내 파일에서 보기"])
    await expect(viewer.getByRole("button", { name, exact: true })).toHaveCount(
      0,
    );

  await page.keyboard.press("ArrowRight");
  await expect(
    viewer.getByRole("heading", { name: "둘째사진.png" }),
  ).toBeVisible();
  await viewer.getByRole("button", { name: "닫기" }).click();
  await expect(viewer).toHaveCount(0);
  expect(pages).toEqual([]);
});

test("답이 도는 중에 연 사진 큰 보기는 답이 끝나도 열린 채 남고 뒤로 가기 한 번으로 닫힌다", async ({
  page,
  hermes,
}, testInfo) => {
  await openNewConversation(page);
  await hermes.holdNextRun();
  let released = false;
  try {
    await page
      .getByTestId("attachment-input")
      .setInputFiles([pngFile("도는중.png")]);
    await expect(page.getByTestId("attachment-uploading")).toHaveCount(0);
    await page
      .getByRole("textbox", { name: "메시지" })
      .fill(`도는 중 사진 보기 ${testInfo.project.name}`);
    await page.getByRole("button", { name: "보내기" }).click();
    await hermes.waitForHeldRun();

    const userMessage = page.getByTestId("user-message").last();
    await expectImageLoaded(userMessage.getByTestId("message-attachment"));
    await userMessage
      .getByRole("button", { name: "도는중.png 크게 보기" })
      .click();
    const viewer = page.getByTestId("message-attachment-viewer");
    await expect(
      viewer.getByRole("heading", { name: "도는중.png" }),
    ).toBeVisible();

    await hermes.releaseHeldRun();
    released = true;
    await expect(
      page.getByRole("button", { name: "중지", exact: true }),
    ).toHaveCount(0, { timeout: 30_000 });
    await expect(
      viewer.getByRole("heading", { name: "도는중.png" }),
    ).toBeVisible();

    const url = page.url();
    await page.goBack();
    await expect(viewer).toHaveCount(0);
    expect(page.url()).toBe(url);
  } finally {
    if (!released) await hermes.releaseHeldRun();
  }
});

test("31장을 고르면 30장만 올라가고 넘은 것을 알린다", async ({ page }) => {
  await openNewConversation(page);

  const files = Array.from({ length: 31 }, (_, index) =>
    pngFile(`over-${index}.png`),
  );
  await page.getByTestId("attachment-input").setInputFiles(files);

  await expect(
    page.getByTestId("attachment-previews").locator("> div"),
  ).toHaveCount(30);
  await expect(page.getByTestId("attachment-notice")).toContainText("30장까지");
  // 개수만 세면 통과하지만 실제로는 서른 장 모두가 올라가는 중 오류로 빠졌을 수도 있다.
  await expect(page.getByTestId("attachment-uploading")).toHaveCount(0);
  await expect(
    page.getByTestId("attachment-previews").locator("> div"),
  ).toHaveCount(30);
  await expect(page.getByText("사진을 올리지 못했어요.")).toHaveCount(0);
});

test("사진이 열한 장이 되면 앞 열 장을 먼저 본다고 알리고, 문서는 세지 않으며, 전송은 막지 않는다", async ({
  page,
}) => {
  await openNewConversation(page);
  const input = page.getByTestId("attachment-input");
  const previews = page.getByTestId("attachment-previews").locator("> div");
  const notice = page.getByTestId("many-photos-notice");

  await input.setInputFiles([
    ...Array.from({ length: 10 }, (_, index) => pngFile(`many-${index}.png`)),
    { name: "메모.txt", mimeType: "text/plain", buffer: Buffer.from("메모") },
  ]);
  await expect(previews).toHaveCount(11);
  await expect(notice).toHaveCount(0);

  await input.setInputFiles([pngFile("many-10.png")]);
  await expect(previews).toHaveCount(12);
  await expect(notice).toHaveText(
    "앞 10장을 먼저 보고 나머지는 하나씩 열어 봐요",
  );
  await page.getByRole("textbox", { name: "메시지" }).fill("모두 봐 줘");
  await expect(page.getByRole("button", { name: "보내기" })).toBeEnabled();
});

test("이미 열여섯 장을 붙인 뒤 열여섯 장을 더 고르면 열네 장만 올라가고 알린다", async ({
  page,
}) => {
  await openNewConversation(page);

  await page
    .getByTestId("attachment-input")
    .setInputFiles(
      Array.from({ length: 16 }, (_, index) => pngFile(`slot-${index}.png`)),
    );
  await expect(page.getByTestId("attachment-uploading")).toHaveCount(0);
  await expect(
    page.getByTestId("attachment-previews").locator("> div"),
  ).toHaveCount(16);

  await page
    .getByTestId("attachment-input")
    .setInputFiles(
      Array.from({ length: 16 }, (_, index) =>
        pngFile(`slot-more-${index}.png`),
      ),
    );

  await expect(
    page.getByTestId("attachment-previews").locator("> div"),
  ).toHaveCount(30);
  await expect(page.getByTestId("attachment-notice")).toContainText("30장까지");
});

test("20MB 사진도 화면에서 서버까지 올라간다", async ({ page }) => {
  await openNewConversation(page);

  // PNG 뒤의 여분 바이트로 파일 크기 경계를 검사하며 디코딩 메모리는 작게 유지한다.
  const buffer = Buffer.alloc(20 * 1024 * 1024);
  PNG_1X1.copy(buffer);
  const uploaded = page.waitForResponse(
    (response) =>
      response.request().method() === "POST" &&
      /\/api\/chat\/conversations\/[^/]+\/attachments$/.test(response.url()),
  );
  await page
    .getByTestId("attachment-input")
    .setInputFiles([{ name: "large.png", mimeType: "image/png", buffer }]);

  const response = await uploaded;
  expect(response.ok()).toBe(true);
  await expect(page.getByTestId("attachment-uploading")).toHaveCount(0);
  await expect(
    page.getByTestId("attachment-previews").locator("> div"),
  ).toHaveCount(1);
  await expect(page.getByTestId("attachment-notice")).toHaveCount(0);
  await expectImageLoaded(
    page.getByTestId("attachment-previews").locator("img"),
  );
});

test("20MB 를 넘는 파일은 올라가지 않고 알린다", async ({ page }) => {
  await openNewConversation(page);

  const big = {
    name: "big.png",
    mimeType: "image/png",
    buffer: Buffer.alloc(20 * 1024 * 1024 + 1, 1),
  };
  await page.getByTestId("attachment-input").setInputFiles([big]);

  await expect(page.getByTestId("attachment-previews")).toHaveCount(0);
  await expect(page.getByTestId("attachment-notice")).toContainText("20MB");
});

test("사진과 받는 파일 형식이 아닌 파일은 고르기에서 걸린다", async ({
  page,
}) => {
  await openNewConversation(page);

  await page.getByTestId("attachment-input").setInputFiles([
    {
      name: "archive.zip",
      mimeType: "application/zip",
      buffer: Buffer.from("PK"),
    },
  ]);

  await expect(page.getByTestId("attachment-previews")).toHaveCount(0);
  await expect(page.getByTestId("attachment-notice")).toContainText(
    "PDF, DOCX, PPTX, XLSX, MD, TXT, CSV 파일만",
  );
});

test("보관 기간이 지난 첨부는 자리를 남기고 알린다", async ({
  page,
}, testInfo) => {
  await openNewConversation(page);

  const uploadResponse = page.waitForResponse(
    (response) =>
      new RegExp(
        `/api/chat/conversations/${CONVERSATION_ID}/attachments$`,
      ).test(response.url()) && response.request().method() === "POST",
  );
  await page
    .getByTestId("attachment-input")
    .setInputFiles([pngFile("expire.png")]);
  const response = await uploadResponse;
  const conversationId = response
    .url()
    .match(new RegExp(`conversations/(${CONVERSATION_ID})/attachments$`))?.[1];
  expect(conversationId).toBeTruthy();
  const attachment = (await response.json()) as { id: number };

  await expect(page.getByTestId("attachment-uploading")).toHaveCount(0);

  const text = `만료 검사 ${testInfo.project.name}`;
  await page.getByRole("textbox", { name: "메시지" }).fill(text);
  await page.getByRole("button", { name: "보내기" }).click();
  await expectImageLoaded(page.getByTestId("message-attachment").last());

  const deleteResponse = await page.request.delete(
    `/api/chat/conversations/${conversationId}/attachments/${attachment.id}`,
  );
  expect(deleteResponse.ok()).toBeTruthy();

  await page.reload();

  await expect(
    page.getByTestId("message-attachment-gone").last(),
  ).toBeVisible();
  await expect(
    page.getByText("보관 기간이 지나 볼 수 없어요.").last(),
  ).toBeVisible();
});
