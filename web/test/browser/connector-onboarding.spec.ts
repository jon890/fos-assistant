import {
  bindDemoConnector,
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
 * 외부 서비스를 연결한 뒤 그 서비스를 맡은 전문 에이전트를 알리거나 만들기를 권하는 화면을 본다
 * (docs/features/connectors/connector/flow.md 의 「연결 뒤 붙이기」, single-chat-ui spec REQ5).
 *
 * <p>검사마다 따로 만든 사용자로 시험 플러그인을 연결하고, 끝나면 만든 에이전트를 지운 뒤 연결을 해제한다.
 */

const TITLE = "검사용 메모";
const SPECIALIST = `${TITLE} 담당`;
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

/**
 * 화면에서 연결하고, 서버가 「검사용 메모 담당」 에 저절로 붙였다고 답하게 한다.
 *
 * <p>담당에 저절로 붙는 것은 독립 기능 플러그인뿐이고 시험 플러그인은 기본 비서에 붙는다. 담당을 연결하는 동안만 기본 비서로 두어 서버가
 * 거기에 붙이게 한 뒤 되돌린다. 화면은 연결 응답을 받자마자 비서를 읽으므로, 목록 응답에서는 비서 표시를 빼 둔다.
 */
async function connectToSpecialist(page: Page, email: string) {
  await page.route("**/api/agents", async (route) => {
    if (route.request().method() !== "GET") return route.fallback();
    const response = await route.fetch();
    const agents = (await response.json()) as object[];
    return route.fulfill({
      response,
      json: agents.map((agent) => ({ ...agent, primary: false })),
    });
  });
  await usePrimary(email, await createAgent(page, SPECIALIST));
  await connect(page);
  await clearPrimary(email);
}

function offer(page: Page) {
  return page.getByTestId("specialist-agent-offer");
}

function notice(page: Page) {
  return page.getByTestId("connector-connected-notice");
}

test.beforeEach(async ({ context, page }, testInfo) => {
  await setSession(context, ownerOf(testInfo));
  expect((await page.request.get("/api/me")).ok()).toBeTruthy();
});

test.afterEach(async ({ context, page }, testInfo) => {
  const owner = ownerOf(testInfo);
  await setSession(context, owner);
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
  await disconnectDemoConnector(owner.email);
});

test("연결을 마치고 전문 에이전트에 붙었으면 고르는 화면 없이 그 에이전트에 붙였다고 알리고 안내를 닫을 수 있다", async ({
  page,
}, testInfo) => {
  await page.goto("/connections/demo-notes");
  await connectToSpecialist(page, ownerOf(testInfo).email);

  await expect(notice(page)).toContainText(`「${SPECIALIST}」에 붙였어요.`);
  await expect(notice(page)).toContainText(
    "비서에게 부탁하면 이 에이전트에게 맡겨요.",
  );
  await expect(page.getByTestId("connector-agent-chooser")).toHaveCount(0);
  await expect(offer(page)).toHaveCount(0);
  await expect(
    page.getByRole("button", {
      name: /에이전트 고르기|다른 에이전트에도 붙이기/,
    }),
  ).toHaveCount(0);
  await expect(page.getByTestId("connection-binding")).toContainText(
    SPECIALIST,
  );
  await notice(page).getByRole("button", { name: "닫기" }).click();
  await expect(notice(page)).toHaveCount(0);
});

test("저절로 만들지 못했으면 「다시 만들기」 를 보이고, 누르면 붙였다는 안내로 바뀐다", async ({
  page,
}) => {
  // 서버는 실제로 붙이지만 화면에는 만들기가 실패한 응답을 준다. 다시 만들기는 실제 경로로 간다.
  await page.route(`**${CONNECTOR_PATH}`, async (route) => {
    if (route.request().method() !== "POST") return route.fallback();
    const response = await route.fetch();
    return route.fulfill({
      response,
      json: {
        ...(await response.json()),
        bindings: [],
        autoSpecialist: {
          status: "FAILED",
          agentCode: null,
          agentName: null,
          reason: "AGENT_LIMIT_REACHED",
        },
      },
    });
  });
  await page.goto("/connections/demo-notes");
  await connect(page);

  await expect(
    notice(page).getByRole("heading", {
      name: "전문 에이전트를 만들지 못했어요",
    }),
  ).toBeVisible();
  await clickAndWaitForResponse(
    page,
    notice(page).getByRole("button", { name: "다시 만들기" }),
    "POST",
    new RegExp(`^${CONNECTOR_PATH}/specialist$`),
  );

  await expect(notice(page)).toContainText(`「${SPECIALIST}」에 붙였어요.`);

  // 안내를 닫지 않고 해제한 뒤 다시 연결해 또 실패하면, 앞선 성공이 아니라 이번 실패가 보인다.
  await clickAndWaitForResponse(
    page,
    page.getByRole("button", { name: "연결 해제" }),
    "DELETE",
    new RegExp(`^${CONNECTOR_PATH}$`),
  );
  await connect(page);
  await expect(
    notice(page).getByRole("heading", {
      name: "전문 에이전트를 만들지 못했어요",
    }),
  ).toBeVisible();
  await expect(notice(page)).not.toContainText("붙였어요");
});

test("붙은 곳이 없는 준비된 연결을 열면 막 연결하지 않아도 전문 에이전트 만들기를 권하고 「나중에」 로 닫는다", async ({
  page,
}, testInfo) => {
  await connectDemoConnector(ownerOf(testInfo).email);

  await page.goto("/connections/demo-notes");

  await expect(
    offer(page).getByRole("heading", {
      name: "이 서비스를 맡은 전문 에이전트가 없어요",
    }),
  ).toBeVisible();
  await offer(page).getByRole("button", { name: "만들기" }).click();
  const form = page.getByTestId("specialist-agent-form");
  await expect(form.getByRole("textbox", { name: "이름" })).toHaveValue(
    SPECIALIST,
  );
  // 만들기 화면의 미리보기와 "이모지 없음" 칸은 글자 없는 색 젤리다(assistant-presence spec REQ6, REQ7).
  const noEmoji = form
    .getByRole("group", { name: "아이콘" })
    .getByRole("button", { name: "이모지 없음" });
  await expect(noEmoji).toHaveText("");
  await expect(noEmoji.locator(".agent-avatar")).toHaveCount(1);
  await expect(form.locator(".agent-avatar").first()).not.toHaveAttribute(
    "data-primary",
    /.*/,
  );
  await expect(form.getByText("이름 첫 글자")).toHaveCount(0);
  await form.getByRole("button", { name: "나중에" }).click();
  await expect(offer(page)).toHaveCount(0);
});

test("붙은 곳이 없는 준비된 연결에서 제안으로 만들면 바인딩을 다시 읽은 뒤에도 만든 결과가 남는다", async ({
  page,
}, testInfo) => {
  await connectDemoConnector(ownerOf(testInfo).email);

  await page.goto("/connections/demo-notes");
  await offer(page).getByRole("button", { name: "만들기" }).click();
  await clickAndWaitForResponse(
    page,
    page
      .getByTestId("specialist-agent-form")
      .getByRole("button", { name: "만들기" }),
    "POST",
    new RegExp(`^${CONNECTOR_PATH}/specialist$`),
  );

  await expect(page.getByTestId("connection-binding")).toContainText(
    SPECIALIST,
  );
  await expect(
    offer(page).getByRole("heading", { name: "전문 에이전트를 만들었어요" }),
  ).toBeVisible();
  await offer(page).getByRole("button", { name: "닫기" }).click();
  await expect(offer(page)).toHaveCount(0);
});

test("기본 비서에만 붙은 배포 전 연결을 열면 전문 에이전트 만들기를 권하고, 만들기 화면이 비서에서 떼는 칸을 켜 둔다", async ({
  page,
}, testInfo) => {
  await connectDemoConnector(ownerOf(testInfo).email);
  const chief = await createAgent(page, "비서");
  // 배포 전부터 기본 비서에 붙은 연결을 흉내 낸다. 지금은 기본 비서에 붙일 수 없어 응답을 바꾼다.
  await page.route("**/api/agents", async (route) => {
    if (route.request().method() !== "GET") return route.fallback();
    const response = await route.fetch();
    const agents = (await response.json()) as { code: string }[];
    return route.fulfill({
      response,
      json: agents.map((agent) => ({
        ...agent,
        primary: agent.code === chief,
      })),
    });
  });
  await page.route(`**${CONNECTOR_PATH}`, async (route) => {
    if (route.request().method() !== "GET") return route.fallback();
    const response = await route.fetch();
    return route.fulfill({
      response,
      json: {
        ...(await response.json()),
        bindings: [
          {
            agentCode: chief,
            agentName: "비서",
            status: "READY",
            restartRequired: false,
            applyFailed: false,
            removed: false,
            skippedSkills: [],
          },
        ],
      },
    });
  });

  await page.goto("/connections/demo-notes");

  await offer(page).getByRole("button", { name: "만들기" }).click();
  await expect(
    page
      .getByTestId("specialist-agent-form")
      .getByRole("checkbox", { name: "「비서」에서는 떼고 맡기기만" }),
  ).toBeChecked();
});

test("전문 에이전트 만들기를 작성하다 「연결 다시 확인」 이 건너뛰면 작성 중인 입력이 그대로 남는다", async ({
  page,
}, testInfo) => {
  await connectDemoConnector(ownerOf(testInfo).email);
  // 기본 비서에만 붙은 연결처럼 확인이 저절로 붙이기를 건너뛰게 한다. 이 검사 사용자는 기본 비서가 없어 실제 확인은 실패로 답한다.
  await page.route(`**${CONNECTOR_PATH}/check`, async (route) => {
    const current = await page.request.get(CONNECTOR_PATH);
    return route.fulfill({
      json: {
        ...(await current.json()),
        autoSpecialist: { status: "SKIPPED", reason: "ALREADY_BOUND" },
      },
    });
  });

  await page.goto("/connections/demo-notes");
  await offer(page).getByRole("button", { name: "만들기" }).click();
  const name = page
    .getByTestId("specialist-agent-form")
    .getByRole("textbox", { name: "이름" });
  await name.fill("메모 비서");
  await clickAndWaitForResponse(
    page,
    page.getByRole("button", { name: "연결 다시 확인" }),
    "POST",
    new RegExp(`^${CONNECTOR_PATH}/check$`),
  );

  await expect(name).toHaveValue("메모 비서");
});

test("단추 연결로 돌아왔듯 막 연결한 화면에서 쓰는 전문 에이전트가 있으면 그 에이전트에서 쓴다고 알린다", async ({
  page,
}, testInfo) => {
  const owner = ownerOf(testInfo);
  await connectDemoConnector(owner.email);
  await bindDemoConnector(owner.email, await createAgent(page, SPECIALIST));

  await page.goto("/connections/demo-notes?oauth=CONNECTED");

  await expect(notice(page)).toContainText(
    `「${SPECIALIST}」에서 이 서비스를 써요.`,
  );
  await expect(offer(page)).toHaveCount(0);
});

test("에이전트 목록의 「전문 에이전트 만들기」 는 연결한 서비스를 골라 만들고 켜 둔 떼기 칸이 다른 에이전트에서 뗀다", async ({
  page,
}, testInfo) => {
  await connectDemoConnector(ownerOf(testInfo).email);
  const assistant = await createAgent(page, "비서");
  expect(
    (
      await page.request.put(`/api/agents/${assistant}/connections/demo-notes`)
    ).ok(),
  ).toBeTruthy();

  await page.goto("/agents");
  await page.getByRole("button", { name: "전문 에이전트 만들기" }).click();
  const dialog = page.getByRole("dialog", { name: "전문 에이전트 만들기" });
  await dialog
    .getByRole("listitem")
    .filter({ hasText: TITLE })
    .getByRole("button", { name: "이 서비스로 만들기" })
    .click();
  const detach = dialog.getByRole("checkbox", {
    name: "「비서」에서는 떼고 맡기기만",
  });
  await expect(detach).toBeChecked();
  await expect(detach).toBeEnabled();
  await dialog.getByRole("button", { name: "만들기" }).click();

  await expect(page).toHaveURL(/\/agents\/a[a-z0-9]{10}$/);
  const connections = (await (
    await page.request.get(`/api/agents/${assistant}/connections`)
  ).json()) as { connections: { connectorId: string; bound: boolean }[] };
  expect(
    connections.connections.find((item) => item.connectorId === "demo-notes")
      ?.bound,
  ).toBe(false);
});

test("에이전트 목록의 만들기 창은 생성 요청이 끝나기 전에는 닫히지 않고, 실패하면 다시 닫힌다", async ({
  page,
}, testInfo) => {
  await connectDemoConnector(ownerOf(testInfo).email);
  // 생성 응답을 붙잡아 두었다가 거절로 돌려준다. 요청 중 창을 닫고 다시 열어 두 번 만드는 일을 막는지 본다.
  let release: () => void = () => {};
  const held = new Promise<void>((resolve) => {
    release = resolve;
  });
  let requests = 0;
  await page.route(
    "**/api/connections/demo-notes/specialist",
    async (route) => {
      requests += 1;
      await held;
      await route.fulfill({
        status: 409,
        contentType: "application/json",
        body: JSON.stringify({ code: "AGENT_LIMIT_REACHED" }),
      });
    },
  );

  await page.goto("/agents");
  await page.getByRole("button", { name: "전문 에이전트 만들기" }).click();
  const dialog = page.getByRole("dialog", { name: "전문 에이전트 만들기" });
  await dialog
    .getByRole("listitem")
    .filter({ hasText: TITLE })
    .getByRole("button", { name: "이 서비스로 만들기" })
    .click();
  await dialog.getByRole("button", { name: "만들기" }).click();
  await expect.poll(() => requests).toBe(1);

  await expect(dialog.getByRole("button", { name: "닫기" })).toHaveCount(0);
  await page.keyboard.press("Escape");
  await page.mouse.click(5, 5);
  await expect(dialog.getByTestId("specialist-agent-form")).toBeVisible();

  release();
  await expect(dialog.getByRole("alert")).toBeVisible();
  await page.keyboard.press("Escape");
  await expect(dialog).toBeHidden();
  expect(requests).toBe(1);
});

test("붙인 뒤 서버가 반영을 마치면 새로 고치지 않아도 사용 시점 안내가 바뀐다", async ({
  page,
}, testInfo) => {
  await page.clock.install();
  // 반영 예정 시각이 지나 Control Plane 이 바인딩을 READY 로 바꾼 것을 흉내 낸다. 바꾸기 전에는 반영 중으로 둔다.
  let applied = false;
  let reads = 0;
  const shape = (connection: { bindings: object[] }) => ({
    ...connection,
    bindings: connection.bindings.map((binding) => ({
      ...binding,
      status: applied ? "READY" : "PENDING",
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
  await connectToSpecialist(page, ownerOf(testInfo).email);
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
}, testInfo) => {
  const state = {
    startUseCase: START,
    status: "PENDING",
    terminalOn: true,
    skipped: [],
  };
  await shapeShellPlugin(page, state);
  await page.goto("/connections/demo-notes");
  await connectToSpecialist(page, ownerOf(testInfo).email);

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
}, testInfo) => {
  const state = {
    startUseCase: START,
    status: "READY",
    terminalOn: false,
    skipped: [{ name: "memo-skill", reasons: ["sandbox_env_missing"] }],
  };
  await shapeShellPlugin(page, state);
  await page.goto("/connections/demo-notes");
  await connectToSpecialist(page, ownerOf(testInfo).email);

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
}, testInfo) => {
  await shapeShellPlugin(page, {
    startUseCase: null,
    status: "READY",
    terminalOn: false,
    skipped: [],
  });
  await page.goto("/connections/demo-notes");
  await connectToSpecialist(page, ownerOf(testInfo).email);

  await expect(notice(page)).toContainText(`「${SPECIALIST}」에 붙였어요.`);
  await expect(notice(page).getByTestId("specialist-start")).toHaveCount(0);
});
