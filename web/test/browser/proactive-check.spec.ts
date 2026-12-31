import type { Page } from "../../node_modules/@playwright/test/index.js";
import { proactiveOutput } from "../../../test/e2e/fake-hermes.ts";
import {
  expect,
  setSession,
  test as base,
  type FakeHermesControl,
} from "./fixtures.ts";
import { advanceClockUntil, clearPrimary, usePrimary } from "./helpers.ts";
import { TEST_EMAIL } from "./settings.ts";

const STARTED_NOTICE = "살펴보는 중이에요. 끝나면 기본 대화에 남겨요";
const DONE_NOTICE = "살펴봤어요. 알릴 것이 있으면 기본 대화에 남겼어요";
/** 살펴보는 동안 화면이 상태를 다시 읽는 주기다. */
const CHECK_RELOAD_INTERVAL_MS = 5_000;

function section(page: Page) {
  return page.getByRole("region", { name: "먼저 살펴보기", exact: true });
}

/**
 * 테스트마다 새 사용자와 그 사용자의 기본 비서를 만들고 끝나면 지운다.
 *
 * <p>매일 깨우기 설정과 도는 살펴보기는 사용자와 에이전트마다 하나라, 에이전트를 함께 쓰면 앞 테스트가 정리하지 못하고 끝났을 때
 * 다음 테스트가 그 상태에서 시작한다. 새 에이전트는 깨우기가 꺼져 있고 도는 살펴보기와 알린 발견이 없다.
 */
const test = base.extend<{ agentCode: string; agentProfile: string }>({
  agentCode: async ({ context, page, isolatedMember }, use) => {
    await setSession(context, isolatedMember);
    const created = await page.request.post("/api/agents", {
      data: { name: "살펴보기 검사 비서" },
    });
    expect(created.status(), "검사용 비서를 만들지 못했다").toBe(201);
    const { code } = (await created.json()) as { code: string };
    try {
      await usePrimary(isolatedMember.email, code);
      await use(code);
    } finally {
      await clearPrimary(isolatedMember.email);
      const removed = await page.request.delete(`/api/agents/${code}`);
      expect(removed.status(), "검사용 비서를 지우지 못했다").toBe(204);
    }
  },
  /** 그 비서의 Hermes profile 이름이다. 만든 응답에 없어 관리자 목록에서 읽고 원래 사용자로 돌아온다. */
  agentProfile: async ({ context, page, isolatedMember, agentCode }, use) => {
    await setSession(context, { email: TEST_EMAIL, name: "브라우저 테스트" });
    const response = await page.request.get("/api/admin/agents");
    expect(response.ok(), "에이전트 목록을 읽지 못했다").toBeTruthy();
    const listed = (await response.json()) as {
      code: string;
      hermesProfile: string;
    }[];
    await setSession(context, isolatedMember);
    const found = listed.find((agent) => agent.code === agentCode);
    if (!found) throw new Error("검사용 비서의 profile 을 찾지 못했다");
    await use(found.hermesProfile);
  },
});

/** 에이전트 화면에서 살펴보기를 시작하고, 화면이 다시 읽은 마지막 살펴보기 줄이 끝난 상태가 될 때까지 기다린다. */
async function startAndAwaitEnd(page: Page, agentCode: string) {
  const check = section(page);
  // 시작이 성공하면 화면이 상태를 한 번 다시 읽는다. 그 응답 뒤에야 마지막 살펴보기 줄이 이번 살펴보기를 가리킨다.
  const reloaded = page.waitForResponse(
    (response) =>
      response.request().method() === "GET" &&
      new URL(response.url()).pathname ===
        `/api/agents/${agentCode}/proactive-check`,
  );
  await check.getByRole("button", { name: "지금 살펴보기" }).click();
  await reloaded;
  // 응답이 와도 화면은 조금 뒤에 바뀐다. 그 사이에는 앞 상태로 끝났다는 안내가 먼저 보이므로, 단추가 「시작하는 중」 에서 돌아와
  // 다시 읽은 상태를 그린 것을 확인한다.
  await expect(
    check.getByRole("button", { name: "지금 살펴보기" }),
  ).toBeEnabled();
  // 가짜 Hermes 가 빨리 끝내면 처음 다시 읽을 때 이미 끝나 있으므로 두 안내 가운데 하나가 보인다
  await expect(
    check
      .getByRole("status")
      .filter({ hasText: /살펴보는 중이에요|살펴봤어요/ }),
  ).toBeVisible();
  await advanceClockUntil(
    page,
    CHECK_RELOAD_INTERVAL_MS,
    () => check.getByText(DONE_NOTICE).isVisible(),
    "상태를 다시 읽은 뒤에도 끝났다는 안내가 보이지 않는다",
  );
  await expect(check.getByText(/^마지막 살펴보기/)).not.toContainText(
    "지금 살펴보는 중이에요",
  );
  await expect(
    check.getByText(DONE_NOTICE),
    "끝나면 끝났다는 안내로 바뀐다",
  ).toBeVisible();
  await expect(
    check.getByText(STARTED_NOTICE),
    "끝난 뒤에는 도는 중 안내가 남지 않는다",
  ).toHaveCount(0);
}

/** 다음 살펴보기가 발견 하나를 내게 하고 그 제목을 돌려준다. */
async function nextFinding(hermes: FakeHermesControl): Promise<string> {
  const title = "살펴보기 결과 검사 자료";
  await hermes.setProactiveOutput(
    proactiveOutput({
      version: 1,
      outcome: "FINDINGS",
      findings: [
        {
          area: "study",
          topicKey: "study:browser-check",
          title,
          sourceUrl: "https://example.com/browser/check",
          checkedAt: new Date().toISOString(),
          whyItMatters: "검사에서만 쓰는 합성 발견이에요",
          facts: ["검사용 원문에 적힌 합성 사실"],
          next: { type: "QUESTION", text: "이 자료를 이번 주에 읽어 볼까요" },
        },
      ],
    }),
  );
  return title;
}

/** 기본 대화에 남은 살펴보기 결과 메시지 가운데 발견 줄의 글이 `title` 인 것들이다. */
function resultMessages(page: Page, title: string) {
  return page.getByTestId("result-message").filter({
    has: page.getByTestId("result-line").filter({ hasText: title }),
  });
}

test("미등록 MCP 서버가 켜져 있으면 까닭을 알리고 살펴보기를 막되 켜진 깨우기는 끌 수 있다 @both", async ({
  page,
  hermes,
  agentCode,
  agentProfile,
}) => {
  // 미등록 서버가 켜져 있으면 깨우기를 켤 수 없어 먼저 켠다.
  const enabled = await page.request.put(
    `/api/agents/${agentCode}/proactive-check/schedule`,
    { data: { enabled: true, time: "08:30" } },
  );
  expect(enabled.ok()).toBeTruthy();
  await hermes.setUnknownMcp(agentProfile);
  await page.goto(`/agents/${agentCode}`);

  const check = section(page);
  await expect(
    check.getByRole("button", { name: "지금 살펴보기" }),
  ).toBeDisabled();
  await expect(
    check
      .getByText("도구가 켜져 있어서 살펴볼 수 없어요.", { exact: false })
      .first(),
  ).toBeVisible();
  await expect(
    check.getByText("위 도구 절에서 꺼 주세요.", { exact: false }).first(),
  ).toBeVisible();
  await expect(check.getByText("점검 대화 열기")).toHaveCount(0);

  const toggle = check.getByRole("switch", { name: "매일 깨우기 사용" });
  await expect(toggle).toHaveAttribute("aria-checked", "true");
  await expect(toggle).toBeEnabled();
  await toggle.click();
  const saved = page.waitForResponse(
    (response) =>
      response.request().method() === "PUT" &&
      new URL(response.url()).pathname ===
        `/api/agents/${agentCode}/proactive-check/schedule`,
  );
  await check.getByRole("button", { name: "저장" }).click();
  expect((await saved).ok()).toBeTruthy();
  await expect(toggle).toHaveAttribute("aria-checked", "false");
});

test("매일 깨우기는 시각을 저장하고 Hermes 장애 중에도 끌 수 있다", async ({
  page,
  hermes,
  agentCode,
}) => {
  await test.step("매일 깨우기는 처음에는 꺼져 있고 한국 시간으로 시각을 저장한다", async () => {
    await page.goto(`/agents/${agentCode}`);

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
          `/api/agents/${agentCode}/proactive-check/schedule`,
    );
    await check.getByRole("button", { name: "저장" }).click();
    const savedResponse = await saved;
    expect(savedResponse.request().postDataJSON()).toEqual({
      enabled: true,
      time: "08:30",
    });
    expect(
      savedResponse.ok(),
      "매일 깨우기 설정을 저장하지 못했다",
    ).toBeTruthy();

    const schedule = await page.request.get(
      `/api/agents/${agentCode}/proactive-check/schedule`,
    );
    expect(schedule.ok(), "저장한 매일 깨우기 설정을 읽지 못했다").toBeTruthy();
    await expect(enabled).toHaveAttribute("aria-checked", "true");
    const body = await schedule.json();
    expect(body).toMatchObject({ enabled: true, time: "08:30" });
    // 서비스 시간대로만 해석해 응답에 시간대 칸이 없다(service-timezone 설계 「API」, PR3)
    expect(body).not.toHaveProperty("timezone");
  });

  // 붐빔, 503, 시간 초과는 화면에 같은 까닭 하나로 온다. 셋을 그 까닭으로 옮기는 것은 backend 의 HermesToolsetRequestTest 와
  // ProactiveScheduleTransactionTest 가 본다.
  await test.step("Hermes 장애 중에도 켜진 매일 깨우기를 읽고 끌 수 있다", async () => {
    const enabled = await page.request.put(
      `/api/agents/${agentCode}/proactive-check/schedule`,
      { data: { enabled: true, time: "08:30" } },
    );
    expect(enabled.ok()).toBeTruthy();

    await hermes.setReadinessOutage("unavailable");
    await page.goto(`/agents/${agentCode}`);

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
          `/api/agents/${agentCode}/proactive-check/schedule`,
    );
    await check.getByRole("button", { name: "저장" }).click();
    const savedResponse = await saved;
    expect(savedResponse.ok()).toBeTruthy();
    expect(await savedResponse.json()).toMatchObject({
      enabled: false,
      time: "08:30",
      schedulingAvailable: false,
      blockers: [{ code: "READINESS_UNKNOWN" }],
    });
    await expect(toggle).toHaveAttribute("aria-checked", "false");
    await expect(toggle).toBeDisabled();

    const whileOutage = await page.request.get(
      `/api/agents/${agentCode}/proactive-check/schedule`,
    );
    expect(whileOutage.ok()).toBeTruthy();
    expect(await whileOutage.json()).toMatchObject({
      enabled: false,
      time: "08:30",
      schedulingAvailable: false,
      blockers: [{ code: "READINESS_UNKNOWN" }],
    });

    await hermes.setReadinessOutage(undefined);
    const persisted = await page.request.get(
      `/api/agents/${agentCode}/proactive-check/schedule`,
    );
    expect(persisted.ok()).toBeTruthy();
    expect(await persisted.json()).toMatchObject({
      enabled: false,
      time: "08:30",
    });
  });
});

test("단추 하나로 살펴보기를 시작하면 에이전트 화면에 머물고 결과는 반응 단추 없이 기본 대화에 남으며 다시 시작할 수 있다", async ({
  page,
  hermes,
  agentCode,
}) => {
  const title = await nextFinding(hermes);
  await page.clock.install();
  await page.goto(`/agents/${agentCode}`);

  const check = section(page);
  await expect(check.getByText("도구가 켜져 있어서")).toHaveCount(0);
  await expect(check.getByText("점검 대화 열기")).toHaveCount(0);
  const agentUrl = page.url();
  await startAndAwaitEnd(page, agentCode);
  expect(page.url(), "시작한 뒤에도 에이전트 화면이다").toBe(agentUrl);
  await expect(check.getByText("점검 대화 열기")).toHaveCount(0);

  // 결과는 점검 자리가 아니라 기본 대화에 결과 메시지 하나로 남는다.
  await page.goto("/");
  await expect(resultMessages(page, title)).toHaveCount(1);
  await expect(resultMessages(page, title)).toBeVisible();
  // 반응은 지금 화면의 제안 카드와 할 일 목록에서만 받는다.
  for (const name of ["받아들임", "나중에", "관심 없음"]) {
    await expect(page.getByRole("button", { name, exact: true })).toHaveCount(
      0,
    );
  }
  const reaction = await page.request.put("/api/check-findings/1/reaction", {
    data: { reaction: "DISMISSED" },
  });
  expect(reaction.status(), "옛 반응 경로").toBe(404);

  // 에이전트 화면에서 다시 시작할 수 있다. 답이 비었으면 형식 탓으로 말하지 않는다.
  await page.goto(`/agents/${agentCode}`);
  await hermes.setProactiveOutput("");
  await startAndAwaitEnd(page, agentCode);
  await expect(
    check.getByText(/^마지막 살펴보기.*답을 받지 못했어요/),
  ).toBeVisible();

  // 블록이 없으면 형식 문제로 알린다.
  await hermes.setProactiveOutput("블록 없이 끝난 답");
  await startAndAwaitEnd(page, agentCode);
  await expect(
    check.getByText(
      /^마지막 살펴보기.*결과 형식이 맞지 않아 정리하지 못했어요/,
    ),
  ).toBeVisible();
});

test("검사용 살펴보기의 네 후보 중 열린 세 제안만 결과 수와 카드로 보인다 @both", async ({
  page,
  hermes,
  agentCode,
}, testInfo) => {
  const titles = [
    "합성 제안 하나",
    "합성 제안 둘",
    "합성 제안 셋",
    "합성 제안 넷",
  ];
  await hermes.setProactiveOutput(
    proactiveOutput({
      version: 3,
      outcome: "NOTHING_NEW",
      findings: [],
      suggestions: titles.map((title, index) => ({
        id: `synthetic-${index}`,
        title,
        reason: "검사용 합성 근거",
        source: "검사용 합성 자료",
        offer: "요청하면 검사용 자료를 정리해요.",
        startText: "합성 자료를 정리해 줘",
      })),
    }),
  );
  await page.clock.install();
  await page.goto(`/agents/${agentCode}`);
  await startAndAwaitEnd(page, agentCode);
  const response = await page.request.get("/api/follow-ups");
  expect(response.ok(), await response.text()).toBeTruthy();
  const rows = (await response.json()) as { title: string; status: string }[];
  expect(
    rows.filter((row) => row.status === "PROPOSED").map((row) => row.title),
  ).toEqual(titles.slice(0, 3));
  await page.goto("/");
  const result = resultMessages(page, "할 일 3건을 제안했어요");
  await expect(result).toHaveCount(1);
  await expect(
    result
      .getByTestId("result-line")
      .filter({ hasText: "할 일 3건을 제안했어요" }),
  ).toBeVisible();
  const cards = result.getByTestId("follow-up-card");
  await expect(cards).toHaveCount(3);
  await expect(page.getByTestId("follow-up-card")).toHaveCount(3);
  for (const title of titles.slice(0, 3)) {
    await expect(cards.filter({ hasText: title })).toBeVisible();
  }
  await expect(page.getByText(titles[3]!, { exact: true })).toHaveCount(0);
  await testInfo.attach("synthetic-proposals-api.json", {
    body: JSON.stringify(rows, null, 2),
    contentType: "application/json",
  });
  await testInfo.attach("synthetic-proposals-room.png", {
    body: await page.screenshot(),
    contentType: "image/png",
  });
});
