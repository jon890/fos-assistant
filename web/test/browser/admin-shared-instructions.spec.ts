import { expect, setSession, test } from "./fixtures.ts";
import type { Page } from "../../node_modules/@playwright/test/index.js";
import { clickAndWaitForResponse, expectAdminPlace } from "./helpers.ts";
import type {
  GuardAnswer,
  Instruction,
  InstructionDetail,
  InstructionGuard,
} from "../../packages/admin/src/lib/instructions-api.ts";

const BASE = "/api/admin/instructions";
const KEY = "connection-card";
const DETAIL = `${BASE}/${KEY}`;
const PAGE = "/admin/instructions";
const DATE = "2026-12-03T01:00:00Z";
const GUARDS: InstructionGuard[] = [
  {
    text: "비밀번호를 대화로 받지 않는다.",
    keeps: "비밀번호가 대화에 남지 않아요.",
  },
  { text: "연결 카드를 보낸다.", keeps: "안전한 입력 칸에서 값을 받아요." },
];
const ORIGINAL = GUARDS.map(({ text }) => text).join("\n");
const REPLACEMENT = "비밀번호는 연결 화면에서만 입력한다.";
const OLDER = "이전 연결 안내";
const NEWER = `${ORIGINAL}\n다른 관리자가 더한 줄`;
const CURRENT: Instruction = {
  key: KEY,
  kind: "RUN",
  title: "연결 카드",
  usedBy: "모든 실행",
  body: ORIGINAL,
  chars: ORIGINAL.length,
  warning: "연결 값을 다루는 지시문이에요.",
  revision: 2,
  lastSavedAt: DATE,
  lastSavedByName: "관리자 가",
  lastReason: "EDIT",
  guards: GUARDS.length,
  changedGuards: 0,
  qualityBundles: ["service-concepts"],
};
const TOOL: Instruction = {
  ...CURRENT,
  key: "browser-page-open",
  kind: "TOOL",
  title: "페이지 열기",
  body: "공개 페이지를 연다.",
  chars: "공개 페이지를 연다.".length,
  guards: 0,
  changedGuards: 0,
  qualityBundles: [],
};

type Write = {
  body?: string;
  toRevision?: number;
  revision: number;
  confirmed?: { guards: GuardAnswer[] };
};

function version(instruction: Instruction, restoredFrom: number | null = null) {
  return {
    body: instruction.body,
    revision: instruction.revision,
    savedAt: instruction.lastSavedAt,
    savedByName: instruction.lastSavedByName,
    reason: instruction.lastReason,
    restoredFrom,
  };
}

/** 화면에서 보낸 요청을 기록하고 새 본문과 버전을 돌려준다. 공유 DB 는 건드리지 않는다. */
async function stub(
  page: Page,
  options: { requireGuards?: boolean; conflict?: boolean } = {},
) {
  let current = CURRENT;
  let conflict = options.conflict;
  let versions = [
    version(CURRENT),
    { ...version(CURRENT), body: OLDER, revision: 1 },
  ];
  const writes: Write[] = [];

  function detail(instruction: Instruction): InstructionDetail {
    return {
      instruction,
      lead: null,
      parts: [],
      slots: [],
      names: [],
      guards:
        instruction.key === KEY
          ? GUARDS.map((guard) => ({
              ...guard,
              changed: !instruction.body.includes(guard.text),
            }))
          : [],
      versions: instruction.key === KEY ? versions : [version(TOOL)],
    };
  }

  await page.route(
    (url) => url.pathname === BASE || url.pathname.startsWith(`${BASE}/`),
    async (route) => {
      const request = route.request();
      const path = new URL(request.url()).pathname;
      if (path === BASE) {
        return route.fulfill({
          json: { edition: current.revision, instructions: [current, TOOL] },
        });
      }
      if (request.method() === "GET") {
        return route.fulfill({
          json: detail(path === DETAIL ? current : TOOL),
        });
      }

      const write = request.postDataJSON() as Write;
      writes.push(write);
      if (conflict) {
        conflict = false;
        current = { ...current, body: NEWER, chars: NEWER.length, revision: 3 };
        versions = [version(current), ...versions];
        return route.fulfill({
          status: 409,
          json: {
            code: "SHARED_INSTRUCTION_CONFLICT",
            message: "다른 관리자가 먼저 저장했어요.",
          },
        });
      }
      if (options.requireGuards && !write.confirmed) {
        return route.fulfill({
          status: 409,
          json: {
            code: "INSTRUCTION_CONFIRM_REQUIRED",
            message: "보호 문장을 확인해 주세요.",
            instructionConfirm: {
              guards: write.toRevision ? [GUARDS[0]] : GUARDS,
            },
          },
        });
      }
      const body = write.body ?? OLDER;
      if (
        write.confirmed?.guards.some(
          ({ newText }) => newText && !body.includes(newText),
        )
      ) {
        return route.fulfill({
          status: 400,
          json: {
            code: "VALIDATION_FAILED",
            message: "본문의 온전한 문장을 적어 주세요.",
          },
        });
      }
      current = {
        ...current,
        body,
        chars: body.length,
        revision: current.revision + 1,
        changedGuards:
          write.confirmed?.guards.filter((guard) => guard.newText === null)
            .length ?? 0,
      };
      versions = [version(current, write.toRevision ?? null), ...versions];
      return route.fulfill({ json: detail(current) });
    },
  );
  return writes;
}

test("종류와 이름, 본문, 코드 이름으로 지시문을 찾고 목록의 저장 정보를 본다 @both", async ({
  page,
}, testInfo) => {
  await stub(page);
  await page.goto(PAGE);
  await expectAdminPlace(page, testInfo, "비서", "지시문");
  const search = page.getByRole("searchbox", { name: "지시문 찾기" });
  const kind = page.getByLabel("종류", { exact: true });
  const run = page.getByRole("region", { name: "실행 지침" });
  const link = run.getByRole("link", { name: "연결 카드" });
  await expect(run).toContainText("관리자 가");
  await expect(run).toContainText("모든 실행");
  await expect(run).toContainText(`${ORIGINAL.length}자`);
  await expect(run).toContainText("바뀐 보호 문장 0개");
  for (const query of ["연결 카드", "비밀번호", "connection-card"]) {
    await search.fill(query);
    await expect(link).toBeVisible();
    await expect(page.getByRole("link", { name: "페이지 열기" })).toHaveCount(
      0,
    );
  }
  await kind.selectOption("TOOL");
  await expect(
    page.getByRole("status").filter({ hasText: "지시문을 찾지 못했어요." }),
  ).toBeVisible();
  await search.clear();
  await expect(
    page
      .getByRole("region", { name: "도구 설명" })
      .getByRole("link", { name: "페이지 열기" }),
  ).toBeVisible();
  await expect(link).toHaveCount(0);
});

test("본문을 고치면 글자 수 차이를 보고 읽은 버전으로 저장한다 @both", async ({
  page,
}) => {
  const writes = await stub(page);
  await page.goto(`${PAGE}/${KEY}`);
  const body = `${ORIGINAL}\n추가`;
  await page.getByRole("textbox", { name: "본문" }).fill(body);
  await expect(page.getByText("고치기 전보다 +3자")).toBeVisible();
  await clickAndWaitForResponse(
    page,
    page.getByRole("button", { name: "저장", exact: true }),
    "PUT",
    /\/connection-card$/,
  );
  await expect(
    page.getByText("저장했어요. 다음 실행부터 이 글이 들어가요."),
  ).toBeVisible();
  expect(writes).toEqual([{ body, revision: 2 }]);
});

test("보호 문장마다 답하고 일부를 다시 고치라는 응답 뒤에도 선택을 유지한다 @both", async ({
  page,
}) => {
  const writes = await stub(page, { requireGuards: true });
  await page.goto(`${PAGE}/${KEY}`);
  await page.getByRole("textbox", { name: "본문" }).fill(REPLACEMENT);
  await page.getByRole("button", { name: "저장", exact: true }).click();

  const dialog = page.getByRole("dialog", { name: "바뀐 보호 문장 확인" });
  const first = dialog.getByRole("group", { name: "보호 문장 1" });
  const second = dialog.getByRole("group", { name: "보호 문장 2" });
  await expect(first).toContainText(GUARDS[0].text);
  await expect(second).toContainText(GUARDS[1].keeps);
  const save = dialog.getByRole("button", { name: "저장", exact: true });
  await expect(save).toBeDisabled();
  await first.getByRole("radio", { name: "새 보호 문장 지정" }).check();
  const replacement = first.getByRole("textbox", {
    name: "저장할 본문에 있는 온전한 문장",
  });
  const invalid = "본문에 없는 문장.";
  await replacement.fill(invalid);
  await expect(save).toBeDisabled();
  const remove = second.getByRole("radio", { name: "이 문장을 보호하지 않기" });
  await remove.check();
  await save.click();
  await expect(dialog.getByRole("alert")).toContainText(
    "본문의 온전한 문장을 적어 주세요.",
  );
  await expect(replacement).toHaveValue(invalid);
  await expect(remove).toBeChecked();
  await replacement.fill(REPLACEMENT);
  await clickAndWaitForResponse(page, save, "PUT", /\/connection-card$/);
  await expect(page.getByText("바뀐 보호 문장이 1개 있어요.")).toBeVisible();
  expect(writes).toEqual([
    { body: REPLACEMENT, revision: 2 },
    {
      body: REPLACEMENT,
      revision: 2,
      confirmed: {
        guards: [
          { text: GUARDS[0].text, newText: invalid },
          { text: GUARDS[1].text, newText: null },
        ],
      },
    },
    {
      body: REPLACEMENT,
      revision: 2,
      confirmed: {
        guards: [
          { text: GUARDS[0].text, newText: REPLACEMENT },
          { text: GUARDS[1].text, newText: null },
        ],
      },
    },
  ]);
  await page.goto(PAGE);
  await expect(page.getByText("바뀐 보호 문장 1개")).toBeVisible();
});

test("보호 문장 확인을 닫으면 추가 요청 없이 편집하던 글이 남는다 @both", async ({
  page,
}) => {
  const writes = await stub(page, { requireGuards: true });
  await page.goto(`${PAGE}/${KEY}`);
  const editor = page.getByRole("textbox", { name: "본문" });
  await editor.fill(REPLACEMENT);
  await page.getByRole("button", { name: "저장", exact: true }).click();
  const dialog = page.getByRole("dialog", { name: "바뀐 보호 문장 확인" });
  await dialog
    .getByRole("radio", { name: "이 문장을 보호하지 않기" })
    .first()
    .check();
  await dialog.getByRole("button", { name: "확인 창 닫기" }).click();
  await expect(dialog).toBeHidden();
  await expect(editor).toHaveValue(REPLACEMENT);
  expect(writes).toEqual([{ body: REPLACEMENT, revision: 2 }]);
});

test("버전 충돌 뒤 새로 읽은 글과 초안을 비교하고 새 버전으로 다시 저장한다 @both", async ({
  page,
}) => {
  const writes = await stub(page, { conflict: true });
  await page.goto(`${PAGE}/${KEY}`);
  const editor = page.getByRole("textbox", { name: "본문" });
  const draft = `${ORIGINAL}\n내가 더한 줄`;
  await editor.fill(draft);
  const save = page.getByRole("button", { name: "저장", exact: true });
  const rejected = page.waitForResponse(
    (response) =>
      response.request().method() === "PUT" &&
      new URL(response.url()).pathname === DETAIL,
  );
  await save.click();
  expect((await rejected).status()).toBe(409);
  const diff = page.getByRole("region", {
    name: "지금 저장된 글과 쓰던 글의 차이",
  });
  await expect(diff.locator('[data-diff="removed"]')).toContainText(
    "다른 관리자가 더한 줄",
  );
  await expect(diff.locator('[data-diff="added"]')).toContainText(
    "내가 더한 줄",
  );
  await expect(editor).toHaveValue(draft);
  expect(writes).toEqual([{ body: draft, revision: 2 }]);
  await clickAndWaitForResponse(page, save, "PUT", /\/connection-card$/);
  await expect(diff).toHaveCount(0);
  expect(writes[1]).toEqual({ body: draft, revision: 3 });
});

test("지난 버전의 차이를 보고 서버가 지정한 보호 문장만 확인해 되돌린다 @both", async ({
  page,
}) => {
  const writes = await stub(page, { requireGuards: true });
  await page.goto(`${PAGE}/${KEY}`);
  await page.getByRole("button", { name: /버전 1/ }).click();
  await expect(
    page.getByRole("region", { name: "지금 글과 버전 1의 차이" }),
  ).toContainText(OLDER);
  await page.getByRole("button", { name: "이 버전으로 되돌리기" }).click();
  const dialog = page.getByRole("dialog", { name: "바뀐 보호 문장 확인" });
  await expect(dialog).toContainText(GUARDS[0].text);
  await expect(dialog.getByRole("group", { name: "보호 문장 2" })).toHaveCount(
    0,
  );
  await dialog.getByRole("radio", { name: "이 문장을 보호하지 않기" }).check();
  await clickAndWaitForResponse(
    page,
    dialog.getByRole("button", { name: "되돌리기" }),
    "POST",
    /\/connection-card\/restore$/,
  );
  await expect(page.getByRole("textbox", { name: "본문" })).toHaveValue(OLDER);
  await expect(
    page.getByText("이전 글로 되돌렸어요. 기준 버전 1"),
  ).toBeVisible();
  expect(writes).toEqual([
    { toRevision: 1, revision: 2 },
    {
      toRevision: 1,
      revision: 2,
      confirmed: { guards: [{ text: GUARDS[0].text, newText: null }] },
    },
  ]);
});

test("일반 사용자는 목록과 한 지시문 화면 및 API를 열 수 없다 @both", async ({
  page,
  context,
  isolatedMember,
}) => {
  const list = await page.request.get(BASE);
  expect(list.status()).toBe(200);
  const { instructions } = await list.json();
  const path = `${instructions[0].key}`;
  expect((await page.request.get(`${BASE}/${path}`)).status()).toBe(200);
  await setSession(context, isolatedMember);
  await page.goto(PAGE);
  await expect(page).toHaveURL(/\/$/);
  await page.goto(`${PAGE}/${path}`);
  await expect(page).toHaveURL(/\/$/);
  expect((await page.request.get(BASE)).status()).toBe(403);
  expect((await page.request.get(`${BASE}/${path}`)).status()).toBe(403);
});

test("전체 미리보기는 기존 경로에서 선택한 실행의 공통 지침을 보여 준다", async ({
  page,
}) => {
  await stub(page);
  const text = "# 답변 형식\n\n예약 작업 지침";
  await page.route(
    "**/api/admin/shared-instructions/preview?scope=SCHEDULED",
    (route) => route.fulfill({ json: { text, chars: text.length } }),
  );
  await page.goto(PAGE);
  await page.getByRole("button", { name: "전체 미리보기" }).click();
  const dialog = page.getByRole("dialog", { name: "전체 미리보기" });
  await dialog.getByRole("radio", { name: "예약 작업 실행" }).check();
  await expect(dialog.getByTestId("preview-text")).toHaveText(text);
  await expect(dialog.getByTestId("preview-chars")).toHaveText(
    `${text.length}자`,
  );
});

test("저장 응답이 늦게 와도 기다리는 동안 더 고친 글을 남긴다", async ({
  page,
}) => {
  await stub(page);
  const sent = Promise.withResolvers<void>();
  const release = Promise.withResolvers<void>();
  await page.route(`**${DETAIL}`, async (route) => {
    if (route.request().method() === "PUT") {
      sent.resolve();
      await release.promise;
    }
    await route.fallback();
  });
  await page.goto(`${PAGE}/${KEY}`);
  const editor = page.getByRole("textbox", { name: "본문" });
  await editor.fill(`${ORIGINAL}\n먼저 보낸 줄`);
  await page.getByRole("button", { name: "저장", exact: true }).click();
  await sent.promise;
  try {
    await editor.fill(`${ORIGINAL}\n기다리며 더 고친 줄`);
  } finally {
    release.resolve();
  }
  await expect(
    page.getByText("저장했어요. 다음 실행부터 이 글이 들어가요."),
  ).toBeVisible();
  await expect(editor).toHaveValue(`${ORIGINAL}\n기다리며 더 고친 줄`);
});

test("지시문에 연결된 품질 묶음을 미리 고른 채 평가 시작 창을 연다", async ({
  page,
}) => {
  await stub(page);
  await page.route("**/api/admin/quality/eval-bundles", (route) =>
    route.fulfill({
      json: [
        {
          id: "service-concepts",
          title: "서비스 개념",
          questionCount: 2,
          timeoutMinutes: 5,
        },
        {
          id: "answer-quality",
          title: "답변 품질",
          questionCount: 3,
          timeoutMinutes: 5,
        },
      ],
    }),
  );
  await page.goto(`${PAGE}/${KEY}`);
  await page
    .getByRole("region", { name: "품질 평가" })
    .getByRole("button", { name: "평가 시작" })
    .click();
  const dialog = page.getByRole("dialog", { name: "지금 돌리기" });
  await expect(
    dialog.getByRole("checkbox", { name: /서비스 개념/ }),
  ).toBeChecked();
  await expect(
    dialog.getByRole("checkbox", { name: /답변 품질/ }),
  ).not.toBeChecked();
});

test("저장하지 않은 초안은 되돌리기를 취소하면 남고 확인한 뒤에만 이전 글로 바뀐다 @both", async ({
  page,
}) => {
  const writes = await stub(page);
  await page.goto(`${PAGE}/${KEY}`);
  const editor = page.getByRole("textbox", { name: "본문" });
  const draft = `${ORIGINAL}\n저장하지 않은 줄`;
  await editor.fill(draft);
  await page.getByRole("button", { name: /버전 1/ }).click();
  const restore = page.getByRole("button", { name: "이 버전으로 되돌리기" });
  await restore.click();
  const confirm = page.getByRole("alertdialog", {
    name: "저장하지 않은 글이 있어요",
  });
  await confirm.getByRole("button", { name: "편집 계속하기" }).click();
  await expect(confirm).toBeHidden();
  await expect(editor).toHaveValue(draft);
  expect(writes).toEqual([]);

  await restore.click();
  await clickAndWaitForResponse(
    page,
    confirm.getByRole("button", { name: "쓰던 글을 버리고 되돌리기" }),
    "POST",
    /\/connection-card\/restore$/,
  );
  await expect(editor).toHaveValue(OLDER);
  expect(writes).toEqual([{ toRevision: 1, revision: 2 }]);
});

test("초안 없이 되돌리다가 충돌하면 새로 저장된 글을 읽고 옛 글을 초안으로 남기지 않는다 @both", async ({
  page,
}) => {
  const writes = await stub(page, { conflict: true });
  await page.goto(`${PAGE}/${KEY}`);
  await page.getByRole("button", { name: /버전 1/ }).click();
  const restore = page.getByRole("button", { name: "이 버전으로 되돌리기" });
  const rejected = page.waitForResponse(
    (response) =>
      response.request().method() === "POST" &&
      new URL(response.url()).pathname === `${DETAIL}/restore`,
  );
  await restore.click();
  expect((await rejected).status()).toBe(409);
  await expect(page.getByRole("textbox", { name: "본문" })).toHaveValue(NEWER);
  await expect(
    page.getByRole("button", { name: "저장", exact: true }),
  ).toBeDisabled();
  await expect(
    page.getByRole("region", { name: "지금 저장된 글과 쓰던 글의 차이" }),
  ).toHaveCount(0);

  await clickAndWaitForResponse(
    page,
    restore,
    "POST",
    /\/connection-card\/restore$/,
  );
  await expect(page.getByRole("textbox", { name: "본문" })).toHaveValue(OLDER);
  expect(writes).toEqual([
    { toRevision: 1, revision: 2 },
    { toRevision: 1, revision: 3 },
  ]);
});
