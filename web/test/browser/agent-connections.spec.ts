import {
  connectDemoConnector,
  disconnectDemoConnector,
  expect,
  setSession,
  test,
} from "./fixtures.ts";
import { TEST_EMAIL } from "./settings.ts";
import { BINDING_POLL_MS } from "../../packages/shared/src/lib/binding-poll.ts";
import type { AgentToolsView } from "../../packages/shared/src/lib/agent.ts";
import type { CatalogToolset } from "../../packages/shared/src/lib/toolset-catalog.ts";
import type {
  BrowserContext,
  Page,
} from "../../node_modules/@playwright/test/index.js";

/**
 * 에이전트 상세의 「이 에이전트가 쓰는 연결」 에서 연결을 붙이고 떼는 흐름을 본다.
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
  const view = (await (
    await page.request.get(`/api/agents/${code}/tools`)
  ).json()) as AgentToolsView;
  const shell = ["terminal", "file", "code_execution"];
  const response = await page.request.put(`/api/agents/${code}/tools`, {
    data: {
      enabled: view.toolsets
        .filter((tool) => tool.enabled && !shell.includes(tool.name))
        .map((tool) => tool.name),
    },
  });
  expect(
    response.ok(),
    `셸 계열을 끄지 못했다: ${response.status()}`,
  ).toBeTruthy();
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

test("붙이기나 자동 반영이 실패하거나 재시작을 기다리는 연결은 그 상태를 알린다", async ({
  page,
}) => {
  await test.step("붙이기가 실패해도 서버에 남은 바인딩을 다시 읽어 보인다", async () => {
    const code = await createAgent(page);
    // 서버는 바인딩을 만들었지만 응답이 실패로 온 경우를 흉내 낸다. 대시보드가 실패해 붙이는 중으로 남는 경우가 이렇게 보인다.
    await page.route(
      `**/api/agents/${code}/connections/demo-notes`,
      async (route) => {
        if (route.request().method() !== "PUT") {
          await route.fallback();
          return;
        }
        const response = await route.fetch();
        expect(response.ok(), "실제 붙이기는 성공해야 한다").toBeTruthy();
        await route.fulfill({
          status: 502,
          json: { code: "CONNECTOR_OPERATION_FAILED", message: "실패" },
        });
      },
    );
    await page.goto(`/agents/${code}`);

    const row = section(page).getByTestId("agent-connection");
    await row.getByRole("button", { name: "붙이기" }).click();
    const dialog = page.getByRole("alertdialog", {
      name: `${TITLE} 연결을 붙일까요?`,
    });
    await dialog.getByRole("button", { name: "붙이기" }).click();
    await expect(dialog.getByRole("alert")).toHaveText(
      "연결을 마치지 못했어요.",
    );
    await dialog.getByRole("button", { name: "취소" }).click();
    await expect(dialog).toBeHidden();

    await expect(row.getByTestId("agent-connection-state")).toHaveText(
      "붙이는 중",
    );
    await expect(row.getByRole("button", { name: "떼기" })).toBeVisible();
    await expect(row).toContainText("몇 분 안에 자동으로 반영돼요.");
  });

  for (const restartRequired of [false, true]) {
    await test.step(`READY 바인딩의 사용 안내는 재시작 대기 ${restartRequired}를 먼저 따른다`, async () => {
      await page.unrouteAll({ behavior: "ignoreErrors" });
      const code = await createAgent(page);
      await page.route(
        `**/api/agents/${code}/connections/demo-notes`,
        async (route) => {
          if (route.request().method() !== "PUT") {
            await route.fallback();
            return;
          }
          const response = await route.fetch();
          const view = await response.json();
          await route.fulfill({
            response,
            json: { ...view, status: "READY", restartRequired },
          });
        },
      );
      await page.goto(`/agents/${code}`);
      const row = section(page).getByTestId("agent-connection");
      await row.getByRole("button", { name: "붙이기" }).click();
      await page
        .getByRole("alertdialog")
        .getByRole("button", { name: "붙이기" })
        .click();
      await expect(row).toContainText(
        restartRequired
          ? "자동으로 반영하고 있어요. 대화가 없는 틈에 반영돼서 조금 걸릴 수 있어요."
          : "바로 쓸 수 있어요.",
      );
      await expect(row).not.toContainText("관리자가 반영을 확인하면");
      await expect(row.getByTestId("agent-connection-state")).toHaveText(
        restartRequired ? "붙이는 중" : "붙음",
      );
      await row.getByRole("button", { name: "떼기" }).focus();
      await row.getByRole("button", { name: "떼기" }).press("Enter");
      await expect(row.getByTestId("agent-connection-state")).toHaveText(
        "붙지 않음",
      );
      await expect(row).not.toContainText("쓸 수 있어요.");
    });
  }

  await test.step("첫 설치가 멈춘 바인딩은 연결 화면으로 안내하고 그 화면의 배지도 붙이지 못함이다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    const code = await createAgent(page);
    const stalled = {
      status: "PENDING",
      restartRequired: false,
      applyFailed: false,
      installStalled: true,
    };
    await page.route(
      `**/api/agents/${code}/connections/demo-notes`,
      async (route) => {
        if (route.request().method() !== "PUT") return route.fallback();
        const response = await route.fetch();
        await route.fulfill({
          response,
          json: { ...(await response.json()), ...stalled },
        });
      },
    );
    await page.route("**/api/connections/demo-notes", async (route) => {
      if (route.request().method() !== "GET") return route.fallback();
      const response = await route.fetch();
      const body = (await response.json()) as { bindings: object[] };
      await route.fulfill({
        response,
        json: {
          ...body,
          bindings: body.bindings.map((item) => ({ ...item, ...stalled })),
        },
      });
    });
    await page.goto(`/agents/${code}`);
    const row = section(page).getByTestId("agent-connection");
    await row.getByRole("button", { name: "붙이기" }).click();
    await page
      .getByRole("alertdialog")
      .getByRole("button", { name: "붙이기" })
      .click();
    await expect(row).toContainText(
      "붙이지 못했어요. 연결 화면에서 「연결 다시 확인」 을 눌러 주세요.",
    );
    await expect(row).not.toContainText("몇 분 안에");
    await expect(row.getByTestId("agent-connection-state")).toHaveText(
      "붙이지 못함",
    );

    await row.getByRole("link", { name: "연결 화면" }).click();
    await expect(page).toHaveURL(/\/connections\/demo-notes$/);
    // 앞 단계의 에이전트에도 붙어 있어 줄이 여럿이다. 모두 멈춘 상태로 바꿔 두었다.
    await expect(page.getByTestId("connection-binding").first()).toContainText(
      "붙이지 못함",
    );
    await expect(
      page.getByRole("button", { name: "연결 다시 확인" }),
    ).toBeVisible();
  });

  await test.step("자동 반영이 실패한 바인딩은 실패를 알리고 반영 실패로 보인다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    const code = await createAgent(page);
    await page.route(
      `**/api/agents/${code}/connections/demo-notes`,
      async (route) => {
        if (route.request().method() !== "PUT") {
          await route.fallback();
          return;
        }
        const response = await route.fetch();
        const view = await response.json();
        await route.fulfill({
          response,
          json: {
            ...view,
            status: "PENDING",
            restartRequired: false,
            applyFailed: true,
          },
        });
      },
    );
    await page.goto(`/agents/${code}`);
    const row = section(page).getByTestId("agent-connection");
    await row.getByRole("button", { name: "붙이기" }).click();
    await page
      .getByRole("alertdialog")
      .getByRole("button", { name: "붙이기" })
      .click();
    await expect(row).toContainText("반영하지 못했어요. 관리자에게 알렸어요.");
    await expect(row).not.toContainText("몇 분 안에");
    await expect(row.getByTestId("agent-connection-state")).toHaveText(
      "반영 실패",
    );
  });
});

test("에이전트에 연결을 붙이고 떼며 붙일 수 없는 연결은 까닭을 보인다 @both", async ({
  page,
}) => {
  await test.step("비공개 에이전트에 연결을 붙이면 위험을 알리고 붙이는 중이 되며 떼면 붙지 않음이 된다", async () => {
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
    await expect(
      section(page).getByTestId("agent-connection-state"),
    ).toHaveText("붙이는 중");
    await page.goto("/connections/demo-notes");
    const bound = page.getByTestId("connection-binding");
    await expect(bound).toHaveCount(1);
    await expect(bound).toContainText(NAME);
    await expect(bound).toContainText("붙이는 중");

    await page.goto(`/agents/${code}`);
    await section(page).getByRole("button", { name: "떼기" }).click();
    await expect(
      section(page).getByTestId("agent-connection-state"),
    ).toHaveText("붙지 않음");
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

  await test.step("그룹 공개 에이전트에는 붙이기 단추 대신 까닭이 보인다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    const code = await createAgent(page, "GROUP");
    await page.goto(`/agents/${code}`);

    await expect(section(page)).toContainText(
      "비공개 에이전트에만 붙일 수 있어요.",
    );
    await expect(section(page).getByTestId("agent-connection")).toContainText(
      TITLE,
    );
    await expect(
      section(page).getByRole("button", { name: "붙이기" }),
    ).toHaveCount(0);
  });

  await test.step("없앤 플러그인의 연결은 반영 실패 대신 쓸 수 없다고 알리고 떼기만 된다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    const code = await createAgent(page);
    // 없앤 플러그인은 대역 목록에 둘 수 없다. 붙인 응답만 없앤 플러그인의 것으로 바꾸고 떼기는 서버로 보낸다.
    await page.route(
      `**/api/agents/${code}/connections/demo-notes`,
      async (route) => {
        if (route.request().method() !== "PUT") {
          await route.fallback();
          return;
        }
        const response = await route.fetch();
        const view = await response.json();
        await route.fulfill({
          response,
          json: {
            ...view,
            status: "PENDING",
            restartRequired: false,
            applyFailed: true,
            removed: true,
            skippedSkills: [{ name: "demo-runner", reasons: ["terminal_off"] }],
          },
        });
      },
    );
    await page.goto(`/agents/${code}`);
    const row = section(page).getByTestId("agent-connection");
    await row.getByRole("button", { name: "붙이기" }).click();
    await page
      .getByRole("alertdialog")
      .getByRole("button", { name: "붙이기" })
      .click();
    await expect(row).toContainText("지금은 쓸 수 없어요.");
    await expect(row).not.toContainText("반영하지 못했어요");
    await expect(row.getByTestId("agent-connection-state")).toHaveText(
      "쓸 수 없음",
    );
    await expect(row.getByTestId("agent-connection-skipped-skill")).toHaveCount(
      0,
    );
    await expect(row.getByRole("button")).toHaveText(["떼기"]);

    await row.getByRole("button", { name: "떼기" }).click();
    await expect(row.getByTestId("agent-connection-state")).toHaveText(
      "붙지 않음",
    );
    await expect(row).toContainText("지금은 쓸 수 없어요.");
    await expect(row.getByRole("button")).toHaveCount(0);
  });
});

test("연결 아래에 설치되지 않은 스킬과 도구 조회 실패를 알린다", async ({
  page,
  hermes,
}) => {
  await test.step("설치되지 않은 에이전트용 스킬은 연결 아래에 이름과 고치는 방법이 보이고 떼면 사라진다", async () => {
    const code = await createAgent(page);
    // 가짜 대시보드는 에이전트용 스킬을 내지 않는다. Control Plane 응답에 빠진 스킬을 더해 화면이 그리는 것만 본다.
    const skills = ["demo-runner", "demo-report", "demo-tool"];
    const skippedSkills = [
      { name: "demo-runner", reasons: ["terminal_off"] },
      { name: "demo-report", reasons: ["name_taken", "sandbox_env_missing"] },
      { name: "demo-tool", reasons: ["terminal_off", "sandbox_unregistered"] },
    ];
    const withSkipped = (view: { bound: boolean }) =>
      view.bound ? { ...view, skills, skippedSkills } : { ...view, skills };
    await page.route(
      `**/api/agents/${code}/connections/demo-notes`,
      async (route) => {
        if (route.request().method() !== "PUT") {
          await route.fallback();
          return;
        }
        const response = await route.fetch();
        await route.fulfill({
          response,
          json: withSkipped(await response.json()),
        });
      },
    );
    await page.route(`**/api/agents/${code}/connections`, async (route) => {
      const response = await route.fetch();
      const body = (await response.json()) as {
        connections: { bound: boolean }[];
      };
      await route.fulfill({
        response,
        json: { ...body, connections: body.connections.map(withSkipped) },
      });
    });
    await page.goto(`/agents/${code}`);

    const row = section(page).getByTestId("agent-connection");
    await expect(row.getByTestId("agent-connection-skipped-skill")).toHaveCount(
      0,
    );
    await row.getByRole("button", { name: "붙이기" }).click();
    await page
      .getByRole("alertdialog", { name: `${TITLE} 연결을 붙일까요?` })
      .getByRole("button", { name: "붙이기" })
      .click();

    const skipped = row.getByTestId("agent-connection-skipped-skill");
    await expect(skipped).toHaveCount(3);
    await expect(skipped.nth(0)).toContainText(
      "demo-runner 스킬은 함께 설치되지 않았어요.",
    );
    await expect(skipped.nth(0)).toContainText(
      "터미널을 켜면 잠시 뒤 함께 설치돼요.",
    );
    await expect(skipped.nth(1)).toContainText(
      "같은 이름의 스킬이 이미 있어요. 그 스킬의 이름을 바꾸거나 지우면 함께 설치돼요.",
    );
    await expect(skipped.nth(1)).toContainText(
      "이 에이전트에는 이 스킬을 돌릴 실행 환경이 없어요. 관리자에게 문의해 주세요.",
    );
    await expect(skipped.nth(2)).toContainText(
      "이 에이전트에는 이 스킬을 돌릴 실행 환경이 없어요. 관리자에게 문의해 주세요.",
    );
    await expect(skipped.nth(2)).not.toContainText("터미널을 켜면");
    // 설치될 스킬이 하나도 없으니 스킬 도구를 켜라는 안내는 없다.
    await expect(row).not.toContainText("지침을 쓰려면 스킬 도구를 켜세요.");

    await section(page).getByRole("button", { name: "떼기" }).click();
    await expect(row.getByTestId("agent-connection-state")).toHaveText(
      "붙지 않음",
    );
    await expect(row.getByTestId("agent-connection-skipped-skill")).toHaveCount(
      0,
    );
  });

  await test.step("도구 조회 실패에는 붙이기 위험을 알리고 다시 읽어 꺼짐을 확인하면 경고를 거둔다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    const code = await createAgent(page);
    await disableShellTools(page, code);
    await hermes.setReadinessOutage("unavailable");
    try {
      await page.goto(`/agents/${code}`);
      await expect(
        page.getByRole("region", { name: "도구" }).getByRole("alert"),
      ).toBeVisible();
      const row = section(page).getByTestId("agent-connection");
      const dialog = page.getByRole("alertdialog", {
        name: `${TITLE} 연결을 붙일까요?`,
      });
      await row.getByRole("button", { name: "붙이기" }).click();
      await expect(dialog.getByText(SHELL_RISK_MESSAGE)).toBeVisible();
      await dialog.getByRole("button", { name: "취소" }).click();

      await hermes.setReadinessOutage(undefined);
      await page.reload();
      await expect(
        page.getByRole("region", { name: "도구" }).getByRole("alert"),
      ).toHaveCount(0);
      await row.getByRole("button", { name: "붙이기" }).click();
      await expect(dialog).toBeVisible();
      await expect(dialog.getByText(SHELL_RISK_MESSAGE)).toHaveCount(0);
      await dialog.getByRole("button", { name: "취소" }).click();
    } finally {
      await hermes.setReadinessOutage(undefined);
    }
  });
});

test("셸 도구와 연결을 함께 쓰면 붙일 때 그 위험을 알리고, 도구는 확인 창 없이 켠다", async ({
  context,
  page,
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
    await page.goto(`/agents/${code}`);
    const row = section(page).getByTestId("agent-connection");
    const bindDialog = page.getByRole("alertdialog", {
      name: `${TITLE} 연결을 붙일까요?`,
    });

    // 셸 도구가 꺼져 있으면 붙이기 확인 창이 셸 위험을 알리지 않는다.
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

test("새로 고치지 않아도 연결의 반영을 다시 읽고 낡은 목록이 뗀 연결을 되살리지 않는다", async ({
  page,
}) => {
  await test.step("붙인 뒤 서버가 반영을 마치면 새로 고치지 않아도 붙음으로 바뀐다", async () => {
    await page.clock.install();
    const code = await createAgent(page);
    // 반영 예정 시각이 지나 Control Plane 이 바인딩을 READY 로 바꾼 것을 흉내 낸다. 바꾸기 전에는 실제 응답을 그대로 둔다.
    let applied = false;
    let reads = 0;
    await page.route(`**/api/agents/${code}/connections`, async (route) => {
      if (route.request().method() !== "GET") return route.fallback();
      reads += 1;
      const response = await route.fetch();
      if (!applied) return route.fulfill({ response });
      const list = await response.json();
      return route.fulfill({
        response,
        json: {
          ...list,
          connections: list.connections.map((view: { bound: boolean }) =>
            view.bound ? { ...view, status: "READY" } : view,
          ),
        },
      });
    });
    await page.goto(`/agents/${code}`);

    const row = section(page).getByTestId("agent-connection");
    await row.getByRole("button", { name: "붙이기" }).click();
    await page
      .getByRole("alertdialog")
      .getByRole("button", { name: "붙이기" })
      .click();
    await expect(row.getByTestId("agent-connection-state")).toHaveText(
      "붙이는 중",
    );

    applied = true;
    await page.clock.runFor(BINDING_POLL_MS);
    await expect(row.getByTestId("agent-connection-state")).toHaveText("붙음");
    await expect(row).toContainText("바로 쓸 수 있어요.");

    // 끝난 뒤에는 더 읽지 않는다.
    const settled = reads;
    await page.clock.runFor(BINDING_POLL_MS * 3);
    expect(reads).toBe(settled);
  });

  await test.step("다시 읽는 사이 뗀 연결을 늦게 온 낡은 목록이 되살리지 않는다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    await page.clock.install();
    const code = await createAgent(page);
    // 다시 읽기 응답을 붙들어 두고, 그 사이 뗀 뒤에 풀어 준다. 붙들린 응답은 떼기 전의 낡은 목록이다.
    let release: () => void = () => {};
    let hold = false;
    let held: Promise<void> | null = null;
    await page.route(`**/api/agents/${code}/connections`, async (route) => {
      if (route.request().method() !== "GET" || !hold) return route.fallback();
      hold = false;
      const response = await route.fetch();
      held = new Promise<void>((resolve) => (release = resolve));
      await held;
      return route.fulfill({ response });
    });
    await page.goto(`/agents/${code}`);

    const row = section(page).getByTestId("agent-connection");
    await row.getByRole("button", { name: "붙이기" }).click();
    await page
      .getByRole("alertdialog")
      .getByRole("button", { name: "붙이기" })
      .click();
    await expect(row.getByTestId("agent-connection-state")).toHaveText(
      "붙이는 중",
    );

    hold = true;
    await page.clock.runFor(BINDING_POLL_MS);
    await expect.poll(() => held !== null).toBe(true);
    await row.getByRole("button", { name: "떼기" }).click();
    await expect(row.getByTestId("agent-connection-state")).toHaveText(
      "붙지 않음",
    );
    release();
    await page.clock.runFor(BINDING_POLL_MS);
    await expect(row.getByTestId("agent-connection-state")).toHaveText(
      "붙지 않음",
    );
  });
});
