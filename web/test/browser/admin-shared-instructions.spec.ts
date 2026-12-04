import { expect, test } from "./fixtures.ts";
import type { Page, Route } from "../../node_modules/@playwright/test/index.js";
import { clickAndWaitForResponse, openAdminMenu } from "./helpers.ts";

/**
 * 관리자 「공통 지침」 화면(docs/features/admin/shared-instructions/spec.md 의 REQ8 부터 REQ13)을 본다.
 *
 * 목록과 한 절 응답은 바꿔 끼운다. 실제로 저장하면 같은 그룹의 다른 검사가 받는 지침이 바뀌므로 쓰기 요청도 가로채 본문만 모은다.
 * 서버 라우트의 경로와 본문 전달은 `web/test/node/shared-instructions-route.test.ts` 가 본다.
 */

type Section = {
  key: string;
  title: string;
  scopes: string[];
  warning: string | null;
  body: string;
  defaultBody: string;
  state: "DEFAULT" | "MODIFIED" | "DEFAULT_CHANGED";
  revision: number;
  baseDefault: string | null;
  lastSavedByName: string | null;
  lastSavedAt: string | null;
  lastReason: string | null;
  qualityBundles: string[];
  versions?: {
    revision: number;
    body: string | null;
    savedByName: string | null;
    savedAt: string | null;
    restoredFrom: number | null;
    reason: string | null;
  }[];
};

const ALL = ["CONVERSATION", "SCHEDULED", "PROACTIVE"];
const SAVED_AT = "2026-12-03T01:00:00Z";

function section(key: string, title: string, overrides: Partial<Section> = {}): Section {
  const defaultBody = `${title} 기본 첫 줄\n${title} 기본 둘째 줄`;
  return {
    key,
    title,
    scopes: ALL,
    warning: null,
    body: defaultBody,
    defaultBody,
    state: "DEFAULT",
    revision: 0,
    baseDefault: null,
    lastSavedByName: null,
    lastSavedAt: null,
    lastReason: null,
    qualityBundles: [],
    versions: [],
    ...overrides,
  };
}

const MODIFIED_BODY = "이 서비스의 기능 기본 첫 줄\n관리자가 더한 줄";

function sections(): Section[] {
  return [
    section("ANSWER_FORMAT", "답변 형식"),
    section("RESULT_BLOCK", "정리된 결과", {
      warning: "화면이 이 절이 정한 블록을 읽어 결과 카드로 그린다. 형식을 바꾸면 결과 카드가 그려지지 않을 수 있다",
    }),
    section("TOOL_CALL", "도구 호출"),
    section("CONNECTION_CARD", "연결 카드", {
      warning: "그 문장을 빼면 에이전트가 연결 값을 대화로 받아 쓰게 될 수 있다",
    }),
    section("SERVICE_CONCEPTS", "이 서비스의 기능", {
      body: MODIFIED_BODY,
      state: "MODIFIED",
      revision: 3,
      lastSavedByName: "관리자 가",
      lastSavedAt: SAVED_AT,
      qualityBundles: ["service-concepts"],
      versions: [
        { revision: 3, body: MODIFIED_BODY, savedByName: "관리자 가", savedAt: SAVED_AT, restoredFrom: null, reason: null },
        { revision: 2, body: null, savedByName: "관리자 나", savedAt: SAVED_AT, restoredFrom: null, reason: null },
        {
          revision: 1,
          body: "이 서비스의 기능 기본 첫 줄\n처음 고친 줄",
          savedByName: null,
          savedAt: SAVED_AT,
          restoredFrom: null,
          reason: null,
        },
      ],
    }),
    section("MEMORY", "기억", { scopes: ["CONVERSATION", "SCHEDULED"] }),
  ];
}

type Write = { method: string; path: string; body: unknown };

/**
 * 공통 지침 서버 라우트를 바꿔 끼운다. 읽기는 `state` 의 절을 돌려주고, 쓰기는 `answer` 가 정한 응답을 돌려준다.
 * `answer` 가 없으면 저장한 글을 그대로 돌려준다.
 */
async function stub(
  page: Page,
  options: {
    list?: (route: Route) => Promise<void>;
    answer?: (write: Write, current: Section) => { status: number; json: unknown } | null;
  } = {},
): Promise<{ writes: Write[]; state: Map<string, Section> }> {
  const state = new Map(sections().map((item) => [item.key, item]));
  const writes: Write[] = [];
  await page.route(
    (url) => url.pathname.startsWith("/api/admin/shared-instructions"),
    async (route) => {
      const request = route.request();
      const path = new URL(request.url()).pathname.replace("/api/admin/shared-instructions", "");
      if (path === "") {
        if (options.list) return options.list(route);
        return route.fulfill({ json: [...state.values()].map(({ versions: _versions, ...rest }) => rest) });
      }
      const key = path.split("/")[1];
      const current = state.get(key);
      if (!current) return route.fulfill({ status: 404, json: { code: "SHARED_INSTRUCTION_UNKNOWN", message: "x" } });
      if (request.method() === "GET") return route.fulfill({ json: current });
      const write = { method: request.method(), path, body: request.postDataJSON() };
      writes.push(write);
      const answered = options.answer?.(write, current);
      if (answered) return route.fulfill({ status: answered.status, json: answered.json });
      const body = (write.body as { body?: string }).body ?? current.body;
      const next = { ...current, body, state: "MODIFIED" as const, revision: current.revision + 1 };
      state.set(key, next);
      return route.fulfill({ json: next });
    },
  );
  return { writes, state };
}

test("비서 설정 아래 공통 지침 줄이 있고 목록은 절마다 한 줄, 고친 절은 고침과 고친 사람을 보인다", async ({ page }, testInfo) => {
  await stub(page);
  await page.goto("/admin/instructions");

  const menu = await openAdminMenu(page, testInfo);
  await expect(menu.getByRole("link", { name: "공통 지침" })).toHaveAttribute("aria-current", "page");
  await page.keyboard.press("Escape");

  const table = page.getByRole("table", { name: "공통 지침 절" });
  await expect(table.locator("tbody tr")).toHaveCount(sections().length);
  const modified = table.locator('tr[data-key="SERVICE_CONCEPTS"]');
  await expect(modified).toContainText("고침");
  await expect(modified).toContainText("관리자 가");
  await expect(modified).toContainText("모든 실행");
  await expect(modified).toContainText(`${MODIFIED_BODY.length}자`);
  await expect(table.locator('tr[data-key="MEMORY"]')).toContainText("대화와 예약 작업 실행");
  await expect(table.locator('tr[data-key="ANSWER_FORMAT"]')).toContainText("기본값");
});

test("읽지 못한 줄이 있어 목록이 500 이면 그 까닭을 안내한다", async ({ page }) => {
  await stub(page, {
    list: (route) =>
      route.fulfill({ status: 500, json: { code: "SHARED_INSTRUCTION_UNREADABLE", message: "unreadable" } }),
  });
  await page.goto("/admin/instructions");

  const alert = page.getByRole("alert").filter({ hasText: "읽지 못한 절이 있어" });
  await expect(alert).toBeVisible();
  await expect(alert.getByRole("button", { name: "다시 읽기" })).toBeVisible();
});

test("경고가 있는 절만 경고를 보이고 경고가 있어도 저장한다. 100자를 늘리면 +100자다", async ({ page }) => {
  const { writes } = await stub(page);

  await page.goto("/admin/instructions/ANSWER_FORMAT");
  await expect(page.getByRole("textbox", { name: "본문" })).toBeVisible();
  await expect(page.getByTestId("instruction-warning")).toHaveCount(0);

  await page.goto("/admin/instructions/CONNECTION_CARD");
  await expect(page.getByTestId("instruction-warning")).toContainText("연결 값을 대화로 받아");

  await page.goto("/admin/instructions/RESULT_BLOCK");
  await expect(page.getByTestId("instruction-warning")).toContainText("결과 카드가 그려지지 않을 수 있다");
  const editor = page.getByRole("textbox", { name: "본문" });
  const original = await editor.inputValue();
  await editor.fill(original + "가".repeat(100));
  await expect(page.getByTestId("instruction-length")).toContainText("기본값보다 +100자");
  await expect(page.getByText("늘어난 글은 모든 실행마다 입력에 매번 들어가요.")).toBeVisible();

  await clickAndWaitForResponse(page, page.getByRole("button", { name: "저장", exact: true }), "PUT", /\/RESULT_BLOCK$/);
  await expect(page.getByRole("status")).toContainText("저장했어요");
  expect(writes).toEqual([{ method: "PUT", path: "/RESULT_BLOCK", body: { body: original + "가".repeat(100), revision: 0 } }]);

  await page.goto("/admin/instructions");
  await expect(page.locator('tr[data-key="RESULT_BLOCK"]')).toContainText("고침");
});

test("저장이 충돌하면 쓰던 글이 남고 지금 글과의 차이를 보이며 다시 읽은 revision 으로 다시 저장한다", async ({ page }) => {
  let first = true;
  const { writes, state } = await stub(page, {
    answer: (write, current) => {
      if (!first) return null;
      first = false;
      // 다른 관리자가 먼저 저장한 것처럼 서버의 절을 바꾸고 409 를 돌려준다.
      state.set(current.key, { ...current, body: "다른 관리자의 글", revision: current.revision + 1 });
      return { status: 409, json: { code: "SHARED_INSTRUCTION_CONFLICT", message: "conflict" } };
    },
  });
  await page.goto("/admin/instructions/SERVICE_CONCEPTS");
  const editor = page.getByRole("textbox", { name: "본문" });
  await editor.fill("내가 쓰던 글");

  // 409 를 기다린다. clickAndWaitForResponse 는 성공 응답만 받는다.
  const rejected = page.waitForResponse(
    (response) => response.request().method() === "PUT" && response.url().endsWith("/SERVICE_CONCEPTS"),
  );
  await page.getByRole("button", { name: "저장", exact: true }).click();
  expect((await rejected).status()).toBe(409);
  await expect(page.getByRole("alert").filter({ hasText: "다른 관리자가 먼저" })).toBeVisible();
  await expect(editor).toHaveValue("내가 쓰던 글");
  const diff = page.getByRole("region", { name: "지금 저장된 글과 쓰던 글의 차이" });
  await expect(diff.locator('[data-diff="removed"]')).toHaveText([/다른 관리자의 글/]);
  await expect(diff.locator('[data-diff="added"]')).toHaveText([/내가 쓰던 글/]);

  await clickAndWaitForResponse(page, page.getByRole("button", { name: "저장", exact: true }), "PUT", /\/SERVICE_CONCEPTS$/);
  await expect(page.getByRole("status")).toContainText("저장했어요");
  expect(writes.map((write) => (write.body as { revision: number }).revision)).toEqual([3, 4]);
});

test("이력에서 버전을 고르면 더한 줄과 뺀 줄을 보이고 그 버전으로 되돌린다", async ({ page }) => {
  const { writes } = await stub(page);
  await page.goto("/admin/instructions/SERVICE_CONCEPTS");

  const history = page.getByRole("region", { name: "이력" });
  await expect(history.getByRole("button", { name: /버전/ })).toHaveCount(3);
  await expect(history.getByRole("button", { name: /버전 2/ })).toContainText("기본값으로 되돌림");
  await expect(history.getByRole("button", { name: /버전 1/ })).toContainText("지운 사용자");

  await history.getByRole("button", { name: /버전 1/ }).click();
  const diff = page.getByRole("region", { name: "버전 1 비교" });
  await expect(diff.locator('[data-diff="removed"]')).toHaveText([/관리자가 더한 줄/]);
  await expect(diff.locator('[data-diff="added"]')).toHaveText([/처음 고친 줄/]);
  await page.getByLabel("기본값과 비교").check();
  await expect(diff.locator('[data-diff="removed"]')).toHaveText([/기본 둘째 줄/]);

  await clickAndWaitForResponse(
    page,
    page.getByRole("button", { name: "이 버전으로 되돌리기" }),
    "POST",
    /\/SERVICE_CONCEPTS\/restore$/,
  );
  expect(writes).toEqual([{ method: "POST", path: "/SERVICE_CONCEPTS/restore", body: { toRevision: 1, revision: 3 } }]);
  await expect(page.getByRole("status")).toContainText("버전 1 으로 되돌렸어요");
});
