import { expect, test } from "./fixtures.ts";
import {
  addButton,
  openAddMenu,
  openModelList,
  settingsButton,
} from "./helpers.ts";
import { LARGE_TEXT_WAYS } from "./large-text.ts";
import type {
  Locator,
  Page,
} from "../../node_modules/@playwright/test/index.js";

/**
 * 입력창에 보이는 오늘 공용 사용량이다(하루 한도 스펙 REQ7).
 *
 * <p>같은 shard 의 다른 검사와 사용자와 그룹 설정을 함께 쓰므로 단계 목록 응답만 바꾼다. 금액으로 비율과 상태를 정하는 규칙과 응답에
 * 금액이 없는 것은 Control Plane 테스트가 본다.
 */

type Quota = {
  remainingPercent: number;
  status: "AVAILABLE" | "LOW" | "EXHAUSTED";
  resetsAt: string;
  whenExhausted?: { action: "SWITCH" | "STOP"; category: string | null };
};

const HOUR_MS = 60 * 60 * 1000;
const PERSONAL = "personal-sub";
const TIERS = [
  {
    tier: "MEDIUM",
    label: "Medium",
    provider: null,
    model: "example-balanced",
    modelLabel: null,
    reasoningEffort: "medium",
  },
];

function quota(
  remainingPercent: number,
  status: Quota["status"],
  resetsAt = new Date(Date.now() + HOUR_MS).toISOString(),
): Quota {
  return { remainingPercent, status, resetsAt };
}

/** 관리자가 다섯 칸을 모두 채운 목록이다. 목록이 가장 길 때의 배치를 본다. */
const ALL_TIERS = [
  ["INSTANT", "Instant"],
  ["MEDIUM", "Medium"],
  ["HIGH", "High"],
  ["EXTRA_HIGH", "Extra High"],
  ["PRO", "Pro"],
].map(([tier, label]) => ({ ...TIERS[0], tier, label }));

function category(
  id: string | null,
  name: string,
  tiers: typeof TIERS,
): Record<string, unknown> {
  return {
    id,
    name,
    nameSource: null,
    kind: id === null ? "SHARED" : "PERSONAL",
    available: true,
    defaultTier: "MEDIUM",
    tiers,
  };
}

function notice(page: Page): Locator {
  return page.getByTestId("shared-quota-notice");
}

type Served = {
  quota: Quota | null;
  /** 다음 읽기를 실패시킨다 */
  failing: boolean;
  /** 지금까지 읽은 횟수 */
  reads: number;
};

/** 단계 목록 응답에 사용량을 싣는다. 돌려준 객체의 `quota` 를 바꾸면 다음에 읽을 때 새 값이 나간다. */
async function serveQuota(
  page: Page,
  first: Quota | null,
  selectedCategory: string | null = null,
  tiers: typeof TIERS = TIERS,
): Promise<Served> {
  const served: Served = { quota: first, failing: false, reads: 0 };
  await page.route(
    (url) => url.pathname === "/api/chat/model-tiers",
    async (route) => {
      served.reads += 1;
      if (served.failing) {
        await route.fulfill({ status: 503, json: {} });
        return;
      }
      await route.fulfill({
        json: {
          admin: false,
          tiers,
          groupDefaultTier: "MEDIUM",
          userDefaultTier: null,
          categories:
            selectedCategory === null
              ? [category(null, "OpenAI", tiers)]
              : [
                  category(null, "OpenAI", tiers),
                  category(selectedCategory, "구독", tiers),
                ],
          selectedCategory,
          sharedQuota: served.quota,
        },
      });
    },
  );
  return served;
}

/** 메시지를 보내고 답이 끝날 때까지 기다린다. `answers` 는 끝난 뒤 이 대화에 있을 답의 수다. */
async function ask(page: Page, text: string, answers: number): Promise<void> {
  await page.getByRole("textbox", { name: "메시지" }).fill(text);
  await page.getByRole("button", { name: "보내기" }).click();
  await expect(page.getByTestId("assistant-message")).toHaveCount(answers, {
    timeout: 30_000,
  });
  await expect(
    page.getByTestId("composer-shell").getByRole("button", { name: "중지" }),
  ).toHaveCount(0, { timeout: 30_000 });
}

async function openConversation(page: Page): Promise<void> {
  const created = await page.request.post("/api/chat/conversations", {
    data: { agentCode: "browser" },
  });
  expect(created.ok(), "빈 대화 만들기").toBeTruthy();
  const { conversationId } = (await created.json()) as {
    conversationId: string;
  };
  await page.goto(`/chat/${conversationId}`);
  await expect(addButton(page)).toBeEnabled();
}

test("모델 목록을 열면 남은 비율과 채워지는 때가 보이고, 얼마 안 남거나 다 쓰면 입력창에 안내가 뜬다 @both", async ({
  page,
}, testInfo) => {
  if (testInfo.project.name === "mobile")
    await page.setViewportSize({ width: 360, height: 780 });
  const served = await serveQuota(page, quota(62, "AVAILABLE"));
  await openConversation(page);
  const list = page.getByTestId("model-tier-list");

  await test.step("넉넉히 남았으면 안내 없이 목록에만 보인다", async () => {
    await openModelList(page);
    const shown = list.getByTestId("shared-quota");
    await expect(shown).toContainText("62% 남음");
    await expect(shown).toContainText("내일 0시에 다시 채워져요");
    await expect(shown).toBeInViewport({ ratio: 1 });
    await expect(notice(page)).toHaveCount(0);
    await page.keyboard.press("Escape");
    await expect(list).toHaveCount(0);
  });

  await test.step("80% 를 쓴 뒤 목록을 다시 열면 새 값과 안내가 보인다", async () => {
    served.quota = quota(20, "LOW");
    await openModelList(page);
    await expect(list.getByTestId("shared-quota")).toContainText("20% 남음");
    await page.keyboard.press("Escape");
    await expect(notice(page)).toHaveText(
      "오늘 공용 사용량이 20% 남았어요. 내일 0시에 다시 채워져요.",
    );
  });

  await test.step("답이 끝나면 다시 읽어 다 쓴 안내로 바뀌고, 보내기를 막지 않는다", async () => {
    served.quota = quota(0, "EXHAUSTED");
    const composer = page.getByRole("textbox", { name: "메시지" });
    for (const text of ["첫 질문", "다 쓴 뒤의 질문"]) {
      await composer.fill(text);
      await page.getByRole("button", { name: "보내기" }).click();
      await expect(page.getByTestId("user-message").last()).toContainText(text);
      await expect(notice(page)).toHaveText(
        "오늘 공용 사용량을 다 썼어요. 내일 0시에 다시 채워져요.",
        { timeout: 30_000 },
      );
      await expect(
        page
          .getByTestId("composer-shell")
          .getByRole("button", { name: "중지" }),
      ).toHaveCount(0, { timeout: 30_000 });
    }
    await expect(page.getByTestId("assistant-message")).toHaveCount(2);
  });

  await test.step("안내가 떠 있는 입력창 안 글 칸 위에 있고 화면이 가로로 밀리지 않는다", async () => {
    const above = await notice(page).boundingBox();
    const shell = await page.getByTestId("composer-shell").boundingBox();
    const input = await page
      .getByRole("textbox", { name: "메시지" })
      .boundingBox();
    expect(above!.y).toBeGreaterThanOrEqual(shell!.y);
    expect(above!.y + above!.height).toBeLessThanOrEqual(input!.y);
    const overflow = await page.evaluate(
      () =>
        document.documentElement.scrollWidth -
        document.documentElement.clientWidth,
    );
    expect(overflow, "페이지가 가로로 밀린 폭(px)").toBeLessThanOrEqual(0);
  });
});

test("자기 구독을 고른 대화는 다 썼어도 안내가 없고 모델 목록에는 남은 비율이 보인다", async ({
  page,
}) => {
  await serveQuota(page, quota(0, "EXHAUSTED"), PERSONAL);
  await openConversation(page);

  await openModelList(page);
  await expect(page.getByTestId("shared-quota")).toContainText("0% 남음");
  await expect(notice(page)).toHaveCount(0);
});

test("사용량을 읽지 못하면 모델은 고를 수 있고 사용량만 보이지 않는다", async ({
  page,
}) => {
  await serveQuota(page, null);
  await openConversation(page);

  await openModelList(page);
  await expect(page.getByRole("radio", { name: "Medium" })).toBeChecked();
  await expect(page.getByTestId("shared-quota")).toHaveCount(0);
  await expect(notice(page)).toHaveCount(0);
});

test("채워지는 시각이 지나면 화면을 그대로 두어도 다 쓴 안내가 사라진다", async ({
  page,
}) => {
  await page.clock.install();
  const served = await serveQuota(page, quota(0, "EXHAUSTED"));
  await openConversation(page);
  await expect(notice(page)).toBeVisible();

  served.quota = quota(
    100,
    "AVAILABLE",
    new Date(Date.now() + 25 * HOUR_MS).toISOString(),
  );
  await page.clock.fastForward(HOUR_MS + 1_000);
  await expect(notice(page)).toHaveCount(0);
});

test("답이 끝난 직후에는 옛 값이어도 금액이 확정될 때 한 번 더 읽어 안내가 뜨고, 새 답이 시작되면 앞의 예약은 취소된다", async ({
  page,
}) => {
  await page.clock.install();
  const served = await serveQuota(page, quota(62, "AVAILABLE"));
  await openConversation(page);
  const opened = served.reads;

  await ask(page, "한도를 넘기는 질문", 1);
  await expect
    .poll(() => served.reads, "답이 끝난 직후의 읽기")
    .toBe(opened + 1);
  await expect(notice(page)).toHaveCount(0);

  await page.clock.fastForward(50_000);
  await ask(page, "이어서 묻는 질문", 2);
  await expect.poll(() => served.reads, "둘째 답 직후의 읽기").toBe(opened + 2);
  served.quota = quota(20, "LOW");

  await test.step("첫 답의 확정 때가 지나도 둘째 답이 확정되기 전에는 읽지 않는다", async () => {
    await page.clock.fastForward(50_000);
    await expect(notice(page)).toHaveCount(0);
    expect(served.reads).toBe(opened + 2);
  });

  await test.step("둘째 답의 금액이 확정될 때 다시 읽어 안내가 뜬다", async () => {
    await page.clock.fastForward(30_000);
    await expect(notice(page)).toHaveText(
      "오늘 공용 사용량이 20% 남았어요. 내일 0시에 다시 채워져요.",
    );
    expect(served.reads).toBe(opened + 3);
  });
});

test("답이 끝난 뒤 다른 화면으로 떠나면 금액이 확정될 때의 읽기를 하지 않는다", async ({
  page,
}) => {
  await page.clock.install();
  const served = await serveQuota(page, quota(62, "AVAILABLE"));
  await openConversation(page);
  const opened = served.reads;
  await ask(page, "떠나기 전 질문", 1);
  await expect.poll(() => served.reads).toBe(opened + 1);

  await settingsButton(page).click();
  await expect(page.getByTestId("composer-shell")).toHaveCount(0);
  await page.clock.fastForward(90_000);
  // 취소되지 않은 읽기가 있었다면 이 요청보다 먼저 나간다. 이 요청 하나만 늘었는지 본다.
  await page.evaluate(() => fetch("/api/chat/model-tiers?agentCode=browser"));
  expect(served.reads).toBe(opened + 2);
});

test("0시가 지났는데 서버가 전날 값을 주거나 실패하면 1분 뒤 다시 읽어 안내를 지운다", async ({
  page,
}) => {
  await page.clock.install();
  const served = await serveQuota(page, quota(0, "EXHAUSTED"));
  await openConversation(page);
  await expect(notice(page)).toBeVisible();
  const opened = served.reads;

  await test.step("0시 직후에는 아직 전날 값이라 안내가 남는다", async () => {
    await page.clock.fastForward(HOUR_MS + 1_000);
    await expect.poll(() => served.reads).toBe(opened + 1);
    await expect(notice(page)).toBeVisible();
  });

  await test.step("1분 뒤의 읽기가 실패해도 안내가 남는다", async () => {
    served.failing = true;
    await page.clock.fastForward(61_000);
    await expect.poll(() => served.reads).toBe(opened + 2);
    await expect(notice(page)).toBeVisible();
  });

  await test.step("다시 1분 뒤 채워진 값을 읽어 안내가 사라진다", async () => {
    served.failing = false;
    served.quota = quota(
      100,
      "AVAILABLE",
      new Date(Date.now() + 25 * HOUR_MS).toISOString(),
    );
    await page.clock.fastForward(61_000);
    await expect(notice(page)).toHaveCount(0);
    expect(served.reads).toBe(opened + 3);
  });
});

/** 화면을 가리거나 다시 보인 것을 흉내 낸다. */
async function setVisibility(
  page: Page,
  state: "hidden" | "visible",
): Promise<void> {
  await page.evaluate((value) => {
    Object.defineProperty(document, "visibilityState", {
      configurable: true,
      get: () => value,
    });
    document.dispatchEvent(new Event("visibilitychange"));
  }, state);
}

test("화면을 끈 동안 다시 읽기가 멈췄어도 돌아오면 바로 읽어 안내를 맞추고, 잇달아 돌아와도 한 번만 읽는다", async ({
  page,
}) => {
  await page.clock.install();
  const served = await serveQuota(page, quota(62, "AVAILABLE"));
  await openConversation(page);
  const opened = served.reads;
  await ask(page, "한도를 넘기는 질문", 1);
  await expect.poll(() => served.reads).toBe(opened + 1);

  // setSystemTime 은 예약한 일을 돌리지 않고 시각만 옮긴다. 화면이 꺼져 타이머가 멈춘 휴대폰과 같다.
  const away = async (ms: number, next: Quota) => {
    await setVisibility(page, "hidden");
    const now = await page.evaluate(() => Date.now());
    await page.clock.setSystemTime(now + ms);
    served.quota = next;
    await setVisibility(page, "visible");
  };

  await test.step("금액이 확정된 뒤 돌아오면 다 쓴 안내가 뜬다", async () => {
    await away(90_000, quota(0, "EXHAUSTED"));
    await expect(notice(page)).toContainText("다 썼어요");
    expect(served.reads).toBe(opened + 2);
  });

  await test.step("다음 날 돌아오면 다 쓴 안내가 사라진다", async () => {
    await away(
      9 * HOUR_MS,
      quota(
        100,
        "AVAILABLE",
        new Date(Date.now() + 33 * HOUR_MS).toISOString(),
      ),
    );
    await expect(notice(page)).toHaveCount(0);
    expect(served.reads).toBe(opened + 3);
  });

  await test.step("곧바로 여러 번 가렸다 보여도 다시 읽지 않는다", async () => {
    for (let count = 0; count < 5; count += 1) {
      await setVisibility(page, "hidden");
      await setVisibility(page, "visible");
    }
    // 새 읽기가 있었다면 이 요청보다 먼저 나간다. 이 요청 하나만 늘었는지 본다.
    await page.evaluate(() => fetch("/api/chat/model-tiers?agentCode=browser"));
    expect(served.reads).toBe(opened + 4);
  });
});

/**
 * 화면을 껐다 켜 사용량을 읽게 하고 응답까지 기다린다. 앞의 응답을 화면이 처리하기 전이면 건너뛰므로 요청이 나갈 때까지 되풀이한다.
 *
 * <p>10초 간격보다 짧게 끝낸다. 간격이 지나 읽은 것을 곧바로 읽은 것으로 세지 않는다.
 */
async function returnUntilRead(
  page: Page,
  served: Served,
  reads: number,
): Promise<void> {
  for (let count = 0; count < 5; count += 1) {
    const request = page
      .waitForRequest("**/api/chat/model-tiers?*", { timeout: 1_000 })
      .catch(() => null);
    await setVisibility(page, "hidden");
    await setVisibility(page, "visible");
    const sent = await request;
    if (sent === null) continue;
    await (await sent.response())?.finished();
    break;
  }
  expect(served.reads, "화면으로 돌아온 뒤 읽은 횟수").toBe(reads);
}

test("사용량을 읽지 못했으면 돌아온 화면이 10초를 기다리지 않고 다시 읽고, 계속 실패하면 간격을 두어 읽는다", async ({
  page,
}) => {
  await page.clock.install();
  const served = await serveQuota(page, quota(62, "AVAILABLE"));
  await openConversation(page);
  await page.clock.fastForward(20_000);
  let reads = served.reads;

  await test.step("서버 오류 뒤에는 곧바로 다시 읽어 안내가 뜬다", async () => {
    served.failing = true;
    await returnUntilRead(page, served, reads + 1);
    served.failing = false;
    served.quota = quota(20, "LOW");
    await returnUntilRead(page, served, reads + 2);
    await expect(notice(page)).toContainText("20% 남았어요");
  });

  await test.step("사용량만 비어 온 응답도 읽지 못한 것으로 본다", async () => {
    await page.clock.fastForward(20_000);
    reads = served.reads;
    served.quota = null;
    await returnUntilRead(page, served, reads + 1);
    await expect(notice(page)).toHaveCount(0);
    served.quota = quota(0, "EXHAUSTED");
    await returnUntilRead(page, served, reads + 2);
    await expect(notice(page)).toContainText("다 썼어요");
  });

  await test.step("계속 실패하면 잇달아 돌아와도 다시 읽기가 몰리지 않는다", async () => {
    await page.clock.fastForward(20_000);
    // 화면의 시각을 세워 실제로 흐른 시간이 간격에 더해지지 않게 한다.
    await page.clock.pauseAt((await page.evaluate(() => Date.now())) + 1_000);
    reads = served.reads;
    served.failing = true;
    await returnUntilRead(page, served, reads + 1);
    await returnUntilRead(page, served, reads + 2);
    for (let count = 0; count < 5; count += 1) {
      await setVisibility(page, "hidden");
      await setVisibility(page, "visible");
    }
    // 새 읽기가 있었다면 이 요청보다 먼저 나간다. 이 요청 하나만 늘었는지 본다.
    await page.evaluate(() => fetch("/api/chat/model-tiers?agentCode=browser"));
    expect(served.reads).toBe(reads + 3);

    await page.clock.fastForward(2_000);
    await returnUntilRead(page, served, reads + 4);
  });
});

test("대화를 열 때 단계 목록을 읽지 못했어도 화면으로 돌아오면 더하기 메뉴의 모델 줄을 누를 수 있고 안내가 뜬다", async ({
  page,
}) => {
  const served = await serveQuota(page, quota(20, "LOW"));
  await openConversation(page);
  served.failing = true;
  const failed = page.waitForResponse("**/api/chat/model-tiers?*");
  await page.reload();
  await (await failed).finished();
  const picker = (await openAddMenu(page)).getByTestId("model-tier-picker");
  await expect(picker).toHaveAttribute("data-disabled");

  served.failing = false;
  await returnUntilRead(page, served, served.reads + 1);
  await expect(picker).not.toHaveAttribute("data-disabled");
  await expect(notice(page)).toContainText("20% 남았어요");
});

test("답이 끝난 뒤 한도 안내가 늦게 떠도 마지막 답의 답 복사를 누를 수 있고, 다른 곳을 읽는 중이면 화면을 움직이지 않는다 @both", async ({
  page,
}, testInfo) => {
  if (testInfo.project.name === "mobile")
    await page.setViewportSize({ width: 360, height: 780 });
  await page.clock.install();
  const served = await serveQuota(page, quota(62, "AVAILABLE"));
  await openConversation(page);
  const scroll = page.getByTestId("message-scroll");
  const copy = page
    .getByTestId("assistant-message")
    .last()
    .getByRole("button", { name: "답 복사" });
  /** 높이 변화를 화면이 처리한 뒤의 스크롤 위치다 */
  const settledTop = () =>
    scroll.evaluate(
      (element) =>
        new Promise<number>((resolve) => {
          const observer = new ResizeObserver(() => {
            observer.disconnect();
            setTimeout(() => resolve(element.scrollTop), 0);
          });
          observer.observe(element);
        }),
    );
  /** 모델 목록을 열어 사용량을 다시 읽는다 */
  const reread = async (next: Quota, shown: number) => {
    served.quota = next;
    await openModelList(page);
    await expect(notice(page)).toHaveCount(shown);
    await page.keyboard.press("Escape");
    await expect(page.getByTestId("model-tier-list")).toHaveCount(0);
  };

  await ask(page, "긴 답 스트림 검사", 1);
  await ask(page, "작업 과정 펼침 검사", 2);
  // 답이 길게 흐르는 동안 따라가기를 놓쳤어도 맨 아래를 보던 상태에서 시작한다.
  await scroll.evaluate((element) => {
    element.scrollTop = element.scrollHeight;
    element.dispatchEvent(new Event("scroll"));
  });
  await expect(copy).toBeInViewport({ ratio: 1 });

  await test.step("맨 아래를 보던 중이면 선택지에 초점이 남아 있어도 답 복사 줄이 안내 위에 온전히 보인다", async () => {
    // 선택 카드의 라디오를 누른 뒤처럼 목록 안의 라디오에 초점을 둔다. 자리를 차지하지 않게 놓아 배치는 그대로다.
    await copy.evaluate((button) => {
      const radio = document.createElement("input");
      radio.type = "radio";
      radio.style.cssText = "position:absolute;opacity:0";
      button.after(radio);
      radio.focus({ preventScroll: true });
    });
    served.quota = quota(20, "LOW");
    await page.clock.fastForward(80_000);
    await expect(notice(page)).toBeVisible();
    await expect(copy).toBeInViewport({ ratio: 1 });
    await copy.click();
  });

  await test.step("작업 과정을 펼쳐 읽는 중이면 안내가 떠도 그 자리에 있다", async () => {
    await reread(quota(62, "AVAILABLE"), 0);
    const toggle = page.getByTestId("activity-toggle").last();
    await toggle.click();
    await expect(toggle).toHaveAttribute("aria-expanded", "true");
    await expect
      .poll(
        () =>
          scroll.evaluate(
            (element) =>
              element.scrollHeight - element.scrollTop - element.clientHeight,
          ),
        "펼친 만큼 아래에 남은 높이",
      )
      .toBeGreaterThan(100);
    const reading = await settledTop();
    await reread(quota(20, "LOW"), 1);
    expect(await settledTop()).toBe(reading);
  });

  await test.step("위로 올려 읽는 중이면 안내가 떠도 그 자리에 있다", async () => {
    await reread(quota(62, "AVAILABLE"), 0);
    await scroll.evaluate((element) => {
      element.scrollTop = 0;
      element.dispatchEvent(new Event("scroll"));
    });
    await reread(quota(20, "LOW"), 1);
    expect(await settledTop()).toBe(0);
  });
});

test("좁은 화면에서 글자를 200% 로 키워도 첫 단계와 남은 사용량에 모두 갈 수 있다 @both", async ({
  page,
}) => {
  await page.setViewportSize({ width: 360, height: 780 });
  await serveQuota(page, quota(62, "AVAILABLE"), PERSONAL, ALL_TIERS);
  await openConversation(page);
  await page.locator("html").evaluate(LARGE_TEXT_WAYS["글자 200%"]);
  await openModelList(page);
  const list = page.getByTestId("model-tier-list");
  await expect(list).toBeVisible();

  const box = await list.evaluate((element) => {
    const { top, bottom } = element.getBoundingClientRect();
    return { top, bottom, screen: innerHeight, content: element.scrollHeight };
  });
  expect(box.top, `목록의 위 끝 ${JSON.stringify(box)}`).toBeGreaterThanOrEqual(
    0,
  );
  expect(
    box.bottom,
    `목록의 아래 끝 ${JSON.stringify(box)}`,
  ).toBeLessThanOrEqual(box.screen);
  for (const target of [
    list.getByTestId("shared-quota"),
    list.getByTestId("model-tier-name").first(),
  ]) {
    await target.scrollIntoViewIfNeeded();
    await expect(target).toBeInViewport({ ratio: 1 });
  }
  await list.getByRole("radio", { name: "Instant", exact: true }).focus();
  await expect(list.getByTestId("model-tier-name").first()).toBeInViewport({
    ratio: 1,
  });
});

test("다 쓴 뒤 이어 가는지 멈추는지의 문장과 링크가 좁은 화면에서 잘리지 않는다 @both", async ({
  page,
}, testInfo) => {
  if (testInfo.project.name === "mobile")
    await page.setViewportSize({ width: 360, height: 780 });
  // 관리자가 긴 이름을 붙인 범주다. 문장이 가장 길 때를 본다.
  const name = "가족이 함께 쓰기로 한 긴 이름의 Claude";
  await page.route("**/api/ai-subscriptions", (route) =>
    route.fulfill({
      json: [
        {
          provider: PERSONAL,
          name,
          offered: true,
          howTo: null,
          notices: [],
          credential: null,
        },
      ],
    }),
  );
  const served = await serveQuota(page, {
    ...quota(0, "EXHAUSTED"),
    whenExhausted: { action: "STOP", category: null },
  });
  await openConversation(page);
  const link = notice(page).getByRole("link", { name: "AI 구독 연결" });

  /** 안내가 가로로 넘치지 않고 화면 안에 온전히 있는지 본다. */
  const expectWhole = async (target: Locator) => {
    await expect(target).toBeInViewport({ ratio: 1 });
    const cut = await target.evaluate(
      (element) => element.scrollWidth - element.clientWidth,
    );
    expect(cut, "안에서 가로로 잘린 폭(px)").toBeLessThanOrEqual(0);
    const overflow = await page.evaluate(
      () =>
        document.documentElement.scrollWidth -
        document.documentElement.clientWidth,
    );
    expect(overflow, "페이지가 가로로 밀린 폭(px)").toBeLessThanOrEqual(0);
  };

  await test.step("멈출 때는 연결해 달라는 문장과 링크가 온전히 보인다", async () => {
    await expect(notice(page)).toContainText(
      "지금 쓰려면 내 AI 구독을 연결해 주세요.",
    );
    await expect(link).toHaveAttribute("href", "/settings/ai-subscription");
    // 링크는 글줄 안의 요소라 자기 폭이 없다. 화면 안에 온전한지만 보고, 잘림은 문단으로 본다.
    await expect(link).toBeInViewport({ ratio: 1 });
    await expectWhole(notice(page));
    await openModelList(page);
    const shown = page.getByTestId("shared-quota");
    await expect(
      shown.getByRole("link", { name: "AI 구독 연결" }),
    ).toBeVisible();
    await shown.scrollIntoViewIfNeeded();
    await expectWhole(shown);
    await page.keyboard.press("Escape");
  });

  await test.step("이어 갈 때는 긴 범주 이름이 든 문장이 온전히 보인다", async () => {
    served.quota = {
      ...quota(0, "EXHAUSTED"),
      whenExhausted: { action: "SWITCH", category: PERSONAL },
    };
    await page.route(
      (url) => url.pathname === "/api/chat/model-tiers",
      (route) =>
        route.fulfill({
          json: {
            admin: false,
            tiers: TIERS,
            groupDefaultTier: "MEDIUM",
            userDefaultTier: null,
            categories: [
              category(null, "OpenAI", TIERS),
              category(PERSONAL, name, TIERS),
            ],
            selectedCategory: null,
            sharedQuota: served.quota,
          },
        }),
    );
    await openModelList(page);
    const shown = page.getByTestId("shared-quota");
    await expect(shown).toContainText(`새 글은 내 ${name} 구독으로 답해요.`);
    await shown.scrollIntoViewIfNeeded();
    await expectWhole(shown);
    await page.keyboard.press("Escape");
    await expect(notice(page)).toContainText(
      `새 글은 내 ${name} 구독으로 답해요.`,
    );
    await expect(link).toHaveCount(0);
    await expectWhole(notice(page));
  });
});
