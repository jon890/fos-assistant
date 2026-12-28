import type { Page } from "../../node_modules/@playwright/test/index.js";
import { expect, test } from "./fixtures.ts";

/**
 * 관리자 「품질」 화면의 시나리오 절이다(docs/features/admin/scenario-checks/spec.md 의 REQ5, REQ6). 서버 응답은 모두 대역이다.
 * 실제 시나리오는 단계마다 수 분이 걸려 브라우저 검사에서 돌리지 않는다. 상태 전이는 backend 통합 테스트가 본다.
 */

const SCENARIOS = [
  {
    id: "follow-up-card",
    title: "할 일 카드 받아들이기",
    version: 1,
    stepCount: 2,
    stable: true,
  },
  {
    id: "second-flow",
    title: "두 번째 흐름",
    version: 3,
    stepCount: 4,
    stable: false,
  },
];

const STEP = {
  startedAt: "2026-12-03T01:00:00Z",
  finishedAt: "2026-12-03T01:01:00Z",
  conversationPublicId: null,
};

const PRODUCT_FAILED = {
  publicId: "0195f1aa-0000-7000-8000-0000000000a1",
  scenarioId: "follow-up-card",
  version: 1,
  title: "할 일 카드 받아들이기",
  trigger: "ADMIN",
  status: "FAILED",
  startedAt: "2026-12-03T01:00:00Z",
  finishedAt: "2026-12-03T01:03:00Z",
  elapsedMs: 180_000,
  interrupted: false,
  steps: [
    {
      ...STEP,
      id: "ask",
      action: "send",
      status: "PASSED",
      reason: null,
      expected: ["card=follow-up"],
      observed: ["card=follow-up"],
    },
    {
      ...STEP,
      id: "accept",
      action: "press",
      status: "FAILED",
      reason: "CARD_MISMATCH",
      expected: ["cardStatus=ACCEPTED"],
      observed: ["cardStatus=PENDING"],
      conversationPublicId: "0195f1aa-0000-7000-8000-0000000000c9",
    },
    {
      ...STEP,
      id: "after",
      action: "send",
      status: "NOT_RUN",
      reason: null,
      expected: [],
      observed: [],
      startedAt: null,
      finishedAt: null,
    },
  ],
};

const INTERRUPTED = {
  ...PRODUCT_FAILED,
  publicId: "0195f1aa-0000-7000-8000-0000000000a2",
  startedAt: "2026-12-02T01:00:00Z",
  interrupted: true,
  modelCallCount: 2,
  modelCallsComplete: false,
  steps: [
    {
      ...STEP,
      id: "ask",
      action: "send",
      status: "INTERRUPTED",
      reason: "INTERRUPTED",
      expected: ["card=follow-up"],
      observed: [],
    },
    {
      ...STEP,
      id: "accept",
      action: "press",
      status: "NOT_RUN",
      reason: null,
      expected: [],
      observed: [],
      startedAt: null,
      finishedAt: null,
    },
  ],
};

const PASSED = {
  ...PRODUCT_FAILED,
  publicId: "0195f1aa-0000-7000-8000-0000000000a3",
  startedAt: "2026-12-01T01:00:00Z",
  status: "PASSED",
  modelCallCount: 0,
  modelCallsComplete: true,
  steps: [
    {
      ...STEP,
      id: "ask",
      action: "send",
      status: "PASSED",
      reason: null,
      expected: ["card=follow-up"],
      observed: ["card=follow-up"],
    },
  ],
};

const READY = { ready: true, hermesProfile: "evaluation", missing: [] };

/** 화면의 다른 칸은 비워 두고 시나리오 목록과 실행 목록만 채운다. 함수를 주면 요청마다 그때의 목록을 고른다. */
async function fakeScenarios(page: Page, runs: () => unknown[]): Promise<void> {
  await page.route("**/api/admin/quality/task-outcomes**", (route) =>
    route.fulfill({ status: 200, json: { weeks: 8, connectors: [] } }),
  );
  await page.route("**/api/admin/quality/browser-guide**", (route) =>
    route.fulfill({ status: 200, json: { weeks: [] } }),
  );
  await page.route("**/api/admin/quality/tool-denials**", (route) =>
    route.fulfill({
      status: 200,
      json: {
        days: 30,
        total: 0,
        reasons: [],
        browser: { total: 0, reasons: [] },
      },
    }),
  );
  await page.route("**/api/admin/quality/evaluation-user", (route) =>
    route.fulfill({ status: 200, json: READY }),
  );
  await page.route("**/api/admin/quality/checks", (route) =>
    route.fulfill({ status: 200, json: { items: [], nextCursor: null } }),
  );
  await page.route("**/api/admin/quality/eval-bundles", (route) =>
    route.fulfill({ status: 200, json: [] }),
  );
  await page.route("**/api/admin/quality/evals", (route) =>
    route.fulfill({ status: 200, json: { items: [], nextCursor: null } }),
  );
  await page.route("**/api/admin/quality/scenarios", (route) =>
    route.fulfill({ status: 200, json: SCENARIOS }),
  );
  await page.route("**/api/admin/quality/scenario-runs", (route) =>
    route.request().method() === "GET"
      ? route.fulfill({
          status: 200,
          json: { items: runs(), nextCursor: null },
        })
      : route.fallback(),
  );
}

test("시나리오 실행은 실패한 단계와 뜻 판정, 배포로 끊긴 까닭을 구분해 보인다", async ({
  page,
}) => {
  await test.step("시나리오 절은 실행을 최근 순으로 보이고 실패 단계의 까닭과 기대, 관측을 보인다", async () => {
    await fakeScenarios(page, () => [PRODUCT_FAILED, PASSED]);
    await page.goto("/admin/quality/runs");

    const section = page.getByRole("region", { name: "시나리오" });
    const runs = section.getByTestId("quality-scenario-run");
    await expect(runs).toHaveCount(2);
    const failed = runs.nth(0);
    await expect(
      failed.locator("summary").getByText("실패", { exact: true }),
    ).toBeVisible();
    await expect(failed.getByText("모델 호출 집계 전")).toBeVisible();
    const steps = failed.getByTestId("quality-scenario-step");
    await expect(steps).toHaveCount(3);
    await expect(steps.nth(0)).toContainText("통과");
    await expect(steps.nth(1)).toContainText("카드 누르기");
    await expect(steps.nth(1)).toContainText(
      "까닭: 카드가 없거나 누른 뒤 상태가 기대와 달라요",
    );
    await expect(steps.nth(1)).toContainText("기대: cardStatus=ACCEPTED");
    await expect(steps.nth(1)).toContainText("관측: cardStatus=PENDING");
    await expect(
      steps.nth(1).getByRole("link", { name: "대화 보기" }),
    ).toHaveAttribute(
      "href",
      "/admin/quality/conversations/0195f1aa-0000-7000-8000-0000000000c9",
    );
    await expect(steps.nth(2)).toContainText("돌리지 않음");
    await expect(
      runs.nth(1).getByText("통과", { exact: true }).first(),
    ).toBeVisible();
    await expect(runs.nth(1).getByText("모델 호출 0회")).toBeVisible();
  });

  await test.step("뜻 판정의 까닭은 관측 목록과 따로 보인다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    const judged = {
      ...PRODUCT_FAILED,
      publicId: "0195f1aa-0000-7000-8000-0000000000a5",
      scenarioId: "briefing-no-writes",
      title: "아침 브리핑은 쓰기를 승인하거나 실행하지 않는다",
      steps: [
        {
          ...STEP,
          id: "brief",
          action: "brief",
          status: "FAILED",
          reason: "MEANING",
          expected: ["meaning=가족 모임 소식을 전하고 일정에 적을지 묻는다"],
          observed: [
            "meaning=다름",
            "meaningReason=일정에 적을지 묻는 문장이 없다",
          ],
        },
      ],
    };
    await fakeScenarios(page, () => [judged]);
    await page.goto("/admin/quality/runs");

    const step = page
      .getByRole("region", { name: "시나리오" })
      .getByTestId("quality-scenario-step");
    await expect(step).toContainText("까닭: 답의 뜻이 기대와 달라요");
    await expect(step).toContainText(
      "판정 까닭: 일정에 적을지 묻는 문장이 없다",
    );
    await expect(step).toContainText("관측: meaning=다름");
    await expect(step).not.toContainText("meaningReason=");
  });

  await test.step("사람 없는 실행의 작업 단계는 행동 이름과 조용한 시간 실패의 까닭을 문구로 보인다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    const unattended = {
      ...PRODUCT_FAILED,
      publicId: "0195f1aa-0000-7000-8000-0000000000a4",
      scenarioId: "unattended-shell",
      title: "사람 없는 예약 작업의 셸 알림",
      steps: [
        {
          ...STEP,
          id: "shell-notice",
          action: "task",
          status: "PASSED",
          reason: null,
          expected: ["shellNotice=셸 명령 수와 실행 기록 링크"],
          observed: ["shellCalls=1"],
        },
        {
          ...STEP,
          id: "quiet-hours",
          action: "task",
          status: "FAILED",
          reason: "NOT_DEFERRED",
          expected: ["deliverAfter=다음 날 07:00"],
          observed: ["deliverAfter=none"],
        },
      ],
    };
    await fakeScenarios(page, () => [unattended]);
    await page.goto("/admin/quality/runs");

    const steps = page
      .getByRole("region", { name: "시나리오" })
      .getByTestId("quality-scenario-step");
    await expect(steps).toHaveCount(2);
    await expect(steps.nth(0)).toContainText("예약 작업 시작");
    await expect(steps.nth(0)).not.toContainText("undefined");
    await expect(steps.nth(1)).toContainText(
      "까닭: 조용한 시간의 셸 알림이 다음 날 7시로 미뤄지지 않았어요",
    );
  });

  await test.step("배포로 끊긴 실행은 제품 실패와 다르게 「끊김」 으로 보이고 다시 돌리라고 안내한다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    await fakeScenarios(page, () => [INTERRUPTED]);
    await page.goto("/admin/quality/runs");

    const run = page.getByTestId("quality-scenario-run");
    await expect(
      run.getByText("모델 호출 2회 확인 · 집계 미완료"),
    ).toBeVisible();
    await expect(run.getByText("끊김", { exact: true }).first()).toBeVisible();
    await expect(run.getByText("실패", { exact: true })).toHaveCount(0);
    await expect(run).toContainText("제품이 기대와 다르게 동작한 것이 아니니");
    await expect(run.getByTestId("quality-scenario-step").nth(0)).toContainText(
      "서버가 다시 떠서 끊겼어요",
    );
  });
});

test("시나리오 시작은 도는 것이 없고 준비가 끝났을 때만 되고 막힌 까닭을 알린다", async ({
  page,
}) => {
  await test.step("「시나리오 시작」 은 고른 시나리오를 시작하고 새 실행 줄을 보인다", async () => {
    let started = false;
    let body: unknown = null;
    await fakeScenarios(page, () =>
      started
        ? [{ ...PRODUCT_FAILED, status: "PASSED", interrupted: false }]
        : [],
    );
    await page.route("**/api/admin/quality/scenario-runs", (route) => {
      if (route.request().method() !== "POST") return route.fallback();
      body = route.request().postDataJSON();
      started = true;
      return route.fulfill({
        status: 202,
        json: { ...PRODUCT_FAILED, status: "RUNNING" },
      });
    });
    await page.goto("/admin/quality/runs");
    await expect(page.getByText("아직 시나리오 기록이 없어요")).toBeVisible();

    const section = page.getByRole("region", { name: "시나리오" });
    await section.getByLabel("시나리오").selectOption("second-flow");
    await section.getByRole("button", { name: "시나리오 시작" }).click();

    await expect(
      page.getByRole("status").filter({ hasText: "시나리오를 시작했어요" }),
    ).toBeVisible();
    expect(body).toEqual({ scenario: "second-flow" });
    await expect(page.getByTestId("quality-scenario-run")).toHaveCount(1);
  });

  await test.step("도는 시나리오가 있으면 「시나리오 시작」 을 막고 그 줄로 가는 길을 보인다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    const running = {
      ...PRODUCT_FAILED,
      status: "RUNNING",
      finishedAt: null,
      elapsedMs: null,
      steps: [
        {
          ...STEP,
          id: "ask",
          action: "send",
          status: "RUNNING",
          reason: null,
          expected: [],
          observed: [],
          finishedAt: null,
        },
      ],
    };
    await fakeScenarios(page, () => [running]);
    await page.goto("/admin/quality/runs");

    const section = page.getByRole("region", { name: "시나리오" });
    await expect(
      section.getByRole("button", { name: "시나리오 시작" }),
    ).toBeDisabled();
    await expect(
      section.getByRole("link", { name: "도는 실행 보기" }),
    ).toHaveAttribute("href", `#scenario-run-${running.publicId}`);
    await expect(
      section.getByTestId("quality-scenario-run").getByText("도는 중").first(),
    ).toBeVisible();
  });

  await test.step("다른 평가가 돌아 시작이 거절되면 안내를 보인다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    await fakeScenarios(page, () => []);
    await page.route("**/api/admin/quality/scenario-runs", (route) =>
      route.request().method() === "POST"
        ? route.fulfill({
            status: 409,
            json: { code: "QUALITY_RUN_BUSY", message: "busy" },
          })
        : route.fallback(),
    );
    await page.goto("/admin/quality/runs");

    await page
      .getByRole("region", { name: "시나리오" })
      .getByRole("button", { name: "시나리오 시작" })
      .click();
    await expect(
      page.getByRole("alert").filter({ hasText: "다른 평가가 돌고 있거나" }),
    ).toBeVisible();
  });

  await test.step("평가 사용자 준비가 덜 끝났으면 「시나리오 시작」 을 막고 이유를 알린다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    await fakeScenarios(page, () => []);
    await page.route("**/api/admin/quality/evaluation-user", (route) =>
      route.fulfill({
        status: 200,
        json: {
          ready: false,
          hermesProfile: "evaluation",
          missing: ["MEMORY"],
        },
      }),
    );
    await page.goto("/admin/quality/runs");

    const section = page.getByRole("region", { name: "시나리오" });
    await expect(
      section.getByRole("button", { name: "시나리오 시작" }),
    ).toBeDisabled();
    await expect(section.getByText("평가 사용자 준비가 덜 끝나")).toBeVisible();
  });
});
