import { join } from "node:path";
import { expect, test, type Page } from "@playwright/test";
import { bundleComponent } from "./component-bundle.ts";

/*
 * 대화의 저장한 계좌 카드에서 브라우저에서만 드러나는 것을 서버 없이 본다. 좁은 폭의 배치, 클립보드, 초점이다. 상태마다의 글과 단추,
 * 번호를 지우는 때는 test/node/account-card.test.ts 가 본다.
 */
const SCRIPT = bundleComponent(
  join(import.meta.dirname, "account-card-view.tsx"),
);
const NUMBER = "110000004821";
const TYPED = "220-111-119930";
/** 띄어쓰기가 없는 가장 긴 이름표다. 좁은 폭에서 넘치기 가장 쉽다 */
const LONG = "가나다라마바사아자차카타파하가나다라마바";
const account = {
  accountId: "0a1b2c3d",
  owner: "SELF",
  holder: LONG,
  bank: LONG,
  nickname: LONG,
  last4: "4821",
  newLast4: null,
};
const card = (cardId: string, kind: string, over: object = {}) => ({
  cardId,
  kind,
  state: "OPEN",
  ...account,
  expiresAt: "2999-01-01T00:00:00Z",
  answerExecutionId: 7,
  ...over,
});

async function open(page: Page, cards: object[]) {
  // 클립보드와 저장소를 쓸 수 있는 출처가 필요하다. 요청은 밖으로 나가지 않는다
  await page.route("https://card.test/", (route) =>
    route.fulfill({
      contentType: "text/html",
      body: '<div id="root"></div>',
    }),
  );
  await page.goto("https://card.test/");
  // 스타일시트가 없어 넘침을 가르는 규칙만 제품과 같게 넣는다
  await page.addStyleTag({
    content: `* { box-sizing: border-box } body { margin: 0 }
      .break-all { word-break: break-all } .break-words { overflow-wrap: break-word }
      .flex { display: flex } .flex-wrap { flex-wrap: wrap } .grid { display: grid }
      .w-full { width: 100% } .min-w-0 { min-width: 0 }
      .truncate { overflow: hidden; text-overflow: ellipsis; white-space: nowrap }
      [hidden] { display: none }`,
  });
  await page.evaluate(
    ({ given, number }) => {
      window.fetch = async (input, init) => {
        const path = String(input);
        if (path.endsWith("/number")) return Response.json({ number });
        if (path.endsWith("/confirm"))
          return Response.json(
            { code: "VALIDATION_FAILED", message: "번호를 확인해 주세요." },
            { status: 400 },
          );
        return init?.method === "POST"
          ? Response.json(null, { status: 500 })
          : Response.json(given);
      };
    },
    { given: cards, number: NUMBER },
  );
  await page.addScriptTag({ content: SCRIPT });
}

test("카드 여섯 종류가 가장 긴 이름표에서도 화면 폭을 넘지 않는다 @both", async ({
  page,
}) => {
  await open(page, [
    card("1", "ENTER_NUMBER", { accountId: null, last4: null }),
    card("2", "CHANGE_NUMBER", { newLast4: "9930" }),
    card("3", "DELETE"),
    card("4", "SHOW"),
    card("5", "SAVED", { state: "DONE", expiresAt: null }),
    card("6", "DELETE", { state: "DONE" }),
    card("7", "ASK_SAVE", { accountId: null, last4: null, newLast4: "4821" }),
    card("8", "ASK_SAVE", { accountId: null, last4: null, newLast4: "4821" }),
  ]);
  const cards = page.getByTestId("account-card");
  await expect(cards).toHaveCount(8);
  await cards.nth(7).getByRole("button", { name: "고치기" }).click();
  await expect(cards.nth(7).getByLabel("누구 계좌인가요")).toBeFocused();
  await expect(cards.nth(7).getByLabel("계좌번호")).toHaveCount(0);
  await cards.nth(3).getByRole("button", { name: "번호 보기" }).click();
  await expect(page.getByText(NUMBER, { exact: true })).toBeVisible();
  const width = await page.evaluate(() => [
    document.documentElement.scrollWidth,
    window.innerWidth,
  ]);
  expect(width[0]).toBeLessThanOrEqual(width[1]!);
});

test("번호는 「복사」 를 누를 때만 클립보드에 들어가고, 주소와 저장소에는 없다", async ({
  page,
  context,
}) => {
  await context.grantPermissions(["clipboard-read", "clipboard-write"], {
    origin: "https://card.test",
  });
  await open(page, [card("4", "SHOW", { nickname: "생활비" })]);
  const copied = () => page.evaluate(() => navigator.clipboard.readText());
  await page.evaluate(() => navigator.clipboard.writeText("앞서 복사한 글"));
  await page.getByRole("button", { name: "생활비 번호 보기" }).click();
  await expect(page.getByText(NUMBER, { exact: true })).toBeVisible();
  expect(await copied()).toBe("앞서 복사한 글");
  await page.getByRole("button", { name: "생활비 번호 복사" }).click();
  await expect(page.getByRole("status")).toHaveText("복사했어요");
  expect(await copied()).toBe(NUMBER);
  const kept = await page.evaluate(() =>
    [
      location.href,
      JSON.stringify(history.state),
      JSON.stringify({ ...localStorage }),
      JSON.stringify({ ...sessionStorage }),
      document.cookie,
    ].join(),
  );
  expect(kept).not.toContain(NUMBER);
});

test("번호 넣기 카드는 떠도 초점을 가져가지 않고, 거절되면 적은 번호를 둔 채 저장 단추로 돌아온다", async ({
  page,
}) => {
  await open(page, [
    card("1", "ENTER_NUMBER", {
      accountId: null,
      last4: null,
      bank: "가짜은행",
      nickname: "생활비",
    }),
  ]);
  const number = page.getByLabel("계좌번호", { exact: true });
  await expect(number).toBeVisible();
  await expect(page.locator("body")).toBeFocused();
  await number.fill(TYPED);
  await number.press("Enter");
  await expect(page.getByRole("alert")).toHaveText("번호를 확인해 주세요.");
  await expect(number).toHaveValue(TYPED);
  await expect(page.getByRole("button", { name: "저장" })).toBeFocused();
});
