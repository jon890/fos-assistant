import type { Locator, Page, TestInfo } from "@playwright/test";
import {
  RESULT_FOLDED_PROBE,
  RESULT_FOCUS_PROBE,
  RESULT_LINES_PROBE,
  RESULT_LINK_ATTR,
  RESULT_LINK_NAME,
  RESULT_LINK_PROBE,
  RESULT_LINK_URL,
  RESULT_PHOTO_BROKEN_URL,
  RESULT_PHOTO_PROBE,
  RESULT_PHOTO_URL,
  RESULT_RECEIPT_PROBE,
  RESULT_SHORT_LIST_PROBE,
} from "../../../test/e2e/fake-hermes.ts";
import { contrast, readDrawnPair } from "./color.ts";
import { expect, test } from "./fixtures.ts";
import { openStart } from "./helpers.ts";

// 답 안의 정리된 결과 블록을 카드로 그리는지 본다(docs/features/chat/warm-companion/spec.md REQ7, REQ8).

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

test("내역과 결제 답은 결론과 합계부터 보이고 긴 내역은 접힌다 @both", async ({
  page,
}, testInfo) => {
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
    await shoot(page, list, testInfo, "list");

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

  await test.step("결제 내역 답은 결론 문장과 합계가 큰 영수증 카드로 보인다", async () => {
    const card = await ask(page, RESULT_RECEIPT_PROBE, { next: true });
    const answer = page.getByTestId("assistant-message").last();

    await expect(answer).toContainText("이번 달 올리브영에서 47,800원 썼어요.");
    await expect(card).toHaveAttribute("data-layout", "receipt");
    await expect(card.getByTestId("result-item")).toHaveCount(3);
    await expect(card.getByTestId("result-total")).toHaveText("47,800원");
    await expect(card.getByText("합계", { exact: true })).toBeVisible();
    await expect(card.getByTestId("result-delta")).toContainText("+12,300원");
    await expect(card.getByTestId("result-delta")).toContainText("지난달 대비");
    await expect(card.getByTestId("result-item").first()).toContainText(
      "올리브영 강남점",
    );
    await expect(card.getByTestId("result-item").first()).toContainText(
      "23,400원",
    );
    // 태그가 글자로 새지 않는다.
    await expect(answer).not.toContainText("<result");
    await expect(answer).not.toContainText("<item");

    await expectReadable(page, [
      card.getByRole("heading"),
      card.getByTestId("result-delta"),
      card.getByText("11월 3일"),
    ]);
    await shoot(page, card, testInfo, "receipt");
  });

  await test.step("값이 있는 항목이 여섯을 넘으면 결론 금액과 접힌 내역으로 보이고 누르면 펼쳐진다", async () => {
    const card = await ask(page, RESULT_FOLDED_PROBE, { next: true });

    await expect(card).toHaveAttribute("data-layout", "folded");
    await expect(card.getByTestId("result-total")).toHaveText("132,600원");
    await expect(card.getByTestId("result-total")).toBeVisible();
    const toggle = card.getByTestId("result-toggle");
    await expect(toggle).toHaveText(/내역 7건/);
    await expect(toggle).toHaveAttribute("aria-expanded", "false");
    await expect(card.getByTestId("result-item").first()).toBeHidden();
    const box = await toggle.boundingBox();
    expect(box!.height, "내역 단추 높이").toBeGreaterThanOrEqual(44);
    await shoot(page, card, testInfo, "folded");

    await toggle.click();
    await expect(toggle).toHaveAttribute("aria-expanded", "true");
    await expect(card.getByTestId("result-item")).toHaveCount(7);
    for (const item of await card.getByTestId("result-item").all())
      await expect(item).toBeVisible();
    await expect(card.getByTestId("result-total")).toBeVisible();
    await shoot(page, card, testInfo, "folded-open");
  });

  await test.step("내역이 5건이면 모두 펼치고 합계가 없으면 합계 줄을 숨긴다", async () => {
    if (testInfo.project.name !== "desktop") return;
    const card = await ask(page, RESULT_SHORT_LIST_PROBE, { next: true });
    await expect(card).toHaveAttribute("data-layout", "list");
    await expect(card.getByRole("listitem")).toHaveCount(5);
    await expect(card.getByTestId("result-toggle")).toHaveCount(0);
    await expect(card.getByText(/합계/)).toHaveCount(0);
  });
});

test("브리핑과 상품 후보 답은 줄 목록과 사진 카드로 보이고 긴 주소와 사진 실패를 다룬다 @both", async ({
  page,
}, testInfo) => {
  await test.step("아침 브리핑 줄의 긴 주소는 잘리지 않고 항목 이름이 그 주소로 가는 링크로 보인다", async () => {
    await openStart(page);
    await page.getByRole("textbox", { name: "메시지" }).fill(RESULT_LINK_PROBE);
    await page.getByRole("button", { name: "보내기", exact: true }).click();
    const answer = page.getByTestId("assistant-message").last();
    await expect(
      answer.getByRole("button", { name: "답 복사", exact: true }),
    ).toBeVisible();
    const card = answer.getByTestId("result-card");

    await expect(card).toHaveAttribute("data-layout", "lines");
    const markdownLink = card.getByRole("link", { name: RESULT_LINK_NAME });
    await expect(markdownLink).toHaveAttribute("href", RESULT_LINK_URL);
    await expect(markdownLink).toHaveAttribute("target", "_blank");
    await expect(markdownLink).toHaveAttribute("rel", "noopener noreferrer");
    await expect(markdownLink).toHaveText(RESULT_LINK_NAME);

    const attributeLink = card.getByRole("link", { name: "써클 발표" });
    await expect(attributeLink).toHaveAttribute("href", RESULT_LINK_ATTR);

    const plain = card
      .getByTestId("result-item")
      .filter({ hasText: "스크립트 주소" });
    await expect(plain.getByRole("link")).toHaveCount(0);
    await expect(plain).toContainText("스크립트 주소");
    await expect(answer).not.toContainText(`](${RESULT_LINK_URL})`);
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
    await shoot(page, card, testInfo, "photo");
  });

  await test.step("아침 브리핑 모양의 답은 이모지와 한 문장의 줄 목록 카드로 보인다", async () => {
    if (testInfo.project.name !== "desktop") return;
    const card = await ask(page, RESULT_LINES_PROBE, { next: true });

    await expect(page.getByTestId("assistant-message").last()).toContainText(
      "좋은 아침이에요.",
    );
    await expect(card).toHaveAttribute("data-layout", "lines");
    await expect(card.getByTestId("result-item")).toHaveCount(3);
    await expect(card.getByTestId("result-item").first()).toContainText("💳");
    await expect(card.getByTestId("result-item").first()).toContainText(
      "가계부",
    );
    await expect(card.getByTestId("result-item").first()).toContainText(
      "어제 카드 결제가 평소보다 많아",
    );
    await expect(card.getByTestId("result-total")).toHaveCount(0);
    await expect(card.getByTestId("result-toggle")).toHaveCount(0);

    await expectReadable(page, [
      card.getByRole("heading"),
      card.getByText("오후에 비 소식이 있어 우산을 챙기세요"),
    ]);
    await shoot(page, card, testInfo, "lines");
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

/** 두 폭과 두 밝기에서 카드를 찍어 `warm-` 사진으로 남긴다(warm-companion 설계 "스크린샷 기준"). */
async function shoot(
  page: Page,
  card: Locator,
  testInfo: TestInfo,
  name: string,
) {
  await page.mouse.move(0, 0);
  for (const width of [360, 1280]) {
    await page.setViewportSize({ width, height: 900 });
    for (const theme of ["light", "dark"] as const) {
      await setTheme(page, theme);
      await expect(card).toBeVisible();
      await expect(async () => {
        await card.screenshot({
          path: testInfo.outputPath(
            `warm-result-${name}-${width}-${theme}.png`,
          ),
          animations: "disabled",
        });
      }).toPass();
    }
  }
  await setTheme(page, "light");
  await page.setViewportSize({ width: 360, height: 780 });
}
