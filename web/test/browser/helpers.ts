import { createHash } from "node:crypto";
import type {
  Locator,
  Page,
  TestInfo,
} from "../../node_modules/@playwright/test/index.js";
import playwright from "../../node_modules/@playwright/test/index.js";
import { SignJWT } from "../../node_modules/jose/dist/webapi/index.js";
import {
  CONTROL_PLANE_BASE_URL,
  JWT_SECRET,
  RUN_ID,
  TEST_EMAIL,
} from "./settings.ts";

const { expect } = playwright;

/** 같은 검사의 준비와 정리가 같은 주소를 쓰되, 폭·반복·실행이 바뀌면 새 사용자를 만든다. */
export function isolatedUser(testInfo: TestInfo, prefix: string) {
  const namespace = createHash("sha256")
    .update(
      `${RUN_ID}:${testInfo.testId}:${testInfo.project.name}:${testInfo.repeatEachIndex}:${testInfo.retry}`,
    )
    .digest("hex")
    .slice(0, 16);
  return {
    email: `${prefix}-${namespace}@example.com`,
    name: "브라우저 검사 사용자",
  };
}

/** HTTP 응답의 머리만 도착한 상태와 본문까지 읽힌 상태를 구분한다. SSE에는 쓰지 않는다. */
export async function clickAndWaitForResponse(
  page: Page,
  target: Locator,
  method: string,
  pathname: RegExp,
) {
  const responsePromise = page.waitForResponse(
    (candidate) =>
      candidate.request().method() === method &&
      pathname.test(new URL(candidate.url()).pathname),
  );
  await target.click();
  const response = await responsePromise;
  expect(await response.finished(), "상태를 바꾸는 응답이 끊겼다").toBeNull();
  expect(
    response.ok(),
    `${method} 요청이 실패했다: ${response.status()}`,
  ).toBeTruthy();
  return response;
}

export const FIXED_BROWSER_NOW = new Date("2026-10-07T03:00:00Z");

/** 날짜만 고정하고 폴링과 애니메이션의 타이머는 계속 흐르게 한다. */
export async function fixBrowserTime(page: Page, at = FIXED_BROWSER_NOW) {
  await page.clock.setFixedTime(at);
}

/** 실제 응답과 화면 반영을 확인하면서 브라우저 타이머만 한 주기씩 진행한다. */
export async function advanceClockUntil(
  page: Page,
  intervalMs: number,
  ready: () => boolean | Promise<boolean>,
  message: string,
) {
  await expect
    .poll(
      async () => {
        if (await ready()) return true;
        await page.clock.fastForward(intervalMs);
        return ready();
      },
      { message, timeout: 10_000, intervals: [100, 250] },
    )
    .toBe(true);
}

/** 주소 변경과 조작할 단추의 준비를 확인한 뒤, 진행 중인 화면 전환의 스냅샷이 사라질 때까지 기다린다. */
export async function waitForViewTransition(page: Page) {
  await page.waitForFunction(() =>
    document
      .getAnimations()
      .every(
        (animation) =>
          !(
            animation.effect instanceof KeyframeEffect &&
            animation.effect.pseudoElement?.startsWith("::view-transition") &&
            animation.playState !== "finished"
          ),
      ),
  );
}

/** `GET /api/admin/model-tiers` 가 내는 그룹 칸 정의다. */
export type GroupModelTiers = {
  tiers: {
    tier: string;
    provider: string | null;
    model: string | null;
    reasoningEffort: string | null;
  }[];
  groupDefaultTier: string | null;
};

/** 관리자 세션으로 그룹 칸 정의를 읽는다. 바꾸는 검사는 이 값을 들고 있다가 끝에 되돌린다. */
export async function readGroupModelTiers(
  page: Page,
): Promise<GroupModelTiers> {
  const response = await page.request.get("/api/admin/model-tiers");
  expect(
    response.ok(),
    `칸 정의를 읽지 못했다: ${response.status()}`,
  ).toBeTruthy();
  return (await response.json()) as GroupModelTiers;
}

/** 관리자 세션으로 그룹 칸 정의와 그룹 기본 칸을 저장한다. 칸 정의는 그대로 두고 기본 칸만 바꿀 때도 쓴다. */
export async function saveGroupModelTiers(
  page: Page,
  tiers: GroupModelTiers["tiers"],
  defaultTier: string | null,
): Promise<void> {
  const response = await page.request.put("/api/chat/model-tiers/group", {
    data: {
      tiers: tiers.map(({ tier, provider, model, reasoningEffort }) => ({
        tier,
        provider,
        model,
        reasoningEffort,
      })),
      defaultTier,
    },
  });
  expect(
    response.ok(),
    `칸 정의를 저장하지 못했다: ${response.status()} ${await response.text()}`,
  ).toBeTruthy();
}

/** 관리자 세션으로 그룹 칸 정의를 읽어 그 칸이 가리키는 provider 를 돌려준다. 빈 칸이면 실패한다. */
export async function filledTierProvider(
  page: Page,
  tier: string,
): Promise<string> {
  const { tiers } = await readGroupModelTiers(page);
  const provider = tiers.find((it) => it.tier === tier)?.provider;
  expect(provider, `${tier} 칸이 비어 있다`).toBeTruthy();
  return provider!;
}

/** 이름 아래의 맡긴 일 한 줄이다(docs/features/chat/single-chat-ui/spec.md 의 REQ6). 보이는 것만 고른다 */
export function progressLine(page: Page): Locator {
  return page.getByTestId("task-progress").filter({ visible: true });
}

/** 오른쪽 위에 떠 있는 이름 단추다. 설정을 연다(docs/features/platform/ui-redesign/spec.md 의 REQ8). */
export function settingsButton(page: Page): Locator {
  return page.getByRole("link", { name: /설정 열기$/ });
}

/**
 * 설정의 「계정」 묶음을 연다. 관리자 화면과 로그아웃이 이 묶음에 있다(docs/features/chat/single-chat-ui/spec.md 의 REQ4).
 * 휴대폰은 묶음 목록이 `/settings` 에서만 보인다.
 */
export async function openAccountMenu(
  page: Page,
  _testInfo?: TestInfo,
): Promise<Locator> {
  await page.goto("/settings");
  const group = page.getByRole("group", { name: "계정" });
  await expect(group).toBeVisible();
  return group;
}

/** 설정의 "화면 모양" 을 열고 본문을 돌려준다. 테마 팩, 비서 모습(고를 팩이 둘 이상일 때), 화면 밝기, 투명도 줄이기가 있다. */
export async function openAppearance(page: Page): Promise<Locator> {
  await page.goto("/settings/appearance");
  const main = page.getByRole("main");
  await expect(
    main.getByRole("heading", { name: "화면 모양", level: 1 }),
  ).toBeVisible();
  return main;
}

/** 웹을 거치지 않고 계정의 팩을 바꾼다. 웹이 모르는 이름도 저장할 수 있다. */
export async function saveAccountThemePack(email: string, themePack: string) {
  const response = await controlPlane(email, "PUT", "me/theme-pack", {
    themePack,
  });
  expect(response.status, "계정의 팩을 바꾸지 못했다").toBe(200);
}

/** 웹을 거치지 않고 계정의 비서 아바타 팩을 바꾼다. 웹이 모르는 이름도 저장할 수 있다. */
export async function saveAccountAvatarPack(email: string, avatarPack: string) {
  const response = await controlPlane(email, "PUT", "me/avatar-pack", {
    avatarPack,
  });
  expect(response.status, "계정의 비서 모습을 바꾸지 못했다").toBe(200);
}

/** 모서리가 지금 팩의 그 크기인지 본다. 값은 팩마다 달라 숫자로 적지 않는다. */
export async function expectCorner(
  target: Locator,
  corner: "top-left" | "bottom-left" | "bottom-right",
  size: "md" | "lg" | "2xl",
) {
  const expected = await target.page().evaluate((name) => {
    const probe = document.createElement("div");
    probe.style.borderRadius = `var(--corner-${name})`;
    document.body.append(probe);
    const radius = getComputedStyle(probe).borderTopLeftRadius;
    probe.remove();
    return radius;
  }, size);
  expect(expected, "팩이 모서리 값을 갖는다").not.toBe("0px");
  await expect(target).toHaveCSS(`border-${corner}-radius`, expected);
}

/** 기본 비서 목록을 읽고 새 대화에 글을 쓸 수 있을 때까지 기다린다. */
export async function waitForStartComposer(page: Page) {
  await expect(page.getByRole("textbox", { name: "메시지" })).toBeEnabled();
}

/** 입력창의 더하기 단추다. 사진과 파일, 모델이 그 메뉴에 있다. */
export function addButton(page: Page): Locator {
  return page
    .getByTestId("composer-shell")
    .getByRole("button", { name: "더하기" });
}

/** 휴대폰에서 아래에 붙는 줄이 떠 있는 메뉴를 덮지도, 메뉴에서 멀리 떨어지지도 않는다. */
export async function expectJustAboveMenu(
  page: Page,
  bar: Locator,
): Promise<void> {
  const menu = page.getByRole("navigation", { name: "주요 화면" });
  await expect
    .poll(async () => {
      const box = (await bar.boundingBox())!;
      const gap = (await menu.boundingBox())!.y - (box.y + box.height);
      return gap >= 0 && gap <= 48 ? "메뉴 바로 위" : `메뉴와의 간격 ${gap}px`;
    })
    .toBe("메뉴 바로 위");
}

/** 더하기 메뉴를 열고 그 메뉴를 돌려준다. */
export async function openAddMenu(page: Page): Promise<Locator> {
  // 첫 화면 주소는 기본 대화 주소로 문서째 넘어간다. 넘어가기 전에 연 메뉴는 그때 사라진다.
  await expect(page).toHaveURL(/\/chat\/[^/]+$/);
  await addButton(page).click();
  const menu = page.getByRole("menu");
  await expect(menu).toBeVisible();
  return menu;
}

/** 더하기 메뉴의 「모델」 로 모델 목록을 열고 그 목록을 돌려준다. */
export async function openModelList(page: Page): Promise<Locator> {
  await openAddMenu(page);
  const picker = page.getByTestId("model-tier-picker");
  await expect(picker).not.toHaveAttribute("data-disabled");
  // 목록을 열면 오늘 공용 사용량을 다시 읽는다. 다음 이동이 그 요청의 대역을 끊지 않게 끝까지 기다린다.
  const refreshed = page.waitForResponse(
    (response) => new URL(response.url()).pathname === "/api/chat/model-tiers",
  );
  await picker.click();
  await refreshed;
  const list = page.getByTestId("model-tier-list");
  await expect(list).toBeVisible();
  return list;
}

/** 더하기 메뉴를 열어 「모델」 줄의 지금 값을 보고 닫는다. 모델 목록이 열려 있으면 먼저 닫는다. */
export async function expectModel(page: Page, label: string): Promise<void> {
  const list = page.getByTestId("model-tier-list");
  if (await list.isVisible()) await page.keyboard.press("Escape");
  await expect(list).toHaveCount(0);
  const menu = await openAddMenu(page);
  await expect(menu.getByTestId("model-tier-current")).toHaveText(label);
  await page.keyboard.press("Escape");
  await expect(menu).toHaveCount(0);
}

/** 그 사용자의 메일로 서명한 토큰으로 Control Plane 의 `/api/v1/` 아래 경로를 부른다. */
async function controlPlane(
  email: string,
  method: string,
  path: string,
  body?: unknown,
): Promise<Response> {
  const token = await new SignJWT({})
    .setProtectedHeader({ alg: "HS256" })
    .setSubject(email)
    .setIssuedAt()
    .setExpirationTime("2m")
    .sign(new TextEncoder().encode(JWT_SECRET));
  return fetch(`${CONTROL_PLANE_BASE_URL}/api/v1/${path}`, {
    method,
    headers: {
      Authorization: `Bearer ${token}`,
      ...(body === undefined ? {} : { "Content-Type": "application/json" }),
    },
    body: body === undefined ? undefined : JSON.stringify(body),
  });
}

/** 그 사용자의 토큰으로 test-support 경로를 부른다. */
function testSupport(
  email: string,
  method: string,
  path: string,
  body?: unknown,
): Promise<Response> {
  return controlPlane(email, method, `test-support/${path}`, body);
}

/** 그 사용자의 기본 대화를 읽는다. 아직 열지 않았으면 null 이다. 화면이 부르는 웹 라우트가 없어 Control Plane 에서 바로 읽는다. */
export async function readRoom(
  email = TEST_EMAIL,
): Promise<{ id: string; agentCode: string } | null> {
  const response = await controlPlane(email, "GET", "chat/conversations/room");
  if (response.status === 404) return null;
  expect(response.status, "기본 대화를 읽지 못했다").toBe(200);
  return (await response.json()) as { id: string; agentCode: string };
}

/** 그 사용자의 기본 대화를 열고 그 id 를 돌려준다. 없으면 만든다. */
export async function openRoom(email: string): Promise<string> {
  const response = await controlPlane(email, "POST", "chat/conversations/room");
  expect(response.status, "기본 대화를 열지 못했다").toBe(200);
  return ((await response.json()) as { id: string }).id;
}

/**
 * 공용 검사 사용자의 기본 대화를 그 주소로 바로 연다. `/` 는 기본 대화를 만든 뒤 문서를 한 번 더 읽어 두 배 넘게 걸린다. 첫 주소에서 넘어가는
 * 것을 보지 않는 검사의 준비에 쓴다. 다른 사용자로 로그인했으면 `/` 를 연다.
 */
export async function openStart(page: Page): Promise<void> {
  await page.goto(`/chat/${await openRoom(TEST_EMAIL)}`);
}

/** 가짜 Hermes 가 남긴 개인 요령을 실제 기억 화면에서 읽을 수 있게 준비한다. */
export async function seedTaskKnowledge(
  email: string,
  conversationId: string,
  title: string,
  content: string,
  target?: { site: string; section: string },
): Promise<number> {
  const result = await testSupport(email, "POST", "task-knowledge", {
    conversationId,
    title,
    content,
    ...target,
  });
  if (!result.ok) {
    throw new Error(
      `개인 요령을 준비하지 못했다: ${result.status} ${await result.text()}`,
    );
  }
  return ((await result.json()) as { id: number }).id;
}

/** 그 사용자가 말해 준 사이트의 사실로 검토 전 공용 제안을 낸다. */
export async function seedTaskProposal(
  email: string,
  proposal: { site: string; section: string; content: string },
): Promise<number> {
  const result = await testSupport(
    email,
    "POST",
    "task-knowledge/proposals",
    proposal,
  );
  if (!result.ok) {
    throw new Error(
      `공용 제안을 준비하지 못했다: ${result.status} ${await result.text()}`,
    );
  }
  return ((await result.json()) as { id: number }).id;
}

/**
 * 그 사용자의 기본 비서를 그 에이전트로 둔다. 검사 사용자는 허용 목록 없이 들어와 기본 비서가 없고, 새 대화는 기본 비서로만
 * 열린다(docs/features/chat/assistant-hub/spec.md 의 REQ4).
 */
export async function usePrimary(email: string, agentCode: string) {
  const response = await testSupport(
    email,
    "PUT",
    `primary-agent/${agentCode}`,
  );
  expect(response.status, `${agentCode} 를 기본 비서로 두지 못했다`).toBe(200);
}

/** 그 사용자의 기본 비서를 없앤다. 기본 비서는 지울 수 없으므로 검사가 만든 에이전트를 지우기 전에 부른다. */
export async function clearPrimary(email: string) {
  const response = await testSupport(email, "DELETE", "primary-agent");
  expect(response.status, "기본 비서를 없애지 못했다").toBe(200);
}

/**
 * test-support 의 대화 만들기가 잠시 바꾼 기본 비서와 에이전트 주인을 되돌린다. 공통 fixture 가 검사마다 부른다.
 * 바꾼 것이 없으면 그대로다.
 */
/**
 * 그 사용자의 기본 대화를 지운 것으로 적는다. 브라우저 검사는 사용자 하나를 함께 쓰고 대화는 기본 대화 하나라
 * (docs/features/chat/single-chat-ui/spec.md 의 REQ1), 공통 fixture 가 검사마다 불러 앞 검사의 대화가 섞이지 않게 한다.
 */
export async function resetRoom(email = TEST_EMAIL) {
  const response = await testSupport(email, "DELETE", "chat/room");
  expect(response.status, "기본 대화를 비우지 못했다").toBe(204);
}

export async function restorePrimaries() {
  const response = await testSupport(
    TEST_EMAIL,
    "POST",
    "primary-agent/restore",
  );
  expect(response.status, "잠시 바꾼 기본 비서를 되돌리지 못했다").toBe(200);
}

/**
 * 그 사용자의 실행 하나를 그 에이전트가 돈 것으로 바꾼다. `@` 맡기기를 없애기 전에 남은 맡김과 같은 꼴을 만든다
 * (docs/features/chat/assistant-hub/spec.md 의 REQ6).
 */
export async function relabelExecution(
  email: string,
  executionId: number,
  agentCode: string,
) {
  const response = await testSupport(
    email,
    "PUT",
    `chat/executions/${executionId}/agent/${agentCode}`,
  );
  expect(response.status, `실행 ${executionId} 을 바꾸지 못했다`).toBe(200);
}

/**
 * 그 에이전트와의 빈 대화를 만들고 그 대화를 연다. test-support 경로가 그 에이전트를 그 사용자의 기본 비서로 잠시 둔다.
 *
 * <p>새 대화는 기본 비서로만 열리고 비서가 아닌 대화는 읽기 전용이라(docs/features/chat/assistant-hub/spec.md 의 REQ4, REQ5) 다른
 * 에이전트의 입력창을 보는 검사가 쓴다. 공통 fixture 가 검사가 끝나면 {@link restorePrimaries} 로 되돌린다.
 */
export async function openConversationWith(
  page: Page,
  agentCode: string,
  email = TEST_EMAIL,
): Promise<string> {
  const conversationId = await seedConversation(agentCode, email);
  await page.goto(`/chat/${conversationId}`);
  return conversationId;
}

/** {@link openConversationWith} 의 대화를 만들기만 하고 공개 식별자를 돌려준다. 화면을 열기 전에 route 를 거는 검사가 쓴다. */
export async function seedConversation(
  agentCode: string,
  email = TEST_EMAIL,
): Promise<string> {
  const response = await testSupport(email, "POST", "chat/conversations", {
    agentCode,
  });
  expect(
    response.status,
    `${agentCode} 와의 대화를 만들지 못했다: ${await response.clone().text()}`,
  ).toBe(200);
  const { conversationId } = (await response.json()) as {
    conversationId: string;
  };
  return conversationId;
}

/** 주소 이동 검사에서 사용할 기본 대화 밖의 대화를 만든다. */
export async function seedNonRoomConversation(
  title: string,
  { agentCode = "browser", check = false, email = TEST_EMAIL } = {},
): Promise<string> {
  const response = await testSupport(
    email,
    "POST",
    "chat/non-room-conversations",
    { agentCode, title, check },
  );
  expect(
    response.status,
    `검사 대화를 만들지 못했다: ${await response.clone().text()}`,
  ).toBe(200);
  return ((await response.json()) as { conversationId: string }).conversationId;
}

/**
 * 관리자 메뉴를 찾는다. 휴대폰 프로젝트에서는 메뉴가 서랍 안에 있어 머리의 단추로 먼저 연다.
 *
 * <p>넓은 화면은 메뉴가 늘 보인다. 서랍이 닫힌 휴대폰에서는 접근성 트리에 메뉴가 없다.
 */
export async function openAdminMenu(
  page: Page,
  testInfo: TestInfo,
): Promise<Locator> {
  if (testInfo.project.name === "mobile") {
    await page.getByRole("button", { name: "관리자 메뉴 열기" }).click();
  }
  const menu = page.getByRole("navigation", { name: "관리자 메뉴" });
  await expect(menu).toBeVisible();
  return menu;
}

/** 관리자 메뉴의 줄을 누르고, 탭을 주면 그 줄의 화면 위 탭까지 누른다. */
export async function openAdminScreen(
  page: Page,
  testInfo: TestInfo,
  row: string,
  tab?: string,
): Promise<void> {
  const menu = await openAdminMenu(page, testInfo);
  await menu.getByRole("link", { name: row, exact: true }).click();
  if (tab === undefined) return;
  await page
    .getByRole("navigation", { name: `${row} 탭`, exact: true })
    .getByRole("link", { name: tab, exact: true })
    .click();
}

/** 골라진 관리자 메뉴의 줄과 탭이 각각 하나이고 그 이름인지 본다. 휴대폰에서 연 서랍은 닫아 둔다. */
export async function expectAdminPlace(
  page: Page,
  testInfo: TestInfo,
  row: string,
  tab?: string,
): Promise<void> {
  const menu = await openAdminMenu(page, testInfo);
  await expect(menu.locator('[aria-current="page"]')).toHaveText([row]);
  if (testInfo.project.name === "mobile") {
    await page.keyboard.press("Escape");
    await expect(menu).toHaveCount(0);
  }
  const tabs = page.getByRole("navigation", {
    name: `${row} 탭`,
    exact: true,
  });
  if (tab === undefined) await expect(tabs).toHaveCount(0);
  else await expect(tabs.locator('[aria-current="page"]')).toHaveText([tab]);
}

/** `routeHandoffEvents` 가 화면의 `window` 에 두는 것이다. 대화마다 열어 둔 연결 하나를 갖는다. */
type HeldEvents = {
  heldEvents?: Map<string, ReadableStreamDefaultController<Uint8Array>>;
};

/**
 * 대화 단위 SSE 를 실제 서버처럼 끝나지 않는 연결로 열어 두고, `bump` 를 부르면 승인 사건 하나를 보내 카드 목록을 다시 읽게 한다.
 * 넘기기를 적거나 닫을 때 Control Plane 이 보내는 사건과 같다.
 *
 * <p>`route.fulfill` 은 응답을 끝내 사건을 보낼 때마다 화면이 다시 이을 때까지 5초를 기다리게 한다. 그래서 화면의 `fetch` 를 감싼다.
 * 화면을 열기 전에 부른다.
 */
export async function routeHandoffEvents(page: Page, conversationId: string) {
  await page.addInitScript((conversationId) => {
    const original = window.fetch.bind(window);
    const held = ((window as HeldEvents).heldEvents ??= new Map());
    window.fetch = async (input, init) => {
      const { pathname } = new URL(
        input instanceof Request ? input.url : input,
        location.href,
      );
      if (pathname !== `/api/chat/conversations/${conversationId}/events`)
        return original(input, init);
      const body = new ReadableStream<Uint8Array>({
        start(controller) {
          held.set(conversationId, controller);
          init?.signal?.addEventListener("abort", () => {
            if (held.get(conversationId) === controller)
              held.delete(conversationId);
            controller.error(new DOMException("끊음", "AbortError"));
          });
        },
      });
      return new Response(body, {
        headers: { "Content-Type": "text/event-stream; charset=utf-8" },
      });
    };
  }, conversationId);
  return {
    bump: async () => {
      await page.waitForFunction(
        (conversationId) =>
          (window as HeldEvents).heldEvents?.has(conversationId),
        conversationId,
      );
      await page.evaluate((conversationId) => {
        const event = { type: "approval", conversationId, detail: "handoff" };
        (window as HeldEvents)
          .heldEvents!.get(conversationId)!
          .enqueue(
            new TextEncoder().encode(`data: ${JSON.stringify(event)}\n\n`),
          );
      }, conversationId);
    },
  };
}

/** 고른 요소들의 자리가 서로 겹치지 않는지 본다. 줄이 바뀌면 자리도 나뉘므로 폭마다 부른다. */
export async function expectNoOverlap(targets: Locator): Promise<void> {
  const boxes = await targets.evaluateAll((elements) =>
    elements.map((element) => {
      const { left, right, top, bottom } = element.getBoundingClientRect();
      return { text: element.textContent, left, right, top, bottom };
    }),
  );
  expect(boxes.length).toBeGreaterThan(1);
  const overlaps = boxes.flatMap((a, index) =>
    boxes
      .slice(index + 1)
      .filter(
        (b) =>
          Math.min(a.right, b.right) - Math.max(a.left, b.left) > 1 &&
          Math.min(a.bottom, b.bottom) - Math.max(a.top, b.top) > 1,
      )
      .map((b) => `${a.text} / ${b.text}`),
  );
  expect(overlaps, "글이 서로 겹치지 않는다").toEqual([]);
}

/** 넓은 폭의 검사를 1120px 로 줄인다. 휴대폰 폭은 그대로 둔다. */
export async function narrowDesktop(page: Page): Promise<void> {
  if ((page.viewportSize()?.width ?? 0) > 1120)
    await page.setViewportSize({ width: 1120, height: 900 });
}
