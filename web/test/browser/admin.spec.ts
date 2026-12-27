import {
  expect,
  hermesBaseUrl,
  setSession,
  test,
  PERSONA_AGENT_CODE,
  HOME_URL,
} from "./fixtures.ts";
import type {
  BrowserContext,
  Page,
  TestInfo,
} from "../../node_modules/@playwright/test/index.js";
import { isolatedUser } from "./helpers.ts";

interface OtherAgent {
  code: string;
  name: string;
  apiBaseUrl: string;
  ownerUserId: number;
}

/**
 * 관리자가 아닌 다른 사람을 더하고 그 사람의 기본 에이전트를 돌려준다. 주인은 바꿀 수 없으므로
 * 남의 비공개 에이전트가 필요한 검사는 처음부터 그 사람이 주인인 에이전트를 쓴다.
 */
async function otherPersonsAgent(
  context: BrowserContext,
  page: Page,
  testInfo: TestInfo,
): Promise<OtherAgent> {
  const person = isolatedUser(testInfo, "other-owner");
  const added = await page.request.post("/api/admin/people", {
    data: {
      email: person.email,
      displayName: person.name,
      hermesProfile: person.email.split("@")[0],
    },
  });
  expect(
    added.ok(),
    `사람을 더하지 못했다: ${added.status()} ${await added.text()}`,
  ).toBeTruthy();
  // 로그인 완료 요청이 사용자와 첫 에이전트를 만든다. 검사는 세션만 심으므로 내 정보 읽기로 만든다.
  await setSession(context, person);
  expect((await page.request.get("/api/me")).ok()).toBeTruthy();
  await setSession(context, {
    email: "browser@example.com",
    name: "브라우저 테스트",
  });
  const listed = (await (
    await page.request.get("/api/admin/agents")
  ).json()) as (OtherAgent & { hermesProfile: string })[];
  const found = listed.find(
    (agent) => agent.hermesProfile === person.email.split("@")[0],
  );
  expect(found, "새 사람의 기본 에이전트를 찾지 못했다").toBeTruthy();
  return found as OtherAgent;
}

function adminSection(page: Page) {
  return page.getByRole("region", { name: "관리" });
}

function deleteSection(page: Page) {
  return page.getByRole("region", { name: "지우기" });
}

test("관리자 에이전트 목록에서 등록한 에이전트가 보인다", async ({ page }) => {
  const registered = {
    id: 99,
    code: "registered-agent",
    name: "새 에이전트",
    hermesProfile: "registered-profile",
    apiBaseUrl: "http://example.test/p/registered-profile",
    model: "example-model",
    costMode: "SUBSCRIPTION",
    credentialScope: "SHARED_HOUSEHOLD",
    visibility: "PRIVATE",
    ownerUserId: 1,
    enabled: true,
  };
  await page.route(/\/api\/admin\/agents(?:\?.*)?$/, async (route) => {
    if (route.request().method() === "POST")
      return route.fulfill({ status: 201, json: registered });
    if (route.request().method() === "GET")
      return route.fulfill({ json: [registered] });
    await route.continue();
  });

  await page.goto("/admin/agents");
  await expect(
    page.getByRole("heading", { name: "에이전트 등록" }),
  ).toBeVisible();
  const form = page
    .getByRole("heading", { name: "에이전트 등록" })
    .locator("xpath=ancestor::form");
  await form.getByLabel("코드").fill(registered.code);
  await form.getByLabel("이름").fill(registered.name);
  await form.getByLabel("profile").fill(registered.hermesProfile);
  await form.getByLabel("에이전트 연결 주소").fill(registered.apiBaseUrl);
  // 에이전트는 모델을 갖지 않으므로 등록 양식이 모델 제공사를 묻지 않는다.
  await expect(form.getByLabel("모델 제공사")).toHaveCount(0);
  await form.getByRole("button", { name: "등록" }).click();

  const card = page
    .getByRole("region", { name: "등록된 에이전트" })
    .locator("article");
  await expect(
    card.getByRole("heading", { name: registered.name }),
  ).toBeVisible();
  await expect(card.getByText(registered.model, { exact: true })).toHaveCount(
    0,
  );
  await expect(card.getByText(registered.code, { exact: true })).toHaveCount(0);
  await expect(
    card.getByText(registered.hermesProfile, { exact: true }),
  ).toHaveCount(0);
});

test("관리자는 다른 사람의 비공개 에이전트와 꺼진 에이전트를 목록에서 보고, 고친 뒤에도 주인을 보존한다 @both", async ({
  context,
  page,
}, testInfo) => {
  const other = await otherPersonsAgent(context, page, testInfo);
  await test.step("목록에 다른 사람 것과 꺼짐이 보인다", async () => {
    const changed = await page.request.patch(
      `/api/admin/agents/${other.code}`,
      {
        data: { enabled: false, visibility: "PRIVATE" },
      },
    );
    expect(changed.ok()).toBeTruthy();
    await page.goto("/admin/agents");
    const card = page
      .getByRole("region", { name: "등록된 에이전트" })
      .locator("article")
      .filter({ has: page.locator(`a[href="/admin/agents/${other.code}"]`) });
    await expect(card.getByText("다른 사람 것", { exact: true })).toBeVisible();
    await expect(card.getByText("꺼짐", { exact: true })).toBeVisible();
  });
  // 고치는 단계는 켜 둔 비공개 에이전트에서 시작한다.
  const enabled = await page.request.patch(`/api/admin/agents/${other.code}`, {
    data: { enabled: true, visibility: "PRIVATE" },
  });
  expect(enabled.ok()).toBeTruthy();
  const original = other.apiBaseUrl;
  const moved = `${original.replace("127.0.0.1", "localhost")}/`;
  const ownerUserId = other.ownerUserId;
  expect(ownerUserId).toBeTruthy();
  const ownerEmails: unknown[] = [];
  page.on("request", (request) => {
    if (
      request.method() === "PATCH" &&
      request.url().endsWith(`/api/admin/agents/${other.code}`)
    ) {
      ownerEmails.push(request.postDataJSON().ownerEmail);
    }
  });
  const ownerOf = async () =>
    (
      (await (await page.request.get("/api/admin/agents")).json()) as {
        code: string;
        ownerUserId: number;
        visibility: string;
      }[]
    ).find((agent) => agent.code === other.code);
  // 켜 둔 채로 남기지 않는다.
  try {
    await page.goto(`/admin/agents/${other.code}`);
    const section = adminSection(page);
    await expect(
      page.getByText("이 에이전트의 성격은 주인만 볼 수 있어요."),
    ).toBeVisible();
    await expect(
      page.getByRole("textbox", { name: `${other.name} 성격` }),
    ).toHaveCount(0);
    await expect(section).toBeVisible();

    await section.getByLabel(`${other.name} 에이전트 연결 주소`).fill(moved);
    await section.getByRole("button", { name: "주소 저장" }).click();
    await section.getByRole("button", { name: "사용 중지" }).click();
    await section.getByRole("button", { name: "다시 사용" }).click();
    expect((await ownerOf())?.ownerUserId).toBe(ownerUserId);
    // 관리 설정을 저장해도 비공개와 주인을 보존한다.
    const saved = page.waitForResponse(
      (response) =>
        response.request().method() === "PATCH" &&
        response.url().endsWith(`/api/admin/agents/${other.code}`),
    );
    await section.getByRole("button", { name: "사용 중지" }).click();
    expect((await saved).ok()).toBeTruthy();
    const kept = await ownerOf();
    expect(kept?.visibility).toBe("PRIVATE");
    expect(kept?.ownerUserId).toBe(ownerUserId);
    expect(ownerEmails.every((value) => value === undefined)).toBeTruthy();
  } finally {
    const restored = await page.request.patch(
      `/api/admin/agents/${other.code}`,
      {
        data: { enabled: false, visibility: "PRIVATE" },
      },
    );
    expect(restored.ok()).toBeTruthy();
  }
});

test("MEMBER는 관리 목록과 옛 관리 주소, 상세 화면의 관리 절을 쓰지 못한다", async ({
  context,
  page,
}) => {
  await setSession(context, {
    email: "member@example.com",
    name: "가족 사용자",
  });

  await page.goto("/agents");
  await expect(
    page.getByRole("heading", { name: "에이전트 등록" }),
  ).toHaveCount(0);
  await expect(page.getByText("다른 사람 것", { exact: true })).toHaveCount(0);
  await expect(page.locator('a[href="/agents/browser"]')).toHaveCount(0);
  await expect(page.getByRole("link", { name: "에이전트 관리" })).toHaveCount(
    0,
  );

  // 관리자 영역의 주소는 MEMBER 역할에게 열리지 않고 홈으로 넘어간다.
  await page.goto("/admin/agents");
  await expect(page).toHaveURL(HOME_URL);
  await expect(
    page.getByRole("navigation", { name: "관리자 메뉴" }),
  ).toHaveCount(0);

  await test.step("상세 화면에 관리 절이 없다", async () => {
    await page.goto(`/agents/${PERSONA_AGENT_CODE}`);
    // 화면이 다 그려진 뒤에 없는 것을 본다.
    await expect(page.getByRole("heading", { level: 1 })).toBeVisible();
    await expect(adminSection(page)).toHaveCount(0);
    await expect(deleteSection(page)).toHaveCount(0);
  });
});

test("에이전트 목록은 가로로 넘치지 않는다 @both", async ({
  page,
}, testInfo) => {
  await page.goto("/agents");
  await expect(page.locator('a[href="/agents/browser"]').first()).toBeVisible();
  const width = testInfo.project.name === "mobile" ? 390 : 1280;
  expect(
    await page.evaluate(() => document.documentElement.scrollWidth),
  ).toBeLessThanOrEqual(width);
});

test("관리 절에서 Hermes 주소와 사용 여부를 바꾸고, 닿지 않는 주소는 이유를 보이고 저장하지 않는다", async ({
  page,
}) => {
  await test.step("고친 주소가 새 값으로 보인다", async () => {
    const baseUrl = await hermesBaseUrl();
    const original = `${baseUrl}/p/browser`;
    // 같은 가짜 Hermes 를 가리키면서 글자는 다른 주소다. 확인이 지나가면서 값이 바뀌는 것을 본다.
    const moved = `${original.replace("127.0.0.1", "localhost")}/`;

    await page.goto("/admin/agents/browser");
    const address = adminSection(page).getByLabel(
      "브라우저 비서 에이전트 연결 주소",
    );
    await expect(address).toHaveValue(original);

    await address.fill(moved);
    await adminSection(page).getByRole("button", { name: "주소 저장" }).click();
    // 끝의 슬래시는 떼고 저장한다.
    await expect(address).toHaveValue(moved.slice(0, -1));

    await address.fill(original);
    await adminSection(page).getByRole("button", { name: "주소 저장" }).click();
    await expect(address).toHaveValue(original);
  });

  await test.step("닿지 않는 주소는 실패 이유가 그 자리에 보인다", async () => {
    const original = `${await hermesBaseUrl()}/p/browser`;

    await page.goto("/admin/agents/browser");
    const section = adminSection(page);
    await section
      .getByLabel("브라우저 비서 에이전트 연결 주소")
      .fill("http://127.0.0.1:1/p/browser");
    await section.getByRole("button", { name: "주소 저장" }).click();

    await expect(section.getByRole("alert")).toContainText("could not reach");

    // 저장되지 않았으므로 다시 열면 지금 값이 그대로다.
    await page.goto("/admin/agents/browser");
    await expect(
      adminSection(page).getByLabel("브라우저 비서 에이전트 연결 주소"),
    ).toHaveValue(original);
  });

  await test.step("사용 여부를 바꾼다", async () => {
    try {
      await page.goto("/admin/agents/browser");
      const section = adminSection(page);

      await section.getByRole("button", { name: "사용 중지" }).click();
      await expect(section.getByText("꺼짐", { exact: true })).toBeVisible();
      await section.getByRole("button", { name: "다시 사용" }).click();
      await expect(section.getByText("사용 중", { exact: true })).toBeVisible();

      await expect(
        section.getByRole("button", { name: "모델 목록 다시 읽기" }),
      ).toHaveCount(0);
      await expect(section.getByTestId("agent-model-list")).toHaveCount(0);
    } finally {
      const restored = await page.request.patch("/api/admin/agents/browser", {
        data: { enabled: true, visibility: "PRIVATE" },
      });
      expect(restored.ok()).toBeTruthy();
    }
  });
});
