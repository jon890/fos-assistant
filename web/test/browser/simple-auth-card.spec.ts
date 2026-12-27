import type { Page } from "../../node_modules/@playwright/test/index.js";
import { expect, test } from "./fixtures.ts";
import { fakeScreen } from "./fake-screen.ts";

/**
 * 대화의 간편인증 카드다. 서버 응답은 라우트에서 대신 답하고, 카드가 보내는 본문과 닫기만 본다. 동작은
 * `docs/features/connectors/chat-service-connection/design.md` 의 「PR8 간편인증 카드」 가 갖는다.
 */
const ID = "0190f5b4-0000-7000-8000-0000000000bb";

/** 승인을 기다리는 카드가 다시 읽는 주기와, 끝난 카드가 닫히기까지의 시간이다. 화면의 값과 같아야 한다. */
const POLL_MS = 2_000;
const DONE_DELAY_MS = 1_500;
const HANDOFF = {
  handoffId: ID,
  connectorId: "browser",
  connectorTitle: "내 브라우저",
  need: "SIMPLE_AUTH",
  tab: "ABC123",
  createdAt: "2026-12-10T00:00:00Z",
};
const FORM = {
  site: "gov.kr",
  siteName: "정부24",
  step: "FORM",
  apps: [
    { id: "app-naver", name: "네이버" },
    { id: "app-kakao", name: "카카오톡" },
  ],
  fields: [
    {
      kind: "name",
      label: "이름",
      secret: false,
      options: [],
      saving: true,
      onceOptions: [],
    },
    {
      kind: "birth",
      label: "생년월일",
      secret: false,
      options: [],
      saving: true,
      onceOptions: [],
    },
    {
      kind: "rrn_back",
      label: "주민등록번호 뒷자리",
      secret: true,
      options: [],
      saving: false,
      onceOptions: [],
    },
    {
      kind: "carrier",
      label: "통신사",
      secret: false,
      options: ["SKT", "KT", "LG U+"],
      saving: false,
      onceOptions: [],
    },
  ],
  saved: false,
  saving: true,
};
const APPROVAL = {
  ...FORM,
  step: "APPROVAL",
  apps: [],
  fields: [],
  app: "네이버",
};
const DONE = { ...APPROVAL, step: "DONE", notice: "saved" };

/** 대화를 만들고 간편인증 넘기기 하나를 그 답에 단다. GET 은 `state()` 를, POST 는 받은 본문을 남기고 `afterPost` 로 바꾼 상태를 돌려준다. */
async function cardWith(
  page: Page,
  first: object,
  afterPost: object = APPROVAL,
) {
  const created = await page.request.post("/api/chat", {
    data: { text: "정부24 에서 확인해 줘", agentCode: "browser" },
  });
  expect(created.ok()).toBeTruthy();
  const { conversationId, executionId } = await created.json();
  let open = true;
  let current: object = first;
  const posts: unknown[] = [];
  const closes: unknown[] = [];
  await page.route(
    `**/api/chat/conversations/${conversationId}/handoffs`,
    (route) =>
      route.fulfill({
        json: open ? [{ ...HANDOFF, originExecutionId: executionId }] : [],
      }),
  );
  await page.route(`**/handoffs/${ID}/simple-auth`, (route) => {
    if (route.request().method() === "POST") {
      posts.push(route.request().postDataJSON());
      current = afterPost;
    }
    return route.fulfill({ json: current });
  });
  await page.route(`**/handoffs/${ID}/close`, (route) => {
    closes.push(route.request().postDataJSON());
    open = false;
    return route.fulfill({ json: { result: "CONTINUE", siteName: "정부24" } });
  });
  await page.goto(`/chat/${conversationId}`);
  const card = page
    .getByTestId("assistant-message")
    .last()
    .getByTestId("simple-auth-card");
  return { card, posts, closes, set: (next: object) => (current = next) };
}

test("간편인증 카드는 빠진 칸만 묻고 요청한 뒤 승인 기다림과 다시 묻는 까닭을 보인다 @both", async ({
  page,
}) => {
  await page.clock.install();
  await test.step("앱을 고르고 화면이 묻는 칸을 채워 인증을 요청하면 승인 기다림을 보이고, 승인되면 카드를 닫아 맡긴 일을 이어 간다", async () => {
    /** 칸과 앱 없이 요청하거나, 주민등록번호 뒷자리가 보이는 칸이거나, 승인 뒤 카드가 닫히지 않으면 깨진다(스펙 REQ16). */
    const { card, posts, closes, set } = await cardWith(page, FORM);
    // 대화를 열 때 이미 있던 카드는 접혀 있다
    await expect(card).toHaveAttribute("data-expanded", "false");
    await card.getByRole("button", { name: /정부24 간편인증하기/ }).click();
    await expect(card).toHaveAttribute("data-expanded", "true");
    // 간편인증 카드도 로그인 카드, 요청 카드와 같은 카드 틀을 쓴다(서비스 연결 스펙 REQ11).
    await expect(card).toHaveAttribute("data-card-frame", "");

    const request = card.getByRole("button", { name: "인증 요청" });
    await expect(request).toBeDisabled();
    // 선택지는 라디오를 감춘 단추 모양 이름표다. 이름표를 누르면 고른다
    await card.locator("label").filter({ hasText: "네이버" }).click();
    await expect(card.getByRole("radio", { name: "네이버" })).toBeChecked();
    await card.getByLabel("이름").fill("김합성");
    await card.getByLabel("생년월일").fill("900101");
    const rrn = card.getByLabel("주민등록번호 뒷자리");
    await expect(rrn).toHaveAttribute("type", "password");
    // 가린 칸을 다시 보이는 단추는 두지 않는다
    await expect(card.getByRole("button", { name: "보기" })).toHaveCount(0);
    await rrn.fill("1234567");
    await expect(request).toBeDisabled();
    await card.getByLabel("통신사").selectOption("KT");
    await request.click();

    await expect(card.getByRole("status")).toContainText(
      "휴대폰의 네이버 앱에서 승인해 주세요",
    );
    expect(posts).toEqual([
      {
        app: "app-naver",
        name: "김합성",
        birth: "900101",
        rrn_back: "1234567",
        carrier: "KT",
      },
    ]);
    await expect(
      card.getByRole("button", { name: "로그인을 마쳤어요" }),
    ).toBeVisible();

    // 승인을 기다리는 동안 다시 읽어 끝을 알아챈다
    set(DONE);
    await page.clock.runFor(POLL_MS);
    await expect(card).toContainText("본인 정보를 저장했어요");
    await page.clock.runFor(DONE_DELAY_MS);
    await expect(page.getByTestId("simple-auth-card")).toHaveCount(0);
    expect(closes).toEqual([{ outcome: "DONE" }]);
    await expect(page.getByTestId("assistant-message").last()).toContainText(
      "끝난 것은 아닐 수 있어요",
    );
  });

  await test.step("저장한 본인 정보가 있으면 빠진 칸만 묻고 그 칸만 보낸다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    /** 저장한 칸까지 다시 묻거나 보내면 깨진다(스펙 REQ17). */
    const missing = {
      ...FORM,
      apps: [],
      fields: [
        {
          kind: "phone",
          label: "휴대폰 번호",
          secret: false,
          options: [],
          saving: true,
          onceOptions: [],
        },
      ],
      saved: true,
      app: "네이버",
    };
    const { card, posts } = await cardWith(page, missing);
    await card.getByRole("button", { name: /정부24 간편인증하기/ }).click();
    await expect(card.getByTestId("simple-auth-saved")).toContainText(
      "빠진 것만 넣어 주세요",
    );
    await expect(card.getByRole("radio")).toHaveCount(0);
    await expect(card.getByRole("textbox")).toHaveCount(1);
    await expect(card.getByTestId("simple-auth-keep")).toContainText(
      "어느 사이트의 본인 확인에든 다시 써요",
    );
    await card.getByLabel("휴대폰 번호").fill("01012345678");
    await card.getByRole("button", { name: "인증 요청" }).click();
    await expect(card.getByRole("status")).toContainText("승인해 주세요");
    expect(posts).toEqual([{ phone: "01012345678" }]);
  });

  await test.step("인증 앱이 스무 개여도 카드가 가로로 넘치지 않고 모두 고를 수 있다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    /** 앱 단추가 줄을 바꾸지 않아 좁은 화면에서 잘리면 깨진다. */
    const apps = Array.from({ length: 20 }, (_, index) => ({
      id: `app-${index}`,
      name: `가짜인증 ${index}`,
    }));
    const { card } = await cardWith(page, { ...FORM, apps, fields: [] });
    await card.getByRole("button", { name: /정부24 간편인증하기/ }).click();
    await expect(card.getByRole("radio")).toHaveCount(20);
    await card.locator("label").filter({ hasText: "가짜인증 19" }).click();
    await expect(
      card.getByRole("radio", { name: "가짜인증 19" }),
    ).toBeChecked();
    expect(
      await page.evaluate(
        () => document.documentElement.scrollWidth <= window.innerWidth,
      ),
    ).toBe(true);
  });

  await test.step("보낸 뒤 화면이 다시 칸과 앱을 물으면 까닭을 알리고 가린 칸만 비운 채 다시 묻는다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    /** 다시 묻는 카드에 주민등록번호 뒷자리가 남아 있거나, 까닭 없이 같은 칸이 다시 보이면 깨진다(설계 「PR8 간편인증 카드」). */
    const { card, posts } = await cardWith(page, FORM, FORM);
    await card.getByRole("button", { name: /정부24 간편인증하기/ }).click();
    await card.locator("label").filter({ hasText: "네이버" }).click();
    await card.getByLabel("이름").fill("김합성");
    await card.getByLabel("생년월일").fill("900101");
    await card.getByLabel("주민등록번호 뒷자리").fill("1234567");
    await card.getByLabel("통신사").selectOption("KT");
    await card.getByRole("button", { name: "인증 요청" }).click();

    await expect(card.getByTestId("simple-auth-again")).toContainText(
      "화면이 정보를 다시 물어요",
    );
    expect(posts).toHaveLength(1);
    await expect(card.getByLabel("주민등록번호 뒷자리")).toHaveValue("");
    await expect(card.getByLabel("이름")).toHaveValue("김합성");
    await expect(card.getByRole("radio")).toHaveCount(2);
    await expect(
      card.getByRole("button", { name: "인증 요청" }),
    ).toBeDisabled();
  });

  await test.step("저장한 본인 정보로 이미 요청했으면 접지 않고 승인 기다림을 보이며 「그만할래요」 로 그만둔다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    /** 저장값으로 요청한 카드가 접힌 채 있거나 칸을 다시 묻거나 그만두기가 닫기를 보내지 않으면 깨진다(스펙 DECISION89). */
    const { card, closes } = await cardWith(page, { ...APPROVAL, saved: true });
    await expect(card).toHaveAttribute("data-expanded", "true");
    await expect(card.getByRole("status")).toContainText(
      "휴대폰의 네이버 앱에서 승인해 주세요",
    );
    await expect(card.getByRole("textbox")).toHaveCount(0);
    await card.getByRole("button", { name: "그만할래요" }).click();
    await expect(page.getByTestId("simple-auth-card")).toHaveCount(0);
    expect(closes).toEqual([{ outcome: "STOP" }]);
  });
});

test("대화에서 말한 인증 앱은 묻지 않고 어느 앱인지 알리며, 바꾸면 고른 앱을 보낸다 @both", async ({
  page,
}) => {
  const said = { ...FORM, app: "카카오톡", fields: [FORM.fields[0]] };

  await test.step("앱을 고르지 않아도 어느 앱으로 요청하는지 보이고, 앱 칸 없이 보낸다", async () => {
    /** 카드가 앱을 다시 묻거나, 어느 앱인지 알리지 않으면 깨진다. */
    const { card, posts } = await cardWith(page, said);
    await card.getByRole("button", { name: /정부24 간편인증하기/ }).click();
    await expect(card.getByTestId("simple-auth-said-app")).toContainText(
      "카카오톡으로 요청해요",
    );
    await expect(card.getByRole("radio")).toHaveCount(0);
    await card.getByLabel("이름").fill("가나다");
    await card.getByRole("button", { name: "인증 요청" }).click();
    await expect.poll(() => posts).toEqual([{ name: "가나다" }]);
  });

  await test.step("바꾸기를 누르면 말한 앱이 골라진 선택지가 펴지고, 다른 앱을 고르면 그 앱을 보낸다", async () => {
    const { card, posts } = await cardWith(page, said);
    await card.getByRole("button", { name: /정부24 간편인증하기/ }).click();
    await card.getByRole("button", { name: "인증 앱 바꾸기" }).click();
    await expect(card.getByRole("radio", { name: "카카오톡" })).toBeChecked();
    await card.getByText("네이버", { exact: true }).click();
    await card.getByLabel("이름").fill("가나다");
    await card.getByRole("button", { name: "인증 요청" }).click();
    await expect
      .poll(() => posts)
      .toEqual([{ app: "app-naver", name: "가나다" }]);
  });
});

test("간편인증 카드를 채우지 못하거나 승인받지 못하거나 닫기에 실패하면 다음에 할 일을 보인다 @both", async ({
  page,
}) => {
  await page.clock.install();
  await test.step("카드로 넣지 못하는 화면이면 「화면 열기」 로 원격 화면을 열고 「다 했어요」 로 마친다", async () => {
    /** 원격 화면이 저절로 열리거나 열 단추가 없거나 마침이 닫기를 보내지 않으면 깨진다. */
    const fake = await fakeScreen(page);
    const { card, closes } = await cardWith(page, {
      ...FORM,
      step: "SCREEN",
      apps: [],
      fields: [],
      tab: "ABC123",
    });
    await card.getByRole("button", { name: /정부24 간편인증하기/ }).click();
    await expect(card).toContainText("카드로 넣을 수 없어요");
    expect(await fake.opens()).toHaveLength(0);
    await card.getByRole("button", { name: "화면 열기" }).click();
    const screen = page.getByTestId("login-card-screen");
    await expect(screen).toBeVisible();
    await expect.poll(fake.opens).toHaveLength(1);
    // 접으면 초점은 다시 그려진 「화면 열기」 로 돌아간다
    await page.keyboard.press("Escape");
    await expect(screen).toHaveCount(0);
    await expect(card.getByRole("button", { name: "화면 열기" })).toBeFocused();
    await card.getByRole("button", { name: "화면 열기" }).click();
    await expect(screen).toBeVisible();
    await screen.getByRole("button", { name: "다 했어요" }).click();
    await expect(page.getByTestId("simple-auth-card")).toHaveCount(0);
    expect(closes).toEqual([{ outcome: "DONE" }]);
  });

  await test.step("승인을 받지 못했으면 다시 부탁하라고 알리고 칸 없이 「그만할래요」 만 둔다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    /** 승인 시간이 지난 카드에 칸이나 「인증 요청」 이 남으면 깨진다(설계 「PR8 간편인증 카드」 의 끝 표). */
    const { card } = await cardWith(page, {
      ...FORM,
      step: "EXPIRED",
      apps: [],
      fields: [],
      notice: "expired",
    });
    await card.getByRole("button", { name: /정부24 간편인증하기/ }).click();
    await expect(card).toContainText(
      "승인을 받지 못했어요. 다시 부탁해 주세요.",
    );
    await expect(card.getByRole("button", { name: "인증 요청" })).toHaveCount(
      0,
    );
    await expect(
      card.getByRole("button", { name: "그만할래요" }),
    ).toBeEnabled();
  });

  await test.step("요청이 갔는지 모르면 승인 기다림과 끝에서 요청했다고 하지 않고 휴대폰을 먼저 보라고 알린다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    /** 갔는지 모르는 요청을 다시 보내게 이끌거나 승인만 하면 된다고 보이면 깨진다. */
    const unsure = { ...APPROVAL, notice: "unsure" };
    const { card, posts, set } = await cardWith(page, unsure);
    await expect(card.getByRole("status")).toContainText(
      "요청이 갔는지 확인하지 못했어요",
    );
    set({ ...unsure, step: "EXPIRED" });
    await page.clock.runFor(POLL_MS);
    await expect(card).toContainText("휴대폰을 먼저 확인");
    await expect(card).not.toContainText("승인을 받지 못했어요");
    await expect(card.getByRole("button", { name: "인증 요청" })).toHaveCount(
      0,
    );
    expect(posts).toHaveLength(0);
  });

  await test.step("끝난 카드의 저절로 닫기가 실패하면 오류와 함께 다시 닫을 단추를 두고, 누르면 닫혀 이어 간다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    /** 닫기 요청이 한 번 실패한 뒤 끝난 카드에 누를 단추가 없어 맡긴 일을 이어 가지 못하면 깨진다. */
    const { card, closes } = await cardWith(page, DONE);
    let fail = true;
    await page.route(`**/handoffs/${ID}/close`, (route) => {
      if (!fail) return route.fallback();
      fail = false;
      return route.fulfill({
        status: 500,
        json: { code: "INTERNAL_ERROR", message: "" },
      });
    });
    await expect(card).toContainText("본인 정보를 저장했어요");
    await page.clock.runFor(DONE_DELAY_MS);
    const again = card.getByRole("button", { name: "다 했어요" });
    await expect(again).toBeVisible();
    await expect(
      card.getByRole("button", { name: "그만할래요" }),
    ).toBeVisible();
    await again.click();
    await expect(page.getByTestId("simple-auth-card")).toHaveCount(0);
    expect(closes).toEqual([{ outcome: "DONE" }]);
  });
});
