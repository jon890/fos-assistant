import type {
  Page,
  TestInfo,
} from "../../node_modules/@playwright/test/index.js";
import { proactiveOutput } from "../../../test/e2e/fake-hermes.ts";
import { expect, test, type FakeHermesControl } from "./fixtures.ts";
import { advanceClockUntil } from "./helpers.ts";

const AGENT_CODE = "browser";
const STARTED_NOTICE = "살펴보는 중이에요. 끝나면 기본 대화에 남겨요";
const DONE_NOTICE = "살펴봤어요. 알릴 것이 있으면 기본 대화에 남겼어요";
/** 살펴보는 동안 화면이 상태를 다시 읽는 주기다. */
const CHECK_RELOAD_INTERVAL_MS = 5_000;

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

/** 분야 지침 스킬은 올리지 않는다. 살펴보기는 스킬 없이 돈다. */
async function prepare(page: Page) {
  await putTools(page, ["skills"]);
}

/** 에이전트 화면에서 살펴보기를 시작하고, 화면이 다시 읽은 마지막 살펴보기 줄이 끝난 상태가 될 때까지 기다린다. */
async function startAndAwaitEnd(page: Page) {
  const check = section(page);
  // 시작이 성공하면 화면이 상태를 한 번 다시 읽는다. 그 응답 뒤에야 마지막 살펴보기 줄이 이번 살펴보기를 가리킨다.
  const reloaded = page.waitForResponse(
    (response) =>
      response.request().method() === "GET" &&
      new URL(response.url()).pathname ===
        `/api/agents/${AGENT_CODE}/proactive-check`,
  );
  await check.getByRole("button", { name: "지금 살펴보기" }).click();
  await reloaded;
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

/**
 * 다음 살펴보기가 처음 보는 발견 하나를 내게 하고 그 제목을 돌려준다.
 *
 * <p>결과 메시지는 새로 알릴 것이 없으면 남지 않는다. 두 폭의 검사가 같은 사용자로 돌아 가짜 Hermes 의 기본 발견은 앞 검사가 이미 알렸을
 * 수 있으므로, 검사마다 주제 키와 제목을 새로 만든다.
 */
async function nextFinding(
  hermes: FakeHermesControl,
  testInfo: TestInfo,
): Promise<string> {
  const id = `${testInfo.project.name}-${Date.now().toString(36)}`;
  const title = `살펴보기 결과 검사 자료 ${id}`;
  await hermes.setProactiveOutput(
    proactiveOutput({
      version: 1,
      outcome: "FINDINGS",
      findings: [
        {
          area: "study",
          topicKey: `study:browser-check-${id}`,
          title,
          sourceUrl: `https://example.com/browser/check/${id}`,
          checkedAt: new Date().toISOString(),
          freshness: "CURRENT",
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

/** 검사가 바꾼 도구를 되돌린다. */
async function restore(page: Page) {
  await putTools(page, []);
  await page.request.put(`/api/agents/${AGENT_CODE}/proactive-check/schedule`, {
    data: { enabled: false, time: "09:00" },
  });
}

test("미등록 MCP 서버가 켜져 있으면 살펴보기를 막되 켜진 깨우기는 끌 수 있다 @both", async ({
  page,
  hermes,
}) => {
  await test.step("미등록 MCP 서버가 켜져 있으면 까닭을 알리고 단추를 끈다", async () => {
    try {
      await prepare(page);
      await hermes.setUnknownMcp(AGENT_CODE);
      await page.goto(`/agents/${AGENT_CODE}`);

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
    } finally {
      await hermes.setUnknownMcp();
      await restore(page);
    }
  });

  await test.step("켜진 깨우기가 미등록 MCP 서버 때문에 막혀도 사용자가 끌 수 있다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    try {
      await prepare(page);
      const enabled = await page.request.put(
        `/api/agents/${AGENT_CODE}/proactive-check/schedule`,
        { data: { enabled: true, time: "08:30" } },
      );
      expect(enabled.ok()).toBeTruthy();
      await hermes.setUnknownMcp(AGENT_CODE);
      await page.goto(`/agents/${AGENT_CODE}`);

      const check = section(page);
      await expect(
        check.getByRole("button", { name: "지금 살펴보기" }),
      ).toBeDisabled();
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
      await hermes.setUnknownMcp();
      await restore(page);
    }
  });
});

test("매일 깨우기는 시각을 저장하고 Hermes 장애 중에도 끌 수 있다", async ({
  page,
  hermes,
}, testInfo) => {
  await test.step("매일 깨우기는 처음에는 꺼져 있고 한국 시간으로 시각을 저장한다", async () => {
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
      expect(savedResponse.request().postDataJSON()).toEqual({
        enabled: true,
        time: "08:30",
      });
      expect(
        savedResponse.ok(),
        "매일 깨우기 설정을 저장하지 못했다",
      ).toBeTruthy();

      const schedule = await page.request.get(
        `/api/agents/${AGENT_CODE}/proactive-check/schedule`,
      );
      expect(
        schedule.ok(),
        "저장한 매일 깨우기 설정을 읽지 못했다",
      ).toBeTruthy();
      await expect(enabled).toHaveAttribute("aria-checked", "true");
      const body = await schedule.json();
      expect(body).toMatchObject({ enabled: true, time: "08:30" });
      // 서비스 시간대로만 해석해 응답에 시간대 칸이 없다(service-timezone 설계 「API」, PR3)
      expect(body).not.toHaveProperty("timezone");
    } finally {
      await restore(page);
    }
  });

  for (const outage of ["busy", "unavailable", "timeout"] as const) {
    await test.step(`Hermes ${outage} 장애 중에도 켜진 매일 깨우기를 읽고 끌 수 있다`, async () => {
      await page.unrouteAll({ behavior: "ignoreErrors" });
      // 실제 시간 초과를 기다리는 timeout 은 화면 폭과 무관해 데스크톱에서만 돈다. 모바일은 busy, unavailable 로 같은 화면을 본다.
      // timeout 장애는 데스크톱에서만 확인한다
      if (outage === "timeout" && testInfo.project.name === "mobile") return;
      test.setTimeout(90_000);
      try {
        await prepare(page);
        const enabled = await page.request.put(
          `/api/agents/${AGENT_CODE}/proactive-check/schedule`,
          { data: { enabled: true, time: "08:30" } },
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
        await expect(check.getByLabel("시간대", { exact: true })).toHaveCount(
          0,
        );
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
        });
      } finally {
        await hermes.setReadinessOutage(undefined);
        await restore(page);
      }
    });
  }
});

test("단추 하나로 살펴보기를 시작하면 에이전트 화면에 머물고 결과는 기본 대화의 결과 메시지로 남는다", async ({
  page,
  hermes,
}, testInfo) => {
  try {
    await prepare(page);
    const title = await nextFinding(hermes, testInfo);
    await page.clock.install();
    await page.goto(`/agents/${AGENT_CODE}`);

    const check = section(page);
    await expect(check.getByText("도구가 켜져 있어서")).toHaveCount(0);
    await expect(check.getByText("점검 대화 열기")).toHaveCount(0);
    const agentUrl = page.url();
    await startAndAwaitEnd(page);
    expect(page.url(), "시작한 뒤에도 에이전트 화면이다").toBe(agentUrl);
    await expect(check.getByText("점검 대화 열기")).toHaveCount(0);

    // 결과는 점검 자리가 아니라 기본 대화에 결과 메시지 하나로 남는다.
    await page.goto("/");
    await expect(resultMessages(page, title)).toHaveCount(1);

    // 에이전트 화면에서 다시 시작할 수 있다.
    await page.goto(`/agents/${AGENT_CODE}`);
    await startAndAwaitEnd(page);
  } finally {
    await restore(page);
  }
});

test("기본 대화의 결과 메시지 아래에 발견 반응 단추가 없고 옛 반응 경로는 404 다", async ({
  page,
  hermes,
}, testInfo) => {
  try {
    await prepare(page);
    const title = await nextFinding(hermes, testInfo);
    await page.clock.install();
    await page.goto(`/agents/${AGENT_CODE}`);
    await startAndAwaitEnd(page);

    // 반응은 지금 화면의 제안 카드와 할 일 목록에서만 받는다.
    await page.goto("/");
    await expect(resultMessages(page, title)).toBeVisible();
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

test("결과를 읽지 못한 살펴보기는 마지막 살펴보기 줄에 그 까닭을 보인다", async ({
  page,
  hermes,
}) => {
  try {
    await prepare(page);
    await page.clock.install();
    await page.goto(`/agents/${AGENT_CODE}`);

    // 답이 비었으면 형식 탓으로 말하지 않는다.
    await hermes.setProactiveOutput("");
    await startAndAwaitEnd(page);
    await expect(
      section(page).getByText(/^마지막 살펴보기.*답을 받지 못했어요/),
    ).toBeVisible();

    // 블록이 없으면 형식 문제로 알린다.
    await hermes.setProactiveOutput("블록 없이 끝난 답");
    await startAndAwaitEnd(page);
    await expect(
      section(page).getByText(
        /^마지막 살펴보기.*결과 형식이 맞지 않아 정리하지 못했어요/,
      ),
    ).toBeVisible();
  } finally {
    await restore(page);
  }
});
