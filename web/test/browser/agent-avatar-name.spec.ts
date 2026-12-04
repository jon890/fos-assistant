import { CONVERSATION_URL, expect, hermesBaseUrl, setSession, test } from "./fixtures.ts";
import { SCRIPT_PAUSE_EVENT } from "../../../test/e2e/fake-hermes.ts";
import { TEST_EMAIL } from "./settings.ts";
import type { Page, TestInfo } from "../../node_modules/@playwright/test/index.js";

/**
 * 사용자가 기본 비서에게 이름을 짓는 것을 본다(docs/features/chat/agent-avatar/spec.md 의 REQ1, REQ2).
 *
 * <p>기본 비서는 허용 목록의 사람이 처음 들어올 때 생기므로 관리자가 사람을 더한 뒤 그 사람으로 들어온다. 더한 사람은 지워지지 않아
 * 검사와 폭마다 다른 이메일과 profile 을 쓴다. 다른 검사가 쓰는 검사 사용자의 기본 비서 이름은 건드리지 않는다.
 */

const ADMIN = { email: TEST_EMAIL, name: "브라우저 테스트" };

async function signInAsNewPerson(page: Page, testInfo: TestInfo): Promise<string> {
  const profile = `avatar${Date.now().toString(36)}${testInfo.project.name.replace(/[^a-z0-9]/g, "")}`;
  const person = { email: `${profile}@example.com`, name: "이름 짓는 사람" };
  await setSession(page.context(), ADMIN);
  const added = await page.request.post("/api/admin/people", {
    data: { email: person.email, displayName: person.name, hermesProfile: profile },
  });
  expect(added.ok(), `사람을 더하지 못했다: ${added.status()} ${await added.text()}`).toBeTruthy();
  await setSession(page.context(), person);
  // 실제 로그인은 로그인 완료 요청이 사용자와 첫 에이전트를 만든다. 검사는 세션만 심으므로 내 정보 읽기로 사용자를 만든다.
  expect((await page.request.get("/api/me")).ok()).toBeTruthy();
  const agents = (await (await page.request.get("/api/agents")).json()) as { code: string; primary?: boolean }[];
  const primary = agents.find((agent) => agent.primary === true);
  expect(primary, "첫 로그인이 기본 비서를 만들지 않았다").toBeDefined();
  return primary!.code;
}

function nameField(page: Page) {
  return page.getByRole("region", { name: "소개" }).getByLabel("이름", { exact: true });
}

async function saveName(page: Page, name: string) {
  const section = page.getByRole("region", { name: "소개" });
  await nameField(page).fill(name);
  await section.getByRole("button", { name: "소개 저장" }).click();
  await expect(section.getByText("저장했어요.")).toBeVisible();
}

test("설정의 비서 이름 칸에 지은 이름은 다시 열어도 남고, 비워 저장하면 「비서」 로 돌아간다", async ({ page }, testInfo) => {
  const code = await signInAsNewPerson(page, testInfo);
  await page.goto(`/agents/${code}`);

  await saveName(page, "토리");
  await page.reload();
  await expect(nameField(page)).toHaveValue("토리");
  await page.goto("/agents");
  await expect(page.getByRole("link").filter({ hasText: "토리" })).toBeVisible();

  await page.goto(`/agents/${code}`);
  await saveName(page, "");
  await expect(nameField(page)).toHaveValue("비서");
  await page.reload();
  await expect(nameField(page)).toHaveValue("비서");

  // 칸은 에이전트 이름의 길이 상한보다 길게 받지 않는다.
  await nameField(page).fill("가".repeat(101));
  await expect(nameField(page)).toHaveValue("가".repeat(100));
});

test("저장 응답이 늦게 와도 그 사이 칸에 새로 친 이름을 지우지 않는다", async ({ page }, testInfo) => {
  const code = await signInAsNewPerson(page, testInfo);
  await page.goto(`/agents/${code}`);
  let release: () => void = () => {};
  const held = new Promise<void>((resolve) => {
    release = resolve;
  });
  await page.route(`**/api/agents/${code}/introduction`, async (route) => {
    const response = await route.fetch();
    await held;
    await route.fulfill({ response });
  });
  const section = page.getByRole("region", { name: "소개" });
  await nameField(page).fill("");
  await section.getByRole("button", { name: "소개 저장" }).click();
  await nameField(page).fill("모모");
  release();
  await expect(section.getByText("저장했어요.")).toBeVisible();
  await expect(nameField(page)).toHaveValue("모모");
});

test("전문 에이전트의 이름 칸은 지금처럼 비워 저장할 수 없다", async ({ page }, testInfo) => {
  await signInAsNewPerson(page, testInfo);
  const created = await page.request.post("/api/agents", { data: { name: "쇼핑 담당" } });
  expect(created.status()).toBe(201);
  const { code } = (await created.json()) as { code: string };
  await page.goto(`/agents/${code}`);

  await nameField(page).fill("");
  await expect(page.getByRole("region", { name: "소개" }).getByRole("button", { name: "소개 저장" })).toBeDisabled();
});

test("이름을 지은 사용자의 기본 대화는 기다리는 동안 「토리가 답을 준비하고 있어요」 를 읽는다", async ({ page, hermes }, testInfo) => {
  const code = await signInAsNewPerson(page, testInfo);
  await page.goto(`/agents/${code}`);
  await saveName(page, "토리");

  // 설정에서 이름을 바꾼 뒤 대화 곳으로 돌아오면 새 이름을 쓴다.
  await page.getByRole("navigation", { name: "주요 화면" }).getByRole("link", { name: "대화" }).click();
  await expect(page).toHaveURL(CONVERSATION_URL);
  await page.emulateMedia({ reducedMotion: "reduce" });
  // 대본의 첫 줄에서 멈춰, 풀기 전에는 사건이 하나도 오지 않는다. 기본 각본은 붙잡기 전에 도구와 하위 에이전트 사건을 보내
  // 기다림 표시가 곧바로 작업 과정으로 바뀌므로, 사건이 오기 전의 상태를 이렇게 고정한다(rule-60).
  const input = `너 이름이 뭐야? ${testInfo.project.name}`;
  const scripted = await fetch((await hermesBaseUrl()) + "/__test/script", {
    method: "POST",
    body: JSON.stringify({ input, output: "토리예요.", events: [{ event: SCRIPT_PAUSE_EVENT }] }),
  });
  expect(scripted.ok).toBeTruthy();
  try {
    const composer = page.getByRole("textbox", { name: "메시지" });
    await composer.fill(input);
    await composer.press("Enter");
    // 읽기 이름과, 움직임 줄이기에서 점 대신 보이는 글을 한 번에 본다.
    const waiting = page
      .getByRole("status", { name: "토리가 답을 준비하고 있어요." })
      .filter({ has: page.getByText("토리가 답을 준비하고 있어요.", { exact: true }) });
    await expect(waiting).toBeVisible();
  } finally {
    // 실행이 대본의 멈춤에 닿기 전에 풀면 아무 일도 없으므로, 답이 들어올 때까지 풀기를 되풀이한다.
    await expect
      .poll(async () => {
        await hermes.releaseLongActivity();
        return page.getByTestId("assistant-message").count();
      })
      .toBe(1);
  }
});

test("넓은 화면 기본 대화 머리 줄 왼쪽에 지은 이름이 보이고, 짓기 전에는 이름이 없으며, 긴 이름은 한 줄에서 말줄임이 된다", async ({ page }, testInfo) => {
  test.skip(testInfo.project.name === "mobile", "휴대폰은 머리 줄 대신 위 막대가 이름을 보인다");
  const code = await signInAsNewPerson(page, testInfo);
  await page.goto("/");
  await expect(page).toHaveURL(CONVERSATION_URL);
  await expect(page.getByTestId("conversation-status")).toHaveCount(1);
  await expect(page.getByTestId("header-assistant-name")).toHaveCount(0);

  await page.goto(`/agents/${code}`);
  await saveName(page, "토리");
  await page.goto("/");
  await expect(page.getByTestId("conversation-status").getByTestId("header-assistant-name")).toHaveText("토리");

  const longName = "아주 긴 이름을 가진 우리 집 비서".repeat(5);
  await page.goto(`/agents/${code}`);
  await saveName(page, longName);
  // 넓은 화면 가운데 가장 좁은 폭에서 본다. 머리 줄이 이름 하나보다 좁다.
  await page.setViewportSize({ width: 800, height: 800 });
  await page.goto("/");
  const name = page.getByTestId("header-assistant-name");
  await expect(name).toHaveText(longName);
  const box = await name.evaluate((element) => ({
    lines: Math.round(element.getBoundingClientRect().height / parseFloat(getComputedStyle(element).lineHeight)),
    clipped: element.scrollWidth > element.clientWidth,
    ellipsis: getComputedStyle(element).textOverflow,
  }));
  expect(box).toEqual({ lines: 1, clipped: true, ellipsis: "ellipsis" });
});
