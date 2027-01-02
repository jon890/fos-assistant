import {
  CONNECTION_DEFAULTS,
  CONNECTOR_DEFAULTS,
} from "./connector-fixture.ts";
import { expect, test } from "./fixtures.ts";
import { clickAndWaitForResponse } from "./helpers.ts";

const DEMO_ID = "demo-notes";
const SCOPE_ID = "scope-a";

const demoConnector = {
  ...CONNECTOR_DEFAULTS,
  id: DEMO_ID,
  title: "검사용 메모",
  description: "검사에서만 쓰는 플러그인입니다.",
  companions: [],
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
      // 계약에 없는 모델용 설명이다. 화면은 그리지 않는다.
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
  ...CONNECTION_DEFAULTS,
  connectorId: DEMO_ID,
  status: "DISCONNECTED",
  secretPrefixes: {},
  values: {},
  checkedAt: null,
  lastUsedAt: null,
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

test("플러그인 연결 전후에 미연결 플러그인만 권하고, 단추로 그 연결 화면을 연다 @both", async ({
  page,
}) => {
  const heading = page.getByRole("heading", {
    name: "함께 연결하면 좋은 플러그인",
  });
  const reason = "연결하면 저장소의 메모를 함께 정리할 수 있어요.";
  const suggested = { id: "demo-repo", title: "검사용 저장소" };
  const link = page.getByRole("link", {
    name: "연결 화면 열기 (검사용 저장소)",
  });
  let source = disconnected;
  let companionConnected = false;
  await page.route("**/api/connectors", (route) =>
    route.fulfill({
      json: [
        {
          ...demoConnector,
          myStatus: source.status,
          companions: [
            { ...suggested, reason, connected: companionConnected },
            {
              id: "demo-archive",
              title: "검사용 보관함",
              reason: "보관한 메모도 정리할 수 있어요.",
              connected: true,
            },
          ],
        },
        { ...demoConnector, ...suggested, fields: [] },
      ],
    }),
  );
  await page.route(`**/api/connections/${DEMO_ID}`, (route) =>
    route.fulfill({ json: source }),
  );
  await page.route(`**/api/connections/${suggested.id}`, (route) =>
    route.fulfill({ json: { ...disconnected, connectorId: suggested.id } }),
  );
  const badge = page.getByTestId("connection-status");

  await test.step("연결하기 전에도 미연결 플러그인의 이름과 권유 이유가 보인다", async () => {
    await page.goto(`/connections/${DEMO_ID}`);
    await expect(badge).toHaveText("연결 안 됨");
    await expect(heading).toBeVisible();
    await expect(
      page.getByText(suggested.title, { exact: true }),
    ).toBeVisible();
    await expect(page.getByText(reason)).toBeVisible();
    await expect(page.getByText("검사용 보관함", { exact: true })).toHaveCount(
      0,
    );
    expect(
      await page.evaluate(
        () => document.documentElement.scrollWidth <= window.innerWidth,
      ),
    ).toBe(true);
  });

  await test.step("연결한 뒤에도 권유가 보이고 단추를 누르면 추천한 플러그인의 연결 화면이 열린다", async () => {
    source = ready;
    await page.reload();
    await expect(badge).toHaveText("연결됨");
    await expect(link).toBeVisible();
    await link.click();
    await expect(page).toHaveURL(`/connections/${suggested.id}`);
    await expect(page.getByTestId("connection-status")).toHaveText(
      "연결 안 됨",
    );
    await expect(heading).toHaveCount(0);
  });

  await test.step("권할 플러그인을 모두 연결했으면 권유 영역 전체가 사라진다", async () => {
    companionConnected = true;
    await page.goto(`/connections/${DEMO_ID}`);
    await expect(badge).toHaveText("연결됨");
    await expect(heading).toHaveCount(0);
    await expect(link).toHaveCount(0);
  });
});

test("목록에 연결 안 됨으로 보인 서비스를 연결 하나의 화면에서 값을 등록하고 확인한 뒤 연결됨을 본다 @both", async ({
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
  // 목록의 「연결하기」 는 대화로 간다(connections-list.spec.ts). 연결 하나의 화면은 주소로 연다
  await page.goto(`/connections/${DEMO_ID}`);
  await page.getByLabel("토큰", { exact: true }).fill("demo_ok_0123456789");
  await page.getByRole("button", { name: "불러오기" }).click();
  await expect(page.getByLabel("범위", { exact: true })).toHaveValue(SCOPE_ID);
  await expect(page.getByText("하나뿐이라 자동으로 골랐어요.")).toBeVisible();
  await page.getByRole("button", { name: "연결하기" }).click();

  await expect(page.getByTestId("connection-status")).toHaveText("준비 중");
  await expect(page.getByText(/토큰:/)).toHaveCount(0);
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

test("연결 다시 확인은 확인 시각을 갱신하고, 실패하면 준비 중으로 바꾸며 까닭마다 정해 둔 문구를 보인다", async ({
  page,
}) => {
  let current: unknown = ready;
  let reply: { status?: number; json: unknown; after?: unknown };
  let checks = 0;
  await page.route(`**/api/connections/${DEMO_ID}`, (route) =>
    route.fulfill({ json: current }),
  );
  await page.route(`**/api/connections/${DEMO_ID}/check`, (route) => {
    checks += 1;
    current = reply.after ?? current;
    return route.fulfill({ status: reply.status ?? 200, json: reply.json });
  });
  const badge = page.getByTestId("connection-status");
  // 붙은 곳이 없는 준비된 연결이라 곧 붙는다고 알린다.
  const waiting = page.getByTestId("connector-connected-notice");
  const check = page.getByRole("button", { name: "연결 다시 확인" });
  const press = () =>
    clickAndWaitForResponse(
      page,
      check,
      "POST",
      /\/connections\/demo-notes\/check$/,
    );

  const lastUsed = page.getByTestId("connection-last-used");

  await test.step("성공하면 확인 시각이 바뀌고, 비서가 쓴 연결에만 마지막 사용 시각이 보인다", async () => {
    reply = {
      json: {
        ...ready,
        checkedAt: "2026-10-01T12:00:00Z",
        lastUsedAt: "2026-10-01T03:05:00Z",
      },
    };
    await page.goto(`/connections/${DEMO_ID}`);
    await expect(badge).toHaveText("연결됨");
    await expect(check).toHaveAttribute("data-variant", "outline");
    await expect(lastUsed).toHaveCount(0);
    const before = await page.getByText(/마지막 확인:/).textContent();
    await press();
    expect(checks).toBe(1);
    await expect(page.getByText(/마지막 확인:/)).not.toHaveText(before!);
    await expect(lastUsed).toHaveText(/^마지막 사용: .*12:05$/);
    await expect(badge).toHaveText("연결됨");
    await expect(check).toBeEnabled();
  });

  for (const [status, code, message] of [
    [502, "CONNECTOR_CREDENTIAL_REJECTED", "입력한 값을 확인하지 못했어요."],
    [502, "CONNECTOR_OPERATION_FAILED", "연결을 마치지 못했어요."],
    [
      502,
      "CONNECTOR_UNAVAILABLE",
      "서비스에 닿지 못했어요. 잠시 뒤 다시 해 주세요.",
    ],
    // 서버는 거절하며 연결을 준비 중으로 커밋한다. 다시 읽은 상태가 화면에 보여야 한다.
    [409, "CONNECTOR_NOT_CONNECTED", "값을 다시 입력해 연결해 주세요."],
  ] as const)
    await test.step(code, async () => {
      if ((await badge.textContent()) !== "연결됨") {
        reply = { json: ready, after: ready };
        await press();
      }
      reply = {
        status,
        json: { code, message: "raw upstream" },
        after: pending,
      };
      await expect(badge).toHaveText("연결됨");
      await expect(waiting).toBeVisible();
      await expect(page.getByLabel("토큰", { exact: true })).toBeHidden();
      await check.click();
      await expect(badge).toHaveText("준비 중");
      await expect(badge).toHaveAttribute("data-variant", "warning");
      await expect(waiting).toHaveCount(0);
      await expect(page.getByRole("main").getByRole("alert")).toHaveText(
        message,
      );
      await expect(page.getByText("raw upstream")).toHaveCount(0);
      await expect(check).toBeEnabled();
      // 다시 넣어야 하므로 접어 둔 입력 칸을 펼친다.
      await expect(page.getByLabel("토큰", { exact: true })).toBeVisible();
    });
});

test("값을 넣지 않으면 연결할 수 없고, 거절되면 비밀 칸을 비우고 까닭마다 정해 둔 문구만 보인다 @both", async ({
  page,
}) => {
  let options: { status?: number; json: unknown };
  let register: unknown;
  await page.route(`**/api/connections/${DEMO_ID}`, (route) =>
    route.request().method() === "POST"
      ? route.fulfill({ status: 400, json: register })
      : route.fulfill({ json: disconnected }),
  );
  await page.route(`**/api/connections/${DEMO_ID}/options/scope`, (route) =>
    route.fulfill(options),
  );
  const token = page.getByLabel("토큰", { exact: true });
  const load = page.getByRole("button", { name: "불러오기" });
  const connect = page.getByRole("button", { name: "연결하기" });
  const alert = page.getByRole("main").getByRole("alert");
  const raw = "raw upstream secret";

  await test.step("빈 칸과 틀린 형식", async () => {
    register = { code: "VALIDATION_FAILED", message: raw };
    await page.goto(`/connections/${DEMO_ID}`);
    await expect(load).toBeDisabled();
    await expect(connect).toBeDisabled();
    await token.fill("not-a-demo-token");
    await connect.click();
    await expect(alert).toHaveText("입력 형식을 확인해 주세요.");
    await expect(page.getByText(raw)).toHaveCount(0);
  });
  await test.step("등록 거절", async () => {
    options = { json: [{ value: SCOPE_ID, label: "범위 A" }] };
    register = { code: "CONNECTOR_CREDENTIAL_REJECTED", message: raw };
    await page.reload();
    await token.fill("demo_ok_0123456789");
    await load.click();
    await expect(page.getByLabel("범위", { exact: true })).toHaveValue(
      SCOPE_ID,
    );
    await connect.click();
    await expect(alert).toHaveText("입력한 값을 확인하지 못했어요.");
    await expect(page.getByText(raw)).toHaveCount(0);
    await expect(token).toHaveValue("");
  });
  for (const [status, code, message] of [
    [403, "CONNECTOR_FORBIDDEN", "이 값으로는 쓸 수 없어요."],
    [429, "CONNECTOR_RATE_LIMITED", "요청이 많아요. 잠시 뒤 다시 해 주세요."],
  ] as const)
    await test.step(`선택지 조회 ${status}`, async () => {
      options = { status, json: { code, message: raw } };
      await token.fill("demo_ok_0123456789");
      await load.click();
      await expect(alert).toHaveText(message);
      await expect(page.getByText(raw)).toHaveCount(0);
      if (status === 403) await expect(token).toHaveValue("");
    });
});

test("상태마다 글자와 색, 입력 칸이 다르고, 연결된 뒤에는 값 바꾸기로 접었다가 저장하면 다시 접는다", async ({
  page,
}) => {
  let current: unknown = ready;
  await page.route(`**/api/connections/${DEMO_ID}`, (route) =>
    route.fulfill({ json: current }),
  );
  const badge = page.getByTestId("connection-status");
  const edit = page.getByTestId("connection-edit");
  const token = page.getByLabel("토큰", { exact: true });
  const check = page.getByRole("button", { name: "연결 다시 확인" });

  // 확인에 실패해 쓸 수 없는 연결은 다시 넣도록 펼친다.
  for (const [view, label, variant, checks] of [
    [disconnected, "연결 안 됨", "outline", 0],
    [{ ...ready, status: "PENDING" }, "준비 중", "warning", 1],
    [ready, "연결됨", "success", 1],
  ] as const)
    await test.step(label, async () => {
      current = view;
      await page.goto(`/connections/${DEMO_ID}`);
      await expect(badge).toHaveText(label);
      await expect(badge).toHaveAttribute("data-variant", variant);
      await expect(check).toHaveCount(checks);
      if (view === ready) await expect(token).toBeHidden();
      else await expect(token).toBeVisible();
      if (view === disconnected)
        await expect(edit.locator("summary")).toBeHidden();
    });

  await expect(page.getByText(/토큰:/)).toHaveCount(0);
  await expect(page.getByText(/범위:/)).toHaveCount(0);
  await expect(edit).not.toHaveAttribute("open");

  await edit.locator("summary").click();
  await expect(token).toBeVisible();
  await token.fill("demo_ok_0123456789");
  await page.getByRole("button", { name: "불러오기" }).click();
  await expect(page.getByLabel("범위", { exact: true })).toHaveValue(SCOPE_ID);
  await clickAndWaitForResponse(
    page,
    edit.getByRole("button", { name: "값 바꾸기" }),
    "POST",
    /\/connections\/demo-notes$/,
  );
  await expect(badge).toHaveText("연결됨");
  await expect(edit).not.toHaveAttribute("open");
  await expect(token).toBeHidden();
});

test("모르는 id 와 형식이 틀린 id 는 찾을 수 없는 화면을 보이고, 형식이 틀리면 서버를 부르지 않는다", async ({
  page,
}) => {
  const called: string[] = [];
  await page.route("**/api/connections/**", (route) => {
    called.push(route.request().url());
    return route.fulfill({ status: 404, json: notFound });
  });
  for (const [id, asked] of [
    ["Bad_Id", false],
    ["missing-id", true],
  ] as const)
    await test.step(id, async () => {
      await page.goto(`/connections/${id}`);
      await expect(
        page.getByRole("heading", {
          level: 1,
          name: "찾을 수 없는 서비스예요",
        }),
      ).toBeVisible();
      await expect(page.getByTestId("connector-not-found")).toBeVisible();
      await expect(page.getByRole("button", { name: "다시 읽기" })).toHaveCount(
        0,
      );
      await expect(page.getByText("raw upstream")).toHaveCount(0);
      expect(called.length > 0).toBe(asked);
    });
});

test("카탈로그를 읽지 못하면 쓸 수 없다고 하지 않고 다시 읽게 하고, 서비스가 없으면 빈 상태를 보인다", async ({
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

  await page.route("**/api/connectors", (route) => route.fulfill({ json: [] }));
  await page.goto("/connections");
  await expect(page.getByText("연결할 수 있는 서비스가 없어요")).toBeVisible();
});

test("운영 목록에서 빠진 연결은 붙인 에이전트까지 쓸 수 없음으로 보이고 해제만 한다", async ({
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
    return route.fulfill({
      json: {
        ...ready,
        bindings: [
          {
            agentCode: "agent-old",
            agentName: "예전 담당",
            status: "PENDING",
            restartRequired: false,
            applyFailed: true,
            skippedSkills: [],
            removed: true,
          },
        ],
      },
    });
  });
  await page.goto("/connections");
  await expect(page.getByTestId("connector-card")).toContainText(
    "지금은 쓸 수 없어요",
  );
  await page.getByTestId("connector-card").click();
  const main = page.getByRole("main");
  await expect(main.getByRole("status")).toContainText(
    "지금은 쓸 수 없어요. 연결을 해제할 수만 있어요.",
  );
  await expect(main.getByTestId("connection-binding")).toContainText(
    "쓸 수 없음",
  );
  await expect(main.getByText("반영 실패")).toHaveCount(0);
  await expect(
    main.getByRole("button", { name: "연결 다시 확인" }),
  ).toHaveCount(0);
  await expect(page.getByLabel("토큰", { exact: true })).toHaveCount(0);
  await page.getByRole("button", { name: "연결 해제" }).click();
  await expect(page.getByTestId("connection-status")).toHaveText("연결 안 됨");
  const heading = main.getByRole("heading", {
    name: "함께 연결하면 좋은 플러그인",
  });
  await expect(heading).toHaveCount(0);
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
    installStalled: false,
    preparing: true,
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
  removed: false,
  skippedSkills: [],
};

test("관리자는 바인딩마다 한 줄을 보고 다시 확인에 목록에서 받은 대기 시각을 보낸다 @both", async ({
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
                preparing: false,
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
    "「다시 확인」 은 자동 반영이 실패했거나 멈췄을 때만 누르세요.",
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

test("관리자 목록은 서버가 이어 가는 줄만 자동 반영 중으로 보이고, 실패하거나 멈춘 줄에는 까닭과 다시 확인을 보인다 @both", async ({
  page,
}) => {
  const settled = { restartRequired: false, restartRequiredSince: null };
  await page.route("**/api/admin/connections", (route) =>
    route.fulfill({
      json: [
        adminBinding("agent-live", { ...settled, recheckable: false }),
        adminBinding("agent-restart", { recheckable: false }),
        adminBinding("agent-failed", {
          ...settled,
          applyFailed: true,
          preparing: false,
        }),
        adminBinding("agent-stopped", {
          ...settled,
          waitingSince: null,
          preparing: false,
        }),
        adminBinding("agent-stalled", {
          ...settled,
          waitingSince: null,
          installStalled: true,
          preparing: false,
        }),
        adminBinding("agent-tools", {
          ...settled,
          userId: 78,
          displayName: "도구 확인 사용자",
          status: "READY",
          undeclaredTools: 1,
          waitingSince: null,
          recheckable: false,
          preparing: false,
        }),
      ],
    }),
  );
  await page.goto("/admin/connections");
  const rows = page.getByTestId("connector-admin-panel").getByRole("listitem");
  await expect(rows).toHaveCount(6);
  for (const code of ["agent-live", "agent-restart"]) {
    const row = rows.filter({ hasText: `에이전트 ${code}` });
    await expect(row).toContainText("자동 반영 중");
    await expect(row.getByRole("button")).toHaveCount(0);
  }
  const failed = rows.filter({ hasText: "에이전트 agent-failed" });
  await expect(failed).toContainText("반영 실패");
  await expect(failed).toContainText("자동 반영이 실패했어요.");
  await expect(failed.getByRole("button", { name: "다시 확인" })).toBeVisible();
  for (const [code, label] of [
    ["agent-stopped", "확인하지 못함"],
    ["agent-stalled", "붙이지 못함"],
  ] as const) {
    const row = rows.filter({ hasText: `에이전트 ${code}` });
    await expect(row).toContainText(label);
    await expect(row).toContainText(
      "자동 반영이 멈췄어요. 「다시 확인」 을 눌러 주세요.",
    );
    await expect(row).not.toContainText("자동 반영 중");
    await expect(row).not.toContainText("하루 넘게");
    await expect(row.getByRole("button", { name: "다시 확인" })).toBeVisible();
  }
  const tools = rows.filter({ hasText: "도구 확인 사용자" });
  await expect(tools).toContainText("붙음");
  await expect(tools.getByTestId("admin-undeclared")).toContainText(
    "선언하지 않은 도구 1개",
  );
  await expect(tools.getByRole("button", { name: "다시 확인" })).toHaveCount(0);
  expect(
    await page.evaluate(
      () => document.documentElement.scrollWidth <= window.innerWidth,
    ),
  ).toBe(true);
});

test("관리자의 다시 확인이 거절되면 까닭마다 정해 둔 문구를 보이고 목록을 다시 읽는다", async ({
  page,
}) => {
  let reads = 0;
  let code = "";
  await page.route("**/api/admin/connections", (route) => {
    reads += 1;
    return route.fulfill({ json: [adminBinding("agent-first")] });
  });
  await page.route("**/api/admin/agents/*/connections/*/confirm", (route) =>
    route.fulfill({ status: 409, json: { code, message: "raw upstream" } }),
  );
  const panel = page.getByTestId("connector-admin-panel");
  const again = panel.getByRole("button", { name: "다시 확인" });
  for (const [reason, message] of [
    [
      "CONNECTOR_RESTART_AGAIN",
      "재시작한 뒤에 다시 설치됐어요. 한 번 더 재시작한 뒤 눌러 주세요.",
    ],
    [
      "CONNECTOR_INSTALL_MISMATCH",
      "설치 상태가 맞지 않아요. 서버 로그에서 까닭을 확인해 주세요.",
    ],
  ] as const)
    await test.step(reason, async () => {
      code = reason;
      await page.goto("/admin/connections");
      await expect(panel.getByRole("listitem")).toHaveCount(1);
      const before = reads;
      await again.click();
      await expect(panel.getByRole("alert")).toHaveText(message);
      await expect(page.getByText("raw upstream")).toHaveCount(0);
      expect(reads).toBeGreaterThan(before);
      await expect(again).toBeVisible();
    });
});

test("도구를 하는 방식으로 묶어 사람 말 이름과 요약을 보이고 실제 이름은 숨기며, 도구가 없거나 선언하지 않았으면 알린다", async ({
  page,
}) => {
  let view: unknown = disconnected;
  let connector: unknown = demoConnector;
  let grantsRead = false;
  await page.route("**/api/connectors", (route) =>
    route.fulfill({ json: [connector] }),
  );
  await page.route(`**/api/connections/${DEMO_ID}`, (route) =>
    route.fulfill({ json: view }),
  );
  await page.route("**/api/connector-grants", (route) => {
    grantsRead = true;
    return route.fulfill({ json: [] });
  });
  await page.goto(`/connections/${DEMO_ID}`);
  await expect(page.getByTestId("connector-tool")).toHaveCount(3);
  const group = (title: string) =>
    page.getByTestId("connector-tool-group").filter({ hasText: title });
  await expect(
    group("볼 수 있는 것").getByTestId("connector-tool"),
  ).toContainText(["범위 목록 보기"]);
  const direct = group("부탁하면 바로 하는 일").getByTestId("connector-tool");
  await expect(direct).toHaveCount(2);
  await expect(direct.nth(1)).toHaveText("이름 없는 도구");
  await expect(group("승인한 뒤에만 하는 일")).toHaveCount(0);
  await direct.nth(0).getByText("메모 쓰기", { exact: true }).click();
  await expect(direct.nth(0).getByText("메모를 한 건 남겨요.")).toBeVisible();
  // 도구마다 붙던 실행 배지는 없다
  await expect(page.getByText("바로 실행해요", { exact: true })).toHaveCount(0);
  await expect(page.getByTestId("connection-undeclared")).toHaveCount(0);
  // 저장한 로그인 펼침의 절은 플러그인 연결 상세에 그리지 않는다. 상세의 설명은 connection-explain 스펙이 갖는다
  await expect(page.getByText("안전하게 지키는 방법")).toHaveCount(0);
  await expect(page.getByText("알아 둘 점")).toHaveCount(0);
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

  await test.step("선언하지 않은 도구는 개수로 알리고, 예전 승인 선언과 금융 도구가 있어도 허락 목록과 주문 상한은 없다", async () => {
    view = { ...ready, undeclaredTools: 2 };
    connector = {
      ...demoConnector,
      tools: [
        ...demoConnector.tools,
        {
          name: "share_note",
          title: "메모 공유",
          risk: "WRITE",
          approval: "ALWAYS",
          grant: false,
        },
        {
          name: "create_order",
          title: "주문 넣기",
          risk: "FINANCIAL",
          approval: "ALWAYS",
          grant: false,
        },
      ],
    };
    await page.setViewportSize({ width: 390, height: 800 });
    await page.reload();
    await expect(page.getByTestId("connection-undeclared")).toContainText(
      "2개",
    );
    await expect(direct).toHaveCount(3);
    await expect(direct.nth(2)).toHaveText("메모 공유");
    // 보호 선언이 열지 않은 주문은 승인하면 한다고 하지 않고 수만 알린다
    await expect(page.getByText("주문 넣기")).toHaveCount(0);
    await expect(page.getByTestId("connector-tools-blocked")).toHaveText(
      "돈이 나가는 도구 1개는 아직 쓸 수 없어요.",
    );
    await expect(page.getByText("주문 상한")).toHaveCount(0);
    await expect(page.getByText("묻지 않고 실행하는 동작")).toHaveCount(0);
    expect(grantsRead).toBe(false);
    // 390px 폭에서도 옆으로 넘치지 않는다.
    expect(
      await page.evaluate(
        () => document.documentElement.scrollWidth <= window.innerWidth,
      ),
    ).toBe(true);
  });
  await test.step("빈 도구 목록", async () => {
    connector = { ...demoConnector, tools: [] };
    await page.reload();
    await expect(page.getByTestId("connector-tools-empty")).toHaveText(
      "이 연결에는 도구 설명이 없어요.",
    );
    await expect(page.getByTestId("connector-tool")).toHaveCount(0);
  });
});

test("해제가 거절되거나 중간에 멈추면 정해 둔 문구를 보이고 지금 상태로 남는다", async ({
  page,
}) => {
  let current: unknown = ready;
  let reply: { status: number; code: string; after: unknown };
  await page.route(`**/api/connections/${DEMO_ID}`, (route) => {
    if (route.request().method() !== "DELETE")
      return route.fulfill({ json: current });
    current = reply.after;
    return route.fulfill({
      status: reply.status,
      json: { code: reply.code, message: "raw upstream" },
    });
  });
  const release = page.getByRole("button", { name: "연결 해제" });
  const badge = page.getByTestId("connection-status");
  await page.goto(`/connections/${DEMO_ID}`);
  for (const [status, code, after, label, message] of [
    [
      409,
      "CONNECTOR_ACTION_EXECUTING",
      ready,
      "연결됨",
      "승인한 동작을 실행하는 중이에요. 끝난 뒤 다시 시도해 주세요.",
    ],
    [
      502,
      "CONNECTOR_OPERATION_FAILED",
      pending,
      "준비 중",
      "해제가 끝나지 않았어요. 다시 해제를 눌러 주세요.",
    ],
  ] as const)
    await test.step(code, async () => {
      reply = { status, code, after };
      await expect(badge).toHaveText("연결됨");
      await release.click();
      await expect(page.getByRole("main").getByRole("alert")).toHaveText(
        message,
      );
      await expect(page.getByText("raw upstream")).toHaveCount(0);
      await expect(badge).toHaveText(label);
      await expect(release).toBeVisible();
    });
});

test("붙인 에이전트는 이름과 붙이는 중으로 보이고 상세로 이어지며 목록 카드에는 수가 없다", async ({
  page,
}) => {
  const bindings = [
    {
      agentCode: "agent-first",
      agentName: "숙제 도우미",
      status: "PENDING",
      restartRequired: true,
      preparing: true,
      applyFailed: false,
      removed: false,
      skippedSkills: [],
    },
    {
      agentCode: "agent-second",
      agentName: "가계 비서",
      status: "READY",
      restartRequired: false,
      applyFailed: false,
      removed: false,
      skippedSkills: [],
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
  // 대부분 비서 하나만 써서 목록 카드에는 붙인 에이전트 수를 두지 않는다(plugin-version README 의 「목록 카드」).
  await expect(page.getByTestId("connector-card")).toBeVisible();
  await expect(page.getByText("붙인 에이전트 2개")).toHaveCount(0);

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
  // 바꿀 값이 없어 연결된 뒤에는 저장 단추와 「값 바꾸기」 가 없다.
  await expect(page.getByText("값 바꾸기")).toHaveCount(0);
  await expect(page.getByRole("button", { name: "연결하기" })).toHaveCount(0);
  await expect(
    page.getByRole("button", { name: "연결 다시 확인" }),
  ).toBeVisible();

  await page.route(`**/api/connections/${DEMO_ID}/check`, (route) =>
    route.fulfill({
      status: 404,
      json: { code: "CONNECTOR_NOT_CONNECTED", message: "raw upstream" },
    }),
  );
  await page.getByRole("button", { name: "연결 다시 확인" }).click();
  await expect(page.getByRole("main").getByRole("alert")).toHaveText(
    "「연결하기」를 다시 눌러 주세요.",
  );
  await expect(page.getByRole("button", { name: "연결하기" })).toBeVisible();
});

// 로그인은 대화의 넘기기 카드와 로그인 카드가 맡는다. 계약에 없는 로그인 주소 칸이 와도 연결 화면은 그리지 않는다.
const browserConnector = {
  ...demoConnector,
  fields: [],
  ownerBrowserLoginUrl: "https://login.example.test/sign-in",
};

test("내 브라우저를 쓰는 플러그인은 로그인 안내와 링크 없이 연결하고, 등록이나 확인이 거절돼도 오류 문구만 보인다", async ({
  page,
}) => {
  let status: object = disconnected;
  await page.route("**/api/connectors", (route) =>
    route.fulfill({ json: [browserConnector] }),
  );
  await page.route(`**/api/connections/${DEMO_ID}`, (route) => {
    if (route.request().method() !== "POST")
      return route.fulfill({ json: status });
    return route.fulfill({
      status: 400,
      json: { code: "CONNECTOR_CREDENTIAL_REJECTED", message: "raw" },
    });
  });
  await page.route(`**/api/connections/${DEMO_ID}/check`, (route) =>
    route.fulfill({
      status: 400,
      json: { code: "CONNECTOR_CREDENTIAL_REJECTED", message: "raw" },
    }),
  );
  await page.goto(`/connections/${DEMO_ID}`);
  await expect(page.getByRole("button", { name: "연결하기" })).toBeVisible();
  await expect(page.getByText(/로그인한 계정을 써요/)).toHaveCount(0);
  await expect(
    page.getByRole("link", { name: "내 브라우저에서 로그인" }),
  ).toHaveCount(0);
  await page.getByRole("button", { name: "연결하기" }).click();
  const alert = page.getByRole("main").getByRole("alert");
  await expect(alert).toHaveText("입력한 값을 확인하지 못했어요.");
  await expect(alert.getByRole("link")).toHaveCount(0);

  status = pending;
  await page.goto(`/connections/${DEMO_ID}`);
  await page.getByRole("button", { name: "연결 다시 확인" }).click();
  await expect(alert).toHaveText("입력한 값을 확인하지 못했어요.");
  await expect(alert.getByRole("link")).toHaveCount(0);
});
