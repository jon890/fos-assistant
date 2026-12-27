import { join } from "node:path";
import { expect, test, type Locator, type Page } from "@playwright/test";
import {
  gapOf,
  installClock,
  settle,
  still,
  watchPlacing,
} from "./card-place-view.ts";
import type { RoomTask, Scene } from "./card-place-room.tsx";
import { bundleComponent } from "./component-bundle.ts";
import { HANDOFF, ID, STATE } from "./login-card-values.ts";

/*
 * 로그인과 연결 카드가 놓이거나 옮겨질 때의 스크롤과 초점을 서버 없이 본다. 근거는 docs/features/browser/in-chat-login/design.md 의
 * 「자리를 옮겨도 남는 카드」 다. 카드와 스크롤은 제품 코드이고 화면 틀은 card-place-room.tsx 가 갖는다. 앱에서 이어져야만 보이는 것은
 * login-card-place.spec.ts 가 본다. worker 마다 한 페이지를 열어 차례로 쓰며, 시나리오마다 `open` 이 화면을 지우고 처음부터 다시 띄운다.
 */
const FIRST = ID;
const SECOND = "0190f5b4-0000-7000-8000-0000000000ab";
const THIRD = "0190f5b4-0000-7000-8000-0000000000ac";
const ROWS = [1, 2, 3, 4, 5, 6].map((id) => ({ id, height: 260 }));
const LAST = 6;
const SECRET = "fos-test-secret-Wb1";
const STATES = {
  login: STATE,
  "simple-auth": {
    site: "gov.kr",
    siteName: "정부24",
    step: "FORM",
    apps: [{ id: "app-naver", name: "네이버" }],
    fields: [
      {
        kind: "name",
        label: "이름",
        secret: false,
        options: [],
        saving: true,
        onceOptions: [],
      },
    ],
    saved: false,
    saving: true,
  },
  connection: {
    connectorId: "career",
    connectorTitle: "커리어",
    status: "READY",
    saved: false,
    available: true,
    oauth: null,
    fields: [
      {
        key: "token",
        label: "접속 토큰",
        description: "",
        secret: true,
        required: true,
        pattern: null,
        options: false,
        guideUrl: null,
        guideText: null,
      },
    ],
    examples: [],
    actionSummary: "READ_ONLY",
    secretCopied: false,
  },
};
// 앱처럼 목록 아래쪽을 떠 있는 입력창이 가리는 만큼 비운다
const CSS = `
  * { box-sizing: border-box; margin: 0 }
  [data-testid="message-scroll"] { height: calc(100vh - 56px); overflow: hidden auto; position: relative; padding: 12px 12px 172px; scroll-padding-bottom: 160px }
  [data-testid="task-card"] { padding: 12px }
  input { display: block; height: 44px }
  svg { width: 16px; height: 16px }`;

let page: Page;
let list: Locator;

test.beforeAll(async ({ browser }, testInfo) => {
  const { viewport } = testInfo.project.use;
  page = await browser.newPage({ viewport, reducedMotion: "reduce" });
  list = page.getByTestId("message-scroll");
  await installClock(page);
  await page.setContent(`<style>${CSS}</style><div id="room"></div>`);
  await page.addScriptTag({
    content: bundleComponent(join(import.meta.dirname, "card-place-room.tsx"), {
      "next/navigation": join(import.meta.dirname, "card-place-navigation.ts"),
    }),
  });
});
test.afterAll(() => page.close());

function handoff(origin: number, id = FIRST, need = "LOGIN") {
  return { ...HANDOFF, handoffId: id, need, originExecutionId: origin };
}

function task(answer: number, extra: Partial<RoomTask> = {}): RoomTask {
  return { id: 1, answer, handoffIds: [FIRST], ...extra };
}

/** 화면을 처음부터 띄운다. 주지 않은 것은 다 받은 긴 대화다. */
function open(first: Partial<Scene>, { notice = false } = {}) {
  const scene: Scene = {
    rows: ROWS,
    tasks: [],
    handoffs: [],
    revision: 0,
    sending: false,
    states: STATES,
    css: "",
    ...first,
  };
  return page.evaluate(([scene, notice]) => window.room.open(scene, notice), [
    scene,
    notice,
  ] as const);
}

function set(change: Partial<Scene>) {
  return page.evaluate((change) => window.room.set(change), change);
}

function cardOf(id = FIRST) {
  return page.locator(`[data-handoff-card="${id}"]`);
}
const passwordOf = (card: Locator) => card.getByLabel("비밀번호");
const topNow = () => list.evaluate((element) => element.scrollTop);
const newMessage = () => page.getByRole("button", { name: "새 메시지" });
const moved = () => page.locator("[data-moved-card]").locator(cardOf());
const attached = () => page.getByTestId("task-card").locator(cardOf());

/** 답 `origin` 이 띄운 카드로 알림에서 들어와, 맡긴 일 목록이 늦는 동안 그 답 아래의 펼친 카드를 본다. */
async function enterFromNotice(
  origin: number,
  {
    need = "LOGIN",
    id = FIRST,
    ...scene
  }: Partial<Scene> & { need?: string; id?: string } = {},
) {
  await open(
    { tasks: null, handoffs: [handoff(origin, id, need)], ...scene },
    { notice: true },
  );
  const card = page
    .locator(`[data-message-id="${origin}"]`)
    .locator(cardOf(id));
  await expect(card).toBeInViewport();
  await expect(card).toHaveAttribute("data-expanded", "true");
  await still(page);
}

/** 긴 대화를 맨 아래에서 보는 중에 앞 답이 띄운 로그인 카드가 새로 떠서 화면이 카드로 간다. */
async function showFresh(scene: Partial<Scene> = {}) {
  await open(scene);
  await still(page);
  expect(await gapOf(page)).toBeLessThanOrEqual(1);
  await set({ handoffs: [handoff(2)], revision: 1 });
  await expect(passwordOf(cardOf())).toHaveCount(1);
  await expect(cardOf()).toBeInViewport();
  await still(page);
}

/** 카드를 띄운 일이 대화 뒤로 옮겨져 카드도 마지막 메시지 아래의 맡긴 일 카드로 간다. */
async function moveToEnd() {
  await set({ tasks: [task(2, { movedAfter: LAST })] });
  await expect(moved()).toHaveCount(1);
}

test.describe("옮겨진 카드를 화면이 따라간다", () => {
  for (const [need, name] of [
    ["LOGIN", "로그인"],
    ["SIMPLE_AUTH", "간편인증"],
    ["CONNECTION", "서비스 연결"],
  ])
    test(`알림으로 간 ${name} 카드가 늦게 온 맡긴 일 목록 때문에 뒤로 옮겨진다 @both`, async () => {
      await enterFromNotice(2, { need });
      await moveToEnd();
      await settle(page);
      await expect(moved()).toBeInViewport({ ratio: 0.9 });
    });

  test("대화를 보는 중에 새로 뜬 카드가 뒤로 옮겨진다", async () => {
    await showFresh();
    await moveToEnd();
    await expect(cardOf()).toBeInViewport();
  });

  test("새로 뜬 카드가 그 답의 맡긴 일 카드로 들어간 다음 뒤로 옮겨진다", async () => {
    await showFresh();
    await set({ tasks: [task(2)] });
    await expect(attached()).toHaveCount(1);
    await still(page);
    await moveToEnd();
    await expect(cardOf()).toBeInViewport();
  });

  test("천천히 펼쳐지는 맡긴 일 카드로 옮겨져도 다 펼쳐진 카드가 보인다", async () => {
    const opened = (height: number) =>
      `[data-moved-card] { overflow: hidden; max-height: ${height}px }`;
    await showFresh({ css: opened(0) });
    await moveToEnd();
    await page.clock.runFor(200);
    // 그리기마다 100px 넘게 자라면 목록은 맨 아래를 보던 것을 놓치고, 되풀이해 맞추는 것만 카드를 보인다
    for (const height of [150, 300, 450, 600, 2000]) {
      await set({ css: opened(height) });
      await page.evaluate(() => window.nextPaint!());
    }
    await settle(page);
    await expect(cardOf()).toBeInViewport({ ratio: 0.9 });
  });

  test("다른 탭을 보는 동안 옮겨져도 돌아오면 펼쳐진 카드가 보인다", async () => {
    await showFresh({
      css: "[data-moved-card] { overflow: hidden; max-height: 0 }",
    });
    // 뒤에 있는 탭처럼 그리기 콜백만 붙잡아 둔다. `back` 을 부르면 돌아온 것처럼 다시 흐른다
    const back = await page.evaluateHandle(() => {
      const original = window.requestAnimationFrame;
      const held: FrameRequestCallback[] = [];
      window.requestAnimationFrame = (callback) => held.push(callback);
      return () => {
        window.requestAnimationFrame = original;
        for (const callback of held) original(callback);
      };
    });
    await moveToEnd();
    // 카드를 맞추는 시간(600ms)이 그리기 없이 지나간다. 펼쳐지는 것도 돌아온 뒤다
    await page.clock.runFor(1000);
    await back.evaluate((resume) => resume());
    await set({ css: "" });
    await settle(page);
    await expect(cardOf()).toBeInViewport({ ratio: 0.9 });
  });
});

test.describe("알림으로 간 카드가 입력창에 가리지 않는다", () => {
  /** 카드가 입력창에 가리지 않는 자리에 다 들어 있는지 본다. 가리는 높이는 목록이 스크롤을 비켜 멈추는 여백이다. */
  const uncovered = (id = FIRST) =>
    cardOf(id).evaluate((card) => {
      const scroll = card.closest('[data-testid="message-scroll"]')!;
      const covered = Number.parseFloat(
        getComputedStyle(scroll).scrollPaddingBottom,
      );
      const box = card.getBoundingClientRect();
      const area = scroll.getBoundingClientRect();
      return box.top >= area.top && box.bottom <= area.bottom - covered + 1;
    });

  for (const [need, name] of [
    ["LOGIN", "로그인"],
    ["SIMPLE_AUTH", "간편인증"],
    ["CONNECTION", "서비스 연결"],
  ])
    test(`${name} 카드가 상태를 늦게 받아 길어져도 아래쪽까지 보인다${need === "LOGIN" ? " @both" : ""}`, async () => {
      // 간편인증은 받은 상태를 넘기기 번호마다 화면에 남겨, 앞 시나리오가 받은 번호를 쓰면 처음부터 긴 카드다
      await enterFromNotice(LAST, {
        need,
        id: THIRD,
        tasks: [],
        states: null,
      });
      const height = async () => (await cardOf(THIRD).boundingBox())!.height;
      const before = await height();
      await set({ states: STATES });
      await expect.poll(height).toBeGreaterThan(before);
      await still(page);
      expect(await uncovered(THIRD)).toBe(true);
      await expect(newMessage()).toHaveCount(0);
    });

  test("입력창 위에 안내가 떠서 가리는 자리가 늘어도 아래쪽까지 보인다", async () => {
    // 뒤에 답이 더 있어 맨 아래를 따라가지 않는 자리다
    await open({ handoffs: [], tasks: [] });
    await still(page);
    await list.evaluate((element) => element.scrollTo({ top: 0 }));
    await still(page);
    await set({ handoffs: [handoff(4)], revision: 1 });
    await expect(passwordOf(cardOf())).toHaveCount(1);
    await still(page);
    expect(await uncovered()).toBe(true);
    await set({
      css: '[data-testid="message-scroll"] { padding-bottom: 232px !important; scroll-padding-bottom: 220px !important }',
    });
    await still(page);
    expect(await uncovered()).toBe(true);
  });
});

test.describe("옮겨지기 전에 사람이 움직였으면 따라가지 않는다", () => {
  const acts: Record<string, () => Promise<void>> = {
    스크롤: async () => {
      const before = await topNow();
      const box = (await list.boundingBox())!;
      await page.mouse.move(box.x + 5, box.y + box.height / 2);
      await page.mouse.wheel(0, -80);
      await expect.poll(topNow).toBeLessThan(before);
    },
    누름: () => list.click({ position: { x: 2, y: 200 } }),
    글쇠: () => page.keyboard.press("ArrowDown"),
  };
  for (const [name, act] of Object.entries(acts))
    for (const [from, show] of [
      ["알림으로 간", () => enterFromNotice(2)],
      ["새로 뜬", () => showFresh()],
    ] as const)
      // 멈추는 것은 폭과 상관없어 휴대폰 폭에서는 하나만 본다
      test(`${from} 카드, ${name}${from === "새로 뜬" && name === "스크롤" ? " @both" : ""}`, async () => {
        await show();
        await act();
        await moveToEnd();
        const { shown } = await watchPlacing(page, moved());
        expect(shown).toBe(false);
      });
});

test.describe("옮겨져도 치던 칸의 초점이 남는다", () => {
  /** 이미 있던 카드를 펼치고 비밀번호를 넣는다. 처음에는 접혀 있다. */
  async function typePassword(first: Partial<Scene> = {}) {
    await open({ handoffs: [handoff(LAST)], ...first });
    await cardOf().getByRole("button", { name: "로그인하기" }).click();
    const password = passwordOf(cardOf());
    await password.fill(SECRET);
    return password;
  }

  test("화면 밖의 맡긴 일 카드로 옮겨지면 넣던 칸을 보인다", async () => {
    const password = await typePassword();
    await set({ tasks: [task(1)] });
    await expect(attached()).toHaveCount(1);
    await expect(password).toBeInViewport({ ratio: 1 });
    await expect(password).toBeFocused();
    await expect(password).toHaveValue(SECRET);
  });

  test("펼쳐지며 나타나 잠시 초점을 받지 못하는 맡긴 일 카드로 옮겨져도 초점과 커서가 돌아온다", async () => {
    const password = await typePassword({
      tasks: [task(1, { handoffIds: [] })],
      css: "[data-moved-card] { visibility: hidden }",
    });
    await password.evaluate((input: HTMLInputElement) =>
      input.setSelectionRange(3, 5),
    );
    await set({ tasks: [task(1, { movedAfter: LAST })] });
    await expect(moved()).toHaveCount(1);
    // 초점을 받지 못하는 동안에도 프레임이 여럿 지나간다
    await page.clock.runFor(100);
    await expect(password).not.toBeFocused();
    await set({ css: "" });
    await settle(page);
    await expect(password).toBeFocused();
    expect(
      await password.evaluate((input: HTMLInputElement) => [
        input.selectionStart,
        input.selectionEnd,
      ]),
    ).toEqual([3, 5]);
    await expect(password).toBeInViewport({ ratio: 1 });
  });

  test("같은 로그인을 가진 맡긴 일 카드가 하나씩 사라져도 초점이 아이디 칸으로 가지 않는다", async () => {
    const [one, two, three] = [1, 2, 3].map((id) => task(LAST, { id }));
    const holder = (id: number) =>
      page.locator(`[data-task-id="${id}"]`).locator(cardOf());
    const password = await typePassword({ tasks: [one] });
    const username = cardOf().getByLabel("아이디");
    // 새 자리가 생겨 카드가 옮겨 간 뒤, 아이디 칸에 초점이 있을 때 카드가 없는 옛 자리가 사라진다
    await set({ tasks: [one, two] });
    await expect(holder(2)).toHaveCount(1);
    await username.focus();
    await set({ tasks: [two] });
    await expect(page.getByTestId("task-card")).toHaveCount(1);
    await password.fill(SECRET);
    await set({ tasks: [two, three] });
    await expect(holder(3)).toHaveCount(1);
    await expect(password).toBeFocused();
    await page.keyboard.press("End");
    await page.keyboard.type("9");
    await expect(password).toHaveValue(`${SECRET}9`);
    await expect(username).toHaveValue("");
  });
});

// 휴대폰 폭에서는 아래에서 올라오는 입력창에 값을 넣는다
test("로그인 카드 둘에 값을 넣고 함께 옮겨도 값이 섞이지 않고 누른 카드의 값만 그 넘기기로 보낸다 @both", async () => {
  const narrow = page.viewportSize()!.width < 1024;
  const values = {
    [FIRST]: { username: "first-user", password: "first-secret-Wb1" },
    [SECOND]: { username: "second-user", password: "second-secret-Wb1" },
  };
  await open({ handoffs: [handoff(LAST), handoff(LAST, SECOND)] });
  for (const [id, value] of Object.entries(values)) {
    const card = cardOf(id);
    await card.getByRole("button", { name: "로그인하기" }).click();
    if (narrow) await card.getByLabel("아이디").click();
    const fields = narrow ? page.locator(`[data-login-sheet="${id}"]`) : card;
    await fields.getByLabel("아이디").fill(value.username);
    await fields.getByLabel("비밀번호").fill(value.password);
    if (narrow) await fields.getByRole("button", { name: "닫기" }).click();
  }
  const kept = async () => {
    for (const [id, value] of Object.entries(values)) {
      await expect(cardOf(id).getByLabel("아이디")).toHaveValue(value.username);
      await expect(passwordOf(cardOf(id))).toHaveValue(value.password);
    }
  };
  await kept();
  // 놓이는 차례도 바꾼다
  await set({
    tasks: [
      task(LAST, { handoffIds: [SECOND] }),
      task(LAST, { id: 2, handoffIds: [FIRST] }),
    ],
  });
  await expect(
    page.getByTestId("task-card").getByTestId("login-card"),
  ).toHaveCount(2);
  await kept();
  await cardOf(SECOND).getByRole("button", { name: "네이버로 로그인" }).click();
  await expect
    .poll(() => page.evaluate(() => window.room.posts()))
    .toEqual([
      {
        url: expect.stringContaining(`/handoffs/${SECOND}/login`),
        body: { ...values[SECOND], site: "naver.com" },
      },
    ]);
  await expect(passwordOf(cardOf())).toHaveValue(values[FIRST].password);
});

test.describe("맨 아래를 보고 있지 않으면 화면을 움직이지 않는다", () => {
  /** 마지막 답이 띄운 카드로 들어와, 카드 상태를 받기 전의 짧은 카드를 맨 아래에서 본다. */
  async function enterShortCard(css = "") {
    await enterFromNotice(LAST, { states: null, css });
    await set({ tasks: [task(LAST)] });
    await expect(attached()).toHaveCount(1);
    await settle(page);
    expect(await gapOf(page)).toBeLessThanOrEqual(1);
  }

  /** 상태가 와 아이디와 비밀번호 칸이 나오고 카드가 길어진다. 그동안의 스크롤 자리를 돌려준다. */
  async function growCard() {
    const before = await list.evaluate((element) => element.scrollHeight);
    await set({ states: STATES });
    await expect(passwordOf(cardOf())).toHaveCount(1);
    expect(
      await list.evaluate((element) => element.scrollHeight),
    ).toBeGreaterThan(before);
    return (await watchPlacing(page, cardOf())).tops;
  }

  /** 맨 위로 올려 「최근 대화로」 단추를 띄운다. */
  async function goUp() {
    await list.evaluate((element) => element.scrollTo({ top: 60 }));
    const latest = page.getByRole("button", { name: "최근 대화로" });
    await expect(latest).toBeVisible();
    return latest;
  }

  test("위로 올려 읽는 중에 로그인 칸이 나와 카드가 길어진다 @both", async () => {
    await enterShortCard();
    await list.evaluate((element) => element.scrollBy(0, -300));
    await still(page);
    const top = await topNow();
    expect(await growCard()).toEqual([top]);
  });

  test("위로 올려 읽는 중이고 카드에 초점이 없을 때 카드가 옮겨진다", async () => {
    await open({ handoffs: [handoff(LAST)] });
    await expect(cardOf()).toBeVisible();
    await still(page);
    await goUp();
    await set({ tasks: [task(LAST)] });
    await expect(attached()).toHaveCount(1);
    expect((await watchPlacing(page, cardOf())).tops).toEqual([60]);
  });

  test("맨 아래에서 펼친 긴 내용을 조금 내려 읽는 중에 카드가 길어진다", async () => {
    await enterShortCard();
    // 마지막 답 아래가 길게 펼쳐진 것처럼 높이만 늘린다. 카드의 높이는 그대로라 목록이 따라가지 않는다
    await list.evaluate((element) => {
      const filler = document.createElement("div");
      filler.style.height = "900px";
      element.firstElementChild!.append(filler);
      element.scrollBy(0, 200);
    });
    await still(page);
    expect(await gapOf(page)).toBeGreaterThan(300);
    const top = await topNow();
    expect(await growCard()).toEqual([top]);
  });

  test("카드가 화면보다 길어지는 것만으로는 화면을 내려 카드 위쪽을 가리지 않는다 @both", async () => {
    // 간편 로그인 단추가 많은 사이트처럼 카드를 길게 한다
    await enterShortCard('input[type="password"] { margin-bottom: 900px }');
    await growCard();
    const place = await cardOf().evaluate((card) => {
      const scroll = card.closest('[data-testid="message-scroll"]')!;
      const box = card.getBoundingClientRect();
      return {
        top: box.top - scroll.getBoundingClientRect().top,
        taller: box.height > scroll.clientHeight,
      };
    });
    expect(place.taller).toBe(true);
    expect(place.top).toBeGreaterThanOrEqual(0);
  });

  test("「최근 대화로」 로 내려가다 중간에 멈춘 뒤 카드가 길어지고 새 답이 오면 새 메시지 단추만 뜬다", async () => {
    await enterShortCard();
    const latest = await goUp();
    await page.emulateMedia({ reducedMotion: "no-preference" });
    const stopped = await latest.evaluate(async (button) => {
      const element = document.querySelector('[data-testid="message-scroll"]')!;
      const end = element.scrollHeight - element.clientHeight;
      (button as HTMLElement).click();
      while (element.scrollTop < end / 3) await window.nextPaint!();
      element.scrollTo({ top: element.scrollTop, behavior: "instant" });
      return element.scrollTop;
    });
    await page.emulateMedia({ reducedMotion: "reduce" });
    await still(page);
    expect(await gapOf(page)).toBeGreaterThan(300);
    expect(Math.abs((await topNow()) - stopped)).toBeLessThanOrEqual(1);
    const top = await topNow();
    expect(await growCard()).toEqual([top]);
    await set({ rows: [...ROWS, { id: 7, height: 260 }] });
    await expect(newMessage()).toBeVisible();
    await still(page);
    expect(await topNow()).toBe(top);
  });
});

test.describe("카드로 간 것만으로는 새 메시지 단추가 뜨지 않는다", () => {
  test("다 들어오는 짧은 대화에서 카드가 옮겨져도 이어지는 긴 답을 따라간다", async () => {
    const short = [{ id: LAST, height: 40 }];
    await enterFromNotice(LAST, { rows: short });
    await set({ tasks: [task(LAST)] });
    await expect(attached()).toHaveCount(1);
    // 스크롤할 것이 없는 대화여야 스크롤 사건 없이 따라가기가 꺼지는지 본다
    expect(
      await list.evaluate(
        (element) => element.scrollHeight - element.clientHeight,
      ),
    ).toBeLessThanOrEqual(0);
    await settle(page);
    await expect(newMessage()).toHaveCount(0);
    for (const height of [40, 600, 1600]) {
      await set({ rows: [...short, { id: 7, height }], sending: true });
      await still(page);
      expect(await gapOf(page)).toBeLessThanOrEqual(1);
    }
    await set({ sending: false });
    await still(page);
    expect(await gapOf(page)).toBeLessThanOrEqual(1);
    await expect(newMessage()).toHaveCount(0);
  });

  test("앞 답이 띄운 카드로 알림에서 들어오는데 메시지가 넘기기보다 늦게 온다", async () => {
    await open({ rows: null, handoffs: [handoff(2)] }, { notice: true });
    // 진입 값은 넘기기를 읽어 처리한 뒤 지워진다
    await expect.poll(() => page.evaluate(() => window.room.search())).toBe("");
    await expect(page.locator("[data-message-id]")).toHaveCount(0);
    await set({ rows: ROWS });
    await expect(
      page.locator('[data-message-id="2"]').locator(cardOf()),
    ).toBeInViewport();
    await settle(page);
    await expect(cardOf()).toBeInViewport();
    expect(await gapOf(page)).toBeGreaterThan(100);
    await expect(newMessage()).toHaveCount(0);
  });

  test("맨 아래에 있던 카드가 늦게 온 맡긴 일 목록 때문에 앞 답으로 옮겨진다", async () => {
    // 카드의 상태가 오기 전이라 카드가 짧고 맨 아래를 따라가는 중이다
    await enterFromNotice(LAST, { states: null });
    expect(await gapOf(page)).toBeLessThanOrEqual(100);
    await set({ tasks: [task(1)] });
    await expect(attached()).toHaveCount(1);
    await settle(page);
    await expect(cardOf()).toBeInViewport({ ratio: 0.9 });
    expect(await gapOf(page)).toBeGreaterThan(100);
    await expect(newMessage()).toHaveCount(0);
  });
});
