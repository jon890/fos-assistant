import { expect, test } from "./fixtures.ts";
import { clickAndWaitForResponse } from "./helpers.ts";

const DEMO_ID = "demo-notes";
const SCOPE_ID = "scope-a";

const demoConnector = {
  id: DEMO_ID,
  title: "검사용 메모",
  description: "검사에서만 쓰는 플러그인입니다.",
  myStatus: "DISCONNECTED",
  available: true,
  bindings: [],
  tools: [
    {
      name: "list_scopes",
      title: "범위 목록 보기",
      summary: "메모를 둘 범위를 읽어요.",
      risk: "READ",
      approval: "NONE",
      grant: false,
    },
    {
      name: "write_note",
      title: "메모 쓰기",
      summary: "메모를 한 건 남겨요.",
      // 옛 Control Plane 이 함께 보내던 모델용 설명이다. 화면은 그리지 않는다.
      description: "note 인자로 메모 한 건을 저장합니다.",
      risk: "WRITE",
      approval: "REQUIRED",
      grant: true,
    },
    {
      name: "purge_notes",
      title: null,
      risk: "DESTRUCTIVE",
      approval: "ALWAYS",
      grant: false,
    },
  ],
  fields: [
    {
      key: "token",
      label: "토큰",
      description: "검사용 토큰입니다.",
      secret: true,
      required: true,
      pattern: "^demo_[a-z]+_[0-9]{10}$",
      hasOptions: false,
      autoSelectSingle: false,
    },
    {
      key: "scope",
      label: "범위",
      description: null,
      secret: false,
      required: false,
      pattern: null,
      hasOptions: true,
      autoSelectSingle: true,
    },
  ],
};

const disconnected = {
  connectorId: DEMO_ID,
  status: "DISCONNECTED",
  secretPrefixes: {},
  values: {},
  checkedAt: null,
  bindings: [],
  undeclaredTools: 0,
};
const pending = {
  ...disconnected,
  status: "PENDING",
  secretPrefixes: { token: "demo" },
  values: { scope: SCOPE_ID },
};
const ready = {
  ...pending,
  status: "READY",
  checkedAt: "2026-09-30T12:00:00Z",
};

const notFound = { code: "CONNECTOR_NOT_FOUND", message: "raw upstream" };

test.beforeEach(async ({ page }) => {
  await page.route("**/api/connectors", (route) =>
    route.fulfill({ json: [demoConnector] }),
  );
  await page.route(`**/api/connections/${DEMO_ID}/options/scope`, (route) =>
    route.fulfill({ json: [{ value: SCOPE_ID, label: "범위 A" }] }),
  );
});

test("카드에서 외부 서비스 연결 화면으로 들어가 값을 등록하고 확인한 뒤 연결됨을 본다", async ({
  page,
}) => {
  let submitted: unknown;
  await page.route(`**/api/connections/${DEMO_ID}`, async (route) => {
    const method = route.request().method();
    if (method === "POST") {
      submitted = route.request().postDataJSON();
      return route.fulfill({ json: pending });
    }
    return route.fulfill({ json: disconnected });
  });
  await page.route(`**/api/connections/${DEMO_ID}/check`, (route) =>
    route.fulfill({ json: ready }),
  );

  await page.goto("/connections");
  const card = page.getByTestId("connector-card");
  await expect(card).toContainText("검사용 메모");
  await expect(card).toContainText("연결 안 됨");
  await card.click();

  await expect(page).toHaveURL(new RegExp(`/connections/${DEMO_ID}$`));
  await page.getByLabel("토큰", { exact: true }).fill("demo_ok_0123456789");
  await page.getByRole("button", { name: "불러오기" }).click();
  await expect(page.getByLabel("범위", { exact: true })).toHaveValue(SCOPE_ID);
  await expect(page.getByText("하나뿐이라 자동으로 골랐어요.")).toBeVisible();
  await page.getByRole("button", { name: "연결하기" }).click();

  await expect(page.getByTestId("connection-status")).toHaveText("준비 중");
  await expect(page.getByText("토큰: demo", { exact: true })).toBeVisible();
  expect(submitted).toEqual({
    values: { token: "demo_ok_0123456789", scope: SCOPE_ID },
  });
  await expect(page.getByLabel("토큰", { exact: true })).toHaveValue("");
  await page.getByRole("button", { name: "연결 다시 확인" }).click();
  await expect(page.getByTestId("connection-status")).toHaveText("연결됨");
  await expect(page.getByTestId("connection-bindings")).toContainText(
    "아직 이 연결을 쓰는 에이전트가 없어요.",
  );
  await expect(page.getByRole("link", { name: "에이전트 열기" })).toHaveCount(
    0,
  );
  await expect(page.getByText(/마지막 확인:/)).toBeVisible();
  expect(
    await page.evaluate(
      () => document.documentElement.scrollWidth <= window.innerWidth,
    ),
  ).toBe(true);
});

test("연결된 서비스도 다시 확인하면 확인 시각을 갱신한다", async ({ page }) => {
  await page.route(`**/api/connections/${DEMO_ID}`, (route) =>
    route.fulfill({ json: ready }),
  );
  const checkedAt = "2026-10-01T12:00:00Z";
  let checks = 0;
  await page.route(`**/api/connections/${DEMO_ID}/check`, (route) => {
    checks += 1;
    return route.fulfill({ json: { ...ready, checkedAt } });
  });
  await page.goto(`/connections/${DEMO_ID}`);
  await expect(page.getByTestId("connection-status")).toHaveText("연결됨");
  const before = await page.getByText(/마지막 확인:/).textContent();
  const check = page.getByRole("button", { name: "연결 다시 확인" });
  await expect(check).toBeVisible();
  await expect(check).toHaveAttribute("data-variant", "outline");
  await clickAndWaitForResponse(
    page,
    check,
    "POST",
    /\/connections\/demo-notes\/check$/,
  );
  expect(checks).toBe(1);
  await expect(page.getByTestId("connection-status")).toHaveText("연결됨");
  await expect(page.getByText(/마지막 확인:/)).not.toHaveText(before!);
  await expect(check).toBeEnabled();
});

for (const [code, message] of [
  ["CONNECTOR_CREDENTIAL_REJECTED", "입력한 값을 확인하지 못했어요."],
  ["CONNECTOR_OPERATION_FAILED", "연결을 마치지 못했어요."],
  ["CONNECTOR_UNAVAILABLE", "서비스에 닿지 못했어요. 잠시 뒤 다시 해 주세요."],
] as const) {
  test(`연결된 서비스의 확인이 ${code}로 실패하면 준비 중으로 바뀌고 전문 에이전트 제안이 닫힌다`, async ({
    page,
  }) => {
    let checked = false;
    await page.route(`**/api/connections/${DEMO_ID}`, (route) =>
      route.fulfill({ json: checked ? pending : ready }),
    );
    await page.route(`**/api/connections/${DEMO_ID}/check`, (route) => {
      checked = true;
      return route.fulfill({
        status: 502,
        json: { code, message: "raw upstream" },
      });
    });
    await page.goto(`/connections/${DEMO_ID}`);
    const badge = page.getByTestId("connection-status");
    // 붙은 곳이 없는 준비된 연결이라 전문 에이전트 만들기를 권한다.
    const chooser = page.getByTestId("specialist-agent-offer");
    await expect(badge).toHaveText("연결됨");
    await expect(chooser).toBeVisible();
    const check = page.getByRole("button", { name: "연결 다시 확인" });
    const responsePromise = page.waitForResponse(
      (response) =>
        response.request().method() === "POST" &&
        new URL(response.url()).pathname ===
          `/api/connections/${DEMO_ID}/check`,
    );
    await check.click();
    const response = await responsePromise;
    expect(await response.finished()).toBeNull();
    expect(response.status()).toBe(502);
    await expect(badge).toHaveText("준비 중");
    await expect(badge).toHaveAttribute("data-variant", "warning");
    await expect(chooser).toHaveCount(0);
    await expect(page.getByRole("main").getByRole("alert")).toHaveText(message);
    await expect(page.getByText("raw upstream")).toHaveCount(0);
    await expect(check).toBeEnabled();
  });
}

for (const [status, label, variant] of [
  ["READY", "연결됨", "success"],
  ["PENDING", "준비 중", "warning"],
  ["DISCONNECTED", "연결 안 됨", "outline"],
] as const) {
  test(`상세에서 ${label} 상태를 글자와 의미 색으로 구분한다`, async ({
    page,
  }) => {
    await page.route(`**/api/connections/${DEMO_ID}`, (route) =>
      route.fulfill({ json: { ...ready, status } }),
    );
    await page.goto(`/connections/${DEMO_ID}`);
    const badge = page.getByTestId("connection-status");
    await expect(badge).toHaveText(label);
    await expect(badge).toHaveAttribute("data-variant", variant);
    await expect(
      page.getByRole("button", { name: "연결 다시 확인" }),
    ).toHaveCount(status === "DISCONNECTED" ? 0 : 1);
  });
}

test("등록이 거절되면 비밀 칸을 비우고 정해 둔 문구만 보인다", async ({
  page,
}) => {
  await page.route(`**/api/connections/${DEMO_ID}`, async (route) => {
    if (route.request().method() !== "POST")
      return route.fulfill({ json: disconnected });
    return route.fulfill({
      status: 400,
      json: {
        code: "CONNECTOR_CREDENTIAL_REJECTED",
        message: "raw upstream secret",
      },
    });
  });
  await page.goto(`/connections/${DEMO_ID}`);
  await page.getByLabel("토큰", { exact: true }).fill("demo_ok_0123456789");
  await page.getByRole("button", { name: "불러오기" }).click();
  await expect(page.getByLabel("범위", { exact: true })).toHaveValue(SCOPE_ID);
  await page.getByRole("button", { name: "연결하기" }).click();
  await expect(page.getByRole("main").getByRole("alert")).toHaveText(
    "입력한 값을 확인하지 못했어요.",
  );
  await expect(page.getByText("raw upstream secret")).toHaveCount(0);
  await expect(page.getByLabel("토큰", { exact: true })).toHaveValue("");
});

test("앞부분이 없는 필수 비밀 칸은 연결된 상태에서만 입력됨으로 보인다", async ({
  page,
}) => {
  let current: unknown = { ...ready, secretPrefixes: {} };
  await page.route(`**/api/connections/${DEMO_ID}`, (route) =>
    route.fulfill({ json: current }),
  );
  await page.goto(`/connections/${DEMO_ID}`);
  await expect(page.getByTestId("connection-status")).toHaveText("연결됨");
  await expect(page.getByText("토큰: 입력됨", { exact: true })).toBeVisible();

  current = disconnected;
  await page.reload();
  await expect(page.getByTestId("connection-status")).toHaveText("연결 안 됨");
  await expect(page.getByText("입력됨")).toHaveCount(0);
});

test("선택지 조회가 실패하면 비밀 칸을 비운다", async ({ page }) => {
  await page.route(`**/api/connections/${DEMO_ID}`, (route) =>
    route.fulfill({ json: disconnected }),
  );
  await page.route(`**/api/connections/${DEMO_ID}/options/scope`, (route) =>
    route.fulfill({
      status: 403,
      json: { code: "CONNECTOR_FORBIDDEN", message: "raw" },
    }),
  );
  await page.goto(`/connections/${DEMO_ID}`);
  const token = page.getByLabel("토큰", { exact: true });
  await token.fill("demo_ok_0123456789");
  await page.getByRole("button", { name: "불러오기" }).click();
  await expect(page.getByRole("main").getByRole("alert")).toHaveText(
    "이 값으로는 쓸 수 없어요.",
  );
  await expect(token).toHaveValue("");
});

test("선택지 조회가 호출 제한에 걸리면 정해 둔 문구만 보인다", async ({
  page,
}) => {
  await page.route(`**/api/connections/${DEMO_ID}`, (route) =>
    route.fulfill({ json: disconnected }),
  );
  await page.route(`**/api/connections/${DEMO_ID}/options/scope`, (route) =>
    route.fulfill({
      status: 429,
      json: { code: "CONNECTOR_RATE_LIMITED", message: "raw upstream" },
    }),
  );
  await page.goto(`/connections/${DEMO_ID}`);
  await page.getByLabel("토큰", { exact: true }).fill("demo_ok_0123456789");
  await page.getByRole("button", { name: "불러오기" }).click();
  await expect(page.getByRole("main").getByRole("alert")).toHaveText(
    "요청이 많아요. 잠시 뒤 다시 해 주세요.",
  );
  await expect(page.getByText("raw upstream")).toHaveCount(0);
});

test("비밀 칸이 비어 있으면 선택지를 불러오지 못하고 입력 형식 오류를 문구로 보인다", async ({
  page,
}) => {
  await page.route(`**/api/connections/${DEMO_ID}`, async (route) => {
    if (route.request().method() !== "POST")
      return route.fulfill({ json: disconnected });
    return route.fulfill({
      status: 400,
      json: { code: "VALIDATION_FAILED", message: "raw" },
    });
  });
  await page.goto(`/connections/${DEMO_ID}`);
  await expect(page.getByRole("button", { name: "불러오기" })).toBeDisabled();
  await expect(page.getByRole("button", { name: "연결하기" })).toBeDisabled();
  await page.getByLabel("토큰", { exact: true }).fill("not-a-demo-token");
  await page.getByRole("button", { name: "연결하기" }).click();
  await expect(page.getByRole("main").getByRole("alert")).toHaveText(
    "입력 형식을 확인해 주세요.",
  );
});

test("모르는 id 는 찾을 수 없는 화면을 보인다", async ({ page }) => {
  await page.route("**/api/connections/missing-id", (route) =>
    route.fulfill({ status: 404, json: notFound }),
  );
  await page.goto("/connections/missing-id");
  await expect(
    page.getByRole("heading", { level: 1, name: "찾을 수 없는 서비스예요" }),
  ).toBeVisible();
  await expect(page.getByTestId("connector-not-found")).toBeVisible();
  await expect(page.getByText("raw upstream")).toHaveCount(0);
});

test("형식이 틀린 id 는 서버를 부르지 않고 찾을 수 없는 화면을 보인다", async ({
  page,
}) => {
  const called: string[] = [];
  await page.route("**/api/connections/**", (route) => {
    called.push(route.request().url());
    return route.fulfill({ status: 404, json: notFound });
  });
  await page.goto("/connections/Bad_Id");
  await expect(
    page.getByRole("heading", { level: 1, name: "찾을 수 없는 서비스예요" }),
  ).toBeVisible();
  await expect(page.getByTestId("connector-not-found")).toBeVisible();
  await expect(
    page.getByRole("button", { name: "다시 읽기" }),
  ).toHaveCount(0);
  expect(called).toEqual([]);
});

test("카탈로그를 읽지 못하면 쓸 수 없다고 하지 않고 다시 읽게 한다", async ({
  page,
}) => {
  let catalogOk = false;
  await page.route("**/api/connectors", (route) =>
    catalogOk
      ? route.fulfill({ json: [demoConnector] })
      : route.fulfill({
          status: 503,
          json: { code: "CONNECTOR_UNAVAILABLE", message: "raw" },
        }),
  );
  await page.route(`**/api/connections/${DEMO_ID}`, (route) =>
    route.fulfill({ json: disconnected }),
  );
  await page.goto(`/connections/${DEMO_ID}`);
  await expect(page.getByRole("main").getByRole("alert")).toContainText(
    "연결 상태를 읽지 못했어요",
  );
  await expect(page.getByText("지금은 쓸 수 없어요")).toHaveCount(0);
  await expect(page.getByRole("button", { name: "연결 해제" })).toHaveCount(0);
  catalogOk = true;
  await page.getByRole("button", { name: "다시 읽기" }).click();
  await expect(page.getByLabel("토큰", { exact: true })).toBeVisible();
});

test("운영 목록에서 빠진 연결은 쓸 수 없다고 알리고 해제만 한다", async ({
  page,
}) => {
  await page.route("**/api/connectors", (route) =>
    route.fulfill({
      json: [
        {
          ...demoConnector,
          description: "",
          fields: [],
          available: false,
          myStatus: "READY",
        },
      ],
    }),
  );
  await page.route(`**/api/connections/${DEMO_ID}`, async (route) => {
    if (route.request().method() === "DELETE") {
      return route.fulfill({ json: disconnected });
    }
    return route.fulfill({ json: ready });
  });
  await page.goto("/connections");
  await expect(page.getByTestId("connector-card")).toContainText(
    "지금은 쓸 수 없어요",
  );
  await page.getByTestId("connector-card").click();
  await expect(page.getByRole("main").getByRole("status")).toContainText(
    "지금은 쓸 수 없어요",
  );
  await expect(page.getByLabel("토큰", { exact: true })).toHaveCount(0);
  await page.getByRole("button", { name: "연결 해제" }).click();
  await expect(page.getByTestId("connection-status")).toHaveText("연결 안 됨");
});

test("서비스가 없으면 빈 상태를 보인다", async ({ page }) => {
  await page.route("**/api/connectors", (route) => route.fulfill({ json: [] }));
  await page.goto("/connections");
  await expect(page.getByText("연결할 수 있는 서비스가 없어요")).toBeVisible();
});

test("옛 가계부 연결 주소는 새 외부 서비스 연결 화면으로 넘어간다", async ({
  page,
}) => {
  await page.route("**/api/connections/fos-accountbook", (route) =>
    route.fulfill({ status: 404, json: notFound }),
  );
  await page.goto("/connections/accountbook");
  await expect(page).toHaveURL(/\/connections\/fos-accountbook$/);
});

const SHOWN_SINCE = "2026-10-01T00:00:00.123456Z";

function adminBinding(
  agentCode: string,
  overrides: Record<string, unknown> = {},
) {
  return {
    connectorId: DEMO_ID,
    userId: 77,
    displayName: "연결 확인 사용자",
    agentCode,
    status: "PENDING",
    restartRequired: true,
    restartRequiredSince: SHOWN_SINCE,
    undeclaredTools: 0,
    applyFailed: false,
    waitingSince: SHOWN_SINCE,
    // 기본 줄은 대기가 24시간을 넘어 다시 확인할 수 있는 줄이다.
    recheckable: true,
    ...overrides,
  };
}

const boundView = {
  connectorId: DEMO_ID,
  title: "검사용 메모",
  connectionStatus: "READY",
  bound: true,
  status: "READY",
  restartRequired: false,
  applyFailed: false,
  toolCount: 3,
  skills: [],
};

test("관리자는 바인딩마다 한 줄을 보고 다시 확인에 목록에서 받은 대기 시각을 보낸다", async ({
  page,
}) => {
  let confirmed = false;
  let confirmedPath = "";
  let confirmedBody: unknown;
  await page.route("**/api/admin/connections", (route) =>
    route.fulfill({
      json: [
        adminBinding(
          "agent-first",
          confirmed
            ? {
                status: "READY",
                restartRequired: false,
                restartRequiredSince: null,
                recheckable: false,
              }
            : {},
        ),
        adminBinding("agent-second"),
      ],
    }),
  );
  await page.route("**/api/admin/agents/*/connections/*/confirm", (route) => {
    confirmed = true;
    confirmedPath = new URL(route.request().url()).pathname;
    confirmedBody = route.request().postDataJSON();
    return route.fulfill({ json: boundView });
  });
  await page.goto("/admin/connections");
  const panel = page.getByTestId("connector-admin-panel");
  const rows = panel.getByRole("listitem");
  await expect(rows).toHaveCount(2);
  await expect(rows.nth(0)).toContainText("연결 확인 사용자");
  await expect(rows.nth(0)).toContainText("검사용 메모");
  await expect(rows.nth(0)).toContainText("에이전트 agent-first");
  await expect(rows.nth(0)).toContainText("자동 반영 중");
  await expect(rows.nth(1)).toContainText("에이전트 agent-second");
  await expect(panel).toContainText(
    "「다시 확인」 은 자동 반영이 실패했을 때만 누르세요.",
  );
  await expect(rows.nth(0)).toContainText(
    "하루 넘게 자동 반영이 끝나지 않았어요.",
  );
  await expect(panel).not.toContainText("재시작한 뒤 눌러 주세요");

  await rows.nth(0).getByRole("button", { name: "다시 확인" }).click();

  await expect(rows).toHaveCount(1);
  await expect(rows.nth(0)).toContainText("에이전트 agent-second");
  expect(confirmedPath).toBe(
    `/api/admin/agents/agent-first/connections/${DEMO_ID}/confirm`,
  );
  expect(confirmedBody).toEqual({ restartRequiredSince: SHOWN_SINCE });
  expect(
    await page.evaluate(
      () => document.documentElement.scrollWidth <= window.innerWidth,
    ),
  ).toBe(true);
});

test("진행 중인 줄은 자동 반영 중으로 보이고 다시 확인 단추가 없으며, 실패한 줄만 반영 실패와 단추를 보인다", async ({
  page,
}) => {
  await page.route("**/api/admin/connections", (route) =>
    route.fulfill({
      json: [
        adminBinding("agent-live", {
          restartRequired: false,
          restartRequiredSince: null,
          recheckable: false,
        }),
        adminBinding("agent-restart", { recheckable: false }),
        adminBinding("agent-failed", {
          restartRequired: false,
          restartRequiredSince: null,
          applyFailed: true,
        }),
      ],
    }),
  );
  await page.goto("/admin/connections");
  const rows = page.getByTestId("connector-admin-panel").getByRole("listitem");
  await expect(rows).toHaveCount(3);
  const failed = rows.filter({ hasText: "에이전트 agent-failed" });
  for (const code of ["agent-live", "agent-restart"]) {
    const row = rows.filter({ hasText: `에이전트 ${code}` });
    await expect(row).toContainText("자동 반영 중");
    await expect(row.getByRole("button")).toHaveCount(0);
  }
  await expect(failed).toContainText("반영 실패");
  await expect(failed).toContainText("자동 반영이 실패했어요.");
  await expect(failed.getByRole("button", { name: "다시 확인" })).toBeVisible();
});

test("재시작한 뒤 다시 설치된 바인딩의 다시 확인은 한 번 더 재시작하라고 알리고 목록을 다시 읽는다", async ({
  page,
}) => {
  let reads = 0;
  await page.route("**/api/admin/connections", (route) => {
    reads += 1;
    return route.fulfill({ json: [adminBinding("agent-first")] });
  });
  await page.route("**/api/admin/agents/*/connections/*/confirm", (route) =>
    route.fulfill({
      status: 409,
      json: { code: "CONNECTOR_RESTART_AGAIN", message: "raw upstream" },
    }),
  );
  await page.goto("/admin/connections");
  const panel = page.getByTestId("connector-admin-panel");
  await expect(panel.getByRole("listitem")).toHaveCount(1);
  const before = reads;

  await panel.getByRole("button", { name: "다시 확인" }).click();

  await expect(panel.getByRole("alert")).toHaveText(
    "재시작한 뒤에 다시 설치됐어요. 한 번 더 재시작한 뒤 눌러 주세요.",
  );
  await expect(page.getByText("raw upstream")).toHaveCount(0);
  expect(reads).toBeGreaterThan(before);
  await expect(panel.getByRole("button", { name: "다시 확인" })).toBeVisible();
});

test("다시 확인이 설치 상태 어긋남으로 거절되면 그 까닭의 문구를 보인다", async ({
  page,
}) => {
  await page.route("**/api/admin/connections", (route) =>
    route.fulfill({ json: [adminBinding("agent-first")] }),
  );
  await page.route("**/api/admin/agents/*/connections/*/confirm", (route) =>
    route.fulfill({
      status: 409,
      json: { code: "CONNECTOR_INSTALL_MISMATCH", message: "raw upstream" },
    }),
  );
  await page.goto("/admin/connections");
  const panel = page.getByTestId("connector-admin-panel");
  await expect(panel.getByRole("listitem")).toHaveCount(1);

  await panel.getByRole("button", { name: "다시 확인" }).click();

  await expect(panel.getByRole("alert")).toHaveText(
    "설치 상태가 맞지 않아요. 서버 로그에서 까닭을 확인해 주세요.",
  );
  await expect(page.getByText("raw upstream")).toHaveCount(0);
});

test("외부 서비스 연결 화면이 도구마다 사람 말 이름과 요약, 위험도와 실행 방식을 보이고 실제 이름은 숨긴다", async ({
  page,
}) => {
  await page.route(`**/api/connections/${DEMO_ID}`, (route) =>
    route.fulfill({ json: disconnected }),
  );
  await page.goto(`/connections/${DEMO_ID}`);
  await expect(page.getByTestId("connector-tool")).toHaveCount(3);
  const write = page
    .getByTestId("connector-tool")
    .filter({ hasText: "메모 쓰기" });
  await expect(write).toContainText("쓰기");
  await expect(write).toContainText("실행 전에 물어봐요");
  await expect(write).toContainText("메모를 한 건 남겨요.");
  await expect(
    page.getByTestId("connector-tool").filter({ hasText: "범위 목록 보기" }),
  ).toContainText("바로 실행해요");
  await expect(
    page.getByTestId("connector-tool").filter({ hasText: "이름 없는 도구" }),
  ).toContainText("아직 쓸 수 없어요");
  await expect(page.getByTestId("connection-undeclared")).toHaveCount(0);
  // 실제 도구 이름과 모델이 읽는 설명은 화면에 보이지 않는다.
  const text = await page.locator("body").innerText();
  for (const hidden of [
    "list_scopes",
    "write_note",
    "purge_notes",
    "delete_note",
    "note 인자로 메모 한 건을 저장합니다.",
  ])
    expect(text).not.toContain(hidden);
});

test("쓰기 도구라도 늘 승인을 받게 선언했으면 아직 쓸 수 없다고 보인다", async ({
  page,
}) => {
  await page.route("**/api/connectors", (route) =>
    route.fulfill({
      json: [
        {
          ...demoConnector,
          tools: [
            {
              name: "share_note",
              title: "메모 공유",
              risk: "WRITE",
              approval: "ALWAYS",
              grant: false,
            },
          ],
        },
      ],
    }),
  );
  await page.route(`**/api/connections/${DEMO_ID}`, (route) =>
    route.fulfill({ json: disconnected }),
  );
  await page.goto(`/connections/${DEMO_ID}`);
  const tool = page.getByTestId("connector-tool");
  await expect(tool).toContainText("메모 공유");
  await expect(tool).toContainText("아직 쓸 수 없어요");
  await expect(tool).not.toContainText("실행 전에 물어봐요");
});

test("승인한 동작을 실행하는 중이면 해제가 거절되고 정해 둔 문구를 보인다", async ({
  page,
}) => {
  await page.route(`**/api/connections/${DEMO_ID}`, (route) =>
    route.request().method() === "DELETE"
      ? route.fulfill({
          status: 409,
          json: { code: "CONNECTOR_ACTION_EXECUTING", message: "raw upstream" },
        })
      : route.fulfill({ json: ready }),
  );
  await page.goto(`/connections/${DEMO_ID}`);
  await page.getByRole("button", { name: "연결 해제" }).click();
  await expect(page.getByRole("main").getByRole("alert")).toHaveText(
    "승인한 동작을 실행하는 중이에요. 끝난 뒤 다시 시도해 주세요.",
  );
  await expect(page.getByText("raw upstream")).toHaveCount(0);
  await expect(page.getByTestId("connection-status")).toHaveText("연결됨");
});

test("확인할 값이 없어 연결 확인이 거절되면 연결을 다시 읽어 보이고 값을 다시 넣으라고 알린다", async ({
  page,
}) => {
  // 서버는 거절하며 연결을 준비 중으로 커밋한다. 다시 읽은 값이 화면에 보여야 한다.
  let checked = false;
  await page.route(`**/api/connections/${DEMO_ID}`, (route) =>
    route.fulfill({
      json: checked ? { ...pending, values: { scope: "scope-b" } } : pending,
    }),
  );
  await page.route(`**/api/connections/${DEMO_ID}/check`, (route) => {
    checked = true;
    return route.fulfill({
      status: 409,
      json: { code: "CONNECTOR_NOT_CONNECTED", message: "raw upstream" },
    });
  });
  await page.goto(`/connections/${DEMO_ID}`);
  await expect(page.getByText(`범위: ${SCOPE_ID}`)).toBeVisible();
  await page.getByRole("button", { name: "연결 다시 확인" }).click();
  await expect(page.getByRole("main").getByRole("alert")).toHaveText(
    "값을 다시 입력해 연결해 주세요.",
  );
  await expect(page.getByText("범위: scope-b")).toBeVisible();
  await expect(page.getByTestId("connection-status")).toHaveText("준비 중");
  await expect(page.getByText("raw upstream")).toHaveCount(0);
});

test("허락한 동작이 있으면 제목으로 보이고 다시 묻기를 누르면 거두고 줄이 사라진다", async ({
  page,
}) => {
  await page.route(`**/api/connections/${DEMO_ID}`, (route) =>
    route.fulfill({ json: ready }),
  );
  await page.route("**/api/connector-grants", (route) =>
    route.fulfill({
      json: [
        {
          grantId: 31,
          connectorId: DEMO_ID,
          toolName: "write_note",
          title: "메모 쓰기",
          expiresAt: "2026-10-30T12:00:00Z",
        },
        {
          grantId: 32,
          connectorId: "other-connector",
          toolName: "other_tool",
          title: "다른 연결의 동작",
          expiresAt: "2026-10-30T12:00:00Z",
        },
      ],
    }),
  );
  let revokedPath = "";
  await page.route("**/api/connector-grants/*", (route) => {
    revokedPath = `${route.request().method()} ${new URL(route.request().url()).pathname}`;
    return route.fulfill({ status: 204 });
  });
  await page.goto(`/connections/${DEMO_ID}`);

  const grants = page.getByTestId("connector-grants");
  await expect(grants).toContainText("묻지 않고 실행하는 동작");
  const row = grants.getByTestId("connector-grant");
  await expect(row).toHaveCount(1);
  await expect(row).toContainText("메모 쓰기");
  await expect(row).toContainText("까지");
  await expect(row).not.toContainText("write_note");
  await expect(grants).not.toContainText("다른 연결의 동작");

  await row.getByTestId("grant-revoke").click();
  await expect(page.getByTestId("connector-grants")).toHaveCount(0);
  expect(revokedPath).toBe("DELETE /api/connector-grants/31");
});

test("연결을 해제하면 허락 목록을 다시 읽어 거둔 허락이 사라진다", async ({
  page,
}) => {
  let disconnectedNow = false;
  await page.route(`**/api/connections/${DEMO_ID}`, (route) => {
    if (route.request().method() === "DELETE") {
      disconnectedNow = true;
      return route.fulfill({ json: disconnected });
    }
    return route.fulfill({ json: disconnectedNow ? disconnected : ready });
  });
  await page.route("**/api/connector-grants", (route) =>
    route.fulfill({
      json: disconnectedNow
        ? []
        : [
            {
              grantId: 31,
              connectorId: DEMO_ID,
              toolName: "write_note",
              title: "메모 쓰기",
              expiresAt: "2026-10-30T12:00:00Z",
            },
          ],
    }),
  );
  await page.goto(`/connections/${DEMO_ID}`);
  await expect(page.getByTestId("connector-grant")).toHaveCount(1);

  await page.getByRole("button", { name: "연결 해제" }).click();
  await expect(page.getByTestId("connection-status")).toHaveText("연결 안 됨");
  await expect(page.getByTestId("connector-grants")).toHaveCount(0);
});

test("연결 해제 뒤 허락을 다시 읽지 못하면 옛 허락을 지우고 읽지 못했다고 알린다", async ({
  page,
}) => {
  let disconnectedNow = false;
  let grantsReply: "ok" | "fail" | "empty" = "ok";
  const revokeRequests: string[] = [];
  await page.route(`**/api/connections/${DEMO_ID}`, (route) => {
    if (route.request().method() === "DELETE") {
      disconnectedNow = true;
      grantsReply = "fail";
      return route.fulfill({ json: disconnected });
    }
    return route.fulfill({ json: disconnectedNow ? disconnected : ready });
  });
  await page.route("**/api/connector-grants", (route) => {
    if (grantsReply === "fail") {
      return route.fulfill({
        status: 500,
        json: { code: "INTERNAL_ERROR" },
      });
    }
    return route.fulfill({
      json:
        grantsReply === "empty"
          ? []
          : [
              {
                grantId: 31,
                connectorId: DEMO_ID,
                toolName: "write_note",
                title: "메모 쓰기",
                expiresAt: "2026-10-30T12:00:00Z",
              },
            ],
    });
  });
  await page.route("**/api/connector-grants/*", (route) => {
    revokeRequests.push(`${route.request().method()} ${route.request().url()}`);
    return route.fulfill({ status: 204 });
  });
  await page.goto(`/connections/${DEMO_ID}`);
  await expect(page.getByTestId("connector-grant")).toHaveCount(1);

  await page.getByRole("button", { name: "연결 해제" }).click();
  await expect(page.getByTestId("connection-status")).toHaveText("연결 안 됨");
  await expect(page.getByTestId("connector-grant")).toHaveCount(0);
  await expect(page.getByTestId("connector-grants-unavailable")).toHaveText(
    "허락 상태를 확인하지 못했어요.",
  );

  grantsReply = "empty";
  await page.getByTestId("connector-grants-retry").click();
  await expect(page.getByTestId("connector-grants")).toHaveCount(0);
  expect(revokeRequests).toEqual([]);
});

test("허락을 처음 읽지 못해도 읽지 못했다고 알린다", async ({ page }) => {
  await page.route(`**/api/connections/${DEMO_ID}`, (route) =>
    route.fulfill({ json: ready }),
  );
  await page.route("**/api/connector-grants", (route) =>
    route.fulfill({ status: 500, json: { code: "INTERNAL_ERROR" } }),
  );
  await page.goto(`/connections/${DEMO_ID}`);
  await expect(page.getByTestId("connector-grants-unavailable")).toBeVisible();
  await expect(page.getByTestId("connector-grant")).toHaveCount(0);
});

test("허락한 동작이 없으면 그 제목을 보이지 않는다", async ({ page }) => {
  await page.route(`**/api/connections/${DEMO_ID}`, (route) =>
    route.fulfill({ json: ready }),
  );
  let read = false;
  await page.route("**/api/connector-grants", (route) => {
    read = true;
    return route.fulfill({ json: [] });
  });
  await page.goto(`/connections/${DEMO_ID}`);
  await expect(page.getByTestId("connector-tool")).toHaveCount(3);
  await expect.poll(() => read).toBe(true);
  await expect(page.getByText("묻지 않고 실행하는 동작")).toHaveCount(0);
});

test("도구를 선언하지 않은 플러그인은 안내 한 줄을 보인다", async ({ page }) => {
  await page.route("**/api/connectors", (route) =>
    route.fulfill({ json: [{ ...demoConnector, tools: [] }] }),
  );
  await page.route(`**/api/connections/${DEMO_ID}`, (route) =>
    route.fulfill({ json: disconnected }),
  );
  await page.goto(`/connections/${DEMO_ID}`);
  await expect(page.getByTestId("connector-tools-empty")).toHaveText(
    "이 연결은 조회를 뺀 모든 동작을 실행 전에 물어봐요.",
  );
  await expect(page.getByTestId("connector-tool")).toHaveCount(0);
});

test("web API 가 도구를 주지 않는 옛 응답도 안내 한 줄로 보인다", async ({
  page,
}) => {
  const { tools: _omitted, ...legacy } = demoConnector;
  await page.route("**/api/connectors", (route) =>
    route.fulfill({ json: [legacy] }),
  );
  await page.route(`**/api/connections/${DEMO_ID}`, (route) =>
    route.fulfill({ json: disconnected }),
  );
  await page.goto(`/connections/${DEMO_ID}`);
  await expect(page.getByTestId("connector-tools-empty")).toBeVisible();
});

test("선언하지 않은 도구가 있으면 본인에게 개수를 알린다", async ({ page }) => {
  await page.route(`**/api/connections/${DEMO_ID}`, (route) =>
    route.fulfill({ json: { ...ready, undeclaredTools: 2 } }),
  );
  await page.goto(`/connections/${DEMO_ID}`);
  await expect(page.getByTestId("connection-undeclared")).toContainText("2개");
});

test("관리자 목록은 선언하지 않은 도구가 있는 연결을 단추 없이 보인다", async ({
  page,
}) => {
  await page.route("**/api/admin/connections", (route) =>
    route.fulfill({
      json: [
        {
          ...adminBinding("agent-tools"),
          userId: 78,
          displayName: "도구 확인 사용자",
          status: "READY",
          restartRequired: false,
          restartRequiredSince: null,
          undeclaredTools: 1,
          waitingSince: null,
          recheckable: false,
        },
      ],
    }),
  );
  await page.goto("/admin/connections");
  const panel = page.getByTestId("connector-admin-panel");
  await expect(panel).toContainText("도구 확인 사용자");
  await expect(panel).toContainText("붙음");
  await expect(panel.getByTestId("admin-undeclared")).toContainText(
    "선언하지 않은 도구 1개",
  );
  await expect(panel.getByRole("button", { name: "다시 확인" })).toHaveCount(0);
});

test("390px 폭에서도 도구 목록이 가로로 넘치지 않는다", async ({ page }) => {
  await page.setViewportSize({ width: 390, height: 800 });
  await page.route(`**/api/connections/${DEMO_ID}`, (route) =>
    route.fulfill({ json: { ...ready, undeclaredTools: 2 } }),
  );
  await page.goto(`/connections/${DEMO_ID}`);
  await expect(page.getByTestId("connector-tool")).toHaveCount(3);
  expect(
    await page.evaluate(
      () => document.documentElement.scrollWidth <= window.innerWidth,
    ),
  ).toBe(true);
});

test("붙인 에이전트는 이름과 붙이는 중으로 보이고 상세로 이어지며 카드에 수가 보인다", async ({
  page,
}) => {
  const bindings = [
    {
      agentCode: "agent-first",
      agentName: "숙제 도우미",
      status: "PENDING",
      restartRequired: true,
    },
    {
      agentCode: "agent-second",
      agentName: "가계 비서",
      status: "READY",
      restartRequired: false,
    },
  ];
  await page.route("**/api/connectors", (route) =>
    route.fulfill({
      json: [{ ...demoConnector, myStatus: "READY", bindings }],
    }),
  );
  await page.route(`**/api/connections/${DEMO_ID}`, (route) =>
    route.fulfill({ json: { ...ready, bindings } }),
  );
  await page.goto("/connections");
  await expect(
    page.getByText(
      "쓰는 서비스의 계정을 연결하면 에이전트가 그 서비스로 일을 도와요.",
    ),
  ).toBeVisible();
  await expect(page.getByTestId("connector-binding-count")).toHaveText(
    "붙인 에이전트 2개",
  );

  await page.goto(`/connections/${DEMO_ID}`);
  const rows = page.getByTestId("connection-binding");
  await expect(rows).toHaveCount(2);
  await expect(rows.nth(0)).toContainText("붙이는 중");
  await expect(rows.nth(1)).not.toContainText("붙이는 중");
  await expect(
    rows.nth(0).getByRole("link", { name: "숙제 도우미" }),
  ).toHaveAttribute("href", "/agents/agent-first");
  await expect(page.getByText("agent-first")).toHaveCount(0);
});

test("해제가 중간에 멈춰 연결이 준비 중이면 다시 해제하라고 알린다", async ({
  page,
}) => {
  let failed = false;
  await page.route(`**/api/connections/${DEMO_ID}`, (route) => {
    if (route.request().method() === "DELETE") {
      failed = true;
      return route.fulfill({
        status: 502,
        json: { code: "CONNECTOR_OPERATION_FAILED", message: "raw upstream" },
      });
    }
    return route.fulfill({
      json: failed ? { ...ready, status: "PENDING" } : ready,
    });
  });
  await page.goto(`/connections/${DEMO_ID}`);
  await page.getByRole("button", { name: "연결 해제" }).click();
  await expect(page.getByRole("main").getByRole("alert")).toHaveText(
    "해제가 끝나지 않았어요. 다시 해제를 눌러 주세요.",
  );
  await expect(page.getByTestId("connection-status")).toHaveText("준비 중");
  await expect(page.getByRole("button", { name: "연결 해제" })).toBeVisible();
});

test("입력 칸이 없는 플러그인은 입력 없이 연결하기 단추만 보인다", async ({
  page,
}) => {
  let submitted: unknown;
  await page.route("**/api/connectors", (route) =>
    route.fulfill({ json: [{ ...demoConnector, fields: [] }] }),
  );
  await page.route(`**/api/connections/${DEMO_ID}`, (route) => {
    if (route.request().method() === "POST") {
      submitted = route.request().postDataJSON();
      return route.fulfill({
        json: { ...ready, secretPrefixes: {}, values: {} },
      });
    }
    return route.fulfill({ json: disconnected });
  });
  await page.goto(`/connections/${DEMO_ID}`);
  await expect(page.getByRole("main").getByRole("textbox")).toHaveCount(0);
  await page.getByRole("button", { name: "연결하기" }).click();
  await expect(page.getByTestId("connection-status")).toHaveText("연결됨");
  expect(submitted).toEqual({ values: {} });
});

const LOGIN_URL = "https://login.example.test/sign-in?from=connector";
const LOGIN_HREF = `/browser?url=${encodeURIComponent(LOGIN_URL)}`;
const browserConnector = {
  ...demoConnector,
  fields: [],
  ownerBrowserLoginUrl: LOGIN_URL,
};

test("내 브라우저 로그인을 쓰는 플러그인은 칸 위에 안내와 로그인 링크를 보인다", async ({
  page,
}) => {
  await page.route("**/api/connectors", (route) =>
    route.fulfill({ json: [browserConnector] }),
  );
  await page.route(`**/api/connections/${DEMO_ID}`, (route) =>
    route.fulfill({ json: disconnected }),
  );
  await page.goto(`/connections/${DEMO_ID}`);
  const notice = page.getByTestId("browser-login-notice");
  await expect(notice).toContainText(
    "이 플러그인은 「내 브라우저」에 로그인한 계정을 써요.",
  );
  await expect(
    notice.getByRole("link", { name: "내 브라우저에서 로그인" }),
  ).toHaveAttribute("href", LOGIN_HREF);
  expect(LOGIN_HREF).toBe(
    "/browser?url=https%3A%2F%2Flogin.example.test%2Fsign-in%3Ffrom%3Dconnector",
  );
});

test("로그인할 곳이 없거나 https 주소가 아니면 안내와 링크를 보이지 않는다", async ({
  page,
}) => {
  for (const ownerBrowserLoginUrl of [null, "http://login.example.test/"]) {
    await page.route("**/api/connectors", (route) =>
      route.fulfill({ json: [{ ...browserConnector, ownerBrowserLoginUrl }] }),
    );
    await page.route(`**/api/connections/${DEMO_ID}`, (route) => {
      if (route.request().method() !== "POST")
        return route.fulfill({ json: disconnected });
      return route.fulfill({
        status: 400,
        json: { code: "CONNECTOR_CREDENTIAL_REJECTED", message: "raw" },
      });
    });
    await page.goto(`/connections/${DEMO_ID}`);
    await page.getByRole("button", { name: "연결하기" }).click();
    await expect(page.getByRole("main").getByRole("alert")).toHaveText(
      "입력한 값을 확인하지 못했어요.",
    );
    await expect(page.getByTestId("browser-login-notice")).toHaveCount(0);
    await expect(page.getByTestId("browser-login-link")).toHaveCount(0);
    await page.unrouteAll();
  }
});

test("등록이 값을 확인하지 못해 거절되면 오류 문구 옆에 로그인 링크를 보인다", async ({
  page,
}) => {
  await page.route("**/api/connectors", (route) =>
    route.fulfill({ json: [browserConnector] }),
  );
  await page.route(`**/api/connections/${DEMO_ID}`, (route) => {
    if (route.request().method() !== "POST")
      return route.fulfill({ json: disconnected });
    return route.fulfill({
      status: 400,
      json: { code: "CONNECTOR_CREDENTIAL_REJECTED", message: "raw" },
    });
  });
  await page.goto(`/connections/${DEMO_ID}`);
  await page.getByRole("button", { name: "연결하기" }).click();
  const alert = page.getByRole("main").getByRole("alert");
  await expect(alert).toContainText("입력한 값을 확인하지 못했어요.");
  await expect(
    alert.getByRole("link", { name: "내 브라우저에서 로그인" }),
  ).toHaveAttribute("href", LOGIN_HREF);
});

test("연결 확인이 값을 확인하지 못해 거절되면 로그인 링크를 보이고 다른 실패에는 보이지 않는다", async ({
  page,
}) => {
  let code = "CONNECTOR_CREDENTIAL_REJECTED";
  await page.route("**/api/connectors", (route) =>
    route.fulfill({ json: [browserConnector] }),
  );
  await page.route(`**/api/connections/${DEMO_ID}`, (route) =>
    route.fulfill({ json: pending }),
  );
  await page.route(`**/api/connections/${DEMO_ID}/check`, (route) =>
    route.fulfill({ status: 400, json: { code, message: "raw" } }),
  );
  await page.goto(`/connections/${DEMO_ID}`);
  const alert = page.getByRole("main").getByRole("alert");
  await page.getByRole("button", { name: "연결 다시 확인" }).click();
  await expect(
    alert.getByRole("link", { name: "내 브라우저에서 로그인" }),
  ).toHaveAttribute("href", LOGIN_HREF);

  code = "CONNECTOR_UNAVAILABLE";
  await page.getByRole("button", { name: "연결 다시 확인" }).click();
  await expect(alert).toHaveText(
    "서비스에 닿지 못했어요. 잠시 뒤 다시 해 주세요.",
  );
  await expect(alert.getByRole("link")).toHaveCount(0);
});

const financialConnector = {
  ...demoConnector,
  tools: [
    ...demoConnector.tools,
    {
      name: "create_order",
      title: "주문 넣기",
      risk: "FINANCIAL",
      approval: "ALWAYS",
      grant: false,
    },
  ],
};

const limits = {
  available: true,
  limits: [
    {
      name: "order_amount_usd",
      currency: "USD",
      label: "한 건 달러 금액",
      value: "300",
      maximum: "1000",
      custom: true,
    },
    {
      name: "daily_amount_usd",
      currency: "USD",
      label: "하루 달러 합계",
      value: "1000",
      maximum: "1000",
      custom: false,
    },
  ],
  spentToday: { KRW: "0", USD: "250" },
  remainingToday: { KRW: "300000", USD: "750" },
};

test("금융 연결 화면은 주문 상한을 보이고, 바꾸면 확인 창에서 확인해야 저장한다", async ({
  page,
}) => {
  await page.route("**/api/connectors", (route) =>
    route.fulfill({ json: [financialConnector] }),
  );
  await page.route(`**/api/connections/${DEMO_ID}`, (route) =>
    route.fulfill({ json: ready }),
  );
  await page.route("**/api/connector-grants", (route) =>
    route.fulfill({ json: [] }),
  );
  await page.route("**/api/financial-limits", (route) =>
    route.fulfill({ json: limits }),
  );
  const saved: unknown[] = [];
  await page.route("**/api/financial-limits/*", (route) => {
    saved.push({
      path: new URL(route.request().url()).pathname,
      body: route.request().postDataJSON(),
    });
    return route.fulfill({
      json: {
        ...limits,
        limits: [{ ...limits.limits[0], value: "500" }, limits.limits[1]],
      },
    });
  });
  await page.goto(`/connections/${DEMO_ID}`);

  const section = page.getByTestId("financial-limits");
  await expect(section).toContainText("주문 상한");
  await expect(section).toContainText("오늘 남은 한도 300000 KRW · 750 USD");
  const row = section.getByTestId("financial-limit-order_amount_usd");
  await row.getByRole("textbox").fill("1200");
  await expect(row).toContainText("최대치 1000 USD 보다 크게 정할 수 없어요.");
  await expect(row.getByRole("button", { name: "저장" })).toBeDisabled();

  await row.getByRole("textbox").fill("500");
  await row.getByRole("button", { name: "저장" }).click();
  await expect(page.getByText("주문 상한을 바꿀까요?")).toBeVisible();
  expect(saved).toEqual([]);
  await page.getByRole("button", { name: "바꾸기" }).click();
  await expect(page.getByText("주문 상한을 바꿀까요?")).toHaveCount(0);
  expect(saved).toEqual([
    { path: "/api/financial-limits/order_amount_usd", body: { value: "500" } },
  ]);
});

test("금융 도구가 없는 연결 화면은 주문 상한을 읽지 않는다", async ({
  page,
}) => {
  await page.route(`**/api/connections/${DEMO_ID}`, (route) =>
    route.fulfill({ json: ready }),
  );
  await page.route("**/api/connector-grants", (route) =>
    route.fulfill({ json: [] }),
  );
  let read = false;
  await page.route("**/api/financial-limits", (route) => {
    read = true;
    return route.fulfill({ json: limits });
  });
  await page.goto(`/connections/${DEMO_ID}`);
  await expect(page.getByText("할 수 있는 일")).toBeVisible();
  await expect(page.getByTestId("financial-limits")).toHaveCount(0);
  expect(read).toBe(false);
});
