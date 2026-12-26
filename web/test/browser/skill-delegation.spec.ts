import type { Page } from "../../node_modules/@playwright/test/index.js";
import {
  connectDemoConnector,
  disconnectDemoConnector,
  expect,
  setSession,
  test,
} from "./fixtures.ts";
import { openStart, clearPrimary, usePrimary } from "./helpers.ts";
import { DEMO_CONNECTOR } from "../../../test/e2e/fake-hermes.ts";

/**
 * 비서 대화의 `/` 목록에서 전문 에이전트의 스킬을 맡긴다(docs/features/chat/assistant-hub/spec.md 의 REQ10, DECISION26).
 *
 * <p>검사마다 사용자를 나누고 비서와 전문 에이전트를 만들어 끝나면 지운다.
 */
const SKILL = "position-recommender";

async function createAgent(page: Page, name: string): Promise<string> {
  const created = await page.request.post("/api/agents", { data: { name } });
  expect(created.status()).toBe(201);
  return ((await created.json()) as { code: string }).code;
}

async function putSkill(page: Page, code: string, name: string) {
  const response = await page.request.put(
    `/api/agents/${code}/skills/${name}`,
    {
      data: {
        skillMd: `---\nname: ${name}\ndescription: 공고를 골라요\n---\n# 공고 고르기\n`,
        files: [],
      },
    },
  );
  expect(
    response.ok(),
    `스킬을 올리지 못했다: ${await response.text()}`,
  ).toBeTruthy();
}

test("/ 목록에 「에이전트 · 스킬」 이 보이고, 골라 보내면 입력창이 비고 질문 아래 맡김 줄과 결과 답이 생긴다", async ({
  page,
  context,
  isolatedMember,
  hermes,
}) => {
  await setSession(context, isolatedMember);
  const chief = await createAgent(page, "맡기기 검사 비서");
  const career = await createAgent(page, "커리어 검사");
  await usePrimary(isolatedMember.email, chief);
  try {
    await putSkill(page, career, SKILL);
    await openStart(page);
    const input = page.getByRole("textbox", { name: "메시지" });

    await input.fill("/커리");
    const option = page
      .getByRole("listbox", { name: "스킬 고르기" })
      .getByRole("option", { name: `/커리어 검사 · ${SKILL}` });
    await expect(option).toBeVisible();
    // 맡길 스킬도 SKILL.md 의 설명을 이름 아래 한 줄로 보인다.
    await expect(option.getByTestId("skill-option-description")).toHaveText(
      "공고를 골라요",
    );
    await input.press("Enter");
    await expect(input).toHaveValue(`/커리어 검사 · ${SKILL} `);
    await input.pressSequentially("이번 주 공고");
    await hermes.holdNextRun();
    await input.press("Enter");

    await expect(input).toHaveValue("");
    await expect(page).toHaveURL(/\/chat\/[0-9a-f-]{36}$/);
    const line = page.getByTestId("mention-line");
    await expect(line).toHaveCount(1);
    await expect(line).toContainText("나 → 커리어 검사에게 맡김");
    await expect(line.getByTestId("mention-status")).toHaveText("진행 중");
    const noAnswer = page.getByTestId("no-answer");
    await expect(noAnswer).toHaveCount(0);
    await expect(page.getByTestId("user-message").last()).toContainText(
      `/커리어 검사 · ${SKILL} 이번 주 공고`,
    );
    await hermes.waitForHeldRun();
    await hermes.releaseHeldRun();
    await expect(page.getByTestId("assistant-message")).toHaveCount(1, {
      timeout: 15_000,
    });
    // 기본 대화에서 기본 비서가 쓴 결과 답은 이름을 그리지 않는다(chat-service-connection spec REQ13).
    await expect(
      page
        .getByTestId("assistant-message")
        .last()
        .getByTestId("answer-agent-name"),
    ).toHaveCount(0);
    await expect(line.getByTestId("mention-status")).toHaveText("끝남");
    await expect(noAnswer).toHaveCount(0);
  } finally {
    await hermes.releaseHeldRun();
    await clearPrimary(isolatedMember.email);
    for (const code of [career, chief]) {
      const removed = await page.request.delete(`/api/agents/${code}`);
      expect(removed.status()).toBe(204);
    }
  }
});

test("맡기기를 받아들이기 전에 다시 눌러도 한 번만 보내고, 답장을 집은 채 보내면 맡기지 않고 칩을 남긴다", async ({
  page,
}, testInfo) => {
  test.skip(
    testInfo.project.name === "mobile",
    "답장은 마우스 사례라 넓은 화면에서 본다",
  );
  const created = await page.request.post("/api/chat", {
    data: { text: `맡기기 중복 검사 ${Date.now()}`, agentCode: "browser" },
  });
  expect(created.ok()).toBeTruthy();
  const { conversationId } = (await created.json()) as {
    conversationId: string;
  };
  // 목록과 맡기기 응답만 바꾼다. 실제 맡기기는 위 검사와 Control Plane 테스트가 본다.
  await page.route("**/api/chat/skill-delegations/targets", (route) =>
    route.fulfill({
      json: [
        {
          agentCode: "career-fake",
          agentName: "커리어",
          skills: [SKILL],
          skillDescriptions: {},
        },
      ],
    }),
  );
  let posts = 0;
  let release = () => {};
  const held = new Promise<void>((resolve) => {
    release = resolve;
  });
  await page.route("**/api/chat/skill-delegations", async (route) => {
    posts += 1;
    await held;
    await route.fulfill({ status: 202, json: {} });
  });
  try {
    await page.goto(`/chat/${conversationId}`);
    const input = page.getByRole("textbox", { name: "메시지" });
    // 맡길 목록을 읽은 뒤에 보낸다. 읽기 전의 글은 보통 보내기로 간다.
    await input.fill("/커리");
    await expect(
      page
        .getByRole("listbox", { name: "스킬 고르기" })
        .getByRole("option", { name: `/커리어 · ${SKILL}` }),
    ).toBeVisible();
    await input.fill(`/커리어 · ${SKILL} 공고`);
    await input.press("Enter");
    await expect.poll(() => posts).toBe(1);
    await input.press("Enter");
    release();
    await expect(input).toHaveValue("");
    expect(posts).toBe(1);

    const answer = page.getByTestId("assistant-message").first();
    await answer.hover();
    await answer.getByRole("button", { name: "답장", exact: true }).click();
    await input.fill(`/커리어 · ${SKILL} 이것도`);
    await input.press("Enter");
    await expect(
      page.getByText(
        "답장은 맡길 때 함께 보낼 수 없어요. 답장을 빼고 보내 주세요.",
      ),
    ).toBeVisible();
    await expect(page.getByTestId("reply-chip")).toBeVisible();
    await expect(input).toHaveValue(`/커리어 · ${SKILL} 이것도`);
    expect(posts).toBe(1);
  } finally {
    release();
    await page.unrouteAll({ behavior: "ignoreErrors" });
  }
});

test("작업 화면의 지시 칸 아래에 /스킬 과 /에이전트 이름 · 스킬 안내가 있다", async ({
  page,
}) => {
  await page.goto("/tasks/new");
  await expect(page.locator("#task-instruction-hint")).toContainText(
    "/에이전트 이름 · 스킬",
  );
});

test("비서 상세의 연결 절은 붙은 서비스를 비서가 직접 쓴다고 알리고 붙이기와 떼기가 없으며 서버도 거절하고, 옛 독립 기능 연결에만 떼기가 있다(스펙 primary-connections REQ4)", async ({
  page,
  context,
  isolatedMember,
}) => {
  await setSession(context, isolatedMember);
  expect((await page.request.get("/api/me")).ok()).toBeTruthy();
  const chief = await createAgent(page, "연결 검사 비서");
  await usePrimary(isolatedMember.email, chief);
  await connectDemoConnector(isolatedMember.email);
  try {
    await page.goto(`/agents/${chief}`);
    const section = page.getByRole("region", {
      name: "이 에이전트가 쓰는 연결",
    });
    await expect(section).toContainText("연결한 서비스는 비서가 직접 써요");
    await expect(section.getByTestId("agent-connection")).toHaveCount(1);
    await expect(
      section.getByRole("button", { name: /붙이기|떼기/ }),
    ).toHaveCount(0);
    await expect(
      section.getByRole("link", { name: "외부 서비스 연결하기" }),
    ).toHaveCount(0);
    const path = `/api/agents/${chief}/connections/${DEMO_CONNECTOR.id}`;
    expect((await page.request.put(path)).status()).toBe(409);
    expect((await page.request.delete(path)).status()).toBe(409);

    // 검사용 플러그인을 비서에 붙은 옛 독립 기능처럼 보이게 한다. 서버는 이때 떼기를 받는다.
    await page.route("**/api/connectors", async (route) => {
      const response = await route.fetch();
      const catalog = (await response.json()) as object[];
      return route.fulfill({
        response,
        json: catalog.map((item) => ({ ...item, needsShell: true })),
      });
    });
    await page.route(`**${path}`, (route) =>
      route.request().method() === "DELETE"
        ? route.fulfill({ status: 204 })
        : route.fallback(),
    );
    await page.reload();
    const row = section.getByTestId("agent-connection");
    await expect(row.getByRole("button")).toHaveText(["떼기"]);
    await row.getByRole("button", { name: "떼기" }).click();
    await expect(row.getByTestId("agent-connection-state")).toHaveText(
      "붙지 않음",
    );
    await expect(row.getByRole("button")).toHaveCount(0);
  } finally {
    await disconnectDemoConnector(isolatedMember.email);
    await clearPrimary(isolatedMember.email);
    const removed = await page.request.delete(`/api/agents/${chief}`);
    expect(removed.status()).toBe(204);
  }
});
