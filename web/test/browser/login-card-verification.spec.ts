import type { Page } from "@playwright/test";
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

/** 서버가 잘라 보낸 그림 글자 그림이다. 1x1 PNG 다. */
const CAPTCHA_PNG =
  "data:image/png;base64,iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQDwAEhQGAhKmMIQAAAABJRU5ErkJggg==";

/** 펼친 카드가 상태를 다시 읽는 간격이다. 화면의 `POLL_MS` 와 같다. */
const POLL_MS = 2_000;

/**
 * 로그인 카드를 띄우고, 서버가 답할 상태를 테스트가 바꿀 수 있게 한다. `state` 는 다시 읽기의 답이고 `replies` 는 값 넣기, 단추, 다시 요청의 답을
 * 차례로 꺼내 그 뒤의 상태로도 쓴다. `show` 는 사이트 화면이 바뀐 것처럼 상태를 바꾸고 다시 읽기를 앞당긴다.
 */
async function openCard(page: Page, first: object) {
  await page.clock.install();
  const { card, closes } = await cardWithLogin(page, first, []);
  const server = {
    state: first,
    replies: [] as object[],
    actions: [] as unknown[],
    posts: [] as unknown[],
    retries: 0,
  };
  const reply = () => (server.state = server.replies.shift() ?? server.state);
  await page.route(`**/handoffs/${ID}/login`, (route) => {
    if (route.request().method() !== "POST")
      return route.fulfill({ json: server.state });
    server.posts.push(route.request().postDataJSON());
    return route.fulfill({ json: reply() });
  });
  await page.route(`**/handoffs/${ID}/login/action`, (route) => {
    server.actions.push(route.request().postDataJSON());
    return route.fulfill({ json: reply() });
  });
  await page.route(`**/handoffs/${ID}/login/retry`, (route) => {
    server.retries += 1;
    return route.fulfill({ json: reply() });
  });
  const show = async (state: object) => {
    server.state = state;
    await page.clock.runFor(POLL_MS);
  };
  return { card, closes, server, show };
}

test("「로그인을 마쳤어요」 가 거절되면 까닭을 알리고 단계가 바뀌면 지우며, 5분이 지나 작업 탭이 아직 열리지 않았어도 카드를 두고 다시 누르면 이어 간다 @both", async ({
  page,
}) => {
  await fakeScreen(page);
  const { card, closes, show } = await openCard(page, SETTLED);
  await expect(card).toContainText("화면에서 남은 로그인 단계를 마쳐 주세요");
  let refusal: string | null = "BROWSER_LOGIN_NOT_DONE";
  await page.route(`**/handoffs/${ID}/close`, (route) =>
    refusal === null
      ? route.fallback()
      : route.fulfill({ status: 409, json: { code: refusal, message: "" } }),
  );
  const done = card.getByRole("button", { name: "로그인을 마쳤어요" });

  await test.step("거절 안내는 카드가 다른 단계로 바뀌면 지워진다", async () => {
    await done.click();
    await expect(card).toContainText("아직 로그인이 안 됐어요");
    await show({ ...STATE, step: "CODE", fields: ["code"] });
    await expect(card.getByLabel("인증번호")).toBeVisible();
    await expect(card).not.toContainText("아직 로그인이 안 됐어요");
  });

  await test.step("5분 뒤 작업 탭이 아직 열리지 않았으면 카드를 두고 기다리라고 알린다", async () => {
    await show(SETTLED);
    await expect(done).toBeVisible();
    refusal = "BROWSER_LOGIN_BUSY";
    await page.clock.runFor(5 * 60_000 + 2_000);
    await expect(page.getByTestId("login-card-screen")).toHaveCount(0);
    await done.click();
    await expect(card).toContainText(
      "로그인 완료를 기다리고 있어요. 잠시 뒤 다시 눌러 주세요.",
    );
    expect(closes).toEqual([]);
  });

  await test.step("탭이 열린 뒤 다시 누르면 카드를 닫고 이어 간다", async () => {
    refusal = null;
    await done.click();
    await expect(page.getByTestId("login-card")).toHaveCount(0);
    expect(closes).toEqual([{ outcome: "DONE" }]);
  });
});

for (const step of ["NOT_LOGIN", "UNKNOWN"])
  test(`로그인됐는지 확인하지 못한 카드(${step})는 남아서 「이대로 이어서 할게요」 를 보이고, 누르면 확인 안 된 마침으로 닫고 이어 간다 @both`, async ({
    page,
  }) => {
    await fakeScreen(page);
    const { card, closes } = await openCard(page, {
      ...STATE,
      step,
      fields: [],
      screen: "primary",
    });
    let refused = 0;
    await page.route(`**/handoffs/${ID}/close`, (route) =>
      refused++ === 0
        ? route.fulfill({
            status: 409,
            json: {
              code: "BROWSER_LOGIN_UNCONFIRMED",
              message: "로그인됐는지 확인하지 못했어요.",
            },
          })
        : route.fallback(),
    );
    const go = card.getByRole("button", { name: "이대로 이어서 할게요" });
    await expect(
      card.getByRole("button", { name: "로그인을 마쳤어요" }),
    ).toBeVisible();
    await expect(go).toHaveCount(0);

    await card.getByRole("button", { name: "로그인을 마쳤어요" }).click();
    await expect(card).toContainText("로그인됐는지 확인하지 못했어요");
    await go.click();

    await expect(page.getByTestId("login-card")).toHaveCount(0);
    expect(closes).toEqual([{ outcome: "DONE_UNCONFIRMED" }]);
  });

test("로그인됐는지 확인하지 못한 카드는 새 판단으로 사람 단계가 돼도 「이대로 이어서 할게요」 를 남기고, 인증번호 단계가 되면 지운다", async ({
  page,
}) => {
  await fakeScreen(page);
  const { card, show } = await openCard(page, {
    ...STATE,
    step: "NOT_LOGIN",
    fields: [],
    screen: "primary",
  });
  await page.route(`**/handoffs/${ID}/close`, (route) =>
    route.fulfill({
      status: 409,
      json: { code: "BROWSER_LOGIN_UNCONFIRMED", message: "" },
    }),
  );
  const go = card.getByRole("button", { name: "이대로 이어서 할게요" });
  await card.getByRole("button", { name: "로그인을 마쳤어요" }).click();
  await expect(go).toBeVisible();

  await show(SETTLED);
  await expect(card).toContainText("화면에서 남은 로그인 단계를 마쳐 주세요");
  await expect(go).toBeVisible();

  await show({ ...STATE, step: "CODE", fields: ["code"] });
  await expect(card.getByLabel("인증번호")).toBeVisible();
  await expect(go).toHaveCount(0);
});

test("승인 화면은 안내 글을 글자 그대로, 남은 시간을 1초마다 줄여 보이고, 승인 화면 밖에서는 판단이 고른 제목과 물음, 단추를 보인다 @both", async ({
  page,
}) => {
  const { card, server, show } = await openCard(page, {
    ...SETTLED,
    approval: APPROVAL,
  });
  const approval = card.getByTestId("login-approval");

  await test.step("안내 글의 태그와 별표를 글자 그대로 보이고 화면의 단추를 카드 단추로 보인다", async () => {
    await expect(approval).toContainText(
      "카카오톡 메시지를 확인해 주세요. <b>굵게</b> **별표**",
    );
    await expect(approval.locator("b")).toHaveCount(0);
    await expect(
      approval.getByRole("button", { name: "다른 방법으로 인증" }),
    ).toBeVisible();
    await expect(
      card.getByRole("button", { name: "로그인을 마쳤어요" }),
    ).toBeVisible();
  });

  await test.step("남은 시간은 1초마다 줄어든다", async () => {
    const remaining = card.getByTestId("login-approval-remaining");
    const seconds = async () => {
      const [, minute, second] =
        /남은 시간 (\d+):(\d\d)$/.exec(await remaining.innerText()) ?? [];
      return Number(minute) * 60 + Number(second);
    };
    // 다시 읽기가 299초로 되돌리지 않게 남은 시간을 찾지 못한 답을 준다. 앞의 끝 시각을 그대로 쓴다.
    await expect(remaining).toHaveText(/^남은 시간 4:5\d$/);
    server.state = { ...SETTLED, approval: { ...APPROVAL, remaining: null } };
    // 저절로 흐르는 시간을 멈춰, 1초를 돌릴 때마다 정확히 1초씩 줄어드는지 본다.
    const now = await page.evaluate(() => Date.now());
    await page.clock.pauseAt(now + 2_000);
    const before = await seconds();
    for (const passed of [1, 2, 3]) {
      await page.clock.runFor(1_000);
      await expect.poll(seconds).toBe(before - passed);
    }
    await page.clock.resume();
  });

  await test.step("승인 단추는 쓰임과 상관없이 화면 글을 자르지 않고 줄을 바꿔 보인다", async () => {
    const long =
      "등록한 휴대폰으로 인증 요청을 다시 보내고 앱에서 확인하기 (최대 3회까지 다시 보낼 수 있어요)";
    await show({
      ...SETTLED,
      approval: {
        ...APPROVAL,
        actions: [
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
        ],
      },
    });
    const wrapped = approval.getByRole("button", { name: long });
    await expect(wrapped).toHaveText(long);
    // 쓰임이 있어도 화면 글 그대로다
    await expect(
      approval.getByRole("button", { name: "Resend" }),
    ).toBeVisible();
    // 줄을 바꾸지 않으면 단추를 담은 칸까지 넓어지므로 단추 안의 넘침과 함께 화면 밖으로 나갔는지도 잰다
    expect(
      await wrapped.evaluate((button) => ({
        inside: button.scrollWidth <= button.clientWidth,
        onScreen:
          button.getBoundingClientRect().right <=
          document.documentElement.clientWidth,
      })),
    ).toEqual({ inside: true, onScreen: true });
  });

  await test.step("안내 글이 없는 승인 화면은 기본 문구를 보인다", async () => {
    await expect(card).not.toContainText("휴대폰에서 승인해 주세요");
    await show({ ...SETTLED, approval: { ...APPROVAL, guide: [] } });
    await expect(approval).toContainText("휴대폰에서 승인해 주세요");
  });

  await test.step("승인 화면 밖의 사람 할 일은 판단이 고른 제목과 물음, 단추를 보이고 휴대폰 승인 문구를 보이지 않는다", async () => {
    const choice = {
      id: "fedcba9876543210fedcba9876543210",
      label: "기존 계정으로 로그인",
      resend: false,
      use: "CONTINUE",
    };
    await show({
      ...SETTLED,
      humanTitle: "이미 가입한 계정이 있어요",
      siteMessage: "기존 이메일 계정으로 로그인할까요?",
      choices: [choice],
    });
    // 제목은 판단이 고른 화면 글 그대로, 본문은 판단의 물음이다. 서버와 웹이 지은 단계 문구가 섞이지 않는다
    await expect(card).toContainText(
      '"이미 가입한 계정이 있어요" 화면이 떴어요',
    );
    await expect(card).toContainText("기존 이메일 계정으로 로그인할까요?");
    await expect(approval).toHaveCount(0);
    await expect(card).not.toContainText("휴대폰에서 승인해 주세요");

    server.replies = [STATE];
    await card.getByRole("button", { name: choice.label }).click();
    await expect(card.getByLabel("아이디")).toBeVisible();
    expect(server.actions).toEqual([{ action: choice.id }]);
  });

  await test.step("칸 단계에서도 다시 읽어 사이트 화면이 승인으로 바뀌면 승인 카드를 보인다", async () => {
    await show({ ...SETTLED, approval: APPROVAL });
    await expect(approval).toContainText("카카오톡 메시지를 확인해 주세요.");
    await expect(card.getByLabel("아이디")).toHaveCount(0);
  });

  await test.step("카드로 할 수 없는 일이면 「화면 열기」 가 「로그인을 마쳤어요」 보다 먼저 보인다", async () => {
    await show({
      ...SETTLED,
      screen: "primary",
      siteMessage: "퍼즐을 맞춰 주세요",
    });
    await expect(card).toContainText("퍼즐을 맞춰 주세요");
    const names = await card
      .getByRole("button", { name: /^(화면 열기|로그인을 마쳤어요)$/ })
      .allTextContents();
    expect(names).toEqual(["화면 열기", "로그인을 마쳤어요"]);
  });

  await test.step("로그인 화면이 아니면 정해 둔 문구 대신 판단이 쓴 한 줄을 보인다", async () => {
    await show({
      ...STATE,
      step: "NOT_LOGIN",
      fields: [],
      screen: "primary",
      siteMessage: "화면에서 로그인됐는지 확인해 주세요",
    });
    await expect(card).toContainText("화면에서 로그인됐는지 확인해 주세요");
    await expect(card).not.toContainText("로그인 화면을 찾지 못했어요");
  });
});

test("남은 시간이 0 이 되면 「시간이 지났어요」 와 「다시 요청」 을 보이고, 다시 요청하면 앞의 끝 시각을 버리고 새 승인을 기다린다 @both", async ({
  page,
}) => {
  const { card, server, show } = await openCard(page, {
    ...SETTLED,
    approval: { ...APPROVAL, remaining: 2 },
  });
  const remaining = card.getByTestId("login-approval-remaining");
  const again = card.getByRole("button", { name: "다시 요청" });
  const done = card.getByRole("button", { name: "로그인을 마쳤어요" });
  const unknown = { ...SETTLED, approval: { ...APPROVAL, remaining: null } };
  await expect(remaining).toBeVisible();

  await test.step("시간이 지나면 「로그인을 마쳤어요」 를 숨긴다", async () => {
    // 그 뒤 다시 읽은 화면에서 남은 시간을 찾지 못하면 앞의 끝 시각을 그대로 쓴다
    server.state = unknown;
    await page.clock.runFor(3_000);
    await expect(card).toContainText("시간이 지났어요");
    await expect(again).toBeVisible();
    await expect(done).toHaveCount(0);
    await expect(card.getByTestId("login-card-text")).toHaveCount(0);
    await expect(card.getByRole("button", { name: "화면 열기" })).toBeVisible();
  });

  await test.step("다시 요청의 답에 남은 시간이 없으면 남은 시간 없이 승인을 기다린다", async () => {
    await again.click();
    await expect(card).toContainText("카카오톡 메시지를 확인해 주세요");
    await expect(card).not.toContainText("시간이 지났어요");
    await expect(done).toBeVisible();
    await expect(remaining).toHaveCount(0);
    expect(server.retries).toBe(1);
  });

  await test.step("사이트가 시간이 지났다고 한 화면도 한 번 다시 요청하면 새 남은 시간을 보인다", async () => {
    await show({ ...SETTLED, approval: { ...APPROVAL, expired: true } });
    await expect(card).toContainText("시간이 지났어요");
    server.replies = [
      { ...SETTLED, approval: { ...APPROVAL, remaining: 180 } },
    ];
    await again.click();
    await expect(remaining).toHaveText(/^남은 시간 (3:00|2:5\d)$/);
    await expect(done).toBeVisible();
    expect(server.retries).toBe(2);
  });
});

test("카드 단추는 그 번호를 한 번만 보내고 응답 전에는 한 줄로 접으며, 누르기 전에 시작한 읽기가 늦게 와도 새 단계를 덮지 않는다 @both", async ({
  page,
}) => {
  const requests = [
    { id: "aaaaaaaaaaaaaaaa", label: "문자로 받기", resend: false },
    { id: "bbbbbbbbbbbbbbbb", label: "메일로 받기", resend: false },
  ];
  const { card, server, show } = await openCard(page, {
    ...STATE,
    step: "CODE",
    fields: [],
    codeRequests: requests,
  });
  const code = { ...STATE, step: "CODE", fields: ["code"] };
  const approval = { ...SETTLED, approval: APPROVAL };
  const other = card.getByRole("button", { name: "다른 방법으로 인증" });

  await test.step("인증번호를 받을 곳을 고르면 그 번호를 보내고, 서버가 누른 단추는 「다시 보내기」 로 보인다", async () => {
    const buttons = card
      .getByTestId("login-card-code-requests")
      .getByRole("button");
    await expect(card).toContainText("인증번호를 받을 곳을 골라 주세요");
    await expect(buttons).toHaveText(["문자로 받기", "메일로 받기"]);
    server.replies = [
      { ...code, codeRequests: [{ ...requests[1], resend: true }] },
    ];
    await buttons.last().click();
    await expect(card.getByLabel("인증번호")).toBeVisible();
    await expect(buttons).toHaveText(["다시 보내기"]);
    await expect(card).toContainText("받은 인증번호를 넣어 주세요");
    expect(server.actions).toEqual([{ action: requests[1].id }]);
  });

  await test.step("보내는 동안은 단추 없이 한 줄로 접고, 응답이 오면 인증번호 칸을 보인다", async () => {
    await show(approval);
    let release = () => {};
    const answered = new Promise<void>((resolve) => (release = resolve));
    const actions: unknown[] = [];
    await page.route(`**/handoffs/${ID}/login/action`, async (route) => {
      actions.push(route.request().postDataJSON());
      await answered;
      server.state = code;
      return route.fulfill({ json: code });
    });
    await other.click();
    // 두 번 보내지 않게 누른 종류의 한 줄로 접는다(in-chat-login 스펙 DECISION105)
    await expect(card.getByTestId("login-card-working")).toContainText(
      "요청을 확인했어요. 계속해 볼게요.",
    );
    await expect(card.getByRole("button")).toHaveCount(0);
    release();
    await expect(card.getByLabel("인증번호")).toBeVisible();
    await expect(card).toContainText("문자로 받은 인증번호를 넣어 주세요");
    expect(actions).toEqual([{ action: APPROVAL.actions[0].id }]);
  });

  await test.step("단추를 누르기 전에 시작한 읽기가 응답 뒤에 와도 옛 승인 화면으로 되돌리지 않는다", async () => {
    await show(approval);
    await expect(other).toBeVisible();
    let releaseRead = () => {};
    const lateRead = new Promise<void>((resolve) => (releaseRead = resolve));
    let reads = 0;
    await page.route(`**/handoffs/${ID}/login`, async (route) => {
      reads += 1;
      await lateRead;
      return route.fulfill({ json: approval });
    });
    await page.clock.runFor(POLL_MS);
    await expect.poll(() => reads).toBeGreaterThanOrEqual(1);

    await other.click();
    await expect(card.getByLabel("인증번호")).toBeVisible();
    // 붙잡았던 읽기의 응답이 화면에 닿을 때까지 기다린다
    const late = page.waitForResponse(`**/handoffs/${ID}/login`);
    releaseRead();
    await late;
    await expect(card.getByLabel("인증번호")).toBeVisible();
    await expect(card.getByTestId("login-approval")).toHaveCount(0);
  });
});

test("보안 질문과 그림 글자는 화면의 물음을 답 칸의 이름으로 한 번만 보이고, 그림을 카드 폭으로 그리며, 넣은 값을 한 번만 보낸다 @both", async ({
  page,
}) => {
  const captcha = {
    ...STATE,
    step: "CAPTCHA",
    fields: ["captcha"],
    captcha: { image: CAPTCHA_PNG, refresh: null as string | null },
  };
  const question = "가장 기억에 남는 선생님 이름은?";
  const asked = "가장 비싼 물건의 개당 가격을 넣어 주세요";
  const { card, server, show } = await openCard(page, captcha);
  const line = card.getByTestId("login-card-question");
  const picture = card.getByTestId("login-card-captcha");

  await test.step("그림 글자에 판단이 옮긴 물음이 없으면 기본 안내가 답 칸의 이름이다", async () => {
    await expect(line).not.toBeEmpty();
    const text = (await line.textContent()) ?? "";
    await expect(card.getByLabel(text)).toBeVisible();
  });

  await test.step("보안 질문은 질문 글이 이름인 가린 칸에 답을 받는다", async () => {
    await show({ ...STATE, step: "QUESTION", fields: ["answer"], question });
    await expect(line).toHaveText(question);
    await expect(card).toContainText("화면의 질문에 답해 주세요");
    await expect(card.getByLabel(question)).toHaveAttribute("type", "password");
    server.replies = [
      {
        ...captcha,
        captcha: { image: CAPTCHA_PNG, refresh: "cccccccccccccccc" },
        siteMessage: asked,
      },
    ];
    await enterLogin(page, card, [[question, "김선생"]], "확인");
  });

  await test.step("그림 글자의 물음은 띠가 아니라 그림 아래, 답 칸 바로 위에 한 번만 보인다", async () => {
    await expect(picture).toHaveAttribute("src", CAPTCHA_PNG);
    await expect(line).toHaveText(asked);
    await expect(card.getByText(asked)).toHaveCount(1);
    await expect(card).not.toContainText("로그인을 받지 않았어요");
    const input = card.getByLabel(asked);
    await expect(input).toBeVisible();
    const box = (await picture.boundingBox())!;
    const cardBox = (await card.boundingBox())!;
    const lineBox = (await line.boundingBox())!;
    const inputBox = (await input.boundingBox())!;
    // 그림은 카드 폭의 대부분을 쓴다. 옛 카드는 높이 56px 띠에 줄여 그려 물음이 잘렸다
    expect(box.width).toBeGreaterThan(cardBox.width * 0.6);
    // 그림, Q 줄, 답 칸 순서다
    expect(lineBox.y).toBeGreaterThan(box.y + box.height);
    expect(inputBox.y).toBeGreaterThan(lineBox.y + lineBox.height - 1);
  });

  await test.step("「다른 그림」 은 그 번호를 보내고, 넣은 값은 단계마다 한 번만 보낸다", async () => {
    server.replies = [
      {
        ...captcha,
        captcha: { image: CAPTCHA_PNG, refresh: "dddddddddddddddd" },
        siteMessage: asked,
      },
      { ...STATE, step: "DONE", fields: [], notice: "saved", tab: null },
    ];
    await card.getByRole("button", { name: "다른 그림" }).click();
    await expect
      .poll(() => server.actions)
      .toEqual([{ action: "cccccccccccccccc" }]);
    await enterLogin(page, card, [[asked, "XK3P9"]], "확인");
    await expect
      .poll(() => server.posts)
      .toEqual([
        { answer: "김선생", site: "naver.com" },
        { captcha: "XK3P9", site: "naver.com" },
      ]);
  });
});
