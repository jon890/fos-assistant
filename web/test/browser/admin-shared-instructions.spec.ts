import { expect, test } from "./fixtures.ts";
import type { Page, Route } from "../../node_modules/@playwright/test/index.js";
import { clickAndWaitForResponse, expectAdminPlace } from "./helpers.ts";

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
  installationWide: boolean;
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

function section(
  key: string,
  title: string,
  overrides: Partial<Section> = {},
): Section {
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
    installationWide: false,
    versions: [],
    ...overrides,
  };
}

const MODIFIED_BODY = "이 서비스의 기능 기본 첫 줄\n관리자가 더한 줄";

function sections(): Section[] {
  return [
    section("ANSWER_FORMAT", "답변 형식"),
    section("RESULT_BLOCK", "정리된 결과", {
      warning:
        "화면이 이 절이 정한 블록을 읽어 결과 카드로 그린다. 형식을 바꾸면 결과 카드가 그려지지 않을 수 있다",
    }),
    section("TOOL_CALL", "도구 호출"),
    section("TOOL_FAILURE", "도구가 실패했을 때", {
      body: "고친 실패 안내",
      state: "DEFAULT_CHANGED",
      revision: 2,
      baseDefault:
        "도구가 실패했을 때 옛 기본 첫 줄\n도구가 실패했을 때 기본 둘째 줄",
      lastSavedByName: "관리자 가",
      lastSavedAt: SAVED_AT,
    }),
    section("CONNECTION_CARD", "연결 카드", {
      installationWide: true,
      warning:
        "그 문장을 빼면 에이전트가 연결 값을 대화로 받아 쓰게 될 수 있다",
    }),
    section("SERVICE_CONCEPTS", "이 서비스의 기능", {
      body: MODIFIED_BODY,
      state: "MODIFIED",
      revision: 3,
      lastSavedByName: "관리자 가",
      lastSavedAt: SAVED_AT,
      qualityBundles: ["service-concepts"],
      versions: [
        {
          revision: 3,
          body: MODIFIED_BODY,
          savedByName: "관리자 가",
          savedAt: SAVED_AT,
          restoredFrom: null,
          reason: null,
        },
        {
          revision: 2,
          body: null,
          savedByName: "관리자 나",
          savedAt: SAVED_AT,
          restoredFrom: null,
          reason: null,
        },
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
    answer?: (
      write: Write,
      current: Section,
    ) => { status: number; json: unknown } | null;
  } = {},
): Promise<{ writes: Write[]; state: Map<string, Section> }> {
  const state = new Map(sections().map((item) => [item.key, item]));
  const writes: Write[] = [];
  await page.route(
    (url) => url.pathname.startsWith("/api/admin/shared-instructions"),
    async (route) => {
      const request = route.request();
      const path = new URL(request.url()).pathname.replace(
        "/api/admin/shared-instructions",
        "",
      );
      if (path === "") {
        if (options.list) return options.list(route);
        return route.fulfill({
          json: [...state.values()].map(
            ({ versions: _versions, ...rest }) => rest,
          ),
        });
      }
      if (path === "/preview") {
        const scope = new URL(request.url()).searchParams.get("scope") ?? "";
        const text = `# 답변 형식\n\n${scope} 전체 글`;
        return route.fulfill({ json: { text, chars: text.length } });
      }
      const key = path.split("/")[1];
      const current = state.get(key);
      if (!current)
        return route.fulfill({
          status: 404,
          json: { code: "SHARED_INSTRUCTION_UNKNOWN", message: "x" },
        });
      if (request.method() === "GET") return route.fulfill({ json: current });
      const write = {
        method: request.method(),
        path,
        body: request.postDataJSON(),
      };
      writes.push(write);
      const answered = options.answer?.(write, current);
      if (answered)
        return route.fulfill({ status: answered.status, json: answered.json });
      if (path.endsWith("/default-change")) {
        const adopted = (write.body as { action: string }).action === "ADOPT";
        const next = adopted
          ? {
              ...current,
              body: current.defaultBody,
              state: "DEFAULT" as const,
              baseDefault: null,
              revision: current.revision + 1,
            }
          : { ...current, state: "MODIFIED" as const, baseDefault: null };
        state.set(key, next);
        return route.fulfill({ json: next });
      }
      const body = (write.body as { body?: string }).body ?? current.body;
      const next = {
        ...current,
        body,
        state: "MODIFIED" as const,
        revision: current.revision + 1,
      };
      state.set(key, next);
      return route.fulfill({ json: next });
    },
  );
  return { writes, state };
}

test("공통 지침 저장은 충돌, 재시작, 늦은 응답에도 쓰던 글을 지키고 이력과 기본값으로 되돌린다", async ({
  page,
}) => {
  await test.step("저장이 충돌하면 쓰던 글이 남고 지금 글과의 차이를 보이며 다시 읽은 revision 으로 다시 저장한다", async () => {
    let first = true;
    const { writes, state } = await stub(page, {
      answer: (write, current) => {
        if (!first) return null;
        first = false;
        // 다른 관리자가 먼저 저장한 것처럼 서버의 절을 바꾸고 409 를 돌려준다.
        state.set(current.key, {
          ...current,
          body: "다른 관리자의 글",
          revision: current.revision + 1,
        });
        return {
          status: 409,
          json: { code: "SHARED_INSTRUCTION_CONFLICT", message: "conflict" },
        };
      },
    });
    await page.goto("/admin/instructions/SERVICE_CONCEPTS");
    const editor = page.getByRole("textbox", { name: "본문" });
    await editor.fill("내가 쓰던 글");

    // 409 를 기다린다. clickAndWaitForResponse 는 성공 응답만 받는다.
    const rejected = page.waitForResponse(
      (response) =>
        response.request().method() === "PUT" &&
        response.url().endsWith("/SERVICE_CONCEPTS"),
    );
    await page.getByRole("button", { name: "저장", exact: true }).click();
    expect((await rejected).status()).toBe(409);
    await expect(
      page.getByRole("alert").filter({ hasText: "다른 관리자가 먼저" }),
    ).toBeVisible();
    await expect(editor).toHaveValue("내가 쓰던 글");
    const diff = page.getByRole("region", {
      name: "지금 저장된 글과 쓰던 글의 차이",
    });
    await expect(diff.locator('[data-diff="removed"]')).toHaveText([
      /다른 관리자의 글/,
    ]);
    await expect(diff.locator('[data-diff="added"]')).toHaveText([
      /내가 쓰던 글/,
    ]);

    await clickAndWaitForResponse(
      page,
      page.getByRole("button", { name: "저장", exact: true }),
      "PUT",
      /\/SERVICE_CONCEPTS$/,
    );
    await expect(page.getByRole("status")).toContainText("저장했어요");
    expect(
      writes.map((write) => (write.body as { revision: number }).revision),
    ).toEqual([3, 4]);
  });

  await test.step("재시작 중의 409 는 안내만 보이고 충돌 비교를 띄우지 않는다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    await stub(page, {
      answer: () => ({
        status: 409,
        json: {
          code: "SERVICE_UPDATING",
          message: "업데이트 중이에요. 잠시 뒤 다시 보내 주세요.",
        },
      }),
    });
    await page.goto("/admin/instructions/SERVICE_CONCEPTS");
    const editor = page.getByRole("textbox", { name: "본문" });
    await editor.fill("내가 쓰던 글");

    const rejected = page.waitForResponse(
      (response) =>
        response.request().method() === "PUT" &&
        response.url().endsWith("/SERVICE_CONCEPTS"),
    );
    await page.getByRole("button", { name: "저장", exact: true }).click();
    expect((await rejected).status()).toBe(409);
    await expect(
      page.getByRole("alert").filter({ hasText: "업데이트 중" }),
    ).toBeVisible();
    await expect(editor).toHaveValue("내가 쓰던 글");
    await expect(
      page.getByRole("region", { name: "지금 저장된 글과 쓰던 글의 차이" }),
    ).toHaveCount(0);
  });

  await test.step("저장 응답을 기다리는 사이 더 고친 글은 응답으로 덮지 않는다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    await stub(page);
    let release!: () => void;
    const gate = new Promise<void>((resolve) => {
      release = resolve;
    });
    // 나중에 건 route 가 먼저 받는다. 저장 응답만 붙잡아 두고 나머지는 stub 으로 넘긴다.
    await page.route(
      (url) =>
        url.pathname === "/api/admin/shared-instructions/SERVICE_CONCEPTS",
      async (route) => {
        if (route.request().method() !== "PUT") return route.fallback();
        await gate;
        const saved = sections().find(
          (item) => item.key === "SERVICE_CONCEPTS",
        )!;
        const body = (route.request().postDataJSON() as { body: string }).body;
        return route.fulfill({
          json: { ...saved, body, revision: saved.revision + 1 },
        });
      },
    );
    await page.goto("/admin/instructions/SERVICE_CONCEPTS");
    const editor = page.getByRole("textbox", { name: "본문" });
    await editor.fill("보낸 글");

    const saved = page.waitForResponse(
      (response) =>
        response.request().method() === "PUT" &&
        response.url().endsWith("/SERVICE_CONCEPTS"),
    );
    await page.getByRole("button", { name: "저장", exact: true }).click();
    await editor.fill("보낸 글 뒤에 더 쓴 글");
    release();
    expect((await saved).status()).toBe(200);
    await expect(page.getByRole("status")).toContainText("저장했어요");
    await expect(editor).toHaveValue("보낸 글 뒤에 더 쓴 글");
  });

  await test.step("이력에서 버전을 고르면 더한 줄과 뺀 줄을 보이고 그 버전으로 되돌린다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    const { writes } = await stub(page);
    await page.goto("/admin/instructions/SERVICE_CONCEPTS");

    const history = page.getByRole("region", { name: "이력" });
    await expect(history.getByRole("button", { name: /버전/ })).toHaveCount(3);
    await expect(history.getByRole("button", { name: /버전 2/ })).toContainText(
      "기본값으로 되돌림",
    );
    await expect(history.getByRole("button", { name: /버전 1/ })).toContainText(
      "지운 사용자",
    );

    await history.getByRole("button", { name: /버전 1/ }).click();
    const diff = page.getByRole("region", { name: "버전 1 비교" });
    await expect(diff.locator('[data-diff="removed"]')).toHaveText([
      /관리자가 더한 줄/,
    ]);
    await expect(diff.locator('[data-diff="added"]')).toHaveText([
      /처음 고친 줄/,
    ]);
    await page.getByLabel("기본값과 비교").check();
    await expect(diff.locator('[data-diff="removed"]')).toHaveText([
      /기본 둘째 줄/,
    ]);

    await clickAndWaitForResponse(
      page,
      page.getByRole("button", { name: "이 버전으로 되돌리기" }),
      "POST",
      /\/SERVICE_CONCEPTS\/restore$/,
    );
    expect(writes).toEqual([
      {
        method: "POST",
        path: "/SERVICE_CONCEPTS/restore",
        body: { toRevision: 1, revision: 3 },
      },
    ]);
    await expect(page.getByRole("status")).toContainText(
      "버전 1 으로 되돌렸어요",
    );
  });

  await test.step("기본값이 바뀐 절은 세 글 비교와 두 단추를 보이고 어느 쪽을 눌러도 표시가 사라진다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    const { writes, state } = await stub(page);
    const original = state.get("TOOL_FAILURE")!;

    await page.goto("/admin/instructions");
    await expect(page.locator('tr[data-key="TOOL_FAILURE"]')).toContainText(
      "기본값이 바뀜",
    );

    await page.goto("/admin/instructions/TOOL_FAILURE");
    const changed = page.getByRole("region", { name: "기본값이 바뀌었어요" });
    await expect(
      changed
        .getByRole("region", { name: "고칠 때의 기본값과 지금 기본값" })
        .locator('[data-diff="removed"]'),
    ).toHaveText([/옛 기본 첫 줄/]);
    await expect(
      changed
        .getByRole("region", { name: "지금 기본값과 고친 글" })
        .locator('[data-diff="added"]'),
    ).toHaveText([/고친 실패 안내/]);
    // 「고친 글 유지」 는 글을 바꾸지 않으므로 저장하지 않은 편집 중의 글을 덮지 않는다(rule-61).
    await page
      .getByRole("textbox", { name: "본문" })
      .fill("아직 저장하지 않은 글");
    await clickAndWaitForResponse(
      page,
      changed.getByRole("button", { name: "고친 글 유지" }),
      "POST",
      /\/default-change$/,
    );
    await expect(changed).toHaveCount(0);
    await expect(page.getByRole("textbox", { name: "본문" })).toHaveValue(
      "아직 저장하지 않은 글",
    );

    state.set("TOOL_FAILURE", original);
    await page.reload();
    await clickAndWaitForResponse(
      page,
      page
        .getByRole("region", { name: "기본값이 바뀌었어요" })
        .getByRole("button", { name: "새 기본값으로 바꾸기" }),
      "POST",
      /\/default-change$/,
    );
    await expect(
      page.getByRole("region", { name: "기본값이 바뀌었어요" }),
    ).toHaveCount(0);
    await expect(page.getByRole("textbox", { name: "본문" })).toHaveValue(
      original.defaultBody,
    );
    expect(writes.map((write) => write.body)).toEqual([
      { action: "KEEP", revision: 2 },
      { action: "ADOPT", revision: 2 },
    ]);
  });
});

test("공통 지침 목록은 절마다 고침과 경고를 보이고 미리보기와 평가 시작으로 이어진다 @both", async ({
  page,
}, testInfo) => {
  await test.step("관리자 메뉴의 비서 아래 공통 지침 탭이 있고 목록은 절마다 한 줄, 고친 절은 고침과 고친 사람을 보인다", async () => {
    await stub(page);
    await page.goto("/admin/instructions");

    await expectAdminPlace(page, testInfo, "비서", "공통 지침");

    const table = page.getByRole("table", { name: "공통 지침 절" });
    await expect(table.locator("tbody tr")).toHaveCount(sections().length);
    const modified = table.locator('tr[data-key="SERVICE_CONCEPTS"]');
    await expect(modified).toContainText("고침");
    await expect(modified).toContainText("관리자 가");
    await expect(modified).toContainText("모든 실행");
    await expect(modified).toContainText(`${MODIFIED_BODY.length}자`);
    await expect(table.locator('tr[data-key="MEMORY"]')).toContainText(
      "대화와 예약 작업 실행",
    );
    await expect(table.locator('tr[data-key="ANSWER_FORMAT"]')).toContainText(
      "기본값",
    );
  });

  await test.step("읽지 못한 줄이 있어 목록이 500 이면 그 까닭을 안내한다", async () => {
    if (testInfo.project.name !== "desktop") return;
    await page.unrouteAll({ behavior: "ignoreErrors" });
    await stub(page, {
      list: (route) =>
        route.fulfill({
          status: 500,
          json: {
            code: "SHARED_INSTRUCTION_UNREADABLE",
            message: "unreadable",
          },
        }),
    });
    await page.goto("/admin/instructions");

    const alert = page
      .getByRole("alert")
      .filter({ hasText: "읽지 못한 절이 있어" });
    await expect(alert).toBeVisible();
    await expect(
      alert.getByRole("button", { name: "다시 읽기" }),
    ).toBeVisible();
  });

  await test.step("경고가 있는 절만 경고를 보이고 경고가 있어도 저장한다. 100자를 늘리면 +100자다", async () => {
    if (testInfo.project.name !== "desktop") return;
    await page.unrouteAll({ behavior: "ignoreErrors" });
    const { writes } = await stub(page);

    await page.goto("/admin/instructions/ANSWER_FORMAT");
    await expect(page.getByRole("textbox", { name: "본문" })).toBeVisible();
    await expect(page.getByTestId("instruction-warning")).toHaveCount(0);

    await page.goto("/admin/instructions/CONNECTION_CARD");
    await expect(page.getByTestId("instruction-warning")).toContainText(
      "연결 값을 대화로 받아",
    );
    await expect(
      page.getByText("고치면 이 그룹만이 아니라 모두에게 적용돼요."),
    ).toBeVisible();

    await page.goto("/admin/instructions/RESULT_BLOCK");
    await expect(page.getByTestId("instruction-warning")).toContainText(
      "결과 카드가 그려지지 않을 수 있다",
    );
    await expect(page.getByText("고치면 이 그룹에 적용돼요.")).toBeVisible();
    const editor = page.getByRole("textbox", { name: "본문" });
    const original = await editor.inputValue();
    await editor.fill(original + "가".repeat(100));
    await expect(page.getByTestId("instruction-length")).toContainText(
      "기본값보다 +100자",
    );
    await expect(
      page.getByText("늘어난 글은 모든 실행마다 입력에 매번 들어가요."),
    ).toBeVisible();

    await clickAndWaitForResponse(
      page,
      page.getByRole("button", { name: "저장", exact: true }),
      "PUT",
      /\/RESULT_BLOCK$/,
    );
    await expect(page.getByRole("status")).toContainText("저장했어요");
    expect(writes).toEqual([
      {
        method: "PUT",
        path: "/RESULT_BLOCK",
        body: { body: original + "가".repeat(100), revision: 0 },
      },
    ]);

    await page.goto("/admin/instructions");
    await expect(page.locator('tr[data-key="RESULT_BLOCK"]')).toContainText(
      "고침",
    );
  });

  await test.step("전체 미리보기는 실행 종류마다 그 범위의 글과 글자 수를 보이고 실행마다 바뀌는 지시를 넣지 않는다고 알린다", async () => {
    if (testInfo.project.name !== "desktop") return;
    await page.unrouteAll({ behavior: "ignoreErrors" });
    await stub(page);
    await page.goto("/admin/instructions");
    await page.getByRole("button", { name: "전체 미리보기" }).click();

    const dialog = page.getByRole("dialog", { name: "전체 미리보기" });
    await expect(dialog).toContainText(
      "실행마다 바뀌는 지시와 기억 구역은 넣지 않았어요",
    );
    for (const [label, scope] of [
      ["대화 실행", "CONVERSATION"],
      ["예약 작업 실행", "SCHEDULED"],
      ["먼저 살펴보기 실행", "PROACTIVE"],
    ] as const) {
      const answered = page.waitForResponse((response) =>
        response.url().endsWith(`/preview?scope=${scope}`),
      );
      await dialog.getByRole("radio", { name: label }).check();
      await answered;
      const text = `# 답변 형식\n\n${scope} 전체 글`;
      await expect(dialog.getByTestId("preview-text")).toHaveText(text);
      await expect(dialog.getByTestId("preview-chars")).toHaveText(
        `${text.length}자`,
      );
    }
  });

  await test.step("짝 묶음이 있는 절은 그 묶음만 고른 평가 시작 창을 열고, 없는 절은 품질 화면 링크만 둔다", async () => {
    if (testInfo.project.name !== "desktop") return;
    await page.unrouteAll({ behavior: "ignoreErrors" });
    await stub(page);
    const started: unknown[] = [];
    await page.route(
      (url) => url.pathname === "/api/admin/quality/eval-bundles",
      (route) =>
        route.fulfill({
          json: [
            {
              id: "answer-quality",
              title: "답변 품질",
              questionCount: 3,
              timeoutMinutes: 5,
            },
            {
              id: "service-concepts",
              title: "서비스 개념",
              questionCount: 2,
              timeoutMinutes: 5,
            },
          ],
        }),
    );
    await page.route(
      (url) => url.pathname === "/api/admin/quality/evals",
      (route) => {
        started.push(route.request().postDataJSON());
        return route.fulfill({ status: 200, json: {} });
      },
    );

    await page.goto("/admin/instructions/SERVICE_CONCEPTS");
    const evalSection = page.getByRole("region", { name: "품질 평가" });
    await evalSection.getByRole("button", { name: "평가 시작" }).click();
    const dialog = page.getByRole("dialog", { name: "지금 돌리기" });
    await expect(
      dialog.getByRole("checkbox", { name: /서비스 개념/ }),
    ).toBeChecked();
    await expect(
      dialog.getByRole("checkbox", { name: /답변 품질/ }),
    ).not.toBeChecked();
    await clickAndWaitForResponse(
      page,
      dialog.getByRole("button", { name: "평가 시작" }),
      "POST",
      /\/api\/admin\/quality\/evals$/,
    );

    expect(started).toEqual([{ bundles: ["service-concepts"] }]);
    const status = evalSection.getByRole("status");
    await expect(status).toContainText(
      "이미 평가가 돌고 있어요. 끝나면 결과가 품질 화면에 보여요.",
    );
    await expect(
      status.getByRole("link", { name: "품질 화면 열기" }),
    ).toHaveAttribute("href", "/admin/quality/runs");

    await page.goto("/admin/instructions/TOOL_CALL");
    const none = page.getByRole("region", { name: "품질 평가" });
    await expect(none).toContainText("이 절과 짝인 평가 묶음이 없어요");
    await expect(
      none.getByRole("link", { name: "품질 화면 열기" }),
    ).toHaveAttribute("href", "/admin/quality/runs");
    await expect(none.getByRole("button", { name: "평가 시작" })).toHaveCount(
      0,
    );
  });
});
