import type { Locator, Page, TestInfo } from "@playwright/test";
import {
  RESULT_FOLDED_PROBE,
  RESULT_FOCUS_PROBE,
  RESULT_LINES_PROBE,
  RESULT_PHOTO_BROKEN_URL,
  RESULT_PHOTO_PROBE,
  RESULT_PHOTO_URL,
  RESULT_RECEIPT_PROBE,
} from "../../../test/e2e/fake-hermes.ts";
import { contrast, readDrawnPair } from "./color.ts";
import { expect, test } from "./fixtures.ts";
import { openStart } from "./helpers.ts";

// 결과 카드의 접고 펼치기, 크기와 색, 사진 받기를 본다(docs/features/chat/warm-companion/spec.md REQ7, REQ8).
// 답 글마다 무엇을 보이는지는 test/unit/result-card-view.test.ts 가 본다.

/**
 * 가짜 Hermes 에 글을 보내고 답이 끝나 복사 단추가 보일 때까지 기다린 뒤 결과 카드를 돌려준다. `next` 는 열어 둔 대화에 이어 보낸다. 답이
 * 하나 늘어난 것을 먼저 봐 앞 답의 카드를 잡지 않는다.
 */
async function ask(
  page: Page,
  probe: string,
  { next = false } = {},
): Promise<Locator> {
  const answers = page.getByTestId("assistant-message");
  if (!next) await openStart(page);
  else
    await expect(
      page.getByTestId("composer-shell").getByRole("button", { name: "중지" }),
    ).toHaveCount(0);
  const before = next ? await answers.count() : 0;
  await page.getByRole("textbox", { name: "메시지" }).fill(probe);
  await page.getByRole("button", { name: "보내기", exact: true }).click();
  await expect(answers).toHaveCount(before + 1);
  const answer = answers.last();
  await expect(
    answer.getByRole("button", { name: "답 복사", exact: true }),
  ).toBeVisible();
  return answer.getByTestId("result-card");
}

test("내역 답은 앞 5건과 합계부터 보이고 긴 내역은 접히며 카드마다 따로 펼쳐진다 @both", async ({
  page,
}, testInfo) => {
  if (testInfo.project.name === "mobile")
    await page.setViewportSize({ width: 360, height: 780 });
  await test.step("내역 카드는 앞 5건과 전체 합계부터 보여 주고 옆 카드와 따로 펼쳐진다", async () => {
    const cards = await ask(page, RESULT_FOCUS_PROBE);
    const list = cards.filter({
      has: page.getByRole("heading", { name: "최근 주문 12건" }),
    });
    const total = cards.filter({
      has: page.getByRole("heading", { name: "이번 달 합계" }),
    });
    const more = list.getByTestId("result-toggle");
    const details = total.getByRole("button", { name: "내역 3건" });
    const footer = list.getByText("전체 12건 합계");
    const visibleItems = list.getByRole("listitem");

    await expect(list).toHaveAttribute("data-layout", "list");
    await expect(visibleItems).toHaveCount(5);
    await expect(visibleItems.last()).toContainText("주문 5");
    await expect(more).toHaveText("나머지 7건 더 보기");
    expect((await more.boundingBox())?.height).toBeGreaterThanOrEqual(44);
    await expect(footer).toBeVisible();
    await expect(list.getByText("78,000원", { exact: true })).toHaveCount(1);
    await expect(list.getByTestId("result-total")).toHaveCount(0);
    await expect(total.getByTestId("result-total")).toHaveText("6,000원");
    await expect(details).toHaveAttribute("aria-expanded", "false");
    await expect(total.getByRole("listitem")).toHaveCount(0);

    await more.click();
    await expect(more).toHaveText("접기");
    await expect(visibleItems).toHaveText(
      Array.from({ length: 12 }, (_, i) => new RegExp(`주문 ${i + 1}`)),
    );
    await expect(footer).toBeVisible();
    await expect(total.getByRole("listitem")).toHaveCount(0);
    await details.click();
    await expect(total.getByRole("listitem")).toHaveCount(3);
    await more.click();
    await expect(visibleItems).toHaveCount(5);
    await expect(total.getByRole("listitem")).toHaveCount(3);
    await details.click();
    await expect(total.getByRole("listitem")).toHaveCount(0);
  });

  await test.step("값이 있는 항목이 여섯을 넘으면 결론 금액과 접힌 내역으로 보이고 누르면 펼쳐진다", async () => {
    const card = await ask(page, RESULT_FOLDED_PROBE, { next: true });

    const toggle = card.getByTestId("result-toggle");
    // 접힌 동안에도 결론 금액은 보인다.
    await expect(card.getByTestId("result-total")).toBeVisible();
    await expect(card.getByTestId("result-item").first()).toBeHidden();
    const box = await toggle.boundingBox();
    expect(box!.height, "내역 단추 높이").toBeGreaterThanOrEqual(44);
    await shoot(page, testInfo, "list-folded");

    await toggle.click();
    await expect(toggle).toHaveAttribute("aria-expanded", "true");
    await expect(card.getByTestId("result-item")).toHaveCount(7);
    for (const item of await card.getByTestId("result-item").all())
      await expect(item).toBeVisible();
    await expect(card.getByTestId("result-total")).toBeVisible();
    // 영수증과 같은 제목, 차이, 날짜 부품이라 두 폭의 대비를 여기서 본다.
    await expectReadable(page, [
      card.getByRole("heading"),
      card.getByTestId("result-delta"),
      card.getByText("11월 2일"),
    ]);
  });
});

test("영수증과 줄 목록 카드의 글은 두 밝기에서 읽히고 상품 사진은 서버 경로로만 받으며 실패하면 이모지로 보인다", async ({
  page,
}, testInfo) => {
  await test.step("영수증 카드의 제목과 차이, 날짜가 바탕과 대비 4.5 이상이다", async () => {
    const card = await ask(page, RESULT_RECEIPT_PROBE);
    await expectReadable(page, [
      card.getByRole("heading"),
      card.getByTestId("result-delta"),
      card.getByText("11월 3일"),
    ]);
  });

  await test.step("상품 후보 답의 사진 칸은 서버 경로로 받은 사진으로 보이고, 받지 못하면 이모지로 보인다", async () => {
    // 서버의 사진 받기는 Control Plane 테스트가 본다. 여기서는 화면이 서버 경로만 부르고, 성공과 실패를 어떻게 그리는지 본다.
    // 첫 사진은 받은 것처럼 돌려주고, 둘째 사진은 실제 Control Plane 에 보낸다. 검사 설정이 모든 바깥 받기를 막아 422 가 온다.
    const photoRequests: string[] = [];
    const directRequests: string[] = [];
    page.on("request", (request) => {
      if (new URL(request.url()).hostname === "img.example.com")
        directRequests.push(request.url());
    });
    await page.route("**/messages/*/photo?*", async (route) => {
      const url = new URL(route.request().url()).searchParams.get("url") ?? "";
      photoRequests.push(url);
      if (url === RESULT_PHOTO_URL) {
        await route.fulfill({ contentType: "image/png", body: PIXEL_PNG });
        return;
      }
      await route.continue();
    });

    const card = await ask(page, RESULT_PHOTO_PROBE, { next: true });
    const items = card.getByTestId("result-item");
    await expect(items).toHaveCount(3);

    await expect(items.nth(0).getByTestId("result-item-photo")).toBeVisible();
    await expect
      .poll(() =>
        items
          .nth(0)
          .getByTestId("result-item-photo")
          .evaluate((image: HTMLImageElement) => image.naturalWidth),
      )
      .toBe(1);
    await expect(items.nth(0)).not.toContainText("🧹");

    await expect(items.nth(1).getByTestId("result-item-photo")).toHaveCount(0);
    await expect(items.nth(1)).toContainText("🧹");

    await expect(items.nth(2).getByTestId("result-item-photo")).toHaveCount(0);
    await expect(items.nth(2)).toContainText("청소기 C");

    expect(photoRequests.sort()).toEqual(
      [RESULT_PHOTO_BROKEN_URL, RESULT_PHOTO_URL].sort(),
    );
    expect(
      directRequests,
      "휴대폰이 쇼핑몰 사진 주소에 직접 닿지 않는다",
    ).toEqual([]);
  });

  await test.step("줄 목록 카드의 제목과 설명이 바탕과 대비 4.5 이상이다", async () => {
    const card = await ask(page, RESULT_LINES_PROBE, { next: true });
    await expectReadable(page, [
      card.getByRole("heading"),
      card.getByText("오후에 비 소식이 있어 우산을 챙기세요"),
    ]);
    await shoot(page, testInfo, "receipt-photo-lines");
  });
});

/** 가로세로 1px 의 투명 PNG 다. 서버가 받아 둔 사진 대신 돌려준다 */
const PIXEL_PNG = Buffer.from(
  "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNkYAAAAAYAAjCB0C8AAAAASUVORK5CYII=",
  "base64",
);

/** 두 밝기에서 글자가 그려진 바탕과 4.5:1 이상이다(스펙 REQ2). 색 값을 박지 않고 그려진 색으로 계산한다. */
async function expectReadable(page: Page, texts: Locator[]) {
  for (const theme of ["light", "dark"] as const) {
    await setTheme(page, theme);
    for (const text of texts) {
      const { color, background } = await readDrawnPair(text);
      expect(
        contrast(color, background),
        `${theme}: 글자 ${color} / 바탕 ${background}`,
      ).toBeGreaterThanOrEqual(4.5);
    }
  }
  await setTheme(page, "light");
}

async function setTheme(page: Page, theme: "light" | "dark") {
  await page.evaluate((dark) => {
    document.documentElement.classList.toggle("dark", dark);
    for (const element of document.querySelectorAll("*"))
      (element as HTMLElement).style.transition = "none";
  }, theme === "dark");
}

/** 대화에 뜬 카드 모두를 두 폭과 두 밝기에서 `warm-` 사진 한 장씩으로 남긴다(warm-companion 설계 "스크린샷 기준"). */
async function shoot(page: Page, testInfo: TestInfo, name: string) {
  // 폭을 스스로 바꿔 찍으므로 모바일 실행이 같은 사진을 다시 남기지 않는다.
  if (testInfo.project.name !== "desktop") return;
  const original = page.viewportSize()!;
  await page.mouse.move(0, 0);
  for (const width of [360, 1280]) {
    await page.setViewportSize({ width, height: 1600 });
    for (const theme of ["light", "dark"] as const) {
      await setTheme(page, theme);
      await expect(async () => {
        await page.getByTestId("message-scroll").screenshot({
          path: testInfo.outputPath(
            `warm-result-${name}-${width}-${theme}.png`,
          ),
          animations: "disabled",
        });
      }).toPass();
    }
  }
  await setTheme(page, "light");
  await page.setViewportSize(original);
}
