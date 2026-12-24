import { expect, test } from "./fixtures.ts";
import { ID, STATE, SETTLED, cardWithLogin } from "./login-card-fixture.ts";
import { fakeScreen } from "./fake-screen.ts";
import { enterLogin } from "./login-input.ts";

const APPROVAL = {
  guide: ["카카오톡 메시지를 확인해 주세요. <b>굵게</b> **별표**"],
  remaining: 299,
  expired: false,
  actions: [
    {
      id: "0123456789abcdef0123456789abcdef",
      label: "다른 방법으로 인증",
      resend: false,
    },
  ],
};

test("5분 뒤 작업 탭이 아직 열리지 않았으면 승인 카드를 두고 다시 누르면 이어 간다 @both", async ({
  page,
}) => {
  await page.clock.install();
  await fakeScreen(page);
  const { card, closes } = await cardWithLogin(page, SETTLED, []);
  await expect(card).toContainText("화면에서 남은 로그인 단계를 마쳐 주세요");
  let ready = false;
  await page.route(`**/handoffs/${ID}/close`, (route) =>
    ready
      ? route.fallback()
      : route.fulfill({
          status: 409,
          json: { code: "BROWSER_LOGIN_BUSY", message: "" },
        }),
  );

  await page.clock.runFor(5 * 60_000 + 2_000);

  await expect(page.getByTestId("login-card-screen")).toHaveCount(0);
  const done = card.getByRole("button", { name: "로그인을 마쳤어요" });
  await done.click();
  await expect(card).toContainText(
    "로그인 완료를 기다리고 있어요. 잠시 뒤 다시 눌러 주세요.",
  );
  expect(closes).toEqual([]);

  ready = true;
  await done.click();
  await expect(page.getByTestId("login-card")).toHaveCount(0);
  expect(closes).toEqual([{ outcome: "DONE" }]);
});

test("승인 화면이면 안내 글을 글자 그대로, 남은 시간을 1초마다 줄여 보이고 화면의 단추를 카드 단추로 보인다 @both", async ({
  page,
}) => {
  await page.clock.install();
  const { card } = await cardWithLogin(
    page,
    { ...SETTLED, approval: APPROVAL },
    [],
  );
  const approval = card.getByTestId("login-approval");

  await expect(approval).toContainText(
    "카카오톡 메시지를 확인해 주세요. <b>굵게</b> **별표**",
  );
  await expect(approval.locator("b")).toHaveCount(0);
  await expect(card.getByTestId("login-approval-remaining")).toHaveText(
    "남은 시간 4:59",
  );
  await expect(
    approval.getByRole("button", { name: "다른 방법으로 인증" }),
  ).toBeVisible();
  await expect(
    card.getByRole("button", { name: "로그인을 마쳤어요" }),
  ).toBeVisible();

  await page.clock.runFor(1_000);
  await expect(card.getByTestId("login-approval-remaining")).toHaveText(
    "남은 시간 4:58",
  );
});

test("남은 시간이 0 이 되면 「시간이 지났어요」 와 「다시 요청」 을 보이고 「로그인을 마쳤어요」 는 숨긴다 @both", async ({
  page,
}) => {
  await page.clock.install();
  const { card } = await cardWithLogin(
    page,
    { ...SETTLED, approval: { ...APPROVAL, remaining: 2 } },
    [],
  );
  await expect(card.getByTestId("login-approval-remaining")).toHaveText(
    "남은 시간 0:02",
  );
  // 그 뒤 다시 읽은 화면에서 남은 시간을 찾지 못하면 앞의 끝 시각을 그대로 쓴다
  await page.route(`**/handoffs/${ID}/login`, (route) =>
    route.fulfill({
      json: { ...SETTLED, approval: { ...APPROVAL, remaining: null } },
    }),
  );

  await page.clock.runFor(3_000);

  await expect(card).toContainText("시간이 지났어요");
  await expect(card.getByRole("button", { name: "다시 요청" })).toBeVisible();
  await expect(
    card.getByRole("button", { name: "로그인을 마쳤어요" }),
  ).toHaveCount(0);
  await expect(card.getByTestId("login-card-text")).toHaveCount(0);
  await expect(card.getByRole("button", { name: "화면 열기" })).toBeVisible();
});

test("카드 단추를 누르면 그 번호를 서버에 보내며 응답 전에 한 줄로 접고, 돌아온 인증번호 단계의 칸을 보인다 @both", async ({
  page,
}) => {
  // 2초마다 다시 읽기가 단추 응답 뒤에 끼어 카드를 되돌리지 않게 시계를 멈춰 둔다
  await page.clock.install();
  const { card } = await cardWithLogin(
    page,
    { ...SETTLED, approval: APPROVAL },
    [],
  );
  const actions: unknown[] = [];
  let release = () => {};
  const answered = new Promise<void>((resolve) => (release = resolve));
  await page.route(`**/handoffs/${ID}/login/action`, async (route) => {
    actions.push(route.request().postDataJSON());
    await answered;
    return route.fulfill({
      json: { ...STATE, step: "CODE", fields: ["code"] },
    });
  });
  const button = card.getByRole("button", { name: "다른 방법으로 인증" });

  await button.click();
  // 보내는 동안은 단추 없이 누른 종류의 한 줄로 접어 두 번 보내지 않는다(in-chat-login 스펙 DECISION105)
  await expect(card.getByTestId("login-card-working")).toContainText(
    "요청을 확인했어요. 계속해 볼게요.",
  );
  await expect(card.getByRole("button")).toHaveCount(0);
  release();

  await expect(card.getByLabel("인증번호")).toBeVisible();
  await expect(card).toContainText("문자로 받은 인증번호를 넣어 주세요");
  expect(actions).toEqual([{ action: APPROVAL.actions[0].id }]);
});

test("승인 화면 밖의 사람 할 일 카드는 판단이 고른 화면 제목과 물음, 화면 단추를 보이고 휴대폰 승인 그림과 문구를 보이지 않는다 @both", async ({
  page,
}) => {
  await page.clock.install();
  const choice = {
    id: "fedcba9876543210fedcba9876543210",
    label: "기존 계정으로 로그인",
    resend: false,
    use: "CONTINUE",
  };
  const { card } = await cardWithLogin(
    page,
    {
      ...SETTLED,
      humanTitle: "이미 가입한 계정이 있어요",
      siteMessage: "기존 이메일 계정으로 로그인할까요?",
      choices: [choice],
    },
    [],
  );
  const actions: unknown[] = [];
  await page.route(`**/handoffs/${ID}/login/action`, (route) => {
    actions.push(route.request().postDataJSON());
    return route.fulfill({
      json: { ...STATE, step: "CREDENTIALS", fields: ["username", "password"] },
    });
  });

  // 제목은 판단이 고른 화면 글 그대로, 본문은 판단의 물음이다. 서버와 웹이 지은 단계 문구가 섞이지 않는다
  await expect(card).toContainText('"이미 가입한 계정이 있어요" 화면이 떴어요');
  await expect(card).toContainText("기존 이메일 계정으로 로그인할까요?");
  await expect(card.getByTestId("login-approval")).toHaveCount(0);
  await expect(card).not.toContainText("휴대폰에서 승인해 주세요");

  await card.getByRole("button", { name: "기존 계정으로 로그인" }).click();

  await expect.poll(() => actions).toEqual([{ action: choice.id }]);
});

test("승인 기다림 카드만 휴대폰 승인 그림과 기본 문구를 보인다 @both", async ({
  page,
}) => {
  await page.clock.install();
  const { card } = await cardWithLogin(
    page,
    { ...SETTLED, approval: { ...APPROVAL, guide: [] } },
    [],
  );

  await expect(card.getByTestId("login-approval")).toContainText(
    "휴대폰에서 승인해 주세요",
  );
});

/** 서버가 잘라 보낸 그림 글자 그림이다. 1x1 PNG 다. */
const CAPTCHA_PNG =
  "data:image/png;base64,iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQDwAEhQGAhKmMIQAAAABJRU5ErkJggg==";

test("2단계 인증 화면의 요청 단추를 누르면 그 번호를 보내고, 서버가 누른 단추는 「다시 보내기」 로 보인다 @both", async ({
  page,
}) => {
  await page.clock.install();
  const requests = [
    { id: "aaaaaaaaaaaaaaaa", label: "문자로 받기", resend: false },
    { id: "bbbbbbbbbbbbbbbb", label: "메일로 받기", resend: false },
  ];
  const { card } = await cardWithLogin(
    page,
    { ...STATE, step: "CODE", fields: [], codeRequests: requests },
    [],
  );
  const actions: unknown[] = [];
  await page.route(`**/handoffs/${ID}/login/action`, (route) => {
    actions.push(route.request().postDataJSON());
    return route.fulfill({
      json: {
        ...STATE,
        step: "CODE",
        fields: ["code"],
        codeRequests: [{ ...requests[1], resend: true }],
      },
    });
  });
  const buttons = card
    .getByTestId("login-card-code-requests")
    .getByRole("button");
  await expect(card).toContainText("인증번호를 받을 곳을 골라 주세요");
  await expect(buttons).toHaveText(["문자로 받기", "메일로 받기"]);

  await buttons.last().click();

  await expect(card.getByLabel("인증번호")).toBeVisible();
  await expect(buttons).toHaveText(["다시 보내기"]);
  await expect(card).toContainText("받은 인증번호를 넣어 주세요");
  expect(actions).toEqual([{ action: "bbbbbbbbbbbbbbbb" }]);
});

test("보안 질문은 질문 글과 가린 답 칸을, 그림 글자는 그림과 「다른 그림」, 글자 칸을 보이고 넣은 값을 한 번만 보낸다 @both", async ({
  page,
}) => {
  await page.clock.install();
  const question = "가장 기억에 남는 선생님 이름은?";
  const asked = "영수증의 총 금액은 얼마인가요?";
  const { card, posts } = await cardWithLogin(
    page,
    { ...STATE, step: "QUESTION", fields: ["answer"], question },
    [
      {
        ...STATE,
        step: "CAPTCHA",
        fields: ["captcha"],
        captcha: { image: CAPTCHA_PNG, refresh: "cccccccccccccccc" },
        siteMessage: asked,
      },
      { ...STATE, step: "DONE", fields: [], notice: "saved", tab: null },
    ],
  );
  const actions: unknown[] = [];
  await page.route(`**/handoffs/${ID}/login/action`, (route) => {
    actions.push(route.request().postDataJSON());
    return route.fulfill({
      json: {
        ...STATE,
        step: "CAPTCHA",
        fields: ["captcha"],
        captcha: { image: CAPTCHA_PNG, refresh: "dddddddddddddddd" },
        siteMessage: asked,
      },
    });
  });

  await expect(card.getByTestId("login-card-question")).toHaveText(question);
  await expect(card).toContainText("화면의 질문에 답해 주세요");
  // 답 칸의 이름은 화면의 질문 글이다
  await expect(card.getByLabel(question)).toHaveAttribute("type", "password");
  await enterLogin(page, card, [[question, "김선생"]], "확인");

  const picture = card.getByTestId("login-card-captcha");
  await expect(picture).toHaveAttribute("src", CAPTCHA_PNG);
  await expect(card.getByTestId("login-card-question")).toHaveText(asked);
  await card.getByRole("button", { name: "다른 그림" }).click();
  await expect.poll(() => actions).toEqual([{ action: "cccccccccccccccc" }]);
  await enterLogin(page, card, [[asked, "XK3P9"]], "확인");

  await expect
    .poll(() => posts)
    .toEqual([
      { answer: "김선생", site: "naver.com" },
      { captcha: "XK3P9", site: "naver.com" },
    ]);
});

test("그림 보안문자 카드는 판단이 옮긴 화면의 물음을 띠가 아니라 그림 아래 답 칸 바로 위 Q 줄에 한 번만 보이고, 그 물음이 답 칸의 이름이며 그림을 카드 폭으로 그린다 @both", async ({
  page,
}) => {
  const asked = "가장 비싼 물건의 개당 가격을 넣어 주세요";
  const { card } = await cardWithLogin(
    page,
    {
      ...STATE,
      step: "CAPTCHA",
      fields: ["captcha"],
      captcha: { image: CAPTCHA_PNG, refresh: null },
      siteMessage: asked,
    },
    [],
  );

  const line = card.getByTestId("login-card-question");
  await expect(line).toHaveText(asked);
  // 물음은 띠에 함께 두지 않는다. 카드에 한 번만 보인다
  await expect(card.getByText(asked)).toHaveCount(1);
  await expect(card).not.toContainText("로그인을 받지 않았어요");
  const picture = card.getByTestId("login-card-captcha");
  await expect(picture).toBeVisible();
  const input = card.getByLabel(asked);
  await expect(input).toBeVisible();
  const box = await picture.boundingBox();
  const cardBox = await card.boundingBox();
  const lineBox = await line.boundingBox();
  const inputBox = await input.boundingBox();
  // 그림은 카드 폭의 대부분을 쓴다. 옛 카드는 높이 56px 띠에 줄여 그려 물음이 잘렸다
  expect(box!.width).toBeGreaterThan(cardBox!.width * 0.6);
  // 그림 → Q 줄 → 답 칸 순서다
  expect(lineBox!.y).toBeGreaterThan(box!.y + box!.height);
  expect(inputBox!.y).toBeGreaterThan(lineBox!.y + lineBox!.height - 1);
});

test("그림 보안문자 카드에 판단이 옮긴 물음이 없으면 Q 줄에 기본 안내를 보이고 그 줄이 답 칸의 이름이다", async ({
  page,
}) => {
  const { card } = await cardWithLogin(
    page,
    {
      ...STATE,
      step: "CAPTCHA",
      fields: ["captcha"],
      captcha: { image: CAPTCHA_PNG, refresh: null },
    },
    [],
  );

  const line = card.getByTestId("login-card-question");
  await expect(line).not.toBeEmpty();
  const text = (await line.textContent()) ?? "";
  await expect(card.getByLabel(text)).toBeVisible();
});

test("시간이 지난 카드의 「다시 요청」 은 서버에 한 번 보내고 돌아온 새 승인 화면의 남은 시간을 보인다 @both", async ({
  page,
}) => {
  await page.clock.install();
  const { card } = await cardWithLogin(
    page,
    { ...SETTLED, approval: { ...APPROVAL, expired: true } },
    [],
  );
  let retries = 0;
  await page.route(`**/handoffs/${ID}/login/retry`, (route) => {
    retries += 1;
    return route.fulfill({
      json: { ...SETTLED, approval: { ...APPROVAL, remaining: 180 } },
    });
  });
  await page.route(`**/handoffs/${ID}/login`, (route) =>
    route.fulfill({
      json: { ...SETTLED, approval: { ...APPROVAL, remaining: 180 } },
    }),
  );

  await card.getByRole("button", { name: "다시 요청" }).click();

  await expect(card.getByTestId("login-approval-remaining")).toHaveText(
    "남은 시간 3:00",
  );
  await expect(
    card.getByRole("button", { name: "로그인을 마쳤어요" }),
  ).toBeVisible();
  expect(retries).toBe(1);
});

test("남은 시간이 지난 뒤 「다시 요청」 의 응답이 남은 시간 없는 승인 화면이면 앞의 끝 시각을 버려 다시 승인을 기다린다 @both", async ({
  page,
}) => {
  await page.clock.install();
  const { card } = await cardWithLogin(
    page,
    { ...SETTLED, approval: { ...APPROVAL, remaining: 2 } },
    [],
  );
  const again = { ...SETTLED, approval: { ...APPROVAL, remaining: null } };
  await page.route(`**/handoffs/${ID}/login`, (route) =>
    route.fulfill({ json: again }),
  );
  await page.route(`**/handoffs/${ID}/login/retry`, (route) =>
    route.fulfill({ json: again }),
  );
  await page.clock.runFor(3_000);
  await expect(card).toContainText("시간이 지났어요");

  await card.getByRole("button", { name: "다시 요청" }).click();

  await expect(card).toContainText("카카오톡 메시지를 확인해 주세요");
  await expect(card).not.toContainText("시간이 지났어요");
  await expect(
    card.getByRole("button", { name: "로그인을 마쳤어요" }),
  ).toBeVisible();
  await expect(card.getByTestId("login-approval-remaining")).toHaveCount(0);
});

test("단추를 보내기 전에 시작한 상태 읽기가 늦게 와도 단추 응답의 새 단계를 덮지 않는다 @both", async ({
  page,
}) => {
  await page.clock.install();
  const { card } = await cardWithLogin(
    page,
    { ...SETTLED, approval: APPROVAL },
    [],
  );
  let releaseRead = () => {};
  const lateRead = new Promise<void>((resolve) => (releaseRead = resolve));
  let reads = 0;
  await page.route(`**/handoffs/${ID}/login`, async (route) => {
    reads += 1;
    // 단추를 누르기 전에 시작한 읽기를 붙잡았다가 단추 응답 뒤에 옛 승인 화면으로 답한다
    await lateRead;
    return route.fulfill({ json: { ...SETTLED, approval: APPROVAL } });
  });
  await page.route(`**/handoffs/${ID}/login/action`, (route) =>
    route.fulfill({ json: { ...STATE, step: "CODE", fields: ["code"] } }),
  );
  await page.clock.runFor(2_000);
  await expect.poll(() => reads).toBe(1);

  await card.getByRole("button", { name: "다른 방법으로 인증" }).click();
  await expect(card.getByLabel("인증번호")).toBeVisible();
  // 붙잡았던 읽기의 응답이 화면에 닿을 때까지 기다린다
  const late = page.waitForResponse(`**/handoffs/${ID}/login`);
  releaseRead();
  await late;

  await expect(card.getByLabel("인증번호")).toBeVisible();
  await expect(card.getByTestId("login-approval")).toHaveCount(0);
});

test("펼친 카드는 칸 단계에서도 다시 읽어 사이트 화면이 승인으로 바뀌면 승인 카드를 보인다 @both", async ({
  page,
}) => {
  await page.clock.install();
  const { card } = await cardWithLogin(page, STATE, []);
  await expect(card.getByLabel("아이디")).toBeVisible();
  await page.route(`**/handoffs/${ID}/login`, (route) =>
    route.fulfill({ json: { ...SETTLED, approval: APPROVAL } }),
  );

  await page.clock.runFor(2_000);

  await expect(card.getByTestId("login-approval")).toContainText(
    "카카오톡 메시지를 확인해 주세요.",
  );
  await expect(card.getByLabel("아이디")).toHaveCount(0);
});

test("승인 단추는 쓰임과 상관없이 화면 글을 자르지 않고 줄을 바꿔 보인다 @both", async ({
  page,
}) => {
  const long =
    "등록한 휴대폰으로 인증 요청을 다시 보내고 앱에서 확인하기 (최대 3회까지 다시 보낼 수 있어요)";
  const actions = [
    {
      id: "0123456789abcdef0123456789abcdef",
      label: long,
      resend: false,
      use: null,
    },
    {
      id: "fedcba9876543210fedcba9876543210",
      label: "Resend",
      resend: true,
      use: "RESEND",
    },
  ];
  const { card } = await cardWithLogin(
    page,
    { ...SETTLED, approval: { ...APPROVAL, actions } },
    [],
  );
  const approval = card.getByTestId("login-approval");

  const wrapped = approval.getByRole("button", { name: long });
  await expect(wrapped).toHaveText(long);
  // 쓰임이 있어도 화면 글 그대로다
  await expect(approval.getByRole("button", { name: "Resend" })).toBeVisible();
  const fits = await wrapped.evaluate(
    (button) => button.scrollWidth <= button.clientWidth,
  );
  expect(fits).toBe(true);
});

test("카드로 할 수 없는 사람 할 일이면 「화면 열기」 가 「로그인을 마쳤어요」 보다 먼저 보인다 @both", async ({
  page,
}) => {
  const { card } = await cardWithLogin(
    page,
    { ...SETTLED, screen: "primary", siteMessage: "퍼즐을 맞춰 주세요" },
    [],
  );

  const names = await card
    .getByRole("button", { name: /^(화면 열기|로그인을 마쳤어요)$/ })
    .allTextContents();
  expect(names).toEqual(["화면 열기", "로그인을 마쳤어요"]);
});

test("「로그인을 마쳤어요」 의 거절 안내는 카드가 다른 단계로 바뀌면 지워진다 @both", async ({
  page,
}) => {
  await page.clock.install();
  const { card } = await cardWithLogin(page, SETTLED, []);
  await page.route(`**/handoffs/${ID}/close`, (route) =>
    route.fulfill({
      status: 409,
      json: { code: "BROWSER_LOGIN_NOT_DONE", message: "" },
    }),
  );
  await card.getByRole("button", { name: "로그인을 마쳤어요" }).click();
  await expect(card).toContainText("아직 로그인이 안 됐어요");

  await page.route(`**/handoffs/${ID}/login`, (route) =>
    route.fulfill({ json: { ...STATE, step: "CODE", fields: ["code"] } }),
  );
  await page.clock.runFor(2_000);

  await expect(card.getByLabel("인증번호")).toBeVisible();
  await expect(card).not.toContainText("아직 로그인이 안 됐어요");
});

test("로그인 화면이 아니라는 카드는 판단이 쓴 한 줄을 보이고, 그 글이 있으면 정해 둔 문구를 보이지 않는다", async ({
  page,
}) => {
  const { card } = await cardWithLogin(
    page,
    {
      ...STATE,
      step: "NOT_LOGIN",
      fields: [],
      screen: "primary",
      siteMessage: "화면에서 로그인됐는지 확인해 주세요",
    },
    [],
  );

  await expect(card).toContainText("화면에서 로그인됐는지 확인해 주세요");
  await expect(card).not.toContainText("로그인 화면을 찾지 못했어요");
});
