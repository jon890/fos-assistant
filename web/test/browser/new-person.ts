import {
  expect,
  hermesBaseUrl,
  setSession,
  type FakeHermesControl,
} from "./fixtures.ts";
import { TEST_EMAIL } from "./settings.ts";
import type {
  Locator,
  Page,
  TestInfo,
} from "../../node_modules/@playwright/test/index.js";

/**
 * 기본 비서를 처음 갖는 새 사용자로 들어오는 도우미다. 기본 비서는 허용 목록의 사람이 처음 들어올 때 생기므로 관리자가 사람을
 * 더한 뒤 그 사람으로 들어온다. 더한 사람은 지워지지 않아 검사와 폭마다 다른 이메일과 profile 을 쓴다.
 */

const ADMIN = { email: TEST_EMAIL, name: "브라우저 테스트" };

/** 새 사용자로 들어와 그 사람의 기본 비서 code 를 돌려준다. `prefix` 는 profile 이름 앞에 붙여 검사마다 겹치지 않게 한다 */
export async function signInAsNewPerson(
  page: Page,
  testInfo: TestInfo,
  prefix = "avatar",
  name = "이름 짓는 사람",
): Promise<string> {
  const profile = `${prefix}${Date.now().toString(36)}${testInfo.project.name.replace(/[^a-z0-9]/g, "")}`;
  const person = { email: `${profile}@example.com`, name };
  await setSession(page.context(), ADMIN);
  const added = await page.request.post("/api/admin/people", {
    data: {
      email: person.email,
      displayName: person.name,
      hermesProfile: profile,
    },
  });
  expect(
    added.ok(),
    `사람을 더하지 못했다: ${added.status()} ${await added.text()}`,
  ).toBeTruthy();
  await setSession(page.context(), person);
  // 실제 로그인은 로그인 완료 요청이 사용자와 첫 에이전트를 만든다. 검사는 세션만 심으므로 내 정보 읽기로 사용자를 만든다.
  expect((await page.request.get("/api/me")).ok()).toBeTruthy();
  const agents = (await (await page.request.get("/api/agents")).json()) as {
    code: string;
    primary?: boolean;
  }[];
  const primary = agents.find((agent) => agent.primary === true);
  expect(primary, "첫 로그인이 기본 비서를 만들지 않았다").toBeDefined();
  return primary!.code;
}

export function nameField(page: Page) {
  return page
    .getByRole("region", { name: "소개" })
    .getByLabel("이름", { exact: true });
}

/** 설정 화면의 소개 절에서 기본 비서 이름을 저장한다. 그 에이전트의 설정 화면이 열려 있어야 한다 */
export async function saveName(page: Page, name: string) {
  const section = page.getByRole("region", { name: "소개" });
  await nameField(page).fill(name);
  await section.getByRole("button", { name: "소개 저장" }).click();
  await expect(section.getByText("저장했어요.")).toBeVisible();
}

/** 가짜 Hermes 가 이 입력에 돌려줄 답과 사건을 정한다 */
export async function script(
  input: string,
  output: string,
  events: Record<string, unknown>[] = [],
) {
  const response = await fetch((await hermesBaseUrl()) + "/__test/script", {
    method: "POST",
    body: JSON.stringify({ input, output, events }),
  });
  expect(response.ok).toBeTruthy();
}

/** 입력창에 글을 넣고 보낸다 */
export async function send(page: Page, text: string) {
  const composer = page.getByRole("textbox", { name: "메시지" });
  await composer.fill(text);
  await composer.press("Enter");
}

/** 대본대로 짧은 답을 받아 메시지가 있는 대화로 만든다. 답이 끝날 때까지 기다린다 */
export async function exchange(page: Page, input: string, answers = 1) {
  await script(input, "네, 알겠어요.");
  await send(page, input);
  await expect(page.getByTestId("assistant-message")).toHaveCount(answers, {
    timeout: 30_000,
  });
  await expect(
    page
      .getByTestId("assistant-message")
      .last()
      .getByRole("button", { name: "답 복사", exact: true }),
  ).toBeVisible({ timeout: 30_000 });
}

/** 기본 비서 이름을 화면을 열지 않고 정한다. 설정 화면에서 저장하는 흐름은 `saveName` 을 쓰는 agent-avatar-name.spec.ts 가 본다 */
export async function nameAssistant(page: Page, code: string, name: string) {
  const saved = await page.request.patch(`/api/agents/${code}/introduction`, {
    data: { name, description: null, icon: null, color: null },
  });
  expect(saved.ok(), `이름을 정하지 못했다: ${saved.status()}`).toBeTruthy();
}

/**
 * 대본에 남은 멈춤을 모두 풀어 답을 끝낸다. 멈춤에 닿기 전에 풀면 아무 일도 없으므로 `target` 이 `count` 개가 될 때까지 되풀이한다.
 * 몇 번 풀지 정하지 않으므로 뒤에 볼 멈춤이 남은 자리에서는 쓰지 않는다. 그때는 멈춤에 닿은 것을 화면으로 확인하고 `releaseLongActivity` 를 한 번 부른다.
 */
export async function finishScript(
  hermes: FakeHermesControl,
  target: Locator,
  count: number,
) {
  await expect
    .poll(async () => {
      // 흐르는 중인 답도 개수에 들어가므로, 개수가 이미 맞아도 한 번은 푼다.
      await hermes.releaseLongActivity();
      return target.count();
    })
    .toBe(count);
}
