import type { Page } from "@playwright/test";
import { expect, test } from "./fixtures.ts";
import { ID, STATE, SETTLED, cardWithLogin } from "./login-card-fixture.ts";

const WAY = {
  code: "aaaaaaaaaaaaaaa1",
  qr: "aaaaaaaaaaaaaaa2",
  id: "aaaaaaaaaaaaaaa3",
  back: "bbbbbbbbbbbbbbb1",
  refresh: "bbbbbbbbbbbbbbb2",
  confirm: "bbbbbbbbbbbbbbb3",
};
const SITE = { site: "example.com", siteName: "예시카드" };
const PNG =
  "data:image/png;base64,iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQDwAEhQGAhKmMIQAAAABJRU5ErkJggg==";
/** 펼친 카드가 상태를 다시 읽는 간격이다. 화면의 `POLL_MS` 와 같다. */
const POLL_MS = 2_000;

const METHOD = {
  ...STATE,
  ...SITE,
  step: "METHOD",
  fields: [],
  ways: {
    options: [
      { id: WAY.code, kind: "code", name: "앱으로 로그인" },
      { id: WAY.qr, kind: "qr", name: "QR 로그인" },
      { id: WAY.id, kind: "id" },
    ],
    why: "비밀번호 없이 숫자만 넣으면 돼요",
  },
};
const phone = (approval: object) => ({
  ...SETTLED,
  ...SITE,
  ways: { options: [], back: WAY.back },
  approval: {
    guide: ["예시카드 앱의 전체 메뉴에서 PC 로그인을 눌러 주세요"],
    remaining: 180,
    expired: false,
    actions: [],
    refresh: WAY.refresh,
    ...approval,
  },
});
const CODE = phone({ code: "482 913" });

/** 카드를 띄우고 방법 고르기의 요청을 받는다. 다음 답은 `replies` 에서 차례로 꺼내 그 뒤의 상태로도 쓴다. */
async function openCard(page: Page, first: object) {
  await page.clock.install();
  const { card, closes } = await cardWithLogin(page, first, []);
  const server = {
    state: first,
    replies: [] as object[],
    chosen: [] as unknown[],
  };
  await page.route(`**/handoffs/${ID}/login`, (route) =>
    route.fulfill({ json: server.state }),
  );
  await page.route(`**/handoffs/${ID}/login/method`, (route) => {
    server.chosen.push(route.request().postDataJSON());
    server.state = server.replies.shift() ?? server.state;
    return route.fulfill({ json: server.state });
  });
  const show = async (state: object) => {
    server.state = state;
    await page.clock.runFor(POLL_MS);
  };
  return { card, closes, server, show };
}

test("방법이 둘 이상이면 칸보다 방법을 먼저 묻고, 첫 방법을 까닭과 함께 권한다. 고르면 그 번호만 보낸다", async ({
  page,
}) => {
  const { card, server } = await openCard(page, METHOD);

  await expect(card).toContainText("어떤 방법으로 로그인할까요?");
  const ways = card.getByTestId("login-ways").getByRole("button");
  await expect(ways).toHaveText([
    "앱으로 로그인비밀번호 없이 숫자만 넣으면 돼요",
    "QR 로그인",
    "아이디로 로그인",
  ]);
  await expect(card.getByRole("textbox")).toHaveCount(0);
  await expect(card.getByRole("button", { name: "화면 열기" })).toBeVisible();

  server.replies.push(CODE);
  await ways.first().click();
  await expect(card.getByTestId("login-code")).toHaveText("482 913");
  expect(server.chosen).toEqual([{ id: WAY.code }]);
});

test("코드 카드는 코드와 넣는 자리, 줄어드는 남은 시간을 보이고 복사는 띄어쓰기를 뺀다", async ({
  page,
  context,
}) => {
  await context.grantPermissions(["clipboard-read", "clipboard-write"]);
  const { card } = await openCard(page, CODE);

  await expect(card).toContainText("앱의 전체 메뉴에서 PC 로그인");
  await expect(card.getByTestId("login-phone-remaining")).toContainText("3:00");
  await expect(
    card.getByRole("button", { name: "로그인을 마쳤어요" }),
  ).toHaveCount(0);
  await card.getByRole("button", { name: "코드 복사" }).click();
  await expect(card.getByRole("button", { name: "복사했어요" })).toBeVisible();
  expect(await page.evaluate(() => navigator.clipboard.readText())).toBe(
    "482913",
  );
});

test("코드 카드는 문자 인증번호 칸 없이 앱에서 승인하라고 안내한다. 사이트의 확인까지 눌러야 하는 곳이면 앱에서 승인했다고 알리는 단추가 있고, 아직이면 코드가 남아 다시 누를 수 있다", async ({
  page,
}) => {
  const { card, server, show } = await openCard(page, CODE);
  const confirm = card.getByRole("button", { name: "앱에서 승인했어요" });

  await expect(card).toContainText("앱에서 승인하면 저절로 이어서 할게요");
  await expect(card.getByRole("textbox")).toHaveCount(0);
  await expect(confirm).toHaveCount(0);

  await show(phone({ code: "482 913", confirm: WAY.confirm }));
  await expect(card).toContainText("앱에서 승인한 뒤 아래 단추를 눌러 주세요");
  await confirm.click();
  await expect(card.getByTestId("login-code")).toHaveText("482 913");
  await confirm.click();
  await expect
    .poll(() => server.chosen)
    .toEqual([{ id: WAY.confirm }, { id: WAY.confirm }]);
});

test("화면의 코드가 바뀌면 카드도 새 코드를 보이고 옛 코드의 남은 시간은 지운다", async ({
  page,
}) => {
  const { card, show } = await openCard(page, CODE);
  await expect(card.getByTestId("login-code")).toHaveText("482 913");

  await show(phone({ code: "771 204", remaining: null }));

  await expect(card.getByTestId("login-code")).toHaveText("771 204");
  await expect(card.getByTestId("login-phone-remaining")).toHaveCount(0);
});

test("시간이 지나면 코드를 지우고 새 코드 받기를 보인다. 누르면 새 코드가 뜬다", async ({
  page,
}) => {
  const { card, server, show } = await openCard(page, CODE);
  const news = card.getByTestId("login-code-news");
  await expect(card.getByTestId("login-code")).toHaveText("482 913");
  await expect(news).toHaveText("");
  await show(phone({ remaining: null, expired: true }));

  await expect(card).toContainText("시간이 지났어요");
  await expect(card.getByTestId("login-code")).toHaveCount(0);

  server.replies.push(phone({ code: "350 118" }));
  await card.getByRole("button", { name: "새 코드 받기" }).click();
  await expect(card.getByTestId("login-code")).toHaveText("350 118");
  // 화면 읽기 프로그램에는 바뀐 코드만 짧게 알린다
  await expect(news).toHaveText("새 코드 350 118");
  expect(server.chosen).toEqual([{ id: WAY.refresh }]);
});

test("화면을 읽는 동안에도 화면 열기로 직접 로그인하러 갈 수 있다", async ({
  page,
}) => {
  const { card } = await openCard(page, {
    ...STATE,
    ...SITE,
    step: "JUDGING",
    fields: [],
  });

  await expect(card.getByRole("button", { name: "화면 열기" })).toBeEnabled();
});

test("QR 카드는 그림을 흰 바탕에 보이고, 코드가 함께 있으면 코드가 먼저다", async ({
  page,
}) => {
  const { card } = await openCard(page, phone({ qr: PNG, code: "482 913" }));

  const qr = card.getByRole("img", { name: "휴대폰 앱으로 찍을 QR" });
  await expect(qr).toBeVisible();
  const code = await card.getByTestId("login-code").boundingBox();
  expect(code!.y).toBeLessThan((await qr.boundingBox())!.y);
});

test("앱에서 승인하면 아무것도 누르지 않아도 카드가 끝나고 넘기기를 닫는다", async ({
  page,
}) => {
  const { card, closes, show } = await openCard(page, CODE);
  await expect(card.getByTestId("login-code")).toBeVisible();

  await show({ ...STATE, ...SITE, step: "DONE", fields: [] });
  await page.clock.runFor(2_000);

  await expect.poll(() => closes.length).toBe(1);
});

test("아이디를 고른 칸 카드에서 다른 방법을 누르면 방법 목록으로 돌아온다", async ({
  page,
}) => {
  const { card, server } = await openCard(page, METHOD);
  server.replies.push(
    { ...STATE, ...SITE, ways: { options: [], back: WAY.back } },
    METHOD,
  );

  await card.getByRole("button", { name: "아이디로 로그인" }).click();
  await expect(card.getByLabel("비밀번호", { exact: true })).toBeVisible();
  await card.getByRole("button", { name: "다른 방법" }).click();

  await expect(card.getByTestId("login-ways")).toBeVisible();
  expect(server.chosen).toEqual([{ id: WAY.id }, { id: WAY.back }]);
});

test("방법 고르기와 코드 카드는 두 폭 모두 카드 밖으로 넘치지 않는다 @both", async ({
  page,
}, info) => {
  const { card, server } = await openCard(page, METHOD);
  await card.screenshot({ path: info.outputPath("login-ways.png") });
  server.replies.push(CODE);
  await card.getByTestId("login-ways").getByRole("button").first().click();
  await expect(card.getByTestId("login-code")).toBeVisible();
  await card.screenshot({ path: info.outputPath("login-code.png") });

  expect(
    await card.evaluate((node) => node.scrollWidth <= node.clientWidth),
  ).toBe(true);
});
