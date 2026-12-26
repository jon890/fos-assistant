import {
  connectDemoConnector,
  disconnectDemoConnector,
  expect,
  setSession,
  test,
} from "./fixtures.ts";
import { TEST_EMAIL } from "./settings.ts";
import type { AgentToolsView } from "../../packages/shared/src/lib/agent.ts";
import type { CatalogToolset } from "../../packages/shared/src/lib/toolset-catalog.ts";
import type {
  BrowserContext,
  Page,
} from "../../node_modules/@playwright/test/index.js";

/**
 * 에이전트 상세의 「이 에이전트가 쓰는 연결」 에서 연결을 붙이고 떼는 흐름을 실제 서버로 본다. 상태마다 보이는 글과 단추, 다시 읽는 때는
 * `test/node/agent-connections-section.test.ts` 가 본다.
 *
 * <p>mobile 과 desktop 이 같은 Control Plane 을 함께 쓰므로 project 마다 다른 사용자로 로그인한다. 검사마다 시험 플러그인을
 * 연결하고, 끝나면 만든 에이전트를 지운 뒤 연결을 해제한다. 그룹에 공개한 에이전트가 남으면 그룹 공개 에이전트가 하나라고
 * 가정하는 다른 검사가 어긋난다.
 */

const NAME = "연결 쓰는 비서";
const TITLE = "검사용 메모";
/** 셸과 파일 도구가 켜진 에이전트에 연결을 붙일 때 붙이기 확인 창이 더 알리는 글이다. */
const SHELL_RISK_MESSAGE =
  "셸이 켜진 에이전트는 실행 공간 안에서 읽은 내용을 인터넷으로 보낼 수 있어요.";

function ownerOf(projectName: string) {
  return {
    email: `connections-${projectName}@example.com`,
    name: "연결 붙이는 사용자",
  };
}

async function loginAs(
  context: BrowserContext,
  page: Page,
  user: { email: string; name: string },
) {
  await setSession(context, user);
  expect((await page.request.get("/api/me")).ok()).toBeTruthy();
}

async function createAgent(page: Page, visibility?: "GROUP"): Promise<string> {
  const response = await page.request.post("/api/agents", {
    data: { name: NAME, visibility },
  });
  expect(response.status()).toBe(201);
  return ((await response.json()) as { code: string }).code;
}

/**
 * 새 에이전트는 셸 계열(셸, 파일, 코드 실행)이 켜진 채 만들어진다(open-agent-tools 스펙 REQ1).
 * 셸이 꺼진 에이전트의 붙이기 확인 창을 보려면 주인 API 로 셸 계열만 끈다.
 */
async function disableShellTools(page: Page, code: string) {
  for (const name of ["terminal", "file", "code_execution"]) {
    const response = await page.request.put(
      `/api/agents/${code}/tools/${name}/enabled`,
      { data: { enabled: false } },
    );
    expect(
      response.ok(),
      `${name} 도구를 끄지 못했다: ${response.status()}`,
    ).toBeTruthy();
  }
  const after = (await (
    await page.request.get(`/api/agents/${code}/tools`)
  ).json()) as AgentToolsView;
  expect(after.shellOrFileEnabled, "셸 계열이 꺼지지 않았다").toBe(false);
}

function section(page: Page) {
  return page.getByRole("region", { name: "이 에이전트가 쓰는 연결" });
}

test.beforeEach(async ({ context, page }, testInfo) => {
  const owner = ownerOf(testInfo.project.name);
  await loginAs(context, page, owner);
  await connectDemoConnector(owner.email);
});

test.afterEach(async ({ context, page }, testInfo) => {
  const owner = ownerOf(testInfo.project.name);
  await setSession(context, owner);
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

test("비공개 에이전트에 연결을 붙이면 위험을 알리고 붙이는 중이 되며 떼면 붙지 않음이 된다 @both", async ({
  page,
}) => {
  const code = await createAgent(page);
  await page.goto(`/agents/${code}`);

  const row = section(page).getByTestId("agent-connection");
  await expect(row).toHaveCount(1);
  await expect(row).toContainText(TITLE);
  await expect(row.getByText("도구 4개")).toBeHidden();
  await row.getByTestId("connector-details").locator("summary").click();
  await expect(row.getByText("도구 4개")).toBeVisible();
  const order = await page
    .getByRole("region")
    .evaluateAll((regions) =>
      regions.map((region) => region.getAttribute("aria-label")),
    );
  expect(order.indexOf("이 에이전트가 쓰는 연결")).toBeLessThan(
    order.indexOf("도구"),
  );
  await expect(row.getByTestId("agent-connection-state")).toHaveText(
    "붙지 않음",
  );

  await row.getByRole("button", { name: "붙이기" }).click();
  const dialog = page.getByRole("alertdialog", {
    name: `${TITLE} 연결을 붙일까요?`,
  });
  await expect(
    dialog.getByText(
      "이 에이전트가 이 서비스의 도구를 직접 써요. 명령 실행이나 파일 도구를 함께 쓰면 연결 정보에 접근할 수 있어요. 읽은 내용이 다른 도구를 통해 인터넷으로 나갈 수도 있어요.",
    ),
  ).toBeVisible();
  await dialog.getByRole("button", { name: "붙이기" }).click();
  await expect(dialog).toBeHidden();
  await expect(row).toContainText("몇 분 안에 자동으로 반영돼요.");
  await expect(row.getByTestId("agent-connection-state")).toHaveText(
    "붙이는 중",
  );

  // 새로 읽어도 붙은 채이고, 외부 서비스 연결 화면의 붙인 에이전트 목록에도 이 에이전트가 보인다.
  await page.reload();
  await expect(section(page).getByTestId("agent-connection-state")).toHaveText(
    "붙이는 중",
  );
  await page.goto("/connections/demo-notes");
  const bound = page.getByTestId("connection-binding");
  await expect(bound).toHaveCount(1);
  await expect(bound).toContainText(NAME);
  await expect(bound).toContainText("붙이는 중");

  await page.goto(`/agents/${code}`);
  await section(page).getByRole("button", { name: "떼기" }).click();
  await expect(section(page).getByTestId("agent-connection-state")).toHaveText(
    "붙지 않음",
  );
  await expect(section(page)).not.toContainText(
    "몇 분 안에 자동으로 반영돼요.",
  );
  await expect(section(page)).not.toContainText("바로 쓸 수 있어요.");
  await expect(section(page)).not.toContainText(
    "관리자가 반영을 확인하면 쓸 수 있어요.",
  );
  await expect(
    section(page).getByRole("button", { name: "붙이기" }),
  ).toBeVisible();
  expect(
    await page.evaluate(
      () => document.documentElement.scrollWidth <= window.innerWidth,
    ),
  ).toBe(true);
});

test("셸이 켜졌거나 도구를 읽지 못한 에이전트에 붙일 때 그 위험을 알리고, 도구는 확인 창 없이 켠다", async ({
  context,
  page,
  hermes,
}) => {
  // 도구 숨김을 바꾸려고 관리자로 연다. 관리자가 자기 에이전트에 연결을 붙인다.
  await loginAs(context, page, { email: TEST_EMAIL, name: "브라우저 테스트" });
  const catalogResponse = await page.request.get("/api/admin/toolsets");
  expect(catalogResponse.ok()).toBeTruthy();
  const catalog = (await catalogResponse.json()) as CatalogToolset[];
  const originalHidden = catalog
    .filter((tool) => tool.hidden)
    .map((tool) => tool.name);
  await connectDemoConnector(TEST_EMAIL);
  const code = await createAgent(page);
  try {
    await disableShellTools(page, code);
    const toolsAlert = page
      .getByRole("region", { name: "도구", exact: true })
      .getByRole("alert");
    const row = section(page).getByTestId("agent-connection");
    const bindDialog = page.getByRole("alertdialog", {
      name: `${TITLE} 연결을 붙일까요?`,
    });

    // 도구를 읽지 못하면 셸이 켜졌는지 모르므로 위험을 알린다.
    await hermes.setReadinessOutage("unavailable");
    await page.goto(`/agents/${code}`);
    await expect(toolsAlert).toBeVisible();
    await row.getByRole("button", { name: "붙이기" }).click();
    await expect(bindDialog.getByText(SHELL_RISK_MESSAGE)).toBeVisible();

    // 셸 도구가 꺼져 있으면 붙이기 확인 창이 셸 위험을 알리지 않는다.
    await hermes.setReadinessOutage(undefined);
    await page.reload();
    await expect(toolsAlert).toHaveCount(0);
    await row.getByRole("button", { name: "붙이기" }).click();
    await expect(bindDialog).toBeVisible();
    await expect(bindDialog.getByText(SHELL_RISK_MESSAGE)).toHaveCount(0);
    await bindDialog.getByRole("button", { name: "붙이기" }).click();
    await expect(bindDialog).toBeHidden();

    // 명령 실행 도구는 주인 등급이라 연결이 붙어 있어도 확인 창 없이 켠다.
    const terminal = page
      .getByRole("region", { name: "도구", exact: true })
      .locator("li")
      .filter({ hasText: "명령 실행" });
    await terminal.getByRole("switch").click();
    await expect(page.getByRole("alertdialog")).toHaveCount(0);
    await expect(terminal.getByRole("switch")).toHaveAttribute(
      "aria-checked",
      "true",
    );

    // 선택 목록에서 셸과 스킬을 숨겨도 실제 활성 상태와 연결의 위험 안내는 남는다.
    const enabled = (await (
      await page.request.get(`/api/admin/agents/${code}/tools`)
    ).json()) as AgentToolsView;
    expect(
      (
        await page.request.put(`/api/admin/agents/${code}/tools`, {
          data: {
            enabled: [
              ...new Set([
                ...enabled.toolsets
                  .filter((tool) => tool.enabled)
                  .map((tool) => tool.name),
                "skills",
              ]),
            ],
          },
        })
      ).ok(),
    ).toBeTruthy();
    expect(
      (
        await page.request.put("/api/admin/toolsets", {
          data: {
            hidden: [...new Set([...originalHidden, "terminal", "skills"])],
          },
        })
      ).ok(),
    ).toBeTruthy();
    await page.reload();
    await expect(terminal.getByRole("switch")).toHaveCount(0);
    const hidden = (await (
      await page.request.get(`/api/agents/${code}/tools`)
    ).json()) as AgentToolsView;
    expect(
      hidden.toolsets.some((tool) =>
        ["terminal", "skills"].includes(tool.name),
      ),
    ).toBe(false);
    expect(hidden.shellOrFileEnabled).toBe(true);
    expect(hidden.skillsEnabled).toBe(true);

    // 셸 도구가 켜진 에이전트에 다시 붙이면 붙이기 확인 창이 셸 위험을 알린다.
    await row.getByRole("button", { name: "떼기" }).click();
    await expect(row.getByTestId("agent-connection-state")).toHaveText(
      "붙지 않음",
    );
    await row.getByRole("button", { name: "붙이기" }).click();
    await expect(bindDialog.getByText(SHELL_RISK_MESSAGE)).toBeVisible();
    await bindDialog.getByRole("button", { name: "취소" }).click();
    await expect(bindDialog).toBeHidden();
  } finally {
    await hermes.setReadinessOutage(undefined);
    expect(
      (
        await page.request.put("/api/admin/toolsets", {
          data: { hidden: originalHidden },
        })
      ).ok(),
    ).toBeTruthy();
    const deleted = await page.request.delete(`/api/agents/${code}`);
    expect(
      deleted.status(),
      `검사가 만든 에이전트 ${code} 를 지우지 못했다`,
    ).toBe(204);
    await disconnectDemoConnector(TEST_EMAIL);
  }
});
