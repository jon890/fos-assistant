import { expect, test } from "./fixtures.ts";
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

function category(id: string | null, name: string): Record<string, unknown> {
  return {
    id,
    name,
    nameSource: null,
    kind: id === null ? "SHARED" : "PERSONAL",
    available: true,
    defaultTier: "MEDIUM",
    tiers: TIERS,
  };
}

function notice(page: Page): Locator {
  return page.getByTestId("shared-quota-notice");
}

/** 단계 목록 응답에 사용량을 싣는다. 돌려준 객체의 `quota` 를 바꾸면 다음에 읽을 때 새 값이 나간다. */
async function serveQuota(
  page: Page,
  first: Quota | null,
  selectedCategory: string | null = null,
): Promise<{ quota: Quota | null }> {
  const served = { quota: first };
  await page.route(
    (url) => url.pathname === "/api/chat/model-tiers",
    async (route) => {
      await route.fulfill({
        json: {
          admin: false,
          tiers: TIERS,
          groupDefaultTier: "MEDIUM",
          userDefaultTier: null,
          categories:
            selectedCategory === null
              ? [category(null, "OpenAI")]
              : [category(null, "OpenAI"), category(selectedCategory, "구독")],
          selectedCategory,
          sharedQuota: served.quota,
        },
      });
    },
  );
  return served;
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
  await expect(page.getByTestId("model-tier-picker")).toBeEnabled();
}

test("모델 단추를 열면 남은 비율과 채워지는 때가 보이고, 얼마 안 남거나 다 쓰면 입력창 위에 안내가 뜬다 @both", async ({
  page,
}, testInfo) => {
  if (testInfo.project.name === "mobile")
    await page.setViewportSize({ width: 360, height: 780 });
  const served = await serveQuota(page, quota(62, "AVAILABLE"));
  await openConversation(page);
  const list = page.getByTestId("model-tier-list");

  await test.step("넉넉히 남았으면 안내 없이 목록에만 보인다", async () => {
    await page.getByTestId("model-tier-picker").click();
    const shown = list.getByTestId("shared-quota");
    await expect(shown).toContainText("62% 남음");
    await expect(shown).toContainText("내일 0시에 다시 채워져요");
    await expect(shown).toBeInViewport({ ratio: 1 });
    await expect(notice(page)).toHaveCount(0);
    await page.keyboard.press("Escape");
    await expect(list).toHaveCount(0);
  });

  await test.step("80% 를 쓴 뒤 단추를 다시 열면 새 값과 안내가 보인다", async () => {
    served.quota = quota(20, "LOW");
    await page.getByTestId("model-tier-picker").click();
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

  await test.step("안내가 입력창보다 위에 있고 화면이 가로로 밀리지 않는다", async () => {
    const above = await notice(page).boundingBox();
    const shell = await page.getByTestId("composer-shell").boundingBox();
    expect(above!.y + above!.height).toBeLessThanOrEqual(shell!.y);
    const overflow = await page.evaluate(
      () =>
        document.documentElement.scrollWidth -
        document.documentElement.clientWidth,
    );
    expect(overflow, "페이지가 가로로 밀린 폭(px)").toBeLessThanOrEqual(0);
  });
});

test("자기 구독을 고른 대화는 다 썼어도 안내가 없고 모델 단추에는 남은 비율이 보인다", async ({
  page,
}) => {
  await serveQuota(page, quota(0, "EXHAUSTED"), PERSONAL);
  await openConversation(page);

  await page.getByTestId("model-tier-picker").click();
  await expect(page.getByTestId("shared-quota")).toContainText("0% 남음");
  await expect(notice(page)).toHaveCount(0);
});

test("사용량을 읽지 못하면 모델은 고를 수 있고 사용량만 보이지 않는다", async ({
  page,
}) => {
  await serveQuota(page, null);
  await openConversation(page);

  await page.getByTestId("model-tier-picker").click();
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
