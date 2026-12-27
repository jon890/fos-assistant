import { join } from "node:path";
import { expect, test, type Locator, type Page } from "@playwright/test";
import { bundleComponent } from "./component-bundle.ts";

/*
 * 저장한 계좌 카드가 번호를 어디에도 남기지 않는지와, 초점이 어디로 가는지를 서버 없이 본다. 근거는
 * docs/features/memory/account-numbers/design.md 의 「API 와 화면」 이다. 실제 Control Plane 과 이어지는 것은 profile.spec.ts 가 본다.
 */
const SCRIPT = bundleComponent(
  join(import.meta.dirname, "saved-accounts-view.tsx"),
);
const NUMBER = "110000004821";
const TYPED = "220-111-119930";
const ACCOUNT = {
  id: "0a1b2c3d",
  owner: "SELF",
  holder: "김합성",
  bank: "가짜은행",
  nickname: "생활비",
  last4: "4821",
};

type Answer = { status: number; body: unknown };
type Stage = Window & {
  answers: Record<string, Answer>;
  /** 목록 응답을 준 횟수다 */
  listReads: number;
  /** 이 `메서드 경로` 의 답을 `release` 까지 붙잡는다. 답의 내용은 요청할 때 정해진다 */
  hold?: string;
  release?: () => void;
  leaveScreen(): void;
};

/** 카드를 띄운다. `answers` 는 `메서드 경로` 마다의 답이고, `hold` 는 붙잡을 답이다. */
async function open(
  page: Page,
  answers: Record<string, Answer>,
  hold?: string,
) {
  // 저장소를 쓸 수 있는 출처가 필요하다. 요청은 밖으로 나가지 않는다
  await page.route("https://card.test/", (route) =>
    route.fulfill({
      contentType: "text/html",
      body: '<div id="root"></div>',
    }),
  );
  await page.goto("https://card.test/");
  await page.evaluate(
    ({ given, held }) => {
      const stage = window as unknown as Stage;
      stage.answers = given;
      stage.hold = held;
      stage.listReads = 0;
      window.fetch = async (input, init) => {
        const key = `${init?.method ?? "GET"} ${String(input)}`;
        const { status, body } = stage.answers[key];
        if (key === stage.hold)
          await new Promise<void>((resolve) => (stage.release = resolve));
        if (key === "GET /api/me/accounts") stage.listReads++;
        return new Response(body === null ? null : JSON.stringify(body), {
          status,
        });
      };
    },
    { given: answers, held: hold },
  );
  await page.addScriptTag({ content: SCRIPT });
  return page.getByRole("region", { name: "저장한 계좌" });
}

const list = (accounts: unknown[], available = true, readable = true) => ({
  status: 200,
  body: { available, readable, accounts },
});

/** 번호가 남을 수 있는 자리의 글이다. React 가 요소에 단 상태와 속성까지 훑는다. 붙임표는 빼고 본다. */
async function traces(page: Page) {
  const found = await page.evaluate(() => {
    const seen = new Set<object>();
    const texts: string[] = [];
    const walk = (value: unknown) => {
      if (typeof value === "string") texts.push(value);
      if (!value || typeof value !== "object" || seen.has(value)) return;
      // 화면의 글자는 아래에서 따로 본다
      if (value instanceof Node || value === window) return;
      seen.add(value);
      for (const key of Object.keys(value))
        walk((value as Record<string, unknown>)[key]);
    };
    for (const element of document.querySelectorAll("*"))
      for (const key of Object.keys(element))
        if (key.startsWith("__react"))
          walk((element as unknown as Record<string, unknown>)[key]);
    return {
      react: texts.join("\n"),
      fibers: seen.size,
      kept: [
        location.href,
        JSON.stringify(history.state),
        JSON.stringify({ ...localStorage }),
        JSON.stringify({ ...sessionStorage }),
        document.cookie,
      ].join("\n"),
      screen: [
        document.body.innerHTML,
        ...[...document.querySelectorAll("input")].map((each) => each.value),
      ].join("\n"),
    };
  });
  const clean = (text: string) => text.replaceAll("-", "");
  return {
    ...found,
    react: clean(found.react),
    kept: clean(found.kept),
    screen: clean(found.screen),
  };
}

const NUMBER_PATH = `POST /api/me/accounts/${ACCOUNT.id}/number`;
const READY = {
  "GET /api/me/accounts": list([ACCOUNT]),
  [NUMBER_PATH]: { status: 200, body: { number: NUMBER } },
};

test("본 번호는 화면의 글자로만 있고, 숨기거나 화면을 떠나면 사라진다 @both", async ({
  page,
}) => {
  const printed: string[] = [];
  page.on("console", (message) => printed.push(message.text()));
  const card = await open(page, READY);
  const show = card.getByRole("button", { name: "생활비 번호 보기" });
  const hide = card.getByRole("button", { name: "생활비 번호 숨기기" });

  await test.step("누르기 전에는 뒤 네 자리만 있고, 누르면 번호가 보인다", async () => {
    await expect(card).toContainText("뒤 네 자리 4821");
    expect((await traces(page)).screen).not.toContain(NUMBER);
    await show.click();
    await expect(card.getByText(NUMBER, { exact: true })).toBeVisible();
    await expect(hide).toBeFocused();
  });

  await test.step("보이는 동안에도 상태, 저장소, 주소, 콘솔에는 없다", async () => {
    const found = await traces(page);
    // 훑은 것이 비어 있으면 아래 단언이 늘 통과한다
    expect(found.react).toContain("생활비");
    expect(found.react).not.toContain(NUMBER);
    expect(found.kept).not.toContain(NUMBER);
    expect(printed.join("\n")).not.toContain(NUMBER);
  });

  await test.step("숨기면 화면에서 지워진다", async () => {
    await hide.click();
    await expect(show).toBeVisible();
    expect((await traces(page)).screen).not.toContain(NUMBER);
  });

  await test.step("다른 주소로 떠나면 지워져 뒤로 가기로 되살아나지 않는다", async () => {
    await show.click();
    await expect(hide).toBeVisible();
    await page.evaluate(() => window.dispatchEvent(new Event("pagehide")));
    await expect(show).toBeVisible();
    expect((await traces(page)).screen).not.toContain(NUMBER);
  });

  await test.step("앱 안에서 화면을 옮기면 떼어 낸 요소에도 남지 않는다", async () => {
    await show.click();
    const shown = await card.getByText(NUMBER, { exact: true }).elementHandle();
    await page.evaluate(() => (window as unknown as Stage).leaveScreen());
    await expect
      .poll(() => shown!.evaluate((element) => element.textContent))
      .toBe("");
  });
});

test("번호가 오는 중에 화면을 떠나면 늦게 온 번호를 버린다", async ({
  page,
}) => {
  const card = await open(page, READY, NUMBER_PATH);
  const show = card.getByRole("button", { name: "생활비 번호 보기" });
  await show.click();
  await expect(show).toHaveAttribute("aria-busy", "true");
  await page.evaluate(() => {
    window.dispatchEvent(new Event("pagehide"));
    (window as unknown as Stage).release?.();
  });
  await expect(show).not.toHaveAttribute("aria-busy");
  // 늦은 답을 읽을 틈을 준 뒤에도 비어 있어야 한다
  await page.evaluate(
    () => new Promise((resolve) => requestAnimationFrame(resolve)),
  );
  expect((await traces(page)).screen).not.toContain(NUMBER);
});

test("적은 번호는 상태에 두지 않고 저장하면 사라지며, 초점은 양식과 고친 줄을 따라간다", async ({
  page,
}) => {
  const saved = { ...ACCOUNT, id: "ffff0000", nickname: "월급", last4: "9930" };
  const typed = TYPED.replaceAll("-", "");
  const card = await open(page, {
    ...READY,
    "POST /api/me/accounts": {
      status: 400,
      body: { code: "VALIDATION_FAILED", message: "번호를 확인해 주세요." },
    },
    [`DELETE /api/me/accounts/${ACCOUNT.id}`]: { status: 204, body: null },
  });
  const add = card.getByRole("button", { name: "계좌 더하기" });

  await test.step("취소하면 더하기 단추로 돌아온다", async () => {
    await add.click();
    await expect(card.getByLabel("누구 계좌인가요")).toBeFocused();
    await card.getByRole("button", { name: "취소" }).click();
    await expect(add).toBeFocused();
  });

  await test.step("거절되면 까닭을 보이고 적은 값을 두며, 상태에는 번호가 없다", async () => {
    await add.click();
    await card.getByLabel("은행").fill("가짜은행");
    await card.getByLabel("별명").fill("월급");
    await card.getByLabel("계좌번호", { exact: true }).fill(TYPED);
    await card.getByRole("button", { name: "저장" }).click();
    await expect(card.getByRole("alert")).toHaveText("번호를 확인해 주세요.");
    await expect(card.getByLabel("계좌번호", { exact: true })).toHaveValue(
      TYPED,
    );
    await expect(card.getByRole("button", { name: "저장" })).toBeFocused();
    const found = await traces(page);
    expect(found.react).toContain("생활비");
    expect(found.react).not.toContain(typed);
    expect(found.kept).not.toContain(typed);
  });

  await test.step("저장하면 새 줄로 가고 번호는 남지 않는다", async () => {
    await page.evaluate((account) => {
      (window as unknown as Stage).answers["POST /api/me/accounts"] = {
        status: 200,
        body: account,
      };
    }, saved);
    await card.getByRole("button", { name: "저장" }).click();
    await expect(
      card.getByRole("button", { name: "월급 고치기" }),
    ).toBeFocused();
    await expect(card.getByRole("status")).toHaveText("저장했어요");
    expect((await traces(page)).screen).not.toContain(typed);
  });

  await test.step("지우기는 확인 창을 거치고, 지운 뒤 카드 제목으로 간다", async () => {
    await card.getByRole("button", { name: "생활비 지우기" }).click();
    const dialog = page.getByRole("alertdialog");
    await expect(dialog).toContainText("가짜은행 뒤 네 자리 4821");
    await dialog.getByRole("button", { name: "지우기" }).click();
    await expect(dialog).toHaveCount(0);
    await expect(card.getByText("생활비", { exact: true })).toHaveCount(0);
    await expect(
      card.getByRole("heading", { name: "저장한 계좌" }),
    ).toBeFocused();
  });
});

test("번호를 받지 못해 목록을 다시 읽는 사이 지운 계좌는 늦게 온 옛 목록으로 되살아나지 않는다", async ({
  page,
}) => {
  const card = await open(page, {
    ...READY,
    [NUMBER_PATH]: {
      status: 409,
      body: { code: "SAVED_ACCOUNT_UNAVAILABLE", message: "" },
    },
    [`DELETE /api/me/accounts/${ACCOUNT.id}`]: { status: 204, body: null },
  });
  const show = card.getByRole("button", { name: "생활비 번호 보기" });
  await expect(show).toBeVisible();
  await page.evaluate(() => {
    (window as unknown as Stage).hold = "GET /api/me/accounts";
  });
  await show.click();
  await expect(card.getByRole("alert")).toContainText("잠시 뒤 다시");
  await card.getByRole("button", { name: "생활비 지우기" }).click();
  await page
    .getByRole("alertdialog")
    .getByRole("button", { name: "지우기" })
    .click();
  await expect(card).toContainText("아직 저장한 계좌가 없어요");
  await page.evaluate(async () => {
    (window as unknown as Stage).release!();
    await new Promise((resolve) => setTimeout(resolve, 0));
    await new Promise((resolve) => requestAnimationFrame(resolve));
  });
  await expect(card).toContainText("아직 저장한 계좌가 없어요");
});

test("번호를 풀지 못했다는 답은 목록이 읽혀도 모두 지우기로 이어지고, key 가 잠겼다는 답은 이어지지 않는다", async ({
  page,
}) => {
  const refused = (code: string) => ({
    status: 409,
    body: { code, message: "모두 지운 뒤 다시 넣어 주세요." },
  });
  const press = (name: string) => (card: Locator) =>
    card.getByRole("button", { name }).click();
  const actions: [string, string, (card: Locator) => Promise<void>][] = [
    ["번호 보기", NUMBER_PATH, press("생활비 번호 보기")],
    [
      "저장",
      `PATCH /api/me/accounts/${ACCOUNT.id}`,
      async (card) => {
        await press("생활비 고치기")(card);
        await card.getByLabel("별명").fill("월급");
        await press("저장")(card);
      },
    ],
    [
      "지우기",
      `DELETE /api/me/accounts/${ACCOUNT.id}`,
      async (card) => {
        await press("생활비 지우기")(card);
        await press("지우기")(page.getByRole("alertdialog"));
      },
    ],
  ];
  for (const [name, path, act] of actions) {
    await test.step(`${name}: 번호를 풀지 못했다`, async () => {
      const card = await open(page, {
        ...READY,
        "DELETE /api/me/accounts": { status: 204, body: null },
        [path]: refused("SAVED_ACCOUNT_UNREADABLE"),
      });
      await act(card);
      const deleteAll = card.getByRole("button", { name: "모두 지우기" });
      await expect(deleteAll).toBeVisible();
      await expect(card.getByRole("alert")).toHaveText(
        "저장한 계좌를 읽지 못해요. 모두 지우면 다시 넣을 수 있어요.",
      );
      await expect(
        card.getByRole("heading", { name: "저장한 계좌" }),
      ).toBeFocused();
      // 목록은 뒤이어 다시 읽혔고 읽을 수 있다고 답했다
      await expect
        .poll(() => page.evaluate(() => (window as unknown as Stage).listReads))
        .toBe(2);
      await expect(deleteAll).toBeVisible();
      await deleteAll.click();
      await press("지우기")(page.getByRole("alertdialog"));
      await expect(card).toContainText("아직 저장한 계좌가 없어요");
      await expect(
        card.getByRole("button", { name: "계좌 더하기" }),
      ).toBeEnabled();
      await expect(deleteAll).toHaveCount(0);
    });
    await test.step(`${name}: key 가 잠겼다`, async () => {
      const card = await open(page, {
        ...READY,
        [path]: refused("SAVED_ACCOUNT_UNAVAILABLE"),
      });
      await act(card);
      await expect(card.getByRole("alert")).toHaveText(
        "지금은 저장한 계좌를 열거나 바꿀 수 없어요. 잠시 뒤 다시 해 주세요.",
      );
      await expect(
        card.getByRole("button", { name: "모두 지우기" }),
      ).toHaveCount(0);
      if (name !== "번호 보기") return;
      // 다시 눌러 번호를 받으면 앞서 보인 까닭이 남지 않는다
      await page.evaluate(
        ([key, answer]) => {
          (window as unknown as Stage).answers[key] = answer;
        },
        [NUMBER_PATH, READY[NUMBER_PATH]] as const,
      );
      await act(card);
      await expect(card.getByText(NUMBER, { exact: true })).toBeVisible();
      await expect(card.getByRole("alert")).toHaveCount(0);
    });
  }
});

test("모두 지우기는 key 가 있는데 읽지 못할 때만 보이고, key 가 잠겼으면 다시 해 보라고만 알린다", async ({
  page,
}) => {
  const card = await open(page, {
    "GET /api/me/accounts": list([], false, false),
    "DELETE /api/me/accounts": { status: 204, body: null },
  });
  const deleteAll = card.getByRole("button", { name: "모두 지우기" });
  const add = card.getByRole("button", { name: "계좌 더하기" });

  await test.step("key 가 잠겼다", async () => {
    await expect(card).toContainText("잠시 뒤 다시 해 주세요");
    await expect(card).not.toContainText("지우");
    await expect(deleteAll).toHaveCount(0);
    await expect(add).toHaveCount(0);
  });

  await test.step("key 는 있는데 읽지 못한다", async () => {
    await page.evaluate(
      (answer) => {
        (window as unknown as Stage).answers["GET /api/me/accounts"] = answer;
      },
      list([], true, false),
    );
    await card.getByRole("button", { name: "다시 읽기" }).click();
    await expect(deleteAll).toBeVisible();
    await expect(add).toHaveCount(0);
  });

  await test.step("확인하고 지우면 다시 더할 수 있다", async () => {
    await deleteAll.click();
    await page
      .getByRole("alertdialog")
      .getByRole("button", { name: "지우기" })
      .click();
    await expect(card).toContainText("아직 저장한 계좌가 없어요");
    await expect(add).toBeEnabled();
  });
});
