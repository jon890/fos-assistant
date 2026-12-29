import type { Page } from "../../node_modules/@playwright/test/index.js";
import {
  bindDemoConnector,
  connectDemoConnector,
  disconnectDemoConnector,
  expect,
  PERSONA_AGENT_CODE,
  setSession,
  test,
} from "./fixtures.ts";
import {
  openStart,
  openConversationWith,
  restorePrimaries,
} from "./helpers.ts";

/** 스킬을 올려 둘 에이전트다. 스킬 화면 검사가 쓰는 에이전트와 같아 다른 에이전트의 도구 상태를 바꾸지 않는다. */
const SKILL_AGENT_CODE = PERSONA_AGENT_CODE;
const NAME = "weekly-plan";
const OTHER_NAME = "shopping-plan";
const DISABLED_NAME = "weekly-plan-off";

function composer(page: Page) {
  return page.getByRole("textbox", { name: "메시지" });
}

function stopButton(page: Page) {
  return page
    .getByTestId("composer-shell")
    .getByRole("button", { name: "중지" });
}

function skillList(page: Page) {
  return page.getByRole("listbox", { name: "스킬 고르기" });
}

async function putSkill(page: Page, code: string, name: string) {
  const response = await page.request.put(
    `/api/agents/${code}/skills/${name}`,
    {
      data: {
        skillMd: `---\nname: ${name}\ndescription: 이번 주 계획을 세워요\n---\n# 주간 계획\n`,
        files: [],
      },
    },
  );
  if (!response.ok())
    throw new Error(
      `스킬을 올리지 못했다: ${name} ${response.status()} ${await response.text()}`,
    );
}

/** 실제 입력기처럼 초점이 있는 칸에 한글을 넣고 조합을 끝내지 않은 채 둔다. */
async function composeHangul(page: Page, text: string) {
  const cdp = await page.context().newCDPSession(page);
  await cdp.send("Input.imeSetComposition", {
    text,
    selectionStart: text.length,
    selectionEnd: text.length,
  });
}

/** 그 에이전트와의 대화를 연다. 새 대화는 기본 비서로만 열려 다른 에이전트는 지난 대화로 연다(스펙 assistant-hub REQ4). */
async function startWith(page: Page, agentCode: string, email?: string) {
  await openConversationWith(page, agentCode, email);
}

/**
 * 그 에이전트의 스킬 목록을 이 본문으로 바꿔 돌려준다. 비서 대화의 `/` 목록에 붙는 맡길 스킬(스펙 assistant-hub REQ10)은 비워 이
 * 에이전트의 목록만 보이게 한다.
 */
async function routeSkills(
  page: Page,
  body: {
    skills: {
      name: string;
      enabled: boolean;
      source?: "CONNECTOR";
      description?: string;
    }[];
    skillsToolsetEnabled: boolean;
  },
) {
  await page.route("**/api/chat/skill-delegations/targets", (route) =>
    route.fulfill({ status: 200, contentType: "application/json", body: "[]" }),
  );
  await page.route("**/api/agents/*/skills", async (route) => {
    if (route.request().method() !== "GET") return route.fallback();
    await route.fulfill({
      status: 200,
      contentType: "application/json",
      body: JSON.stringify({
        skills: body.skills.map((skill) => ({
          description: "",
          source: "UPLOADED",
          ...skill,
        })),
        editable: true,
        skillsToolsetEnabled: body.skillsToolsetEnabled,
      }),
    });
  });
}

test("붙인 플러그인의 스킬이 슬래시 목록과 읽기 전용 설정에 보인다", async ({
  context,
  page,
  isolatedMember,
}) => {
  const name = "메모 검토 비서";
  await setSession(context, isolatedMember);
  expect((await page.request.get("/api/me")).ok()).toBeTruthy();
  await connectDemoConnector(isolatedMember.email);
  let code: string | undefined;
  try {
    const created = await page.request.post("/api/agents", { data: { name } });
    expect(created.status()).toBe(201);
    code = ((await created.json()) as { code: string }).code;
    // 스킬 도구를 켠 뒤 업로드를 지워 플러그인 스킬만 남긴다.
    await putSkill(page, code, NAME);
    expect(
      (await page.request.delete(`/api/agents/${code}/skills/${NAME}`)).ok(),
    ).toBeTruthy();
    await bindDemoConnector(isolatedMember.email, code);

    await startWith(page, code, isolatedMember.email);
    await composer(page).fill("/");
    await expect(skillList(page).getByTestId("skill-option-name")).toHaveText([
      "/demo-note-review",
    ]);

    await page.goto(`/agents/${code}`);
    const item = page
      .getByRole("region", { name: "스킬" })
      .getByRole("listitem")
      .filter({ hasText: "demo-note-review" });
    await expect(item).toContainText("검사용 메모");
    await expect(item).toContainText("켜짐");
    await expect(item.getByRole("link")).toHaveCount(0);
    await expect(item.getByRole("button")).toHaveCount(0);
    await expect(item.getByRole("switch")).toHaveCount(0);
  } finally {
    try {
      // test-support 대화 만들기가 잠시 둔 기본 비서는 지울 수 없다(409). 지우기 전에 되돌린다.
      await restorePrimaries();
      if (code)
        expect(
          (await page.request.delete(`/api/agents/${code}`)).ok(),
        ).toBeTruthy();
    } finally {
      await disconnectDemoConnector(isolatedMember.email);
    }
  }
});

test.describe("스킬을 올린 에이전트", () => {
  test.beforeEach(async ({ page }) => {
    await putSkill(page, SKILL_AGENT_CODE, NAME);
  });

  test.afterEach(async ({ page }) => {
    await page.request.delete(`/api/agents/${SKILL_AGENT_CODE}/skills/${NAME}`);
    await page.request.delete(
      `/api/agents/${SKILL_AGENT_CODE}/skills/${OTHER_NAME}`,
    );
    await page.request.delete(
      `/api/agents/${SKILL_AGENT_CODE}/skills/${DISABLED_NAME}`,
    );
  });

  test("글 중간에 적은 스킬의 표시가 답이 도는 동안에도 보인다", async ({
    page,
    hermes,
  }) => {
    await startWith(page, SKILL_AGENT_CODE);
    await hermes.holdNextRun();
    const input = composer(page);
    await input.fill(`이번 주 /${NAME} 정리`);
    await input.press("Enter");
    await hermes.waitForHeldRun();

    const chip = page
      .getByTestId("user-message")
      .last()
      .getByTestId("skill-chip");
    await expect(stopButton(page)).toBeVisible();
    await expect(chip).toHaveText(`/${NAME}`);
    await hermes.releaseHeldRun();
    await expect(stopButton(page)).toHaveCount(0, { timeout: 30_000 });
    await expect(chip).toHaveText(`/${NAME}`);
  });

  test("슬래시 목록에서 스킬을 고르거나 이름을 적어 보내고 없는 이름은 일반 글로 보낸다 @both", async ({
    page,
  }, testInfo) => {
    await test.step("없는 이름과 파일 경로는 칩 없이 보낸다", async () => {
      await startWith(page, SKILL_AGENT_CODE);
      const input = composer(page);

      await input.fill("/nope 해 줘");
      await input.press("Enter");
      const plain = page.getByTestId("user-message").last();
      await expect(plain.locator("p")).toHaveText("/nope 해 줘");
      await expect(plain.getByTestId("skill-chip")).toHaveCount(0);
      await expect(
        page
          .getByTestId("assistant-message")
          .last()
          .getByRole("button", { name: "답 복사" }),
      ).toBeVisible();

      await input.fill("/usr/bin 은 뭐야");
      await input.press("Enter");
      const userMessage = page.getByTestId("user-message").last();
      await expect(userMessage.locator("p")).toHaveText("/usr/bin 은 뭐야");
      await expect(userMessage.getByTestId("skill-chip")).toHaveCount(0);
      await expect(
        page
          .getByTestId("assistant-message")
          .last()
          .getByRole("button", { name: "답 복사" }),
      ).toBeVisible();
    });

    await test.step("목록에서 숨긴 기본 스킬도 이름을 직접 입력하면 커맨드로 실행한다", async () => {
      await page.unrouteAll({ behavior: "ignoreErrors" });
      await startWith(page, SKILL_AGENT_CODE);
      const input = composer(page);
      await input.fill("/hermes-help 사용법");
      await input.press("Enter");

      const userMessage = page.getByTestId("user-message").last();
      await expect(userMessage.getByTestId("skill-chip")).toHaveText(
        "/hermes-help",
      );
      await expect(userMessage.locator("p")).toContainText("사용법");
      await expect(
        page
          .getByTestId("assistant-message")
          .last()
          .getByRole("button", { name: "답 복사" }),
      ).toBeVisible();
      await expect(input).toHaveValue("");
    });

    await test.step("맨 앞 / 에서 켜진 스킬 목록이 뜨고 글자로 걸러지며 Esc 는 목록만 닫고 Enter 로 /이름 을 넣는다", async () => {
      if (testInfo.project.name !== "desktop") return;
      await page.unrouteAll({ behavior: "ignoreErrors" });
      await putSkill(page, SKILL_AGENT_CODE, OTHER_NAME);
      await putSkill(page, SKILL_AGENT_CODE, DISABLED_NAME);
      const disabled = await page.request.put(
        `/api/agents/${SKILL_AGENT_CODE}/skills/${DISABLED_NAME}/enabled`,
        {
          data: { enabled: false },
        },
      );
      expect(disabled.ok()).toBeTruthy();
      await startWith(page, SKILL_AGENT_CODE);
      const input = composer(page);

      await input.fill("/");
      const list = skillList(page);
      await expect(
        list.getByRole("option", { name: `/${NAME}` }),
      ).toBeVisible();
      // 일반 API 를 쓰므로 켜진 업로드 스킬만 보이고 기본 스킬과 꺼진 스킬은 빠진다.
      // 줄에는 설명도 보이므로 이름 칸만 맞춘다.
      await expect(list.getByTestId("skill-option-name")).toHaveText([
        `/${OTHER_NAME}`,
        `/${NAME}`,
      ]);
      await expect(
        list.getByRole("option", { name: "/hermes-help" }),
      ).toHaveCount(0);
      await expect(
        list.getByRole("option", { name: /note_taking/ }),
      ).toHaveCount(0);
      await expect(
        list
          .getByTestId("skill-option-name")
          .filter({ hasText: new RegExp(`^/${DISABLED_NAME}$`) }),
      ).toHaveCount(0);

      await input.fill("/week");
      await expect(list.getByTestId("skill-option-name")).toHaveText([
        `/${NAME}`,
      ]);

      await input.press("Escape");
      await expect(list).toHaveCount(0);
      await expect(input).toHaveValue("/week");
      // 닫은 뒤 같은 낱말을 더 쳐도 다시 뜨지 않는다.
      await input.press("l");
      await expect(input).toHaveValue("/weekl");
      await expect(list).toHaveCount(0);

      await input.fill("");
      await input.fill("/wee");
      await expect(
        list.getByRole("option", { name: `/${NAME}` }),
      ).toBeVisible();
      await input.press("Enter");
      await expect(input).toHaveValue(`/${NAME} `);
      await expect(list).toHaveCount(0);
      // 고르기만 했으므로 아직 보내지 않았다.
      await expect(page.getByTestId("user-message")).toHaveCount(0);
    });

    await test.step("글 중간에서 한글 조합 중에는 고르거나 보내지 않고 조합을 끝낸 뒤 선택해 보낸다", async () => {
      if (testInfo.project.name !== "desktop") return;
      await page.unrouteAll({ behavior: "ignoreErrors" });
      await startWith(page, SKILL_AGENT_CODE);
      const input = composer(page);

      await input.fill("앞에 쓴 글 /week 이전에 쓴 뒤쪽 글");
      const caret = "앞에 쓴 글 /week".length;
      await input.press("Home");
      for (let offset = 0; offset < caret; offset++) {
        await input.press("ArrowRight");
      }
      const list = skillList(page);
      await expect(list.getByTestId("skill-option-name")).toHaveText([
        `/${NAME}`,
      ]);
      await input.dispatchEvent("compositionstart");
      await input.dispatchEvent("keydown", { key: "Enter", isComposing: true });
      await expect(input).toHaveValue("앞에 쓴 글 /week 이전에 쓴 뒤쪽 글");
      await expect(page.getByTestId("user-message")).toHaveCount(0);
      await input.dispatchEvent("compositionend");
      await input.press("Tab");
      await expect(input).toHaveValue(`앞에 쓴 글 /${NAME} 이전에 쓴 뒤쪽 글`);
      expect(
        await input.evaluate(
          (element) => (element as HTMLTextAreaElement).selectionStart,
        ),
      ).toBe(`앞에 쓴 글 /${NAME} `.length);
      await input.press("Enter");

      const userMessage = page.getByTestId("user-message").last();
      await expect(userMessage.getByTestId("skill-chip")).toHaveText(
        `/${NAME}`,
      );
      await expect(userMessage.locator("p")).toContainText("앞에 쓴 글");
      await expect(userMessage.locator("p")).toContainText("이전에 쓴 뒤쪽 글");
      await expect(
        page
          .getByTestId("assistant-message")
          .last()
          .getByRole("button", { name: "답 복사" }),
      ).toBeVisible();
      await expect(input).toHaveValue("");
    });

    await test.step("사진을 받지 않는 에이전트도 스킬 목록과 보낸 커맨드의 칩을 보인다", async () => {
      if (testInfo.project.name !== "desktop") return;
      await page.unrouteAll({ behavior: "ignoreErrors" });
      // 화면의 사진 수신 값만 바꾼다. 실제 스킬 실행은 올려 둔 같은 에이전트로 왕복한다.
      await page.route("**/api/agents", async (route) => {
        const response = await route.fetch();
        const agents = await response.json();
        await route.fulfill({
          response,
          json: agents.map((agent: { code: string }) =>
            agent.code === SKILL_AGENT_CODE
              ? { ...agent, acceptsAttachments: false }
              : agent,
          ),
        });
      });
      await startWith(page, SKILL_AGENT_CODE);
      const input = composer(page);
      await input.fill("/");
      await expect(
        skillList(page).getByRole("option", { name: `/${NAME}` }),
      ).toBeVisible();
      await input.fill(`/${NAME} 다음 계획`);
      await input.press("Enter");
      await expect(
        page.getByTestId("user-message").last().getByTestId("skill-chip"),
      ).toHaveText(`/${NAME}`);
      await expect(
        page
          .getByTestId("assistant-message")
          .last()
          .getByRole("button", { name: "답 복사" }),
      ).toBeVisible();
    });
  });
});

test("슬래시 목록은 설명을 한 줄로 보이고 쓸 스킬이 없거나 보내기가 거절되면 알린다 @both", async ({
  page,
}, testInfo) => {
  await test.step("/ 목록 줄마다 이름 아래 스킬 설명이 한 줄로 보이고, 길면 말줄임으로 자르며 설명이 없으면 이름만 보인다", async () => {
    const long = `이번 주 일정과 할 일을 모아\n계획을 세워요. ${"길게 이어지는 설명 ".repeat(20)}`;
    await routeSkills(page, {
      skills: [
        { name: "weekly-plan", enabled: true, description: long },
        { name: "bare-skill", enabled: true },
      ],
      skillsToolsetEnabled: true,
    });
    await openStart(page);
    const input = composer(page);
    await input.fill("/");
    const list = skillList(page);
    const described = list.getByRole("option", { name: /^\/weekly-plan/ });
    const line = described.getByTestId("skill-option-description");
    await expect(line).toContainText(
      "이번 주 일정과 할 일을 모아 계획을 세워요.",
    );
    // 한 줄로 두고 넘치는 글은 말줄임으로 자른다.
    expect(
      await line.evaluate((element) => ({
        overflow: element.scrollWidth > element.clientWidth,
        oneLine: element.getBoundingClientRect().height < 24,
      })),
    ).toEqual({ overflow: true, oneLine: true });
    await expect(
      list
        .getByRole("option", { name: "/bare-skill" })
        .getByTestId("skill-option-description"),
    ).toHaveCount(0);

    // 키보드로 줄을 옮겨 고르는 동작은 그대로다.
    await input.press("ArrowDown");
    await input.press("Enter");
    await expect(input).toHaveValue("/bare-skill ");
  });

  await test.step("스킬 목록이 빈 에이전트에서 / 를 치면 스킬이 없다고 알린다", async () => {
    if (testInfo.project.name !== "desktop") return;
    await page.unrouteAll({ behavior: "ignoreErrors" });
    await routeSkills(page, { skills: [], skillsToolsetEnabled: true });
    await openStart(page);
    const input = composer(page);
    await input.fill("/");
    await expect(skillList(page)).toHaveText("이 에이전트에는 스킬이 없어요");
    // 글자를 더 치면 커맨드가 아닌 글일 수 있어 알림을 닫는다.
    await input.press("u");
    await input.press("s");
    await input.press("r");
    await expect(input).toHaveValue("/usr");
    await expect(skillList(page)).toHaveCount(0);
    // 다시 `/` 만 남기면 알림이 돌아온다.
    await input.fill("/");
    await expect(skillList(page)).toHaveText("이 에이전트에는 스킬이 없어요");
  });

  await test.step("skills 도구가 꺼진 에이전트에서 / 를 치면 켜진 플러그인 스킬이 있어도 스킬이 없다고 알린다", async () => {
    if (testInfo.project.name !== "desktop") return;
    await page.unrouteAll({ behavior: "ignoreErrors" });
    await routeSkills(page, {
      skills: [
        { name: "demo-note-review", enabled: true, source: "CONNECTOR" },
      ],
      skillsToolsetEnabled: false,
    });
    await openStart(page);
    await composer(page).fill("/");
    await expect(skillList(page)).toHaveText("이 에이전트에는 스킬이 없어요");
  });

  await test.step("스트림 경로 거절은 비스트림으로 다시 보내지 않고 글을 남긴다", async () => {
    if (testInfo.project.name !== "desktop") return;
    await page.unrouteAll({ behavior: "ignoreErrors" });
    let fallbackPosts = 0;
    page.on("request", (request) => {
      if (
        new URL(request.url()).pathname === "/api/chat" &&
        request.method() === "POST"
      )
        fallbackPosts++;
    });
    // 상태 번호만으로 수락 전 실패를 증명하지 못하므로 별도 송신을 하지 않는다.
    await page.route("**/api/chat/stream", (route) =>
      route.fulfill({
        status: 404,
        contentType: "application/json",
        body: JSON.stringify({
          code: "NOT_FOUND",
          message: "응답 연결을 열지 못했어요.",
        }),
      }),
    );
    await openStart(page);
    const input = composer(page);
    await input.fill("/nope 해 줘");
    await input.press("Enter");
    await expect(page.getByText("응답 연결을 열지 못했어요.")).toBeVisible();
    await expect(input).toHaveValue("/nope 해 줘");
    await expect(page.getByTestId("user-message")).toHaveCount(0);
    await expect(page.getByTestId("assistant-message")).toHaveCount(0);
    expect(fallbackPosts).toBe(0);
  });

  await test.step("한글을 조합하는 중에 목록의 스킬을 누르면 글자가 겹치거나 사라지지 않고 이름이 들어간다", async () => {
    if (testInfo.project.name !== "desktop") return;
    await page.unrouteAll({ behavior: "ignoreErrors" });
    await routeSkills(page, { skills: [], skillsToolsetEnabled: true });
    // 한글 이름은 맡길 에이전트의 스킬에만 있다. 나중에 건 route 가 앞의 빈 목록보다 먼저 답한다.
    await page.route("**/api/chat/skill-delegations/targets", (route) =>
      route.fulfill({
        json: [
          {
            agentCode: "career-fake",
            agentName: "커리어",
            skills: ["position-recommender"],
            skillDescriptions: {},
          },
        ],
      }),
    );
    await openStart(page);
    const input = composer(page);
    await input.fill("/");
    const option = skillList(page).getByRole("option", {
      name: "/커리어 · position-recommender",
    });
    await expect(option).toBeVisible();
    await composeHangul(page, "커리");
    await expect(input).toHaveValue("/커리");

    await option.click();

    await expect(input).toHaveValue("/커리어 · position-recommender ");
    await expect(input).toBeFocused();
    await expect(skillList(page)).toHaveCount(0);
    await input.pressSequentially("공고");
    await expect(input).toHaveValue("/커리어 · position-recommender 공고");
  });

  await test.step("한글을 조합하는 중에도 보내기 단추를 누르면 쓴 글을 보낸다", async () => {
    if (testInfo.project.name !== "desktop") return;
    await page.unrouteAll({ behavior: "ignoreErrors" });
    await routeSkills(page, { skills: [], skillsToolsetEnabled: true });
    await page.route("**/api/chat/stream", (route) =>
      route.fulfill({
        status: 404,
        json: { code: "NOT_FOUND", message: "응답 연결을 열지 못했어요." },
      }),
    );
    await openStart(page);
    const input = composer(page);
    await input.fill("이번 주 ");
    await composeHangul(page, "계획");
    await expect(input).toHaveValue("이번 주 계획");

    const sent = page.waitForRequest(
      (request) =>
        new URL(request.url()).pathname === "/api/chat/stream" &&
        request.method() === "POST",
    );
    // Safari 처럼 단추가 초점을 받지 않는 브라우저에서는 조합이 끝나지 않은 채 눌린다. 초점을 옮기지 않고 누름만 보낸다.
    await page
      .getByRole("button", { name: "보내기", exact: true })
      .dispatchEvent("click");
    expect(((await sent).postDataJSON() as { text: string }).text).toBe(
      "이번 주 계획",
    );
  });
});
