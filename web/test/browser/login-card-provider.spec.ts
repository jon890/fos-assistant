import type { Page } from "@playwright/test";
import { expect, test } from "./fixtures.ts";
import { ID, STATE, cardWithLogin } from "./login-card-fixture.ts";
import { fakeScreen } from "./fake-screen.ts";
import { openSheet } from "./login-input.ts";

/** 간편 로그인 선택지 「모모」 의 번호다. */
const MOMO = "0123456789abcdef";

test("사이트 칸과 간편 로그인 단추를 함께 보이고, 간편 로그인을 고르면 고른 번호를 보내 계정 로그인 칸을 보인다 @both", async ({
  page,
}) => {
  const providers = [
    { id: MOMO, name: "모모", label: "모모로 로그인" },
    {
      id: "fedcba9876543210",
      name: "카카오",
      label: "카카오로 로그인",
      site: "kakao.com",
    },
  ];
  const { card } = await cardWithLogin(
    page,
    { ...STATE, providers, provider: null },
    [],
  );
  const choices = card.getByTestId("login-card-options");
  await expect(choices).toBeVisible();
  // 묻는 단계 없이 칸과 "또는" 아래 간편 로그인 단추가 함께 보인다(스펙 DECISION64)
  await expect(card.getByLabel("아이디")).toBeVisible();
  await expect(choices).toContainText("또는");
  // 아이콘 글자는 화면 읽기에서 감추므로 단추 이름으로 본다
  await expect(choices.getByRole("button")).toHaveCount(2);
  await expect(choices.getByRole("button").first()).toHaveAccessibleName(
    "모모로 계속",
  );
  await expect(choices.getByRole("button").last()).toHaveAccessibleName(
    "카카오로 계속",
  );
  // 사이트는 네이버지만 간편 로그인 아이콘은 제공자 도메인의 K다.
  await expect(
    choices.getByRole("button").last().getByTestId("service-icon"),
  ).toHaveText("K");

  const again = card;
  const methods: unknown[] = [];
  await page.route(`**/handoffs/${ID}/login/method`, (route) => {
    methods.push(route.request().postDataJSON());
    return route.fulfill({
      json: {
        ...STATE,
        site: "naver.com",
        providers: [],
        provider: {
          site: "momo-id.net",
          siteName: "momo-id.net",
          name: "모모",
        },
        tab: "POP1",
      },
    });
  });
  await again
    .getByTestId("login-card-options")
    .getByRole("button", { name: "모모로 계속" })
    .click();

  await expect(again.getByTestId("login-card-provider")).toHaveText(
    "모모 계정으로 로그인",
  );
  await expect(again.getByLabel("아이디")).toBeVisible();
  await expect(again.getByTestId("login-card-options")).toHaveCount(0);
  expect(methods).toEqual([{ id: MOMO }]);
});

test("고른 서비스의 주소인지 확인하지 못한 화면이면 카드와 휴대폰 입력창에 실제 도메인을 보인다 @both", async ({
  page,
}, info) => {
  const provider = {
    site: "example.org",
    siteName: "example.org",
    name: "카카오",
  };
  const { card } = await cardWithLogin(
    page,
    {
      ...STATE,
      fields: ["username", "password"],
      provider: { ...provider, confirmSite: true },
    },
    [],
  );
  const address = card.getByTestId("login-card-provider-address");
  await expect(card.getByTestId("login-card-provider")).toHaveText(
    "카카오 계정으로 로그인",
  );
  await expect(address).toContainText("실제 주소: example.org");
  if (info.project.name.includes("mobile")) {
    const sheet = await openSheet(page, card, "비밀번호");
    await expect(
      sheet.getByTestId("login-card-provider-address"),
    ).toContainText("실제 주소: example.org");
  }
});

test("고른 서비스의 주소인지 확인하지 못한 정보 제공 동의면 실제 도메인을 동의 단추보다 먼저 보인다 @both", async ({
  page,
}) => {
  const { card } = await cardWithLogin(
    page,
    {
      ...STATE,
      step: "CONSENT",
      fields: [],
      provider: {
        site: "example.org",
        siteName: "example.org",
        name: "카카오",
        confirmSite: true,
      },
      consent: { items: ["이름"], allow: MOMO },
    },
    [],
  );
  const address = card.getByTestId("login-card-provider-address");
  await expect(address).toContainText("실제 주소: example.org");
  const allow = card.getByRole("button", { name: "동의하고 계속" });
  await expect(allow).toBeVisible();
  const [line, button] = [
    await address.boundingBox(),
    await allow.boundingBox(),
  ];
  expect(line!.y + line!.height).toBeLessThanOrEqual(button!.y);
});

test("고른 서비스의 주소로 확인한 화면이면 실제 도메인 줄을 보이지 않는다", async ({
  page,
}) => {
  const { card } = await cardWithLogin(
    page,
    {
      ...STATE,
      provider: { site: "kakao.com", siteName: "카카오", name: "카카오" },
    },
    [],
  );
  await expect(card.getByTestId("login-card-provider")).toBeVisible();
  await expect(card.getByTestId("login-card-provider-address")).toHaveCount(0);
});

test("기억한 간편 로그인이면 선택지 없이 한 번만 고르며 응답 전에 「모모 로그인을 확인했어요」 한 줄로 접고, 서버가 선택지를 돌려주면 선택지를 보인다 @both", async ({
  page,
}) => {
  const methods: unknown[] = [];
  let release = () => {};
  const held = new Promise<void>((resolve) => {
    release = resolve;
  });
  await page.route(`**/handoffs/${ID}/login/method`, async (route) => {
    methods.push(route.request().postDataJSON());
    await held;
    // 화면에 같은 글의 단추가 없어 서버가 선택지를 다시 돌려준다
    return route.fulfill({
      json: {
        ...STATE,
        providers: [
          { id: "00112233aabbccdd", name: "Zeta", label: "Continue with Zeta" },
        ],
        method: null,
      },
    });
  });
  const { card } = await cardWithLogin(
    page,
    { ...STATE, method: { id: MOMO, name: "모모", label: "모모로 로그인" } },
    [],
  );

  // 펼치자마자 기억한 방식을 고르고, 응답을 기다리는 동안 카드는 그 제공자의 한 줄로 접힌다(in-chat-login 설계 「PR11 접힌 줄과 서버 단계」)
  await expect(card.getByTestId("login-card-working")).toContainText(
    "모모 로그인을 확인했어요. 로그인해 볼게요.",
  );
  await expect(card.getByTestId("login-card-options")).toHaveCount(0);
  await expect(card.getByLabel("아이디")).toHaveCount(0);
  await expect.poll(() => methods).toEqual([{ id: MOMO }]);
  release();

  const choices = card.getByTestId("login-card-options");
  await expect(choices.getByRole("button")).toHaveCount(1);
  await expect(choices.getByRole("button")).toHaveAccessibleName("Zeta로 계속");
  await expect(card.getByTestId("login-card-method")).toHaveCount(0);
  expect(methods).toHaveLength(1);
});

test("기억한 간편 로그인을 고르는 요청이 실패하면 다시 누를 단추를 보인다 @both", async ({
  page,
}) => {
  let calls = 0;
  await page.route(`**/handoffs/${ID}/login/method`, (route) => {
    calls += 1;
    return calls === 1
      ? route.fulfill({
          status: 409,
          json: { code: "BROWSER_LOGIN_BUSY", message: "busy" },
        })
      : route.fulfill({
          json: {
            ...STATE,
            providers: [],
            provider: {
              site: "momo-id.net",
              siteName: "momo-id.net",
              name: "모모",
            },
            tab: "POP1",
          },
        });
  });
  const { card } = await cardWithLogin(
    page,
    { ...STATE, method: { id: MOMO, name: "모모", label: "모모로 로그인" } },
    [],
  );

  await card.getByRole("button", { name: "모모로 다시 로그인" }).click();

  await expect(card.getByTestId("login-card-provider")).toHaveText(
    "모모 계정으로 로그인",
  );
  expect(calls).toBe(2);
});

test("기억한 간편 로그인이 있어도 접힌 카드는 고르지 않고, 펼친 뒤에 한 번 고른다 @both", async ({
  page,
}) => {
  await page.addInitScript(() => {
    const fetch = window.fetch;
    window.fetch = (input, init) => {
      const url = input instanceof Request ? input.url : String(input);
      if (url.endsWith("/login/method")) {
        const card = document.querySelector<HTMLElement>(
          '[data-testid="login-card"]',
        );
        if (card) card.dataset.expandedAtMethodRequest = card.dataset.expanded;
      }
      return fetch(input, init);
    };
  });
  const methods: unknown[] = [];
  await page.route(`**/handoffs/${ID}/login/method`, (route) => {
    methods.push(route.request().postDataJSON());
    return route.fulfill({
      json: {
        ...STATE,
        providers: [],
        provider: {
          site: "momo-id.net",
          siteName: "momo-id.net",
          name: "모모",
        },
        tab: "POP1",
      },
    });
  });
  const { card } = await cardWithLogin(
    page,
    { ...STATE, method: { id: MOMO, name: "모모", label: "모모로 로그인" } },
    [],
    false,
  );
  // 저장된 방식이 담긴 상태를 받아도 접힌 카드에서는 간편 로그인을 고르지 않는다
  await expect(card).toHaveAttribute("data-expanded", "false");
  expect(methods).toEqual([]);

  await card.getByRole("button", { name: "로그인하기" }).click();

  await expect(card.getByTestId("login-card-provider")).toHaveText(
    "모모 계정으로 로그인",
  );
  await expect(card).toHaveAttribute("data-expanded-at-method-request", "true");
  expect(methods).toEqual([{ id: MOMO }]);
});

test("펼친 카드가 기억한 간편 로그인을 고른 결과가 칸을 알아보지 못하는 화면이어도 원격 화면을 저절로 열지 않는다 @both", async ({
  page,
}) => {
  const fake = await fakeScreen(page);
  const methods: unknown[] = [];
  await page.route(`**/handoffs/${ID}/login/method`, (route) => {
    methods.push(route.request().postDataJSON());
    return route.fulfill({
      json: {
        ...STATE,
        step: "UNKNOWN",
        fields: [],
        providers: [],
        method: null,
        tab: "POP1",
      },
    });
  });
  const { card } = await cardWithLogin(
    page,
    { ...STATE, method: { id: MOMO, name: "모모", label: "모모로 로그인" } },
    [],
  );

  const direct = card.getByRole("button", { name: "화면 열기" });
  await expect(direct).toBeVisible();
  expect(methods).toEqual([{ id: MOMO }]);
  await expect(page.getByTestId("login-card-screen")).toHaveCount(0);
  expect(await fake.opens()).toHaveLength(0);

  await direct.click();
  await expect(page.getByTestId("login-card-screen")).toBeVisible();
  await expect.poll(fake.opens).toHaveLength(1);
});

/** Google 계정으로 LinkedIn 에 로그인하는 중 제공자 화면에 멈춘 카드다. 서버는 두 단계에 큰 화면 단추(`primary`)를 준다. */
const PROVIDER_STEP = {
  ...STATE,
  site: "linkedin.com",
  siteName: "LinkedIn",
  fields: [],
  provider: { site: "google.com", siteName: "Google", name: "Google" },
  screen: "primary",
};
const ALLOW = "a1a1a1a1a1a1a1a1";

test("제공자의 정보 제공 동의 화면이면 접힌 카드를 펼쳐 알려 줄 정보와 「동의하고 계속」 을 보이고, 사람이 누를 때만 허용 단추 번호를 보낸다 @both", async ({
  page,
}) => {
  // 2초마다 다시 읽기가 단추 응답 뒤에 끼어 카드를 되돌리지 않게 시계를 멈춰 둔다
  await page.clock.install();
  const consent = {
    ...PROVIDER_STEP,
    step: "CONSENT",
    consent: { items: ["이름", "이메일 주소"], allow: ALLOW },
  };
  const { card } = await cardWithLogin(page, consent, []);
  const actions: unknown[] = [];
  await page.route(`**/handoffs/${ID}/login/action`, (route) => {
    actions.push(route.request().postDataJSON());
    return route.fulfill({
      json: { ...PROVIDER_STEP, step: "JUDGING", screen: "secondary" },
    });
  });

  await expect(card.getByTestId("login-card-consent")).toContainText(
    "Google 계정의 아래 정보를 LinkedIn에 알려 줘도 될까요?",
  );
  await expect(
    card.getByTestId("login-card-consent-items").getByRole("listitem"),
  ).toHaveText(["이름", "이메일 주소"]);
  await expect(card).toContainText("알려 줄 정보를 확인해 주세요");
  // 서버가 큰 화면 단추로 보내도 카드로 할 수 있으니 「화면 열기」 는 맨 아래 작은 글 단추다
  const screenButtons = card.getByRole("button", {
    name: "화면 열기",
  });
  await expect(screenButtons).toHaveCount(1);
  await expect(screenButtons).toHaveClass(/underline/);
  await expect(card.getByRole("button", { name: "그만할래요" })).toBeVisible();
  // 사람이 누르기 전에는 허용 단추를 누르라고 보내지 않는다
  expect(actions).toEqual([]);

  await card.getByRole("button", { name: "동의하고 계속" }).click();

  await expect(card.getByTestId("login-card-judging")).toBeVisible();
  await expect(card.getByTestId("login-card-consent")).toHaveCount(0);
  expect(actions).toEqual([{ action: ALLOW }]);
});

test("계정 고르기 화면이면 화면의 계정 글을 단추로 보이고, 처음 쓰는 앱의 정보 제공 안내도 함께 보이며 고른 항목 번호만 보낸다 @both", async ({
  page,
}) => {
  await page.clock.install();
  const accounts = [
    { id: "b1b1b1b1b1b1b1b1", texts: ["홍길동", "hong@example.com"] },
    { id: "c2c2c2c2c2c2c2c2", texts: ["홍길동", "gildong.work@example.com"] },
  ];
  const informed = {
    ...PROVIDER_STEP,
    step: "ACCOUNT",
    consent: { items: ["이름", "프로필 사진"], allow: null },
    accounts,
  };
  const { card } = await cardWithLogin(page, informed, []);
  const actions: unknown[] = [];
  await page.route(`**/handoffs/${ID}/login/action`, (route) => {
    actions.push(route.request().postDataJSON());
    return route.fulfill({
      json: { ...PROVIDER_STEP, step: "JUDGING", screen: "secondary" },
    });
  });

  const list = card.getByTestId("login-card-accounts");
  await expect(list).toContainText(
    "계정을 고르면 Google 계정의 아래 정보를 LinkedIn에 알려 줘요",
  );
  await expect(list.getByRole("listitem")).toHaveText(["이름", "프로필 사진"]);
  await expect(card).toContainText("로그인할 계정을 골라 주세요");
  const buttons = list.getByRole("button");
  await expect(buttons).toHaveText([
    "홍길동hong@example.com",
    "홍길동gildong.work@example.com",
  ]);
  // 동의 안내만 있고 허용 단추가 없으니 「동의하고 계속」 은 없다
  await expect(card.getByRole("button", { name: "동의하고 계속" })).toHaveCount(
    0,
  );
  await expect(card.getByRole("button", { name: "화면 열기" })).toHaveClass(
    /underline/,
  );
  expect(actions).toEqual([]);

  await buttons.last().click();

  await expect(card.getByTestId("login-card-judging")).toBeVisible();
  expect(actions).toEqual([{ action: "c2c2c2c2c2c2c2c2" }]);
});

test("허용 단추가 없는 동의 단계면 접힌 카드를 펼쳐 화면에서 직접 동의하라는 안내와 알려 줄 정보를 보이고, 큰 「화면 열기」 를 둔다 @both", async ({
  page,
}) => {
  await page.clock.install();
  const { card } = await cardWithLogin(
    page,
    {
      ...PROVIDER_STEP,
      step: "CONSENT",
      consent: { items: ["이름", "이메일 주소"], allow: null },
    },
    [],
  );

  // 사람이 원격 화면에서 동의해야 하는 단계라 접힌 카드도 펼친다
  await expect(card).toHaveAttribute("data-expanded", "true");
  await expect(card).toContainText("화면에서 직접 동의해 주세요");
  await expect(card).not.toContainText("알려 줄 정보를 확인해 주세요");
  const notice = card.getByTestId("login-card-consent-notice");
  await expect(notice).toContainText(
    "화면에서 동의하면 Google 계정의 아래 정보를 LinkedIn에 알려 줘요",
  );
  await expect(notice.getByRole("listitem")).toHaveText([
    "이름",
    "이메일 주소",
  ]);
  await expect(card.getByRole("button", { name: "동의하고 계속" })).toHaveCount(
    0,
  );
  await expect(card.getByRole("button", { name: "화면 열기" })).not.toHaveClass(
    /underline/,
  );
});

test("서버가 동의 안내 없이 계정 항목만 주면 안내 없이 목록만 보이고, 고를 항목이 없는 단계는 큰 「화면 열기」 로 둔다 @both", async ({
  page,
}) => {
  await page.clock.install();
  const accounts = [{ id: "d3d3d3d3d3d3d3d3", texts: ["hong@example.com"] }];
  const { card } = await cardWithLogin(
    page,
    { ...PROVIDER_STEP, step: "ACCOUNT", accounts },
    [],
  );

  const list = card.getByTestId("login-card-accounts");
  await expect(list.getByRole("button")).toHaveText(["hong@example.com"]);
  await expect(list.getByRole("listitem")).toHaveCount(0);
  await expect(list).not.toContainText("알려 줘요");

  // 다시 읽은 상태가 허용 단추 없는 동의 단계면 카드로 할 수 없어 큰 단추로 돌아간다
  await page.route(`**/handoffs/${ID}/login`, (route) =>
    route.fulfill({
      json: {
        ...PROVIDER_STEP,
        step: "CONSENT",
        consent: { items: ["이름"], allow: null },
      },
    }),
  );
  await page.clock.runFor(2_100);
  await expect(card.getByTestId("login-card-accounts")).toHaveCount(0);
  await expect(card.getByTestId("login-card-consent")).toHaveCount(0);
  await expect(card.getByTestId("login-card-consent-notice")).toContainText(
    "화면에서 동의하면",
  );
  await expect(card.getByRole("button", { name: "화면 열기" })).not.toHaveClass(
    /underline/,
  );
});

test("고른 간편 로그인 단추를 누르지 못하면 화면을 읽는 동안 그 이름의 안내와 큰 「화면 열기」 만 보이고, 다 읽으면 칸과 선택지를 다시 보이며, 인증번호 단계면 할 일도 함께 알리고, 다시 읽은 카드에 안내가 없으면 지운다 @both", async ({
  page,
}) => {
  const providers = [
    { id: MOMO, name: "네이버", label: "네이버로 로그인" },
    { id: "fedcba9876543210", name: "카카오", label: "카카오로 로그인" },
  ];
  const { card } = await cardWithLogin(page, { ...STATE, providers }, []);
  const notice = { unpressed: "네이버", screen: "primary" };
  const reading = { ...STATE, ...notice, step: "JUDGING", fields: [] };
  let current: object = reading;
  await page.route(`**/handoffs/${ID}/login/method`, (route) =>
    route.fulfill({ json: reading }),
  );
  await page.route(`**/handoffs/${ID}/login`, (route) =>
    route.fulfill({ json: current }),
  );

  await card.getByRole("button", { name: "네이버로 계속" }).click();

  const text = card.getByTestId("login-card-text");
  await expect(text).toHaveText(
    "네이버 단추를 누르지 못했어요. 화면을 열어 직접 로그인해 주세요.",
  );
  await expect(text).toHaveAttribute("role", "alert");
  await expect(card.getByTestId("login-card-judging")).toBeVisible();
  await expect(card.getByLabel("아이디")).toHaveCount(0);
  await expect(card.getByTestId("login-card-options")).toHaveCount(0);
  await expect(card.getByRole("button", { name: "화면 열기" })).toHaveCount(1);

  // 지금 로그인 탭을 다 읽으면 안내를 둔 채 칸과 선택지를 다시 보인다
  current = { ...STATE, ...notice, providers };
  await expect(card.getByLabel("아이디")).toBeVisible();
  await expect(card.getByTestId("login-card-judging")).toHaveCount(0);
  await expect(text).toBeVisible();
  await expect(
    card.getByTestId("login-card-options").getByRole("button"),
  ).toHaveCount(2);
  const open = card.getByRole("button", { name: "화면 열기" });
  await expect(open).toHaveCount(1);
  // 작은 글 단추가 아니라 카드 폭을 채우는 큰 단추다
  const wide = await open.boundingBox();
  const option = await card
    .getByRole("button", { name: "카카오로 계속" })
    .boundingBox();
  expect(wide?.width).toBe(option?.width);

  // 카드를 다시 읽어도 안내가 남는다
  await page.waitForResponse(`**/handoffs/${ID}/login`);
  await expect(text).toBeVisible();

  // 다시 읽은 화면이 인증번호 단계여도 안내는 한 번만 보이고, 머리 띠는 지금 할 일을 알린다
  current = { ...STATE, ...notice, step: "CODE", fields: ["code"] };
  await expect(card).toContainText("문자로 받은 인증번호를 넣어 주세요");
  await expect(card.getByText("네이버 단추를 누르지 못했어요")).toHaveCount(1);

  current = { ...STATE, providers };
  await expect(text).toHaveCount(0);
  await expect(open).toBeVisible();
});

for (const { name, moved, site } of [
  {
    name: "로그인 탭이 다른 사이트로 옮겨 가면",
    moved: { site: "other-login.com", siteName: "other-login.com" },
    site: "other-login.com",
  },
  {
    name: "간편 로그인의 계정 화면으로 바뀌면",
    moved: {
      provider: { site: "momo-id.net", siteName: "모모", name: "모모" },
    },
    site: "momo-id.net",
  },
])
  test(`${name} 넣던 비밀번호를 비우고 아이디만 남기며, 다시 낸 값에는 새 사이트를 함께 보낸다 @both`, async ({
    page,
  }) => {
    const { card, posts } = await cardWithLogin(page, STATE, []);
    let current: object = STATE;
    let reads = 0;
    await page.route(`**/handoffs/${ID}/login`, (route) => {
      if (route.request().method() === "POST") return route.fallback();
      reads += 1;
      return route.fulfill({ json: current });
    });
    // 좁은 화면은 전체 화면 입력창에서 넣는다
    const narrow = (page.viewportSize()?.width ?? 1280) < 1024;
    const inputs = narrow ? await openSheet(page, card, "아이디") : card;
    await inputs.getByLabel("아이디").fill("fos-test-user");
    await inputs
      .getByLabel("비밀번호", { exact: true })
      .fill("fos-test-secret-Wb1");

    // 같은 사이트의 화면을 다시 읽는 동안은 넣던 값을 지우지 않는다
    current = { ...STATE, step: "JUDGING", fields: [] };
    const before = reads;
    await expect.poll(() => reads).toBeGreaterThan(before + 1);
    current = STATE;
    await expect(card.getByLabel("비밀번호", { exact: true })).toHaveValue(
      "fos-test-secret-Wb1",
    );

    current = { ...STATE, ...moved };
    await expect(card.getByLabel("비밀번호", { exact: true })).toHaveValue("");
    await expect(card.getByLabel("아이디")).toHaveValue("fos-test-user");
    expect(posts).toEqual([]);

    const again = narrow ? await openSheet(page, card, "비밀번호") : card;
    await again
      .getByLabel("비밀번호", { exact: true })
      .fill("fos-test-secret-Wb2");
    await again.getByLabel("비밀번호", { exact: true }).press("Enter");
    await expect
      .poll(() => posts)
      .toEqual([
        { username: "fos-test-user", password: "fos-test-secret-Wb2", site },
      ]);
  });

/** 서버가 화면의 주소를 한 번 읽지 못해 칸은 있고 사이트가 빈 글인 카드다. */
const UNKNOWN_SITE = { ...STATE, site: "", siteName: "" };

/** 카드에 아이디와 비밀번호를 넣고, 뒤이어 읽는 카드를 바꾸는 함수를 준다. */
async function typedCard(page: Page, first: object) {
  const { card, posts } = await cardWithLogin(page, first, []);
  let current: object = first;
  let reads = 0;
  await page.route(`**/handoffs/${ID}/login`, (route) => {
    if (route.request().method() === "POST") return route.fallback();
    reads += 1;
    return route.fulfill({ json: current });
  });
  const narrow = (page.viewportSize()?.width ?? 1280) < 1024;
  const inputs = narrow ? await openSheet(page, card, "아이디") : card;
  await inputs.getByLabel("아이디").fill("fos-test-user");
  const password = inputs.getByLabel("비밀번호", { exact: true });
  await password.fill("fos-test-secret-Wb1");
  const show = async (next: object) => {
    current = next;
    const before = reads;
    await expect.poll(() => reads).toBeGreaterThan(before + 1);
  };
  return { card, posts, password, show };
}

test("같은 사이트의 카드 사이에 사이트를 모르는 카드가 끼어도 넣던 비밀번호를 남긴다 @both", async ({
  page,
}) => {
  const { card, show } = await typedCard(page, STATE);
  const kept = card.getByLabel("비밀번호", { exact: true });

  await show(UNKNOWN_SITE);
  await expect(kept).toHaveValue("fos-test-secret-Wb1");
  await show(STATE);
  await expect(kept).toHaveValue("fos-test-secret-Wb1");
});

test("사이트를 모르는 카드를 거쳐 다른 사이트의 카드로 바뀌면 앞 사이트에서 넣던 비밀번호를 비운다 @both", async ({
  page,
}) => {
  const { card, posts, show } = await typedCard(page, STATE);

  await show(UNKNOWN_SITE);
  await show({
    ...STATE,
    site: "other-login.com",
    siteName: "other-login.com",
  });

  await expect(card.getByLabel("비밀번호", { exact: true })).toHaveValue("");
  await expect(card.getByLabel("아이디")).toHaveValue("fos-test-user");
  expect(posts).toEqual([]);
});

test("사이트를 모르는 카드가 보이는 동안 보내면 값을 넣던 카드의 사이트를 함께 보내 서버가 비교하게 한다 @both", async ({
  page,
}) => {
  const { posts, password, show } = await typedCard(page, STATE);

  await show(UNKNOWN_SITE);
  await password.press("Enter");

  await expect
    .poll(() => posts)
    .toEqual([
      {
        username: "fos-test-user",
        password: "fos-test-secret-Wb1",
        site: STATE.site,
      },
    ]);
});

test("처음부터 사이트를 모르는 카드면 값을 보내지 않고, 사이트를 알게 되면 넣던 값을 그 사이트와 함께 보낸다 @both", async ({
  page,
}) => {
  const { posts, password, show } = await typedCard(page, UNKNOWN_SITE);

  await password.press("Enter");
  await show(UNKNOWN_SITE);
  expect(posts).toEqual([]);

  await show(STATE);
  await password.press("Enter");
  await expect
    .poll(() => posts)
    .toEqual([
      {
        username: "fos-test-user",
        password: "fos-test-secret-Wb1",
        site: STATE.site,
      },
    ]);
});
