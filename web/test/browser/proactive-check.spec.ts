import type { Page } from "../../node_modules/@playwright/test/index.js";
import { CONVERSATION_URL, expect, test } from "./fixtures.ts";
import { clickAndWaitForResponse } from "./helpers.ts";

const AGENT_CODE = "browser";
const START_NOTICE = "먼저 살펴보기를 시작했어요";

function section(page: Page) {
  return page.getByRole("region", { name: "먼저 살펴보기", exact: true });
}

async function putTools(page: Page, enabled: string[]) {
  const response = await page.request.put(
    `/api/admin/agents/${AGENT_CODE}/tools`,
    { data: { enabled } },
  );
  if (!response.ok())
    throw new Error(
      `도구를 바꾸지 못했다: ${response.status()} ${await response.text()}`,
    );
}

/** 이전 검사가 남긴 점검 대화를 지운다. 같은 대화에 알린 발견이 남으면 첫 결과가 「이미 알린 것」 으로 내려간다. */
async function deleteCheckConversation(page: Page) {
  const status = await page.request.get(
    `/api/agents/${AGENT_CODE}/proactive-check`,
  );
  if (!status.ok()) return;
  const { conversationId } = (await status.json()) as {
    conversationId: string | null;
  };
  if (conversationId)
    await page.request.delete(`/api/chat/conversations/${conversationId}`);
}

/** 허용된 도구만 켠다. 분야 지침 스킬은 올리지 않는다. 살펴보기는 스킬 없이 돈다. `extraTools` 는 허용 목록 밖의 도구다. */
async function prepare(page: Page, extraTools: string[] = []) {
  await deleteCheckConversation(page);
  await putTools(page, ["skills", ...extraTools]);
}

/** 검사가 바꾼 도구를 되돌리고 점검 대화를 지운다. */
async function restore(page: Page) {
  await deleteCheckConversation(page);
  await putTools(page, []);
  await page.request.put(`/api/agents/${AGENT_CODE}/proactive-check/schedule`, {
    data: { enabled: false, time: "09:00", timezone: "Asia/Seoul" },
  });
}

test("허용되지 않은 도구가 켜져 있으면 까닭을 알리고 단추를 끈다", async ({
  page,
}) => {
  try {
    await prepare(page, ["terminal"]);
    await page.goto(`/agents/${AGENT_CODE}`);

    const check = section(page);
    await expect(
      check.getByRole("button", { name: "지금 살펴보기" }),
    ).toBeDisabled();
    await expect(
      check.getByText("명령 실행 도구가 켜져 있어서 살펴볼 수 없어요.").first(),
    ).toBeVisible();
    await expect(
      check.getByText("위 도구 절에서 꺼 주세요.", { exact: false }).first(),
    ).toBeVisible();
    await expect(check.getByText("점검 대화 열기")).toHaveCount(0);
  } finally {
    await restore(page);
  }
});

test("매일 깨우기는 처음에는 꺼져 있고 한국 시간으로 시각을 저장한다", async ({
  page,
}) => {
  try {
    await prepare(page);
    await page.goto(`/agents/${AGENT_CODE}`);

    const check = section(page);
    const enabled = check.getByRole("switch", { name: "매일 깨우기 사용" });
    await expect(enabled).toHaveAttribute("aria-checked", "false");
    await expect(check.getByLabel("시각", { exact: true })).toHaveValue(
      "09:00",
    );
    await expect(check.getByLabel("시간대", { exact: true })).toHaveCount(0);
    await expect(check.getByText("한국 시간 기준")).toBeVisible();

    await enabled.click();
    await check.getByLabel("시각", { exact: true }).fill("08:30");
    const saved = page.waitForResponse(
      (response) =>
        response.request().method() === "PUT" &&
        new URL(response.url()).pathname ===
          `/api/agents/${AGENT_CODE}/proactive-check/schedule`,
    );
    await check.getByRole("button", { name: "저장" }).click();
    const savedResponse = await saved;
    expect(savedResponse.request().postDataJSON()).toEqual({ enabled: true, time: "08:30" });
    expect(
      savedResponse.ok(),
      "매일 깨우기 설정을 저장하지 못했다",
    ).toBeTruthy();

    const schedule = await page.request.get(
      `/api/agents/${AGENT_CODE}/proactive-check/schedule`,
    );
    expect(schedule.ok(), "저장한 매일 깨우기 설정을 읽지 못했다").toBeTruthy();
    await expect(enabled).toHaveAttribute("aria-checked", "true");
    expect(await schedule.json()).toMatchObject({
      enabled: true,
      time: "08:30",
      timezone: "Asia/Seoul",
    });
  } finally {
    await restore(page);
  }
});

test("격리 실행 공간이 필요한 도구를 켜면 매일 깨우기 저장을 막는 까닭을 보인다", async ({
  page,
}) => {
  try {
    await prepare(page, ["terminal"]);
    await page.goto(`/agents/${AGENT_CODE}`);

    const check = section(page);
    await expect(
      check.getByText(
        "격리된 실행 공간이 준비되기 전에는 매일 깨우기를 켤 수 없어요.",
      ),
    ).toBeVisible();
    await expect(
      check.getByRole("switch", { name: "매일 깨우기 사용" }),
    ).toBeDisabled();
  } finally {
    await restore(page);
  }
});

test("켜진 깨우기가 도구 변경으로 막혀도 사용자가 끌 수 있다", async ({
  page,
}) => {
  try {
    await prepare(page);
    const enabled = await page.request.put(
      `/api/agents/${AGENT_CODE}/proactive-check/schedule`,
      { data: { enabled: true, time: "08:30", timezone: "Asia/Seoul" } },
    );
    expect(enabled.ok()).toBeTruthy();
    await putTools(page, ["skills", "terminal"]);
    await page.goto(`/agents/${AGENT_CODE}`);

    const check = section(page);
    const toggle = check.getByRole("switch", { name: "매일 깨우기 사용" });
    await expect(toggle).toHaveAttribute("aria-checked", "true");
    await expect(toggle).toBeEnabled();
    await toggle.click();
    const saved = page.waitForResponse(
      (response) =>
        response.request().method() === "PUT" &&
        new URL(response.url()).pathname ===
          `/api/agents/${AGENT_CODE}/proactive-check/schedule`,
    );
    await check.getByRole("button", { name: "저장" }).click();
    expect((await saved).ok()).toBeTruthy();
    await expect(toggle).toHaveAttribute("aria-checked", "false");
  } finally {
    await restore(page);
  }
});

for (const outage of ["busy", "unavailable", "timeout"] as const) {
  test(`Hermes ${outage} 장애 중에도 켜진 매일 깨우기를 읽고 끌 수 있다`, async ({
    page,
    hermes,
  }) => {
    test.setTimeout(90_000);
    try {
      await prepare(page);
      const enabled = await page.request.put(
        `/api/agents/${AGENT_CODE}/proactive-check/schedule`,
        { data: { enabled: true, time: "08:30", timezone: "Asia/Seoul" } },
      );
      expect(enabled.ok()).toBeTruthy();

      await hermes.setReadinessOutage(outage);
      await page.goto(`/agents/${AGENT_CODE}`);

      const check = section(page);
      const toggle = check.getByRole("switch", { name: "매일 깨우기 사용" });
      await expect(toggle).toHaveAttribute("aria-checked", "true", {
        timeout: 15_000,
      });
      await expect(check.getByLabel("시각", { exact: true })).toHaveValue(
        "08:30",
      );
      await expect(check.getByLabel("시간대", { exact: true })).toHaveCount(0);
      await expect(check.getByText("한국 시간 기준")).toBeVisible();
      await expect(
        check.getByText(
          "지금 준비 상태를 확인하지 못했어요. 매일 깨우기는 끌 수 있어요. 다시 켜려면 설정 화면을 새로 열어 주세요.",
        ),
      ).toBeVisible();

      await toggle.click();
      await expect(toggle).toHaveAttribute("aria-checked", "false");
      await expect(check.getByRole("button", { name: "저장" })).toBeEnabled();
      const saved = page.waitForResponse(
        (response) =>
          response.request().method() === "PUT" &&
          new URL(response.url()).pathname ===
            `/api/agents/${AGENT_CODE}/proactive-check/schedule`,
      );
      await check.getByRole("button", { name: "저장" }).click();
      const savedResponse = await saved;
      expect(savedResponse.ok()).toBeTruthy();
      expect(await savedResponse.json()).toMatchObject({
        enabled: false,
        time: "08:30",
        timezone: "Asia/Seoul",
        schedulingAvailable: false,
        blockers: [{ code: "READINESS_UNKNOWN" }],
      });
      await expect(toggle).toHaveAttribute("aria-checked", "false");
      await expect(toggle).toBeDisabled();

      const whileOutage = await page.request.get(
        `/api/agents/${AGENT_CODE}/proactive-check/schedule`,
      );
      expect(whileOutage.ok()).toBeTruthy();
      expect(await whileOutage.json()).toMatchObject({
        enabled: false,
        time: "08:30",
        timezone: "Asia/Seoul",
        schedulingAvailable: false,
        blockers: [{ code: "READINESS_UNKNOWN" }],
      });

      await hermes.setReadinessOutage(undefined);
      const persisted = await page.request.get(
        `/api/agents/${AGENT_CODE}/proactive-check/schedule`,
      );
      expect(persisted.ok()).toBeTruthy();
      expect(await persisted.json()).toMatchObject({
        enabled: false,
        time: "08:30",
        timezone: "Asia/Seoul",
      });
    } finally {
      await hermes.setReadinessOutage(undefined);
      await restore(page);
    }
  });
}

test("단추 하나로 살펴보기를 시작하고 결과와 배지를 보며 에이전트 화면에서 다시 시작한다", async ({
  page,
}) => {
  try {
    await prepare(page);
    await page.goto(`/agents/${AGENT_CODE}`);

    const check = section(page);
    await expect(check.getByText("도구가 켜져 있어서")).toHaveCount(0);
    await check.getByRole("button", { name: "지금 살펴보기" }).click();
    await expect(page).toHaveURL(CONVERSATION_URL);

    // 시작 알림 줄과 결과 답이 이력에 들어온다. 보고와 발견은 같은 검사한 원문을 가리킨다.
    await expect(page.getByText(START_NOTICE)).toHaveCount(1);
    await expect(page.getByText("새로 알릴 것", { exact: true })).toBeVisible();
    const source = page.getByRole("link", { name: "example.com" });
    await expect(source).toHaveCount(2);
    await expect(source.nth(0)).toHaveAttribute(
      "href",
      "https://example.com/e2e/study",
    );
    await expect(source.nth(1)).toHaveAttribute(
      "href",
      "https://example.com/e2e/study",
    );

    // 보관함의 점검 대화 줄에 「살펴보기」 배지가 붙는다.
    await page.goto("/settings/history");
    const row = page
      .getByRole("navigation", { name: "지난 대화" })
      .getByRole("link")
      .filter({ hasText: "먼저 살펴보기 ·" });
    await expect(row.getByText("살펴보기", { exact: true })).toBeVisible();

    // 점검 대화는 읽기만 해 머리 줄에 「지금 살펴보기」 가 없다. 에이전트 화면에서 다시 시작한다.
    // 같은 발견은 새로 알릴 것이 아니라 참고로 내려간다.
    await page.goto(`/agents/${AGENT_CODE}`);
    await section(page).getByRole("button", { name: "지금 살펴보기" }).click();
    await expect(page).toHaveURL(CONVERSATION_URL);
    await expect(page.getByRole("button", { name: "지금 살펴보기" })).toHaveCount(0);
    await expect(page.getByText(START_NOTICE)).toHaveCount(2);
    await expect(
      page.getByText("이미 알린 것이에요", { exact: false }),
    ).toBeVisible();
  } finally {
    await restore(page);
  }
});

test("점검 대화의 답 아래에 발견 반응 단추가 없고 옛 반응 경로는 404 다", async ({
  page,
}) => {
  try {
    await prepare(page);
    await page.goto(`/agents/${AGENT_CODE}`);
    await section(page).getByRole("button", { name: "지금 살펴보기" }).click();
    await expect(page).toHaveURL(CONVERSATION_URL);

    // 답이 그려진 뒤에도 반응 단추가 없다. 반응은 지금 화면의 제안 카드와 할 일 목록에서만 받는다.
    await expect(
      page.getByRole("link", { name: "example.com" }).first(),
    ).toBeVisible();
    for (const name of ["받아들임", "나중에", "관심 없음"]) {
      await expect(page.getByRole("button", { name, exact: true })).toHaveCount(
        0,
      );
    }
    const reaction = await page.request.put("/api/check-findings/1/reaction", {
      data: { reaction: "DISMISSED" },
    });
    expect(reaction.status(), "옛 반응 경로").toBe(404);
  } finally {
    await restore(page);
  }
});

test("결과를 읽지 못한 살펴보기는 점검 대화와 마지막 살펴보기 줄에 같은 까닭을 보인다", async ({
  page,
  hermes,
}) => {
  try {
    await prepare(page);
    await page.goto(`/agents/${AGENT_CODE}`);

    // 답이 비었으면 형식 탓으로 말하지 않는다.
    await hermes.setProactiveOutput("");
    await section(page).getByRole("button", { name: "지금 살펴보기" }).click();
    await expect(page).toHaveURL(CONVERSATION_URL);
    await expect(
      page.getByText("살펴봤지만 답을 받지 못했어요. 다시 눌러 주세요"),
    ).toBeVisible();
    await page.goto(`/agents/${AGENT_CODE}`);
    await expect(
      section(page).getByText(/^마지막 살펴보기.*답을 받지 못했어요/),
    ).toBeVisible();

    // 블록이 없으면 형식 문제로 알린다.
    await hermes.setProactiveOutput("블록 없이 끝난 답");
    await section(page).getByRole("button", { name: "지금 살펴보기" }).click();
    await expect(page).toHaveURL(CONVERSATION_URL);
    await expect(
      page.getByText(
        "살펴봤지만 결과 형식이 맞지 않아 정리하지 못했어요. 다시 눌러 주세요",
      ),
    ).toBeVisible();
    await page.goto(`/agents/${AGENT_CODE}`);
    await expect(
      section(page).getByText(
        /^마지막 살펴보기.*결과 형식이 맞지 않아 정리하지 못했어요/,
      ),
    ).toBeVisible();
  } finally {
    await restore(page);
  }
});
