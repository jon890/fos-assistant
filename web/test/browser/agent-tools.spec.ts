import {
  expect,
  setAgentVisibility,
  setSession,
  test as base,
} from "./fixtures.ts";
import { TEST_EMAIL } from "./settings.ts";
import type { AgentToolsView } from "../../packages/shared/src/lib/agent.ts";
import type {
  APIResponse,
  BrowserContext,
  Page,
  TestInfo,
} from "../../node_modules/@playwright/test/index.js";
import { isolatedUser } from "./helpers.ts";

const ADMIN = { email: TEST_EMAIL, name: "브라우저 테스트" };
const AGENT_NAME = "도구 검사 비서";

/**
 * 도구와 공개 범위를 바꿀 관리자의 에이전트다. 다른 spec 이 함께 쓰는 에이전트의 도구를 끄면 첨부 메뉴처럼 도구에 따라 달라지는
 * 화면이 바뀌므로, 테스트마다 새로 만들고 테스트가 실패해도 지운다.
 */
const test = base.extend<{ agentCode: string }>({
  agentCode: async ({ context, page }, use) => {
    const created = await page.request.post("/api/agents", {
      data: { name: AGENT_NAME },
    });
    expect(created.status()).toBe(201);
    const { code } = (await created.json()) as { code: string };
    try {
      await waitForDefaultTools(page, code);
      await disableConfigurableTools(page, code);
      await use(code);
    } finally {
      await setSession(context, ADMIN);
      const removed = await page.request.delete(`/api/agents/${code}`);
      expect(removed.status(), `만든 에이전트 ${code} 를 지우지 못했다`).toBe(
        204,
      );
    }
  },
});

function toolsSection(page: Page) {
  return page.getByRole("region", { name: "도구" });
}

function toolRow(page: Page, label: string) {
  return toolsSection(page).locator("li").filter({ hasText: label });
}

/**
 * 주인은 바꿀 수 없으므로 다른 사용자가 주인인 에이전트가 필요한 검사는 새 사용자를 더하고 그 사용자의 기본 에이전트를 쓴다.
 * 돌려주는 세션으로 바꾸면 그 사용자로 보인다. 관리자 세션으로 돌아온 상태에서 끝난다.
 */
async function ownedAgent(
  context: BrowserContext,
  page: Page,
  testInfo: TestInfo,
): Promise<{ code: string; owner: { email: string; name: string } }> {
  const owner = isolatedUser(testInfo, "tools-owner");
  const profile = owner.email.split("@")[0];
  const added = await page.request.post("/api/admin/people", {
    data: {
      email: owner.email,
      displayName: owner.name,
      hermesProfile: profile,
    },
  });
  expect(
    added.ok(),
    `사람을 더하지 못했다: ${added.status()} ${await added.text()}`,
  ).toBeTruthy();
  await setSession(context, owner);
  expect((await page.request.get("/api/me")).ok()).toBeTruthy();
  await setSession(context, ADMIN);
  const listed = (await (
    await page.request.get("/api/admin/agents")
  ).json()) as {
    code: string;
    hermesProfile: string;
  }[];
  const found = listed.find((agent) => agent.hermesProfile === profile);
  expect(found, "새 사용자의 기본 에이전트를 찾지 못했다").toBeTruthy();
  const { code } = found as { code: string };
  await waitForDefaultTools(page, code);
  return { code, owner };
}

/**
 * 서버는 에이전트를 만든 응답을 보낸 뒤 요청 밖에서 기본 도구를 켠다. 셸 계열은 그 쓰기에만 있으므로 켜진 것을 보고 쓰기가 끝난
 * 것을 안다. 기다리지 않고 도구를 끄면 뒤늦은 쓰기가 다시 켠다.
 */
async function waitForDefaultTools(page: Page, code: string) {
  await expect
    .poll(
      async () => {
        const response = await page.request.get(
          `/api/admin/agents/${code}/tools`,
        );
        expect(response.status()).toBe(200);
        return ((await response.json()) as AgentToolsView).shellOrFileEnabled;
      },
      { message: "새 에이전트의 기본 도구가 켜지지 않았다", timeout: 15_000 },
    )
    .toBe(true);
}

/**
 * 기본 도구 쓰기는 도구를 켠 뒤에도 커밋할 때까지 에이전트 행을 잠근다. 그 사이의 `AGENT_BUSY` 만 다시 보내고, 다른 응답은 그대로
 * 돌려줘 부르는 쪽이 실패로 다룬다.
 */
async function sendUnlessBusy(
  send: () => Promise<APIResponse>,
): Promise<APIResponse> {
  let response: APIResponse | undefined;
  await expect
    .poll(
      async () => {
        response = await send();
        return (
          response.status() === 409 &&
          ((await response.json()) as { code: string }).code === "AGENT_BUSY"
        );
      },
      { message: "에이전트의 잠금이 풀리지 않았다" },
    )
    .toBe(false);
  return response!;
}

async function makePrivate(page: Page, code: string) {
  const response = await sendUnlessBusy(() =>
    page.request.patch(`/api/admin/agents/${code}`, {
      data: { enabled: true, visibility: "PRIVATE" },
    }),
  );
  if (!response.ok())
    throw new Error(
      `에이전트를 비공개로 바꾸지 못했다: ${response.status()} ${await response.text()}`,
    );
}

async function disableConfigurableTools(page: Page, code: string) {
  const response = await sendUnlessBusy(() =>
    page.request.put(`/api/admin/agents/${code}/tools`, {
      data: { enabled: [] },
    }),
  );
  expect(
    response.ok(),
    `도구를 끄지 못했다: ${response.status()} ${await response.text()}`,
  ).toBeTruthy();
}

test("주인이 web 도구와 명령 실행 도구를 확인 창 없이 켜고, 관리자 도구는 까닭과 함께 누를 수 없다", async ({
  context,
  page,
}, testInfo) => {
  const { code, owner } = await ownedAgent(context, page, testInfo);
  await makePrivate(page, code);
  await disableConfigurableTools(page, code);
  await setSession(context, owner);
  try {
    await page.goto(`/agents/${code}`);
    const web = toolRow(page, "웹 검색");
    await expect(web.getByRole("switch")).toHaveAttribute(
      "aria-checked",
      "false",
    );
    await web.getByRole("switch").click();
    await expect(web.getByRole("switch")).toHaveAttribute(
      "aria-checked",
      "true",
    );

    await page.reload();
    await expect(toolRow(page, "웹 검색").getByRole("switch")).toHaveAttribute(
      "aria-checked",
      "true",
    );
    const terminal = toolRow(page, "명령 실행");
    await terminal.getByRole("switch").click();
    await expect(terminal.getByRole("switch")).toHaveAttribute(
      "aria-checked",
      "true",
    );
    await expect(page.getByRole("alertdialog")).toHaveCount(0);
    await terminal.getByRole("switch").click();
    await expect(terminal.getByRole("switch")).toHaveAttribute(
      "aria-checked",
      "false",
    );
    await expect(toolRow(page, "브라우저").getByRole("switch")).toBeDisabled();
    await expect(
      toolRow(page, "브라우저").getByText(
        "다른 사람의 데이터에 닿아 관리자만 켤 수 있어요",
      ),
    ).toBeVisible();
  } finally {
    await setSession(context, ADMIN);
    await disableConfigurableTools(page, code);
  }
});

test("관리자가 브라우저 도구를 켤 때 확인 창을 거친다", async ({
  page,
  agentCode,
}) => {
  await page.goto(`/agents/${agentCode}`);
  const browser = toolRow(page, "브라우저");
  await expect(browser.getByRole("switch")).toHaveAttribute(
    "aria-checked",
    "false",
  );
  await browser.getByRole("switch").click();

  const dialog = page.getByRole("alertdialog", {
    name: "브라우저 도구 켜기",
  });
  await expect(dialog).toBeVisible();
  await expect(
    dialog.getByText("이 도구는 웹 브라우저를 조작할 수 있어요.", {
      exact: false,
    }),
  ).toBeVisible();
  await dialog.getByRole("button", { name: "켜기" }).click();
  await expect(browser.getByRole("switch")).toHaveAttribute(
    "aria-checked",
    "true",
  );

  await browser.getByRole("switch").click();
  await expect(browser.getByRole("switch")).toHaveAttribute(
    "aria-checked",
    "false",
  );
});

test("관리자는 다른 주인의 비공개 에이전트 도구를 관리자 경로로 고친다 @both", async ({
  context,
  page,
}, testInfo) => {
  const { code } = await ownedAgent(context, page, testInfo);
  await makePrivate(page, code);
  await disableConfigurableTools(page, code);
  try {
    await page.goto(`/admin/agents/${code}`);
    const terminal = toolRow(page, "명령 실행");
    const response = page.waitForResponse(
      (candidate) =>
        candidate
          .url()
          .endsWith(`/api/admin/agents/${code}/tools/terminal/enabled`) &&
        candidate.request().method() === "PUT",
    );
    await terminal.getByRole("switch").click();
    expect((await response).ok()).toBeTruthy();
    await expect(terminal.getByRole("switch")).toHaveAttribute(
      "aria-checked",
      "true",
    );
  } finally {
    await disableConfigurableTools(page, code);
  }
});

test("그룹 공개 에이전트를 읽는 사용자는 성격만 보고 도구 절은 보지 못한다 @both", async ({
  context,
  page,
  agentCode,
}) => {
  await setSession(context, {
    email: "member@example.com",
    name: "가족 사용자",
  });
  expect((await page.request.get("/api/me")).ok()).toBeTruthy();
  await setSession(context, ADMIN);
  await setAgentVisibility(agentCode, "GROUP");
  await setSession(context, {
    email: "member@example.com",
    name: "가족 사용자",
  });
  await page.goto(`/agents/${agentCode}`);
  await expect(
    page.getByRole("textbox", { name: `${AGENT_NAME} 성격` }),
  ).toBeVisible();
  await expect(toolsSection(page)).toHaveCount(0);
});

test("그룹 공개 에이전트에서는 셸 계열은 켤 수 있고 브라우저와 컴퓨터 조작은 누를 수 없다 @both", async ({
  page,
  agentCode,
}) => {
  await setAgentVisibility(agentCode, "GROUP");
  await page.goto(`/agents/${agentCode}`);
  // 셸 계열은 그룹 공개면 에이전트 전용 실행 공간에서 돈다.
  for (const label of ["명령 실행", "파일", "코드 실행"]) {
    const row = toolRow(page, label);
    await expect(row.getByRole("switch")).toBeEnabled();
    await expect(
      row.getByText("그룹 공개 에이전트에는 켤 수 없어요"),
    ).toHaveCount(0);
  }
  for (const label of ["브라우저", "컴퓨터 조작"]) {
    const row = toolRow(page, label);
    await expect(row.getByRole("switch")).toHaveAttribute(
      "aria-checked",
      "false",
    );
    await expect(row.getByRole("switch")).toBeDisabled();
    await expect(
      row.getByText("그룹 공개 에이전트에는 켤 수 없어요"),
    ).toBeVisible();
  }
});

test("오래 열어 둔 화면에서 다른 도구를 켜도 그사이 끈 도구가 다시 켜지지 않는다", async ({
  page,
  agentCode,
}) => {
  const saveAll = (enabled: string[]) =>
    sendUnlessBusy(() =>
      page.request.put(`/api/admin/agents/${agentCode}/tools`, {
        data: { enabled },
      }),
    );
  expect((await saveAll(["terminal"])).status()).toBe(200);
  await page.goto(`/agents/${agentCode}`);
  const terminal = toolRow(page, "명령 실행").getByRole("switch");
  await expect(terminal).toHaveAttribute("aria-checked", "true");
  // 다른 탭에서 셸을 끈다.
  expect((await saveAll([])).status()).toBe(200);

  const web = toolRow(page, "웹 검색").getByRole("switch");
  await web.click();
  await expect(web).toHaveAttribute("aria-checked", "true");
  await expect(web).toBeEnabled();
  await expect(terminal).toHaveAttribute("aria-checked", "false");
  const stored = (await (
    await page.request.get(`/api/admin/agents/${agentCode}/tools`)
  ).json()) as AgentToolsView;
  expect(
    stored.toolsets.filter((tool) => tool.enabled).map((tool) => tool.name),
  ).toEqual(["web"]);
});

test("저장 뒤 도구가 빠지면 다시 읽은 상태와 안내를 보인다", async ({
  page,
  agentCode,
}) => {
  const refreshed = {
    toolsets: [
      {
        name: "web",
        label: "Web",
        description: "웹을 검색한다",
        tier: "OWNER",
        enabled: false,
        editable: true,
        requiresPrivate: false,
      },
      {
        name: "terminal",
        label: "Terminal",
        description: "명령을 실행한다",
        tier: "ADMIN",
        enabled: false,
        editable: true,
        requiresPrivate: true,
      },
    ],
    unclassifiedEnabled: ["profile-only-tool"],
    shellOrFileEnabled: false,
    skillsEnabled: false,
  };
  let failed = false;
  await page.route(`**/api/agents/${agentCode}/tools**`, async (route) => {
    if (route.request().method() === "PUT") {
      failed = true;
      return route.fulfill({
        status: 502,
        contentType: "application/json",
        body: JSON.stringify({
          code: "AGENT_TOOLS_NOT_APPLIED",
          message: "Hermes did not apply the requested toolsets",
          missingToolsets: ["web"],
        }),
      });
    }
    if (route.request().method() === "GET" && failed) {
      return route.fulfill({
        status: 200,
        contentType: "application/json",
        body: JSON.stringify(refreshed),
      });
    }
    return route.continue();
  });

  await page.goto(`/agents/${agentCode}`);
  const web = toolRow(page, "웹 검색");
  await web.getByRole("switch").click();
  await expect(web.getByRole("switch")).toHaveAttribute(
    "aria-checked",
    "false",
  );
  await expect(
    web.getByText("이 도구를 켜지 못했어요. 관리자에게 알려 주세요."),
  ).toBeVisible();
  // 표에 없는 도구 안내는 관리자 영역에서만 보인다. 일반 화면에서는 일반 사용자가 할 일이 없다.
  await expect(
    toolsSection(page).getByText(
      "표에 없는 도구가 켜져 있어요. 관리자에게 알려 주세요.",
    ),
  ).toHaveCount(0);
});

test("저장하는 동안 누른 도구에만 저장 중 표시를 한다", async ({
  page,
  agentCode,
}) => {
  let release = () => {};
  const held = new Promise<void>((resolve) => {
    release = resolve;
  });
  await page.route(`**/api/agents/${agentCode}/tools**`, async (route) => {
    if (route.request().method() === "PUT") await held;
    await route.continue();
  });

  await page.goto(`/agents/${agentCode}`);
  const web = toolRow(page, "웹 검색");
  await web.getByRole("switch").click();
  try {
    await expect(web.getByRole("switch")).toHaveAttribute("aria-busy", "true");
    const vision = toolRow(page, "사진 보기").getByRole("switch");
    await expect(vision).toBeVisible();
    await expect(vision).toHaveAttribute("aria-checked", "false");
    await expect(vision).toBeDisabled();
  } finally {
    release();
  }
  await expect(web.getByRole("switch")).toHaveAttribute("aria-checked", "true");
});

test("스위치를 Space 로 켜고 끈다 @both", async ({ page, agentCode }) => {
  await page.goto(`/agents/${agentCode}`);
  const web = toolRow(page, "웹 검색").getByRole("switch", {
    name: "웹 검색 도구",
  });
  await expect(web).toHaveAttribute("aria-checked", "false");
  await web.focus();
  await expect(web).toBeFocused();
  await page.keyboard.press("Space");
  await expect(web).toHaveAttribute("aria-checked", "true");
  // 저장이 끝나 잠금이 풀린 뒤에 다시 누른다.
  await expect(web).toBeEnabled();
  await web.focus();
  await page.keyboard.press("Space");
  await expect(web).toHaveAttribute("aria-checked", "false");
  await expect(web).toBeEnabled();

  // 그룹 공개 에이전트에서는 브라우저 스위치가 잠긴다. 잠긴 스위치는 눌러도 바뀌지 않고 확인 창도 뜨지 않는다.
  await setAgentVisibility(agentCode, "GROUP");
  await page.reload();
  const browser = toolRow(page, "브라우저").getByRole("switch");
  await expect(browser).toBeDisabled();
  await expect(browser).toHaveAttribute("aria-checked", "false");
  await browser.click({ force: true });
  await browser.dispatchEvent("click");
  await expect(page.getByRole("alertdialog")).toHaveCount(0);
  await expect(browser).toHaveAttribute("aria-checked", "false");
  await page.reload();
  await expect(toolRow(page, "브라우저").getByRole("switch")).toHaveAttribute(
    "aria-checked",
    "false",
  );
});
