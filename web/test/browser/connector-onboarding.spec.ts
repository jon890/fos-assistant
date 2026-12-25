import {
  connectDemoConnector,
  disconnectDemoConnector,
  expect,
  setSession,
  test,
} from "./fixtures.ts";
import {
  clearPrimary,
  clickAndWaitForResponse,
  isolatedUser,
  usePrimary,
} from "./helpers.ts";
import { DEMO_TOKEN_OK } from "../../../test/e2e/fake-hermes.ts";
import type {
  Page,
  TestInfo,
} from "../../node_modules/@playwright/test/index.js";
import { BINDING_POLL_MS } from "../../packages/shared/src/lib/binding-poll.ts";

/**
 * 외부 서비스를 연결하면 고르는 화면이나 새 에이전트 없이 기본 비서에 저절로 붙는 흐름을 본다
 * (docs/features/connectors/connector/flow.md 의 「연결 뒤 붙이기」, primary-connections spec REQ1, REQ3).
 *
 * <p>검사마다 따로 만든 사용자에게 기본 비서를 두고 시험 플러그인을 연결한다. 끝나면 연결을 해제하고 만든 에이전트를 지운다.
 */

const CHIEF = "연결 검사 비서";
const CONNECTOR_PATH = "/api/connections/demo-notes";

function ownerOf(testInfo: TestInfo) {
  return isolatedUser(testInfo, "onboarding");
}

async function createAgent(page: Page, name: string): Promise<string> {
  const response = await page.request.post("/api/agents", { data: { name } });
  expect(response.status()).toBe(201);
  return ((await response.json()) as { code: string }).code;
}

/** 연결 하나의 화면에서 토큰을 넣고 연결한다. 등록 응답을 다 받을 때까지 기다린다. */
async function connect(page: Page) {
  await page.getByLabel("토큰", { exact: true }).fill(DEMO_TOKEN_OK);
  await clickAndWaitForResponse(
    page,
    page.getByRole("button", { name: "연결하기" }),
    "POST",
    new RegExp(`^${CONNECTOR_PATH}$`),
  );
}

function notice(page: Page) {
  return page.getByTestId("connector-connected-notice");
}

test.beforeEach(async ({ context, page }, testInfo) => {
  await setSession(context, ownerOf(testInfo));
  expect((await page.request.get("/api/me")).ok()).toBeTruthy();
  await usePrimary(ownerOf(testInfo).email, await createAgent(page, CHIEF));
});

test.afterEach(async ({ context, page }, testInfo) => {
  const owner = ownerOf(testInfo);
  await setSession(context, owner);
  await disconnectDemoConnector(owner.email);
  await clearPrimary(owner.email);
  const response = await page.request.get("/api/agents");
  const mine = (
    (await response.json()) as { code: string; ownedByMe: boolean }[]
  ).filter((agent) => agent.ownedByMe);
  for (const agent of mine) {
    const deleted = await page.request.delete(`/api/agents/${agent.code}`);
    expect(
      deleted.status(),
      `검사가 만든 에이전트 ${agent.code} 를 지우지 못했다`,
    ).toBe(204);
  }
});

test("연결을 마치면 새 에이전트 없이 비서에 붙었다고 알리고 안내를 닫을 수 있다", async ({
  page,
}) => {
  await page.goto("/connections/demo-notes");
  await connect(page);

  await expect(notice(page)).toContainText("연결한 서비스는 비서가 직접 써요.");
  await expect(page.getByTestId("connection-binding")).toHaveCount(1);
  await expect(page.getByTestId("connection-binding")).toContainText(CHIEF);
  const agents = (await (await page.request.get("/api/agents")).json()) as {
    name: string;
    ownedByMe: boolean;
  }[];
  expect(
    agents.filter((agent) => agent.ownedByMe).map((agent) => agent.name),
  ).toEqual([CHIEF]);

  await notice(page).getByRole("button", { name: "닫기" }).click();
  await expect(notice(page)).toHaveCount(0);

  // 담당을 직접 만들던 입구도 없다.
  await page.goto("/agents");
  await expect(page.getByRole("button", { name: "새 에이전트" })).toBeVisible();
  await expect(
    page.getByRole("button", { name: "전문 에이전트 만들기" }),
  ).toHaveCount(0);
});

test("다시 붙이기를 멈춘 연결을 열면 까닭을 보이고 「다시 붙이기」 가 연결을 다시 확인해 비서에 붙인다", async ({
  page,
}, testInfo) => {
  await connectDemoConnector(ownerOf(testInfo).email);
  // 연속 세 번 실패해 멈춘 연결의 읽기 응답을 흉내 낸다. 다시 확인은 실제 경로로 가고, 그 뒤의 읽기는 바꾸지 않는다.
  let stopped = true;
  page.on("request", (request) => {
    if (request.url().endsWith(`${CONNECTOR_PATH}/check`)) stopped = false;
  });
  await page.route(`**${CONNECTOR_PATH}`, async (route) => {
    if (route.request().method() !== "GET" || !stopped) return route.fallback();
    const response = await route.fetch();
    return route.fulfill({
      response,
      json: {
        ...(await response.json()),
        bindings: [],
        attachment: {
          status: "FAILED",
          reason: "AGENT_SANDBOX_UNAVAILABLE",
        },
      },
    });
  });
  await page.goto("/connections/demo-notes");

  await expect(
    notice(page).getByRole("heading", { name: "비서에 붙이지 못했어요" }),
  ).toBeVisible();
  await expect(notice(page).getByRole("alert")).toBeVisible();
  await clickAndWaitForResponse(
    page,
    notice(page).getByRole("button", { name: "다시 붙이기" }),
    "POST",
    new RegExp(`^${CONNECTOR_PATH}/check$`),
  );

  await expect(
    notice(page).getByRole("heading", { name: "비서에 붙이지 못했어요" }),
  ).toHaveCount(0);
  await expect(page.getByTestId("connection-binding")).toContainText(CHIEF);
});

test("준비됐는데 붙은 곳이 없는 연결을 열면 몇 분 안에 자동으로 붙는다고 알리고, 붙으면 새로 고치지 않아도 바뀐다", async ({
  page,
}, testInfo) => {
  await connectDemoConnector(ownerOf(testInfo).email);
  await page.clock.install();
  let attached = false;
  await page.route(`**${CONNECTOR_PATH}`, async (route) => {
    if (route.request().method() !== "GET") return route.fallback();
    const response = await route.fetch();
    const connection = await response.json();
    return route.fulfill({
      response,
      json: attached ? connection : { ...connection, bindings: [] },
    });
  });

  await page.goto("/connections/demo-notes");

  await expect(notice(page)).toContainText(
    "아직 비서에 붙지 않았어요. 몇 분 안에 자동으로 붙어요.",
  );
  await expect(
    page.getByRole("button", { name: "만들기", exact: true }),
  ).toHaveCount(0);

  attached = true;
  await page.clock.runFor(BINDING_POLL_MS);
  await expect(page.getByTestId("connection-binding")).toContainText(CHIEF);
  await expect(notice(page)).toHaveCount(0);
});

test("다시 확인에서 첫 설치가 실패해도 서버가 다시 할 예정이면 이어서 읽어, 붙은 뒤에는 붙이지 못했다는 안내가 남지 않는다", async ({
  page,
}, testInfo) => {
  await connectDemoConnector(ownerOf(testInfo).email);
  await page.clock.install();
  // 확인 응답은 이번 붙이기의 실패를 싣고, 그 줄은 서버가 다시 할 예정이라 준비하는 중이다. 다음 읽기부터는 실패가 없다.
  let applied = true;
  await page.route(new RegExp(`${CONNECTOR_PATH}(/check)?$`), async (route) => {
    const checking = route.request().method() === "POST";
    if (checking) applied = false;
    const response = await route.fetch();
    const connection = await response.json();
    return route.fulfill({
      response,
      json: {
        ...connection,
        attachment: checking
          ? { status: "FAILED", reason: "CONNECTOR_OPERATION_FAILED" }
          : null,
        bindings: connection.bindings.map((binding: object) => ({
          ...binding,
          status: applied ? "READY" : "PENDING",
          preparing: !applied,
        })),
      },
    });
  });
  await page.goto("/connections/demo-notes");
  const failed = notice(page).getByRole("heading", {
    name: "비서에 붙이지 못했어요",
  });
  const binding = page.getByTestId("connection-binding");
  await expect(binding).toContainText(CHIEF);
  await page.getByRole("button", { name: "연결 다시 확인" }).click();
  await expect(failed).toBeVisible();

  await page.clock.runFor(BINDING_POLL_MS);
  await expect(failed).toHaveCount(0);
  await expect(binding).toContainText("붙이는 중");

  applied = true;
  await page.clock.runFor(BINDING_POLL_MS);
  await expect(binding).not.toContainText("붙이는 중");
  await expect(failed).toHaveCount(0);
});

test("단추 연결로 돌아온 화면은 결과가 응답에 없어도 비서가 쓴다고 알리고, 다시 열면 안내가 없다", async ({
  page,
}, testInfo) => {
  await connectDemoConnector(ownerOf(testInfo).email);

  await page.goto("/connections/demo-notes?oauth=CONNECTED");
  await expect(notice(page)).toContainText("연결한 서비스는 비서가 직접 써요.");

  await page.goto("/connections/demo-notes");
  await expect(page.getByTestId("connection-binding")).toContainText(CHIEF);
  await expect(notice(page)).toHaveCount(0);
});

test("붙인 뒤 서버가 반영을 마치면 새로 고치지 않아도 사용 시점 안내가 바뀐다", async ({
  page,
}) => {
  await page.clock.install();
  // 반영 예정 시각이 지나 Control Plane 이 바인딩을 READY 로 바꾼 것을 흉내 낸다. 바꾸기 전에는 반영 중으로 둔다.
  let applied = false;
  let reads = 0;
  const shape = (connection: { bindings: object[] }) => ({
    ...connection,
    bindings: connection.bindings.map((binding) => ({
      ...binding,
      status: applied ? "READY" : "PENDING",
      preparing: !applied,
    })),
  });
  await page.route(`**${CONNECTOR_PATH}`, async (route) => {
    const method = route.request().method();
    if (method !== "GET" && method !== "POST") return route.fallback();
    if (method === "GET") reads += 1;
    const response = await route.fetch();
    return route.fulfill({ response, json: shape(await response.json()) });
  });

  await page.goto("/connections/demo-notes");
  await connect(page);
  const binding = page.getByTestId("connection-binding");
  await expect(binding).toContainText("붙이는 중");
  await expect(notice(page)).toContainText("몇 분 안에 자동으로 반영돼요.");

  applied = true;
  await page.clock.runFor(BINDING_POLL_MS);
  await expect(binding).not.toContainText("붙이는 중");
  await expect(notice(page)).toContainText("바로 쓸 수 있어요.");

  // 끝난 뒤에는 더 읽지 않는다.
  const settled = reads;
  await page.clock.runFor(BINDING_POLL_MS * 3);
  expect(reads).toBe(settled);
});

const START = {
  id: "memo-start",
  title: "메모 시작하기",
  prompt: "메모 정리를 시작하고 싶어요",
};
const SHELL_WARNING =
  "이 에이전트에 명령 실행, 파일, 코드 실행 도구가 켜져 있어요.";

/**
 * 검사용 플러그인을 셸이 필요하고 시작 사례가 있는 플러그인처럼 보이게 한다(career-evidence 설계 「시작 단추」, 「전문 에이전트의 셸」).
 * 검사용 플러그인은 두 선언이 없어 연결 요약, 내 연결의 바인딩, 에이전트 도구 응답만 바꾼다. 바인딩 상태는 `state` 를 바꿔 다음 읽기에 반영한다.
 */
async function shapeShellPlugin(
  page: Page,
  state: {
    startUseCase: typeof START | null;
    status: string;
    terminalOn: boolean;
    skipped: { name: string; reasons: string[] }[];
  },
) {
  await page.route("**/api/connectors", async (route) => {
    if (route.request().method() !== "GET") return route.fallback();
    const response = await route.fetch();
    const items = (await response.json()) as { id: string }[];
    return route.fulfill({
      response,
      json: items.map((item) =>
        item.id === "demo-notes"
          ? { ...item, startUseCase: state.startUseCase, needsShell: true }
          : item,
      ),
    });
  });
  await page.route(`**${CONNECTOR_PATH}`, async (route) => {
    const method = route.request().method();
    if (method !== "GET" && method !== "POST") return route.fallback();
    const response = await route.fetch();
    const body = (await response.json()) as { bindings: object[] };
    return route.fulfill({
      response,
      json: {
        ...body,
        bindings: body.bindings.map((binding) => ({
          ...binding,
          status: state.status,
          restartRequired: false,
          applyFailed: false,
          preparing: state.status === "PENDING",
          skippedSkills: state.skipped,
        })),
      },
    });
  });
  await page.route("**/api/agents/*/tools", async (route) => {
    if (route.request().method() !== "GET") return route.fallback();
    const response = await route.fetch();
    const view = (await response.json()) as {
      toolsets: { name: string; enabled: boolean }[];
    };
    return route.fulfill({
      response,
      json: {
        ...view,
        toolsets: view.toolsets.map((tool) =>
          tool.name === "terminal"
            ? { ...tool, enabled: state.terminalOn }
            : tool,
        ),
        shellOrFileEnabled: state.terminalOn,
      },
    });
  });
}

test("셸이 필요한 플러그인의 시작 단추는 준비 전에 누를 수 없고, 준비되면 눌러 기본 대화에 글을 보내며 셸 경고를 보인다", async ({
  page,
}) => {
  const state = {
    startUseCase: START,
    status: "PENDING",
    terminalOn: true,
    skipped: [],
  };
  await shapeShellPlugin(page, state);
  await page.goto("/connections/demo-notes");
  await connect(page);

  const start = notice(page).getByRole("button", { name: START.title });
  await expect(start).toBeDisabled();
  await expect(notice(page)).toContainText(SHELL_WARNING);

  // 단추 연결로 돌아온 화면처럼 자동 만들기 결과 없이 다시 연다. 같은 안내가 보인다.
  state.status = "READY";
  await page.goto("/connections/demo-notes?oauth=CONNECTED");
  await expect(notice(page)).toContainText(SHELL_WARNING);
  await expect(start).toBeEnabled();
  // 기본 대화가 준비되면 글을 꺼내 보내고, 이 검사 사용자처럼 기본 비서가 없으면 글이 넘기기 자리에 남는다. 어느 쪽이든 글이 기본 대화로 넘어갔다.
  let sent = false;
  page.on("request", (request) => {
    if (
      request.method() === "POST" &&
      new URL(request.url()).pathname.startsWith("/api/chat") &&
      (request.postData() ?? "").includes(START.prompt)
    )
      sent = true;
  });
  await start.click();
  await expect(page).toHaveURL(/\/$/);
  await expect
    .poll(
      async () =>
        sent ||
        (await page.evaluate(() =>
          sessionStorage.getItem("use-case-prompt"),
        )) === START.prompt,
    )
    .toBe(true);
});

test("셸이 꺼진 채 스킬이 빠졌으면 셸 없음 안내를, 켜졌는데 빠졌으면 빠진 스킬 안내를 보이고 단추는 누를 수 없다", async ({
  page,
}) => {
  const state = {
    startUseCase: START,
    status: "READY",
    terminalOn: false,
    skipped: [{ name: "memo-skill", reasons: ["sandbox_env_missing"] }],
  };
  await shapeShellPlugin(page, state);
  await page.goto("/connections/demo-notes");
  await connect(page);

  await expect(notice(page)).toContainText(
    "이 에이전트에는 셸이 없어 일부 기능을 쓸 수 없어요.",
  );
  await expect(notice(page)).not.toContainText(SHELL_WARNING);
  await expect(
    notice(page).getByRole("button", { name: START.title }),
  ).toBeDisabled();

  state.terminalOn = true;
  await page.goto("/connections/demo-notes?oauth=CONNECTED");
  await expect(notice(page)).toContainText(SHELL_WARNING);
  await expect(notice(page)).toContainText("이 스킬을 돌릴 실행 환경이 없어요");
  await expect(notice(page)).not.toContainText("셸이 없어 일부 기능");
  await expect(
    notice(page).getByRole("button", { name: START.title }),
  ).toBeDisabled();
});

test("시작 사례를 고르지 않은 플러그인의 안내에는 시작 단추가 없다", async ({
  page,
}) => {
  await shapeShellPlugin(page, {
    startUseCase: null,
    status: "READY",
    terminalOn: false,
    skipped: [],
  });
  await page.goto("/connections/demo-notes");
  await connect(page);

  await expect(notice(page)).toContainText("연결한 서비스는 비서가 직접 써요.");
  await expect(notice(page).getByTestId("specialist-start")).toHaveCount(0);
});
