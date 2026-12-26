import { CONVERSATION_ID, expect, test } from "./fixtures.ts";
import { openStart } from "./helpers.ts";
import type {
  Locator,
  Page,
} from "../../node_modules/@playwright/test/index.js";

/**
 * 실제 서버에 올리고 보내는 흐름과 배치만 본다. 몇 장까지 받고 어떤 파일을 거르며 무엇이라고 알리는지는
 * `web/test/node/attachment-pick.test.ts` 가 서버 없이 본다.
 */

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

test("올리는 동안에도 보낼 수 있고 거꾸로 끝나도 고른 순서로 보내며 보관 기간이 지나면 자리에 알린다", async ({
  page,
}, testInfo) => {
  await page.addInitScript(() => {
    const original = window.createImageBitmap.bind(window);
    const delayByName: Record<string, number> = {
      "first.png": 90,
      "second.png": 60,
      "third.png": 30,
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

  const names = ["first.png", "second.png", "third.png"];
  const reversed = [...names].reverse();
  const attachments = `/api/chat/conversations/${CONVERSATION_ID}/attachments`;
  const releaseUploads = new Map<string, () => void>();
  const attachmentIds = new Map<string, number>();
  await page.route(new RegExp(`${attachments}$`), async (route) => {
    if (route.request().method() !== "POST") return route.continue();
    const name = route
      .request()
      .postData()
      ?.match(/filename="([^"]+)"/)?.[1];
    if (!name) throw new Error("첨부 파일 이름을 읽지 못했어요.");
    await new Promise<void>((resolve) => releaseUploads.set(name, resolve));
    const response = await route.fetch();
    attachmentIds.set(name, ((await response.json()) as { id: number }).id);
    return route.fulfill({ response });
  });
  const send = page.getByRole("button", { name: "보내기" });

  await test.step("올리는 동안에도 미리보기가 붙고 보내기를 누를 수 있다", async () => {
    await page
      .getByRole("textbox", { name: "메시지" })
      .fill(`순서 검사 ${testInfo.project.name}`);
    await expect(send).toBeEnabled();
    await page
      .getByTestId("attachment-input")
      .setInputFiles(names.map(pngFile));
    await expect(
      page.getByTestId("attachment-previews").locator("> div"),
    ).toHaveCount(3);
    await expect(
      page.getByTestId("attachment-uploading").first(),
    ).toBeVisible();
    await expect(send).toBeEnabled();
  });

  await test.step("upload 응답이 거꾸로 끝나도 고른 순서로 보낸다", async () => {
    await expect.poll(() => releaseUploads.size).toBe(3);
    for (const name of reversed) {
      releaseUploads.get(name)?.();
      await expect.poll(() => attachmentIds.has(name)).toBe(true);
    }
    await expect(page.getByTestId("attachment-uploading")).toHaveCount(0);
    expect([...attachmentIds.keys()]).toEqual(reversed);
    await expect(send).toBeEnabled();

    const sent = page.waitForRequest(
      (request) =>
        /\/api\/chat(\/stream)?$/.test(request.url()) &&
        request.method() === "POST",
    );
    await send.click();
    const body = (await sent).postDataJSON() as { attachmentIds: number[] };
    expect(body.attachmentIds).toEqual(
      names.map((name) => attachmentIds.get(name)),
    );
    for (const image of [0, 1, 2])
      await expectImageLoaded(
        page
          .getByTestId("user-message")
          .last()
          .getByTestId("message-attachment")
          .nth(image),
      );
  });

  await test.step("보관 기간이 지난 첨부는 자리를 남기고 알린다", async () => {
    const conversationId = new URL(page.url()).pathname.split("/").at(-1);
    const deleted = await page.request.delete(
      `/api/chat/conversations/${conversationId}/attachments/${attachmentIds.get("second.png")}`,
    );
    expect(deleted.ok()).toBeTruthy();
    await page.reload();
    await expect(page.getByTestId("message-attachment-gone")).toHaveCount(1);
    await expect(page.getByTestId("message-attachment-gone")).toBeVisible();
    await expect(
      page.getByText("보관 기간이 지나 볼 수 없어요."),
    ).toBeVisible();
  });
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

test("열한 장째부터 앞 열 장을 먼저 본다고 알리고, 상한을 채워도 지우면 서버에서도 빠져 다시 올릴 수 있다", async ({
  page,
}) => {
  await openNewConversation(page);
  const input = page.getByTestId("attachment-input");
  const items = page.getByTestId("attachment-previews").locator("> div");
  const uploading = page.getByTestId("attachment-uploading");
  const manyPhotos = page.getByTestId("many-photos-notice");
  const photos = (name: string, count: number) =>
    Array.from({ length: count }, (_, index) =>
      pngFile(`${name}-${index}.png`),
    );

  await test.step("문서는 사진 수로 세지 않는다", async () => {
    await input.setInputFiles([
      ...photos("many", 10),
      { name: "메모.txt", mimeType: "text/plain", buffer: Buffer.from("메모") },
    ]);
    await expect(items).toHaveCount(11);
    await expect(manyPhotos).toHaveCount(0);
  });

  await test.step("상한을 넘겨 고르면 서른 개까지만 서버에 올리고 알리며 전송은 막지 않는다", async () => {
    await input.setInputFiles(photos("more", 20));
    await expect(items).toHaveCount(30);
    await expect(page.getByTestId("attachment-notice")).toContainText(
      "30장까지",
    );
    await expect(manyPhotos).toHaveText(
      "앞 10장을 먼저 보고 나머지는 하나씩 열어 봐요",
    );
    await expect(uploading).toHaveCount(0);
    // 개수만 세면 통과하지만 실제로는 서른 개 모두가 올라가는 중 오류로 빠졌을 수도 있다.
    await expect(items).toHaveCount(30);
    await expect(page.getByText("사진을 올리지 못했어요.")).toHaveCount(0);
    await page.getByRole("textbox", { name: "메시지" }).fill("모두 봐 줘");
    await expect(page.getByRole("button", { name: "보내기" })).toBeEnabled();
  });

  await test.step("하나를 지우면 하나를 더 올릴 수 있다", async () => {
    // 지우는 단추가 서버 DELETE 를 부르지 않으면 「묶이지 않은 첨부」 상한을 계속 차지해 한 장도 더 올릴 수 없다.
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

    await input.setInputFiles([pngFile("cap-extra.png")]);
    await expect(uploading).toHaveCount(0);
    await expect(items).toHaveCount(30);
    // 서버가 상한 초과로 거절했으면 이 문구가 그 첨부의 자리에 남는다. DELETE 가 불렸다면 나오지 않는다.
    await expect(
      page.getByText("too many images are waiting to be sent"),
    ).toHaveCount(0);
  });
});

test("답이 도는 중에 보낸 사진을 누르면 새 탭 없이 화면을 채운 큰 보기가 열려 답이 끝나도 남고 같은 메시지 사진끼리 넘긴다 @both", async ({
  page,
  hermes,
}, testInfo) => {
  await openNewConversation(page);
  await hermes.holdNextRun();
  let released = false;
  try {
    await page
      .getByTestId("attachment-input")
      .setInputFiles([pngFile("첫사진.png"), pngFile("둘째사진.png")]);
    await expect(page.getByTestId("attachment-uploading")).toHaveCount(0);
    await page
      .getByRole("textbox", { name: "메시지" })
      .fill(`사진 보기 검사 ${testInfo.project.name}`);
    await page.getByRole("button", { name: "보내기" }).click();
    await hermes.waitForHeldRun();

    const userMessage = page.getByTestId("user-message").last();
    const open = userMessage.getByRole("button", {
      name: "첫사진.png 크게 보기",
    });
    const viewer = page.getByTestId("message-attachment-viewer");
    const first = viewer.getByRole("heading", { name: "첫사진.png" });
    const pages: unknown[] = [];
    page.context().on("page", (opened) => pages.push(opened));

    await test.step("도는 중에 연 보기는 답이 끝나도 열린 채 남고 뒤로 가기 한 번으로 닫힌다", async () => {
      await expectImageLoaded(
        userMessage.getByTestId("message-attachment").first(),
      );
      await open.click();
      await expect(first).toBeVisible();

      await hermes.releaseHeldRun();
      released = true;
      await expect(
        page.getByRole("button", { name: "중지", exact: true }),
      ).toHaveCount(0, { timeout: 30_000 });
      await expect(first).toBeVisible();

      const url = page.url();
      await page.goBack();
      await expect(viewer).toHaveCount(0);
      expect(page.url()).toBe(url);
    });

    await test.step("저장된 메시지의 보기는 화면을 채우고 원래 파일 이름과 내려받기만 있다", async () => {
      await open.click();
      await expect(first).toBeVisible();
      const image = viewer.getByTestId("photo-viewer-image");
      const width = page.viewportSize()!.width;
      // 임시 메시지가 저장된 메시지로 바뀌며 그림이 새로 붙을 수 있어, 그려질 때까지 되물어 잰다.
      await expect
        .poll(async () => (await image.boundingBox())?.width ?? 0)
        .toBeGreaterThanOrEqual(width - 1);
      await expect(viewer.getByTestId("photo-viewer-download")).toBeVisible();
      for (const name of ["답장", "보관", "지우기", "내 파일에서 보기"])
        await expect(
          viewer.getByRole("button", { name, exact: true }),
        ).toHaveCount(0);

      await page.keyboard.press("ArrowRight");
      await expect(
        viewer.getByRole("heading", { name: "둘째사진.png" }),
      ).toBeVisible();
      await viewer.getByRole("button", { name: "닫기" }).click();
      await expect(viewer).toHaveCount(0);
      expect(pages).toEqual([]);
    });
  } finally {
    if (!released) await hermes.releaseHeldRun();
  }
});

test("20MB 사진도 화면에서 서버까지 올라간다", async ({ page }) => {
  await openNewConversation(page);

  const uploaded = page.waitForResponse(
    (response) =>
      response.request().method() === "POST" &&
      /\/api\/chat\/conversations\/[^/]+\/attachments$/.test(response.url()),
  );
  // PNG 뒤의 여분 바이트로 파일 크기 경계를 검사하며 디코딩 메모리는 작게 유지한다. 바이트를 `setInputFiles` 로 넘기면 브라우저로
  // 옮기는 데만 몇 초가 들어 브라우저 안에서 파일을 만들어 고른다.
  await page.getByTestId("attachment-input").evaluate(
    (input: HTMLInputElement, png) => {
      const bytes = new Uint8Array(20 * 1024 * 1024);
      bytes.set(png);
      const picked = new DataTransfer();
      picked.items.add(new File([bytes], "large.png", { type: "image/png" }));
      input.files = picked.files;
      input.dispatchEvent(new Event("change", { bubbles: true }));
    },
    [...PNG_1X1],
  );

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
