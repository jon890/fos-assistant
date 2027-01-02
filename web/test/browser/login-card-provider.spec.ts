import type { Locator, Page } from "@playwright/test";
import { expect, test } from "./fixtures.ts";
import {
  ID,
  POLL_MS,
  STATE,
  cardWithLogin,
  serveState,
} from "./login-card-fixture.ts";
import { fakeScreen } from "./fake-screen.ts";
import { enterLogin, openSheet } from "./login-input.ts";

/** 간편 로그인 선택지 「모모」 의 번호다. */
const MOMO = "0123456789abcdef";

/** 간편 로그인을 고른 뒤 그 제공자의 계정 화면이 뜬 상태다. */
const MOMO_ACCOUNT = {
  ...STATE,
  providers: [],
  provider: { site: "momo-id.net", siteName: "momo-id.net", name: "모모" },
  tab: "POP1",
};

test("사이트 칸과 간편 로그인 단추를 함께 보이고, 고르면 그 번호를 보내 계정 로그인 칸을 보이며, 단추를 누르지 못했으면 알리고 칸과 선택지를 다시 보인다 @both", async ({
  page,
}) => {
  await page.clock.install();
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
  const show = await serveState(page, { ...STATE, providers });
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

  const methods: unknown[] = [];
  await page.route(`**/handoffs/${ID}/login/method`, (route) => {
    methods.push(route.request().postDataJSON());
    return route.fulfill({ json: MOMO_ACCOUNT });
  });
  await card
    .getByTestId("login-card-options")
    .getByRole("button", { name: "모모로 계속" })
    .click();

  await expect(card.getByTestId("login-card-provider")).toHaveText(
    "모모 계정으로 로그인",
  );
  await expect(card.getByLabel("아이디")).toBeVisible();
  await expect(card.getByTestId("login-card-options")).toHaveCount(0);
  expect(methods).toEqual([{ id: MOMO }]);

  await test.step("고른 단추를 누르지 못하면 안내와 큰 「화면 열기」 를 보이고, 다시 읽은 카드에 안내가 없으면 지운다", async () => {
    await show({ ...STATE, providers });
    // 누른 뒤 처음 다시 읽는 동안은 화면을 읽는 중이다
    let judging = true;
    const notice = {
      unpressed: "모모",
      unpressedReason: "PRESS_UNCONFIRMED",
      screen: "primary",
    };
    const reading = { ...STATE, ...notice, step: "JUDGING", fields: [] };
    await page.route(`**/handoffs/${ID}/login/method`, (route) =>
      route.fulfill({ json: reading }),
    );
    await page.route(`**/handoffs/${ID}/login`, (route) =>
      judging ? route.fulfill({ json: reading }) : route.fallback(),
    );
    await card.getByRole("button", { name: "모모로 계속" }).click();

    const text = card.getByTestId("login-card-text");
    await expect(text).toHaveText(
      "모모 로그인 버튼을 눌렀는지 확인하지 못했어요. 화면을 열어 직접 로그인해 주세요.",
    );
    await expect(text).toHaveAttribute("role", "alert");
    await expect(card.getByTestId("login-card-judging")).toBeVisible();
    await expect(card.getByLabel("아이디")).toHaveCount(0);
    await expect(card.getByTestId("login-card-options")).toHaveCount(0);
    await expect(card.getByRole("button", { name: "화면 열기" })).toHaveCount(
      1,
    );

    // 지금 로그인 탭을 다 읽으면 안내를 둔 채 칸과 선택지를 다시 보인다
    judging = false;
    await show({ ...STATE, ...notice, providers });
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
    await show({ ...STATE, ...notice, providers });
    await expect(text).toBeVisible();

    // 다시 읽은 화면이 인증번호 단계여도 안내는 한 번만 보이고, 머리 띠는 지금 할 일을 알린다
    await show({ ...STATE, ...notice, step: "CODE", fields: ["code"] });
    await expect(card).toContainText("문자로 받은 인증번호를 넣어 주세요");
    await expect(
      card.getByText("모모 로그인 버튼을 눌렀는지 확인하지 못했어요"),
    ).toHaveCount(1);

    await show({ ...STATE, providers });
    await expect(text).toHaveCount(0);
    await expect(open).toBeVisible();
  });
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

test("기억한 간편 로그인은 접힌 카드에서 고르지 않고 펼치면 한 번만 고르며, 실패하면 다시 누를 단추를, 칸을 알아보지 못하면 저절로 열지 않는 「화면 열기」 를 보인다 @both", async ({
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
  const fake = await fakeScreen(page);
  const methods: unknown[] = [];
  let answer: () => Promise<{ status?: number; json: object }>;
  await page.route(`**/handoffs/${ID}/login/method`, async (route) => {
    methods.push(route.request().postDataJSON());
    return route.fulfill(await answer());
  });
  const { card } = await cardWithLogin(
    page,
    { ...STATE, method: { id: MOMO, name: "모모", label: "모모로 로그인" } },
    [],
    false,
  );
  const expand = card.getByRole("button", { name: "로그인하기" });

  await test.step("접힌 카드는 고르지 않고, 펼치면 한 번 골라 응답 전에 한 줄로 접는다", async () => {
    await expect(card).toHaveAttribute("data-expanded", "false");
    expect(methods).toEqual([]);
    let release = () => {};
    const held = new Promise<void>((resolve) => (release = resolve));
    // 화면에 같은 글의 단추가 없어 서버가 선택지를 다시 돌려준다
    const zeta = {
      id: "00112233aabbccdd",
      name: "Zeta",
      label: "Continue with Zeta",
    };
    answer = async () => {
      await held;
      return { json: { ...STATE, providers: [zeta], method: null } };
    };
    await expand.click();
    // 응답을 기다리는 동안 카드는 그 제공자의 한 줄로 접힌다(in-chat-login 설계 「PR11 접힌 줄과 서버 단계」)
    await expect(card.getByTestId("login-card-working")).toContainText(
      "모모 로그인을 확인했어요. 로그인해 볼게요.",
    );
    await expect(card.getByTestId("login-card-options")).toHaveCount(0);
    await expect(card.getByLabel("아이디")).toHaveCount(0);
    await expect.poll(() => methods).toEqual([{ id: MOMO }]);
    await expect(card).toHaveAttribute(
      "data-expanded-at-method-request",
      "true",
    );
    release();

    const choices = card.getByTestId("login-card-options");
    await expect(choices.getByRole("button")).toHaveCount(1);
    await expect(choices.getByRole("button")).toHaveAccessibleName(
      "Zeta로 계속",
    );
    await expect(card.getByTestId("login-card-method")).toHaveCount(0);
    expect(methods).toHaveLength(1);
  });

  await test.step("고르는 요청이 실패하면 다시 누를 단추를 보인다", async () => {
    methods.length = 0;
    answer = async () =>
      methods.length === 1
        ? { status: 409, json: { code: "BROWSER_LOGIN_BUSY", message: "busy" } }
        : { json: MOMO_ACCOUNT };
    await page.reload();
    await expand.click();
    await card.getByRole("button", { name: "모모로 다시 로그인" }).click();
    await expect(card.getByTestId("login-card-provider")).toHaveText(
      "모모 계정으로 로그인",
    );
    expect(methods).toHaveLength(2);
  });

  await test.step("고른 결과가 칸을 알아보지 못하는 화면이어도 원격 화면을 저절로 열지 않는다", async () => {
    methods.length = 0;
    answer = async () => ({
      json: {
        ...STATE,
        step: "UNKNOWN",
        fields: [],
        providers: [],
        method: null,
        tab: "POP1",
      },
    });
    await page.reload();
    await expand.click();
    const direct = card.getByRole("button", { name: "화면 열기" });
    await expect(direct).toBeVisible();
    expect(methods).toEqual([{ id: MOMO }]);
    await expect(page.getByTestId("login-card-screen")).toHaveCount(0);
    expect(await fake.opens()).toHaveLength(0);

    await direct.click();
    await expect(page.getByTestId("login-card-screen")).toBeVisible();
    await expect.poll(fake.opens).toHaveLength(1);
  });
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

test("제공자의 동의와 계정 고르기 단계는 접힌 카드를 펼쳐 알려 줄 정보와 고를 항목을 보이고, 사람이 누를 때만 그 번호를 보내며, 카드로 할 수 없으면 큰 「화면 열기」 를 둔다 @both", async ({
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
  const show = await serveState(page, consent);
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

  await test.step("계정 고르기는 화면의 계정 글을 단추로 보이고 고른 항목 번호만 보낸다", async () => {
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
    actions.length = 0;
    await show(informed);

    const list = card.getByTestId("login-card-accounts");
    await expect(list).toContainText(
      "계정을 고르면 Google 계정의 아래 정보를 LinkedIn에 알려 줘요",
    );
    await expect(list.getByRole("listitem")).toHaveText([
      "이름",
      "프로필 사진",
    ]);
    await expect(card).toContainText("로그인할 계정을 골라 주세요");
    const buttons = list.getByRole("button");
    await expect(buttons).toHaveText([
      "홍길동hong@example.com",
      "홍길동gildong.work@example.com",
    ]);
    // 동의 안내만 있고 허용 단추가 없으니 「동의하고 계속」 은 없다
    await expect(
      card.getByRole("button", { name: "동의하고 계속" }),
    ).toHaveCount(0);
    await expect(card.getByRole("button", { name: "화면 열기" })).toHaveClass(
      /underline/,
    );
    expect(actions).toEqual([]);

    await buttons.last().click();

    await expect(card.getByTestId("login-card-judging")).toBeVisible();
    expect(actions).toEqual([{ action: "c2c2c2c2c2c2c2c2" }]);
  });

  await test.step("동의 안내 없이 계정 항목만 오면 안내 없이 목록만 보인다", async () => {
    const accounts = [{ id: "d3d3d3d3d3d3d3d3", texts: ["hong@example.com"] }];
    await show({ ...PROVIDER_STEP, step: "ACCOUNT", accounts });
    const list = card.getByTestId("login-card-accounts");
    await expect(list.getByRole("button")).toHaveText(["hong@example.com"]);
    await expect(list.getByRole("listitem")).toHaveCount(0);
    await expect(list).not.toContainText("알려 줘요");
  });

  await test.step("허용 단추가 없는 동의 단계면 화면에서 직접 동의하라고 안내하고 큰 「화면 열기」 를 둔다", async () => {
    await show({
      ...PROVIDER_STEP,
      step: "CONSENT",
      consent: { items: ["이름", "이메일 주소"], allow: null },
    });
    await expect(card.getByTestId("login-card-accounts")).toHaveCount(0);
    await expect(card.getByTestId("login-card-consent")).toHaveCount(0);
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
    await expect(
      card.getByRole("button", { name: "동의하고 계속" }),
    ).toHaveCount(0);
    await expect(
      card.getByRole("button", { name: "화면 열기" }),
    ).not.toHaveClass(/underline/);
  });
});

/**
 * 카드에 아이디와 비밀번호를 넣는다. 좁은 화면은 전체 화면 입력창에서 넣는다. 입력창은 제출하거나 칸이 없어질 때까지 열려 있으므로, 앞에서
 * 열어 둔 입력창이 있으면 가려진 카드 칸을 누르지 않고 그 입력창에 넣는다.
 */
async function typeLogin(page: Page, card: Locator, secret: string) {
  const narrow = (page.viewportSize()?.width ?? 1280) < 1024;
  const sheet = page.getByTestId("login-sheet");
  const opened = narrow && (await sheet.isVisible());
  const inputs = opened
    ? sheet
    : narrow
      ? await openSheet(page, card, "아이디")
      : card;
  await inputs.getByLabel("아이디").fill("fos-test-user");
  const password = inputs.getByLabel("비밀번호", { exact: true });
  await password.fill(secret);
  return password;
}

/** 서버가 화면의 주소를 한 번 읽지 못해 칸은 있고 사이트가 빈 글인 카드다. */
const UNKNOWN_SITE = { ...STATE, site: "", siteName: "" };

test("같은 사이트이거나 사이트를 모르는 동안은 넣던 비밀번호를 남기고, 다른 사이트나 간편 로그인의 계정 화면으로 바뀌면 비우며, 다시 낸 값에는 새 사이트를 함께 보낸다 @both", async ({
  page,
}) => {
  await page.clock.install();
  const { card, posts } = await cardWithLogin(page, STATE, []);
  const show = await serveState(page, STATE);
  const kept = card.getByLabel("비밀번호", { exact: true });
  const other = {
    ...STATE,
    site: "other-login.com",
    siteName: "other-login.com",
  };
  const provider = {
    ...STATE,
    provider: { site: "momo-id.net", siteName: "모모", name: "모모" },
  };
  await typeLogin(page, card, "fos-test-secret-Wb1");

  await test.step("같은 사이트를 다시 읽거나 사이트를 모르는 카드가 끼어도 남긴다", async () => {
    await show({ ...STATE, step: "JUDGING", fields: [] });
    await expect(card.getByTestId("login-card-judging")).toBeAttached();
    await show(STATE);
    await expect(kept).toHaveValue("fos-test-secret-Wb1");
    await show(UNKNOWN_SITE);
    await expect(kept).toHaveValue("fos-test-secret-Wb1");
    await show(STATE);
    await expect(kept).toHaveValue("fos-test-secret-Wb1");
  });

  for (const { name, moved, site } of [
    {
      name: "로그인 탭이 다른 사이트로 옮겨 가면",
      moved: other,
      site: other.site,
    },
    {
      name: "간편 로그인의 계정 화면으로 바뀌면",
      moved: provider,
      site: provider.provider.site,
    },
  ])
    await test.step(`${name} 비밀번호를 비우고 아이디만 남기며, 다시 낸 값에 새 사이트를 함께 보낸다`, async () => {
      posts.length = 0;
      await show(moved);
      await expect(kept).toHaveValue("");
      await expect(card.getByLabel("아이디")).toHaveValue("fos-test-user");
      expect(posts).toEqual([]);
      const password = await typeLogin(page, card, "fos-test-secret-Wb2");
      await password.press("Enter");
      await expect
        .poll(() => posts)
        .toEqual([
          { username: "fos-test-user", password: "fos-test-secret-Wb2", site },
        ]);
      // 다음 조건을 위해 앞 사이트에서 값을 다시 넣는다
      await show(STATE);
      await typeLogin(page, card, "fos-test-secret-Wb1");
    });

  await test.step("사이트를 모르는 카드를 거쳐 다른 사이트로 바뀌어도 앞 사이트에서 넣던 비밀번호를 비운다", async () => {
    posts.length = 0;
    await show(UNKNOWN_SITE);
    await expect(kept).toHaveValue("fos-test-secret-Wb1");
    await show(other);
    await expect(kept).toHaveValue("");
    await expect(card.getByLabel("아이디")).toHaveValue("fos-test-user");
    expect(posts).toEqual([]);
  });
});

test("사이트를 모르는 카드면 값을 보내지 않고, 사이트를 알게 되면 그 사이트와 함께 보내며, 다시 모르게 돼도 값을 넣던 카드의 사이트를 함께 보낸다 @both", async ({
  page,
}) => {
  await page.clock.install();
  const { card, posts } = await cardWithLogin(page, UNKNOWN_SITE, []);
  const show = await serveState(page, UNKNOWN_SITE);
  const sent = (secret: string) => ({
    username: "fos-test-user",
    password: secret,
    site: STATE.site,
  });

  await test.step("처음부터 사이트를 모르면 보내지 않고, 알게 되면 넣던 값을 그 사이트와 함께 보낸다", async () => {
    const password = await typeLogin(page, card, "fos-test-secret-Wb1");
    await password.press("Enter");
    await show(UNKNOWN_SITE);
    expect(posts).toEqual([]);
    await show(STATE);
    await password.press("Enter");
    await expect.poll(() => posts).toEqual([sent("fos-test-secret-Wb1")]);
  });

  await test.step("값을 넣은 뒤 사이트를 모르게 되면 값을 넣던 카드의 사이트를 보내 서버가 비교하게 한다", async () => {
    posts.length = 0;
    await show(STATE);
    const password = await typeLogin(page, card, "fos-test-secret-Wb2");
    await show(UNKNOWN_SITE);
    await password.press("Enter");
    await expect.poll(() => posts).toEqual([sent("fos-test-secret-Wb2")]);
  });
});

/** 휴대폰 폭이면 가장 좁은 360px 로 맞춰 긴 안내가 넘치지 않는지 본다. */
async function narrowest(page: Page) {
  if ((page.viewportSize()?.width ?? 1280) < 1024)
    await page.setViewportSize({ width: 360, height: 740 });
}

/** 값을 낸 뒤 로그인 화면이 다른 도메인으로 바뀌어 서버가 값을 넣지 않은 카드다. */
const REFUSED = {
  ...STATE,
  site: "example.net",
  siteName: "example.net",
  refusedReason: "site_changed",
  refusedSite: "example.net",
};
const REFUSED_TEXT =
  "로그인 화면이 다른 사이트(example.net)로 바뀌어 값을 넣지 않았어요. example.net 이 맞을 때만 다시 넣어 주세요.";

test("다른 사이트로 바뀌어 값을 넣지 않으면 새 도메인과 까닭을 보이고 비밀번호를 비우며, 새로 고쳐도 남고 서버가 까닭을 빼면 사라진다 @both", async ({
  page,
}) => {
  await narrowest(page);
  const { card, posts } = await cardWithLogin(page, STATE, [
    REFUSED,
    { ...REFUSED, refusedReason: undefined, refusedSite: undefined },
  ]);
  const enter = (button: string) =>
    enterLogin(
      page,
      card,
      [
        ["아이디", "fos-test-user"],
        ["비밀번호", "fos-test-secret-Rf1"],
      ],
      button,
    );
  const text = card.getByTestId("login-card-text");
  const password = card.getByLabel("비밀번호", { exact: true });

  await enter("네이버로 로그인");
  await expect(card.getByRole("alert")).toHaveText([REFUSED_TEXT]);
  await expect(card.getByTestId("login-card-band")).toContainText(
    "example.net 로그인",
  );
  await expect(password).toHaveValue("");
  await expect(text).toBeInViewport();
  expect(await text.evaluate((el) => el.scrollWidth <= el.clientWidth)).toBe(
    true,
  );

  // 다시 읽은 카드에도 서버가 까닭을 주므로 그대로 남는다
  await page.reload();
  await card.getByRole("button", { name: "example.net 로그인하기" }).click();
  await expect(text).toHaveText(REFUSED_TEXT);
  // 좁은 화면은 비밀번호를 넣는 입력창에서도 같은 까닭을 보인다
  if ((page.viewportSize()?.width ?? 1280) < 1024) {
    const sheet = await openSheet(page, card, "비밀번호");
    await expect(sheet.getByRole("alert")).toHaveText(REFUSED_TEXT);
    await expect(sheet.getByLabel("비밀번호", { exact: true })).toHaveValue("");
    await sheet.getByRole("button", { name: "닫기" }).click();
  }

  // 맞는 사이트라고 본 사람은 막지 않고 새 사이트로 다시 낼 수 있다
  await enter("example.net로 로그인");
  await expect.poll(() => posts.length).toBe(2);
  expect(posts[1]).toMatchObject({ site: "example.net" });
  await expect(password).toBeVisible();
  await expect(text).toHaveCount(0);
});

test("열어 둔 로그인 화면이 스스로 다른 사이트로 옮겨 간 카드는 칸 없이 까닭과 큰 「화면 열기」 를 보인다 @both", async ({
  page,
}) => {
  await narrowest(page);
  const { card } = await cardWithLogin(
    page,
    {
      ...REFUSED,
      step: "UNKNOWN",
      fields: [],
      notice: "unfilled",
      screen: "primary",
    },
    [],
  );
  await expect(card.getByRole("alert")).toHaveText([
    "로그인 화면이 다른 사이트(example.net)로 바뀌어 값을 넣지 않았어요. example.net 이 맞는지 화면을 열어 확인해 주세요.",
  ]);
  await expect(card.getByLabel("비밀번호", { exact: true })).toHaveCount(0);
  await expect(card.getByRole("button", { name: "화면 열기" })).toBeVisible();
});

test("옮겨 갔던 로그인 화면이 원래 사이트로 돌아오면 원래 사이트를 다른 사이트라고 하지 않고, 제3의 사이트면 맞는 곳인지 확인하게 하며, 확인 창 때문에 지금 사이트를 모르면 화면을 열어 확인하게 한다 @both", async ({
  page,
}) => {
  await narrowest(page);
  const back = { ...REFUSED, site: STATE.site, siteName: STATE.siteName };
  await page.clock.install();
  const { card } = await cardWithLogin(page, back, []);
  const alert = card.getByRole("alert");
  await expect(alert).toHaveText([
    "로그인 화면이 다른 사이트(example.net)로 바뀌어 값을 넣지 않았어요. 지금은 naver.com 화면이에요. 로그인하려던 곳이 naver.com 일 때만 다시 넣어 주세요.",
  ]);
  await expect(card.getByTestId("login-card-band")).toContainText(
    "네이버 로그인",
  );
  await expect(card.getByLabel("비밀번호", { exact: true })).toBeVisible();

  const show = await serveState(page, back);
  // 로그인 탭이 연 제3의 창을 계정 화면으로 고른 카드다. 원래 사이트로 돌아온 것처럼 권하지 않는다
  await show({ ...back, provider: MOMO_ACCOUNT.provider });
  await expect(alert).toHaveText([
    "로그인 화면이 다른 사이트(example.net)로 바뀌어 값을 넣지 않았어요. 지금은 momo-id.net 화면이에요. 로그인하려던 곳이 momo-id.net 일 때만 다시 넣어 주세요.",
  ]);
  await show({ ...back, step: "UNKNOWN", fields: [], screen: "primary" });
  await expect(alert).toHaveText([
    "로그인 화면이 다른 사이트(example.net)로 바뀌어 값을 넣지 않았어요. 지금 어느 사이트인지 화면을 열어 확인해 주세요.",
  ]);
  await expect(card.getByRole("button", { name: "화면 열기" })).toBeVisible();
});

test("값을 넣지 않은 새 사이트에 기억한 간편 로그인이 있으면 저절로 고르지 않고, 까닭을 본 사람이 단추를 눌러야 고른다 @both", async ({
  page,
}) => {
  await page.clock.install();
  /** 펼친 카드가 다시 읽는 주기를 넘기고, 그 읽기의 응답을 기다린다. */
  const reread = async () => {
    const read = page.waitForResponse(`**/handoffs/${ID}/login`);
    await page.clock.runFor(POLL_MS);
    await read;
  };
  await narrowest(page);
  const method = { id: MOMO, name: "모모", label: "모모로 로그인" };
  const methods: unknown[] = [];
  await page.route(`**/handoffs/${ID}/login/method`, (route) => {
    methods.push(route.request().postDataJSON());
    return route.fulfill({ json: MOMO_ACCOUNT });
  });
  const { card } = await cardWithLogin(page, STATE, [{ ...REFUSED, method }]);
  await enterLogin(
    page,
    card,
    [
      ["아이디", "fos-test-user"],
      ["비밀번호", "fos-test-secret-Rf2"],
    ],
    "네이버로 로그인",
  );

  // 카드를 한 번 더 읽은 뒤에도, 새로 고쳐 펼친 뒤에도 고르지 않는다
  await reread();
  expect.soft(methods, "값을 낸 뒤").toEqual([]);
  await page.reload();
  await card.getByRole("button", { name: "example.net 로그인하기" }).click();
  await reread();
  expect(methods, "새로 고쳐 펼친 뒤").toEqual([]);
  await expect(card.getByRole("alert")).toHaveText([
    "로그인 화면이 다른 사이트(example.net)로 바뀌어 값을 넣지 않았어요. example.net 이 맞을 때만 아래 단추로 로그인해 주세요.",
  ]);
  await expect(card.getByLabel("비밀번호", { exact: true })).toHaveCount(0);
  const press = card.getByRole("button", { name: "모모로 계속" });
  await expect(press).toBeVisible();

  // 화면을 열면 서버가 까닭을 지운다. 그 뒤에 다시 읽은 카드도 저절로 고르지 않는다
  await page.route(`**/handoffs/${ID}/login`, (route) =>
    // 고른 뒤에 다시 읽은 카드는 계정 화면이다. 앞 카드를 돌려주면 고른 결과가 다음 읽기까지만 보인다
    route.fulfill({
      json:
        methods.length > 0
          ? MOMO_ACCOUNT
          : { ...REFUSED, method, refusedReason: undefined },
    }),
  );
  await reread();
  await expect(card.getByRole("alert")).toHaveCount(0);
  await expect(press).toBeVisible();
  expect(methods, "까닭이 지워진 뒤").toEqual([]);

  await press.click();
  await expect(card.getByTestId("login-card-provider")).toHaveText(
    "모모 계정으로 로그인",
  );
  expect(methods).toEqual([{ id: MOMO }]);
});

/** 내기 전에 카드의 사이트가 바뀐 카드와, 넣던 비밀번호를 비웠다는 안내다. */
const MOVED = { ...STATE, site: "example.net", siteName: "example.net" };
const clearedPassword = (site: string) =>
  `로그인 화면이 ${site} 화면으로 바뀌어 넣던 비밀번호를 비웠어요. 여기에는 ${site} 의 비밀번호만 넣어 주세요.`;
const clearedCode = (site: string) =>
  `로그인 화면이 ${site} 화면으로 바뀌어 넣던 인증번호를 비웠어요. ${site} 에서 새로 받은 번호만 넣어 주세요.`;
const CLEARED_TEXT = clearedPassword("example.net");

/** 비밀번호를 넣고 아직 내지 않은 카드다. `show` 는 다음에 읽을 카드를 바꾼다. */
async function typedCard(page: Page) {
  await narrowest(page);
  await page.clock.install();
  const { card, posts } = await cardWithLogin(page, STATE, []);
  const show = await serveState(page, STATE);
  const password = await typeLogin(page, card, "fos-test-secret-Cl1");
  return {
    card,
    posts,
    show,
    password,
    kept: card.getByLabel("비밀번호", { exact: true }),
    text: card.getByTestId("login-card-text"),
  };
}

test("내기 전에 카드의 사이트가 바뀌어 넣던 비밀번호를 비우면 칸 위에 까닭을 알리고, 다시 읽어도 남으며, 다시 내면 사라진다 @both", async ({
  page,
}) => {
  const { card, posts, show, kept, text } = await typedCard(page);
  // 비우기 전부터 빈 자리가 있어야 글이 바뀐 것으로 읽힌다
  const live = page.locator(
    '[data-testid="login-notice-live"][role="status"]:visible, [data-testid="login-notice-live"][role="status"]:empty',
  );
  await expect(live).toHaveCount(1);
  await expect(live).toHaveText("");
  const before = await card.getByTestId("login-notice-live").elementHandle();

  await test.step("사이트를 잠시 읽지 못하면 값을 남기므로 안내도 없다", async () => {
    await show(UNKNOWN_SITE);
    await expect(kept).toHaveValue("fos-test-secret-Cl1");
    await expect(text).toHaveCount(0);
  });

  await test.step("다른 사이트로 바뀌면 카드와 열어 둔 휴대폰 입력창에 까닭을 알린다", async () => {
    await show(MOVED);
    await expect(kept).toHaveValue("");
    await expect(text).toHaveText(CLEARED_TEXT);
    // 오류가 아니지만 화면 읽기 프로그램이 읽는다. 휴대폰은 카드를 덮은 입력창에서만 읽어 두 번 읽지 않는다
    await expect(live).toHaveCount(1);
    await expect(live).toHaveText(CLEARED_TEXT);
    // 글은 비우기 전부터 있던 그 자리에 들어간다
    expect(
      await before!.evaluate((el) => [el.isConnected, el.textContent]),
    ).toEqual([true, CLEARED_TEXT]);
    await expect(card.getByRole("alert")).toHaveCount(0);
    expect(await text.evaluate((el) => el.scrollWidth <= el.clientWidth)).toBe(
      true,
    );
    if ((page.viewportSize()?.width ?? 1280) < 1024)
      await expect(
        page.getByTestId("login-sheet").getByRole("status"),
      ).toHaveText(CLEARED_TEXT);
  });

  await test.step("비운 비밀번호는 화면의 글, 브라우저 저장소, 주소에 남지 않는다", async () => {
    const left = await page.evaluate(() =>
      JSON.stringify([
        document.documentElement.outerHTML,
        [...document.querySelectorAll("input")].map((input) => input.value),
        { ...localStorage },
        { ...sessionStorage },
        document.cookie,
        location.href,
        history.state,
      ]),
    );
    expect(left).not.toContain("fos-test-secret");
  });

  await test.step("화면을 읽는 중을 거쳐 같은 칸이 다시 와도 남는다", async () => {
    await show({ ...MOVED, step: "JUDGING", fields: [] });
    await expect(text).toHaveText(CLEARED_TEXT);
    await show(MOVED);
    await expect(text).toHaveText(CLEARED_TEXT);
  });

  await test.step("원래 사이트로 돌아오면 지금 사이트의 도메인으로 말한다", async () => {
    await show(STATE);
    await expect(text).toHaveText(clearedPassword("naver.com"));
  });

  await test.step("다시 내면 사라지고, 같은 칸이 다시 보여도 나오지 않는다", async () => {
    const again = await typeLogin(page, card, "fos-test-secret-Cl2");
    await again.press("Enter");
    await expect.poll(() => posts).toHaveLength(1);
    // 보내는 동안은 카드가 접혀 안내가 잠깐 없으므로, 칸이 다시 보인 뒤에 확인한다
    await show(STATE);
    await expect(card.getByTestId("login-card-working")).toHaveCount(0);
    await expect(kept).toBeVisible();
    await expect(text).toHaveCount(0);
  });
});

test("카드가 한 줄로 접혔다가 다시 펼쳐지며 비운 안내가 나와도, 접히기 전부터 있던 읽히는 자리에 넣는다 @both", async ({
  page,
}) => {
  const { card, show, kept, text } = await typedCard(page);
  await show(CHOICES);
  // 휴대폰은 값을 넣은 입력창이 카드의 단추를 덮고 있다
  const sheet = page.getByTestId("login-sheet");
  if (await sheet.isVisible())
    await sheet.getByRole("button", { name: "닫기" }).click();
  let answer = () => {};
  const answered = new Promise<void>((resolve) => {
    answer = resolve;
  });
  await page.route(`**/handoffs/${ID}/login/method`, async (route) => {
    await answered;
    await route.fulfill({ json: MOMO_ACCOUNT });
  });
  const live = card.getByTestId("login-notice-live");
  const before = await live.elementHandle();
  const held = () =>
    before!.evaluate((el) => [el.isConnected, el.textContent] as const);

  await card.getByRole("button", { name: "모모로 계속" }).click();
  await expect(card.getByTestId("login-card-working")).toBeVisible();
  await expect(live).toHaveAttribute("role", "status");
  expect(await held()).toEqual([true, ""]);

  answer();
  await show(MOMO_ACCOUNT);
  await expect(kept).toHaveValue("");
  await expect(text).toHaveText(clearedPassword("momo-id.net"));
  // 글과 함께 새로 생긴 자리는 화면 읽기 프로그램이 읽지 않을 수 있다
  expect(await held()).toEqual([true, clearedPassword("momo-id.net")]);
  await expect(live).toHaveAttribute("role", "status");
});

test("비밀번호를 비운 안내는 다른 기기에서 낸 로그인이 인증번호 단계로 넘어가면 사라지고, 비밀번호 칸이 다시 와도 나오지 않는다 @both", async ({
  page,
}) => {
  const { card, posts, show, kept, text } = await typedCard(page);
  await show(MOVED);
  await expect(text).toHaveText(CLEARED_TEXT);

  await show({
    ...MOVED,
    step: "WORKING",
    fields: [],
    working: "credentials",
  });
  await expect(card.getByTestId("login-card-working")).toBeVisible();
  await show({ ...MOVED, step: "CODE", fields: ["code"] });
  await expect(card.getByLabel("인증번호")).toBeVisible();
  await expect(card).not.toContainText("비웠어요");

  await show(MOVED);
  await expect(kept).toBeVisible();
  await expect(text).toHaveCount(0);
  expect(posts).toEqual([]);
});

for (const press of ["모모로 계속", "화면 열기"] as const)
  test(`비밀번호를 비운 안내는 「${press}」 를 누르면 사라지고, 같은 칸이 다시 보여도 나오지 않는다`, async ({
    page,
  }) => {
    const moved = {
      ...MOVED,
      providers: [{ id: MOMO, name: "모모", label: "모모로 로그인" }],
    };
    let calls = 0;
    const { card, show, kept, text } = await typedCard(page);
    await page.route(
      new RegExp(`/handoffs/${ID}/login/(method|screen)$`),
      (route) => {
        calls += 1;
        // 화면은 열지 못하게 해 카드의 칸을 계속 보인다
        return press === "화면 열기"
          ? route.fulfill({
              status: 409,
              json: { code: "BROWSER_LOGIN_BUSY", message: "busy" },
            })
          : route.fulfill({ json: moved });
      },
    );
    await show(moved);
    await expect(text).toHaveText(CLEARED_TEXT);

    await card.getByRole("button", { name: press }).click();

    await expect.poll(() => calls).toBe(1);
    await expect(card.getByTestId("login-card-working")).toHaveCount(0);
    await show(moved);
    await expect(kept).toBeVisible();
    await expect(text).toHaveCount(0);
  });

test("비밀번호를 넣지 않았거나 이미 낸 뒤에 카드의 사이트가 바뀌면 비웠다고 알리지 않는다 @both", async ({
  page,
}) => {
  const { card, posts, show, password, kept, text } = await typedCard(page);
  await password.fill("");
  await show(MOVED);
  await expect(card.getByLabel("아이디")).toHaveValue("fos-test-user");
  await expect(text).toHaveCount(0);

  await show(STATE);
  const again = await typeLogin(page, card, "fos-test-secret-Cl2");
  await again.press("Enter");
  await expect.poll(() => posts).toHaveLength(1);
  await show(MOVED);
  await expect(kept).toHaveValue("");
  await expect(text).toHaveCount(0);
});

/** 고른 계정과 다른 계정 화면이다. */
const OTHER_ACCOUNT = {
  ...MOMO_ACCOUNT,
  provider: { ...MOMO_ACCOUNT.provider, site: "other-id.net" },
};
/** 고른 간편 로그인이 어느 계정인지 묻는 카드다. 칸이 없다. */
const PICK_ACCOUNT = {
  ...PROVIDER_STEP,
  step: "ACCOUNT",
  accounts: [{ id: ALLOW, texts: ["합성 계정"] }],
};
const CHOICES = {
  ...STATE,
  providers: [{ id: MOMO, name: "모모", label: "모모로 로그인" }],
};

test("간편 로그인 단추만 있던 카드에서 계정 화면으로 간 뒤, 고르지 않은 다른 계정 화면으로 바뀌면 비운 까닭을 알린다", async ({
  page,
}) => {
  await page.clock.install();
  const first = { ...CHOICES, fields: [] };
  const { card } = await cardWithLogin(page, first, []);
  const show = await serveState(page, first);
  await page.route(`**/handoffs/${ID}/login/method`, (route) =>
    route.fulfill({ json: MOMO_ACCOUNT }),
  );
  await card.getByRole("button", { name: "모모로 계속" }).click();
  await show(MOMO_ACCOUNT);
  const password = await typeLogin(page, card, "fos-test-secret-Cl5");
  await show(OTHER_ACCOUNT);

  await expect(password).toHaveValue("");
  await expect(card.getByTestId("login-card-text")).toHaveText(
    clearedPassword("other-id.net"),
  );
});

test("사이트가 연달아 바뀌어 앞에는 인증번호를, 뒤에는 비밀번호를 비우면 뒤에 비운 까닭을 알린다", async ({
  page,
}) => {
  const both = { fields: ["username", "password", "code"] };
  const { card, show, password, text } = await typedCard(page);
  await password.fill("");
  await show({ ...STATE, ...both });
  await card.getByLabel("인증번호").fill("482913");
  await show({ ...MOVED, ...both });
  await expect(text).toHaveText(clearedCode("example.net"));

  await typeLogin(page, card, "fos-test-secret-Cl6");
  await show({ ...STATE, site: "third.net", siteName: "third.net" });
  await expect(password).toHaveValue("");
  await expect(text).toHaveText(clearedPassword("third.net"));
});

for (const { name, first, failed } of [
  { name: "사람이 고르면", first: MOMO_ACCOUNT, failed: null },
  {
    name: "사람이 고른 뒤 계정 고르기가 한 번 실패해도",
    first: PICK_ACCOUNT,
    failed: "action",
  },
  { name: "고르기 요청이 실패한 뒤 바뀌어도", first: null, failed: "method" },
])
  test(`계정 화면으로 바뀌어 넣던 비밀번호를 비우면 언제나 그 계정의 비밀번호만 넣으라고 안내한다: ${name}`, async ({
    page,
  }) => {
    const busy = {
      status: 409,
      json: { code: "BROWSER_LOGIN_BUSY", message: "busy" },
    };
    let calls = 0;
    const { card, show, password, text } = await typedCard(page);
    await page.route(
      new RegExp(`/handoffs/${ID}/login/(method|action)$`),
      (route) => {
        calls += 1;
        return route.fulfill(
          first === null || route.request().url().endsWith("/action")
            ? busy
            : { json: first },
        );
      },
    );
    await show(CHOICES);
    await card.getByRole("button", { name: "모모로 계속" }).click();
    await expect.poll(() => calls).toBe(1);
    if (failed === "action") {
      await show(PICK_ACCOUNT);
      await card.getByRole("button", { name: "합성 계정" }).click();
      await expect.poll(() => calls).toBe(2);
    }
    await show(MOMO_ACCOUNT);

    await expect(password).toHaveValue("");
    await expect(text).toHaveText(clearedPassword("momo-id.net"));
    await expect(card).not.toContainText("다시 넣어 주세요");
  });

test("로그인을 마친 뒤 저장할지 묻는 카드가 다른 사이트로 와도 비운 안내가 저장을 묻는 글을 가리지 않는다", async ({
  page,
}) => {
  const { card, kept, text } = await typedCard(page);
  // 끝난 카드는 다시 읽지 않으므로 `show` 대신 다음 읽기 한 번만 바꾼다
  await page.route(`**/handoffs/${ID}/login`, (route) =>
    route.fulfill({ json: { ...MOVED, step: "DONE", notice: "reenter" } }),
  );
  await page.clock.runFor(POLL_MS);

  await expect(text).toHaveText(
    "다음에 자동으로 로그인하도록 아이디와 비밀번호를 저장할까요?",
  );
  await expect(kept).toHaveValue("");
  await expect(card).not.toContainText("비웠어요");
});

test("앞 단계의 비밀번호가 남아 있어도 넣던 인증번호를 비우면 까닭을 알린다", async ({
  page,
}) => {
  const { card, show, text } = await typedCard(page);
  await show({ ...STATE, step: "CODE", fields: ["code"] });
  const code = card.getByLabel("인증번호");
  await code.fill("482913");
  await show({ ...MOVED, step: "CODE", fields: ["code"] });

  await expect(code).toHaveValue("");
  await expect(text).toHaveText(clearedCode("example.net"));
});

test("비운 안내와 서버가 값을 넣지 않았다는 안내가 겹치면 서버의 안내 하나만 보인다 @both", async ({
  page,
}) => {
  const { card, show } = await typedCard(page);
  await show(REFUSED);
  await expect(card.getByRole("alert")).toHaveText([REFUSED_TEXT]);
});

test("로그인 카드는 서버가 저장한다고 답했을 때만 저장해 다음에 다시 쓴다고 안내하고, 저장 스위치를 끈 사이트면 안내가 없다 @both", async ({
  page,
}) => {
  await page.clock.install();
  const first = { ...STATE, savesLogin: true };
  const { card } = await cardWithLogin(page, first, []);
  const show = await serveState(page, first);
  const note = card.getByTestId("login-card-saving");
  await expect(note).toContainText(
    "로그인 정보를 저장해 다음부터 자동으로 로그인해요.",
  );

  await show({ ...STATE, savesLogin: false });
  await expect(note).toHaveCount(0);
  await expect(card.getByLabel("비밀번호", { exact: true })).toBeVisible();
});
