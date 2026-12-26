import { expect, setSession, test } from "./fixtures.ts";
import { signInAsNewPerson } from "./new-person.ts";
import { TEST_EMAIL } from "./settings.ts";
import type {
  Page,
  TestInfo,
} from "../../node_modules/@playwright/test/index.js";

/**
 * 원 배지 없애기를 본다(docs/features/chat/assistant-presence/spec.md 의 REQ6, REQ7, REQ8).
 *
 * <p>이모지와 색을 골라 둔 비서와 전문 에이전트가 있는 새 사용자로 에이전트 목록, 설정, 관리자 영역의 비서 상세, 로그인 화면을 연다.
 * 대화 안의 이름표 자리는 agent-team-delegation, conversation-header, agent-avatar-specialist 가 본다.
 * 새 사용자는 검사와 폭마다 다른 사람이라 다른 검사의 에이전트와 섞이지 않는다. 만든 전문 에이전트는 끝날 때 지운다.
 */

const ADMIN = { email: TEST_EMAIL, name: "브라우저 테스트" };
const SPECIALIST = "장보기 담당";

let person: { email: string; name: string } | null = null;
let specialistCode: string | null = null;

/** 화면을 라이트와 다크로 찍어 남긴다. 작성자와 verify 가 원 배지가 없는지 눈으로 본다(설계 「검증 전략」) */
async function shoot(page: Page, testInfo: TestInfo, name: string) {
  for (const theme of ["light", "dark"] as const) {
    await page.evaluate(
      (dark) => document.documentElement.classList.toggle("dark", dark),
      theme === "dark",
    );
    const path = testInfo.outputPath(
      `name-tags-${name}-${testInfo.project.name}-${theme}.png`,
    );
    await page.screenshot({ path, animations: "disabled" });
    await testInfo.attach(`${name}-${theme}`, {
      path,
      contentType: "image/png",
    });
  }
  await page.evaluate(() => document.documentElement.classList.remove("dark"));
}

function introduction(page: Page) {
  return page.getByRole("region", { name: "소개" });
}

/** 새 사용자로 들어와 비서에 이모지와 색을 저장하고 전문 에이전트 하나를 만든다. 비서 code 를 돌려준다 */
async function prepare(
  page: Page,
  testInfo: Parameters<typeof signInAsNewPerson>[1],
): Promise<string> {
  const assistantCode = await signInAsNewPerson(
    page,
    testInfo,
    "nametag",
    "이름표 보는 사람",
  );
  // 휴대폰은 스펙이 정한 360px 로 본다.
  if (testInfo.project.name === "mobile")
    await page.setViewportSize({ width: 360, height: 780 });
  const me = (await (await page.request.get("/api/me")).json()) as {
    email: string;
  };
  person = { email: me.email, name: "이름표 보는 사람" };
  // 전에 이모지와 색을 골랐던 비서다. 저장한 값은 남지만 어디서든 살구빛이어야 한다(스펙 DECISION14).
  const saved = await page.request.patch(
    `/api/agents/${assistantCode}/introduction`,
    {
      data: { name: "토리", description: null, icon: "🍳", color: "GREEN" },
    },
  );
  expect(saved.ok(), await saved.text()).toBeTruthy();
  const created = await page.request.post("/api/agents", {
    data: { name: SPECIALIST },
  });
  expect(created.status()).toBe(201);
  specialistCode = ((await created.json()) as { code: string }).code;
  return assistantCode;
}

test.afterEach(async ({ context, page }) => {
  if (person && specialistCode) {
    await setSession(context, person);
    const deleted = await page.request.delete(`/api/agents/${specialistCode}`);
    expect(
      deleted.status(),
      `검사가 만든 에이전트 ${specialistCode} 를 지우지 못했다`,
    ).toBe(204);
  }
  person = null;
  specialistCode = null;
});

test("비서 설정에는 이모지와 색 고르기가 없고, 전에 골랐던 비서도 살구빛 젤리다 @both", async ({
  page,
}, testInfo) => {
  const assistantCode = await prepare(page, testInfo);

  await page.goto(`/agents/${assistantCode}`);
  const section = introduction(page);
  await expect(
    section.getByRole("button", { name: "소개 저장" }),
  ).toBeVisible();
  await expect(section.getByRole("group", { name: "아이콘" })).toHaveCount(0);
  await expect(section.getByRole("group", { name: "색" })).toHaveCount(0);
  const preview = section.locator(".agent-avatar");
  await expect(preview).toHaveAttribute("data-primary", "true");
  await expect(preview.getByTestId("agent-avatar-badge")).toHaveCount(0);
  await shoot(page, testInfo, "assistant-settings");
});

test("전문 에이전트의 이모지 없음 칸은 글자 없는 색 젤리이고 색을 바꾸면 저장 전에 바뀌며, 목록에는 원 배지가 없다 @both", async ({
  page,
}, testInfo) => {
  await prepare(page, testInfo);

  await page.goto(`/agents/${specialistCode}`);
  const section = introduction(page);
  const noEmoji = section
    .getByRole("group", { name: "아이콘" })
    .getByRole("button", { name: "이모지 없음" });
  await expect(noEmoji).toHaveText("");
  await expect(noEmoji).toHaveAttribute("aria-pressed", "true");
  await section
    .getByRole("group", { name: "색" })
    .getByRole("button", { name: "파랑" })
    .click();
  // 저장하기 전에도 고르는 중인 색이 칸의 젤리에 바로 보인다(스펙 DECISION20).
  await expect(noEmoji.locator(".agent-avatar")).toHaveClass(
    /avatar-tint-blue/,
  );
  await section.getByRole("button", { name: "소개 저장" }).click();
  await expect(section.getByText("저장했어요.")).toBeVisible();

  await page.goto("/agents");
  const list = page.getByRole("list", { name: "쓸 수 있는 에이전트" });
  await expect(list.getByTestId("agent-badge")).toHaveCount(0);
  const specialist = list.getByRole("link").filter({ hasText: SPECIALIST });
  await expect(specialist.locator(".agent-avatar")).toHaveClass(
    /avatar-tint-blue/,
  );
  await expect(specialist.getByTestId("agent-avatar-badge")).toHaveCount(0);
  await expect(specialist.locator(".agent-avatar")).toHaveText("");

  // 비서 줄은 살구빛 젤리이고, 이름표 자리라 움직이지 않으며 읽기 프로그램에 숨는다(REQ8).
  const assistant = list.getByRole("link").filter({ hasText: "토리" });
  const jelly = assistant.locator(".agent-avatar");
  await expect(jelly).toHaveAttribute("data-primary", "true");
  await expect(jelly).toHaveAttribute("aria-hidden", "true");
  await expect(jelly.locator("svg")).toHaveAttribute("data-motion", "still");
  await expect(assistant.getByTestId("agent-avatar-badge")).toHaveCount(0);
  await shoot(page, testInfo, "agent-list");
});

test("관리자가 다른 사용자의 비서를 열어도 살구빛이고 이모지와 색 고르기가 없다 @both", async ({
  context,
  page,
}, testInfo) => {
  const assistantCode = await prepare(page, testInfo);

  await setSession(context, ADMIN);
  await page.goto(`/admin/agents/${assistantCode}`);
  const section = introduction(page);
  await expect(section.locator(".agent-avatar")).toHaveAttribute(
    "data-primary",
    "true",
  );
  await expect(section.getByRole("group", { name: "아이콘" })).toHaveCount(0);
  await expect(section.getByRole("group", { name: "색" })).toHaveCount(0);

  // 같은 관리자 영역에서 연 전문 에이전트는 고르기가 그대로 있다.
  await page.goto(`/admin/agents/${specialistCode}`);
  // 아이콘 고르기는 fieldset 과 그 안 단추 묶음이 함께 "아이콘" 이라 단추로 본다.
  await expect(
    introduction(page).getByRole("button", { name: "이모지 없음" }),
  ).toBeVisible();
});

test("로그인 화면 맨 위는 앱 이름 첫 글자 원이 아니라 움직이지 않는 비서 젤리다 @both", async ({
  context,
  page,
}, testInfo) => {
  await context.clearCookies();
  if (testInfo.project.name === "mobile")
    await page.setViewportSize({ width: 360, height: 780 });
  await page.goto("/signin");
  const jelly = page.getByTestId("signin-assistant");
  await expect(jelly).toHaveAttribute("data-motion", "still");
  await expect(jelly).toHaveAttribute("aria-hidden", "true");
  // 카드에서 제목 앞에 오는 것은 젤리 하나다. 글자를 담은 원이 남아 있지 않다.
  const heading = page.getByRole("heading", { level: 1 });
  const before = await heading.evaluate((node) => {
    const items: string[] = [];
    for (
      let sibling = node.previousElementSibling;
      sibling;
      sibling = sibling.previousElementSibling
    ) {
      items.push(
        `${sibling.tagName.toLowerCase()}:${(sibling.textContent ?? "").trim()}`,
      );
    }
    return items;
  });
  expect(before).toEqual(["svg:"]);
  await shoot(page, testInfo, "signin");
});
