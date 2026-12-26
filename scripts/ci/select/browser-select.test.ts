import assert from "node:assert/strict";
import { execFileSync } from "node:child_process";
import {
  mkdirSync,
  mkdtempSync,
  readFileSync,
  rmSync,
  writeFileSync,
} from "node:fs";
import { tmpdir } from "node:os";
import { dirname, join } from "node:path";
import test from "node:test";
import {
  LIMIT_SECONDS,
  controllerPaths,
  entryOf,
  report,
  selectSpecs,
} from "./browser-select.ts";

const T = "web/test/browser/";
const spec = (url: string, body = "") =>
  `import { expect, test } from "./fixtures.ts";\ntest("화면", async ({ page }) => {\n  await page.goto("${url}");\n  ${body}\n});\n`;

const FILES: Record<string, string> = {
  "web/src/app/memo/page.tsx":
    'import { MemoList } from "@/components/memo-list";\nexport default function Page() { return <MemoList />; }\n',
  "web/src/app/budget/page.tsx":
    "export default function Page() { return <p>이번 달 예산</p>; }\n",
  "web/src/app/budget/[id]/page.tsx":
    "export default function Page() { return null; }\n",
  "web/src/components/memo-list.tsx":
    'import { order } from "@/lib/memo-order";\nexport const MemoList = () => { fetch(`/api/memos/${order()}`); return <button>메모 더하기</button>; };\n',
  "web/src/lib/memo-order.ts": "export const order = () => 1;\n",
  "web/src/lib/alone.ts": "export const alone = 1;\n",
  "web/src/app/api/memos/[id]/route.ts":
    'export const GET = () => callContract("get", "/api/v1/memos/{id}");\n',
  [`${T}helpers.ts`]:
    'export async function openBudget(page) {\n  await page.goto("/budget/7");\n}\nexport async function other() {\n  return "메모 더하기";\n}\n',
  [`${T}memo.spec.ts`]: spec(
    "/memo",
    'await page.getByRole("button", { name: "메모 더하기" }).click();',
  ),
  [`${T}budget.spec.ts`]: spec("/budget", 'page.getByText("이번 달 예산");'),
  [`${T}budget-detail.spec.ts`]:
    'import { openBudget } from "./helpers.ts";\ntest("상세", async ({ page }) => openBudget(page));\n',
};
const files = (extra: Record<string, string> = {}) =>
  new Map(Object.entries({ ...FILES, ...extra }));
const names = (specs: readonly string[]) =>
  specs.map((name) => name.slice(T.length));

test("화면 문구를 함께 쓰는 spec 을 고르고, 상관없는 화면의 spec 은 고르지 않는다", () => {
  const { specs, missed } = selectSpecs(files(), [
    "web/src/components/memo-list.tsx",
  ]);
  assert.deepEqual(names(specs), ["memo.spec.ts"]);
  assert.deepEqual(missed, []);
});

test("문구가 없는 함수 파일은 그것을 import 하는 화면 파일의 문구로 고른다", () => {
  const { specs } = selectSpecs(files(), ["web/src/lib/memo-order.ts"]);
  assert.deepEqual(names(specs), ["memo.spec.ts"]);
});

test("화면이 부르는 API 라우트와 그 뒤의 컨트롤러를 바꾸면 그 주소를 부르는 화면의 spec 을 고른다", () => {
  const route = selectSpecs(files(), ["web/src/app/api/memos/[id]/route.ts"]);
  assert.deepEqual(names(route.specs), ["memo.spec.ts"]);
  const java =
    '@RequestMapping("/api/v1/memos")\nclass MemoController {\n  @GetMapping("/{memoId}")\n  void read() {}\n}\n';
  assert.deepEqual(controllerPaths(java), ["/api/v1/memos/*"]);
  assert.deepEqual(names(selectSpecs(files(), [], [java]).specs), [
    "memo.spec.ts",
  ]);
  // 괄호 없는 매핑은 클래스의 경로 그대로다.
  assert.deepEqual(
    controllerPaths(
      '@RequestMapping("/api/v1/me")\nclass MeController {\n  @GetMapping\n  void read() {}\n}\n',
    ),
    ["/api/v1/me"],
  );
  // 화면이 부르지 않는 경로는 화면 API 가 아니다.
  assert.deepEqual(
    selectSpecs(files(), [], [java.replace("/memos", "/hidden")]),
    { specs: [], dropped: [], missed: [], seconds: 0 },
  );
});

test("함께 쓰는 문구가 없으면 그 화면의 주소를 여는 spec 을 고르고, spec 이 쓰는 도우미 함수가 여는 주소도 본다", () => {
  const { specs, missed } = selectSpecs(files(), [
    "web/src/app/budget/[id]/page.tsx",
  ]);
  assert.deepEqual(names(specs), ["budget-detail.spec.ts"]);
  assert.deepEqual(missed, []);
  assert.deepEqual(entryOf("web/src/app/(home)/page.tsx"), {
    kind: "page",
    url: "/",
  });
});

test("관련 spec 이 없는 화면 파일은 통과로 넘기지 않고 이름을 낸다", () => {
  const result = selectSpecs(files(), [
    "web/src/lib/alone.ts",
    "web/src/lib/alone.test.ts",
    "notes/a.txt",
  ]);
  assert.deepEqual(result.missed, ["web/src/lib/alone.ts"]);
  assert.match(report(result), /찾지 못한 화면 파일[\s\S]*alone\.ts/);
});

test("주소가 짧은 라우트와 조회 조건을 붙여 부르는 라우트도 부르는 화면의 spec 을 고른다", () => {
  const screens = files({
    "web/src/app/budget/page.tsx":
      'export default function Page() { fetch("/api/budgets"); fetch(`/api/budgets${query}`); fetch(`/api/budgets/all/rows${query}`); return <p>이번 달 예산</p>; }\n',
    "web/src/app/api/budgets/route.ts": "export const GET = () => null;\n",
    "web/src/app/api/budgets/all/rows/route.ts":
      "export const GET = () => null;\n",
  });
  for (const route of ["budgets", "budgets/all/rows"]) {
    const result = selectSpecs(screens, [`web/src/app/api/${route}/route.ts`]);
    assert.deepEqual(names(result.specs), ["budget.spec.ts"], route);
    assert.deepEqual(result.missed, [], route);
  }
  // 조회 조건은 다른 이름의 라우트와 맞지 않고, 짧은 앞부분만 같은 라우트로 넓히지 않는다.
  for (const route of ["other", "budgets/unused"]) {
    const file = `web/src/app/api/${route}/route.ts`;
    const result = selectSpecs(
      new Map([...screens, [file, "export const GET = () => null;\n"]]),
      [file],
    );
    assert.deepEqual(result.specs, [], route);
    assert.deepEqual(result.missed, [file], route);
  }
});

test("HTTP 헤더 이름만 든 라우트는 헤더를 적은 다른 spec 이 아니라 부르는 화면의 spec 을 고른다", () => {
  const route = "web/src/app/api/memos/[id]/route.ts";
  const { specs } = selectSpecs(
    files({
      [route]:
        'export const GET = () => new Response("", { headers: { "content-type": "text/plain", "cache-control": "no-store", "memo-marker": "a" } });\n',
      [`${T}header.spec.ts`]: spec(
        "/budget",
        'expect(headers["content-type"], headers["cache-control"]);',
      ),
      [`${T}marker.spec.ts`]: spec(
        "/budget",
        'expect(headers["memo-marker"]);',
      ),
    }),
    [route],
  );
  // 라우트의 글을 쓰는 spec 을 찾아도 부르는 화면의 spec 을 함께 고른다.
  assert.deepEqual(names(specs).toSorted(), ["marker.spec.ts", "memo.spec.ts"]);
});

test("주소의 보간식에 공백, 따옴표, 다른 템플릿이 있어도 정확히 그 라우트를 부르는 화면을 찾는다", () => {
  const { specs } = selectSpecs(
    files({
      "web/src/app/budget/page.tsx":
        'export default function Page() { fetch(`/api/plans/${id}/steps${last === undefined ? "" : `?last=${last}`}`); return <p>이번 달 예산</p>; }\n',
      "web/src/app/memo/page.tsx":
        "export default function Page() { fetch(`/api/plans/${id}`); return <button>메모 더하기</button>; }\n",
      "web/src/app/api/plans/[id]/steps/route.ts":
        "export const GET = () => null;\n",
    }),
    ["web/src/app/api/plans/[id]/steps/route.ts"],
  );
  assert.deepEqual(names(specs), ["budget.spec.ts"]);
});

test("화면 문구가 없어도 바꾼 라우트의 주소를 가로채는 spec 을 고른다", () => {
  const route = "web/src/app/api/plans/[id]/steps/route.ts";
  const { specs } = selectSpecs(
    files({
      [route]: "export const GET = () => null;\n",
      [`${T}steps.spec.ts`]: spec(
        "/budget",
        "page.route(`**/api/plans/${planId}/steps*`, handler);",
      ),
      [`${T}plans.spec.ts`]: spec(
        "/budget",
        'page.route("**/api/plans/*", handler);',
      ),
    }),
    [route],
  );
  assert.deepEqual(names(specs), ["steps.spec.ts"]);
});

test("화면이 주소를 조각으로 이어 만들어도 앞부분 주소를 부르는 화면의 spec 을 고른다", () => {
  const { specs, missed } = selectSpecs(
    files({
      "web/src/app/api/memos/[id]/running/route.ts":
        "export const GET = () => null;\n",
    }),
    ["web/src/app/api/memos/[id]/running/route.ts"],
  );
  assert.deepEqual(names(specs), ["memo.spec.ts"]);
  assert.deepEqual(missed, []);
});

test("컨트롤러를 라우트 없이 직접 부르는 화면도 고르고, 부르는 화면에 관련 spec 이 없으면 이름을 낸다", () => {
  const java = (path: string) =>
    `@RequestMapping("${path}")\nclass AnyController {\n  @GetMapping\n  void read() {}\n}\n`;
  const screens = files({
    "web/src/app/budget/page.tsx":
      'export default function Page() { controlPlane("/api/v1/budgets"); return <p>이번 달 예산</p>; }\n',
    "web/src/app/api/silent/route.ts":
      'export const GET = () => callContract("get", "/api/v1/silent");\n',
  });
  assert.deepEqual(
    names(selectSpecs(screens, [], [java("/api/v1/budgets")]).specs),
    ["budget.spec.ts"],
  );
  assert.deepEqual(selectSpecs(screens, [], [java("/api/v1/silent")]).missed, [
    "web/src/app/api/silent/route.ts",
  ]);
});

test("조회 조건을 붙여 부르는 화면을 마디 수가 같은 다른 컨트롤러의 화면으로 세지 않는다", () => {
  const java = (path: string) =>
    `@RequestMapping("${path}")\nclass AnyController {\n  @GetMapping\n  void read() {}\n}\n`;
  const screens = files({
    "web/src/app/budget/page.tsx":
      "export default function Page() { controlPlane(`/api/v1/budgets/rows${query}`); return <p>이번 달 예산</p>; }\n",
  });
  assert.deepEqual(
    names(selectSpecs(screens, [], [java("/api/v1/budgets/rows")]).specs),
    ["budget.spec.ts"],
  );
  assert.deepEqual(
    names(selectSpecs(screens, [], [java("/api/v1/budgets/totals")]).specs),
    [],
  );
});

test("지운 화면 파일은 지우기 전의 화면으로 고르고, 관련 spec 이 없으면 이름을 내며, 아무도 쓰지 않던 파일은 넘어간다", () => {
  const before = files({
    "web/src/app/quiet/page.tsx":
      "export default function Page() { return null; }\n",
    "web/src/app/manifest.ts": "export default () => ({});\n",
  });
  const after = new Map(before);
  const removed = [
    "web/src/app/budget/page.tsx",
    "web/src/app/quiet/page.tsx",
    "web/src/lib/alone.ts",
    "web/src/app/manifest.ts",
  ];
  for (const file of removed) after.delete(file);
  const result = selectSpecs(after, removed, [], LIMIT_SECONDS, before);
  assert.deepEqual(names(result.specs), ["budget.spec.ts"]);
  // import 하는 곳이 없어도 Next.js 가 직접 읽는 파일은 쓰이는 것으로 본다.
  assert.deepEqual(result.missed, [
    "web/src/app/quiet/page.tsx",
    "web/src/app/manifest.ts",
  ]);
});

test("PR 이 고친 spec 을 먼저 돌리고, 예상 시간이 상한을 넘으면 관련이 작은 spec 부터 빼서 이름을 남긴다", () => {
  const long = (count: number) =>
    spec("/memo", 'page.getByText("메모 더하기");') +
    'test("또", () => {});\n'.repeat(count);
  const result = selectSpecs(
    files({
      [`${T}memo-long.spec.ts`]: long(20),
      [`${T}budget.spec.ts`]: long(5),
    }),
    ["web/src/components/memo-list.tsx", `${T}budget.spec.ts`],
    [],
    10,
  );
  assert.deepEqual(names(result.specs), ["budget.spec.ts", "memo.spec.ts"]);
  assert.deepEqual(names(result.dropped), ["memo-long.spec.ts"]);
  assert.ok(result.seconds <= 10);
  assert.match(report(result), /돌리지 않는 관련 spec 1개[\s\S]*검사:전체/);
  assert.ok(LIMIT_SECONDS <= 600);
});

test("명령은 merge 커밋의 첫 부모와 비교해 job 출력에 spec 의 정규식과 못 고른 파일을 쓴다", (context) => {
  const cwd = mkdtempSync(join(tmpdir(), "browser-select-"));
  context.after(() => rmSync(cwd, { recursive: true, force: true }));
  const git = (...args: string[]) =>
    execFileSync(
      "git",
      ["-c", "user.name=t", "-c", "user.email=t@example.invalid", ...args],
      { cwd, stdio: "pipe" },
    );
  const write = (path: string, text: string) => {
    mkdirSync(dirname(join(cwd, path)), { recursive: true });
    writeFileSync(join(cwd, path), text);
  };
  git("init", "-q", "-b", "main");
  for (const [path, text] of Object.entries(FILES)) write(path, text);
  git("add", "-A");
  git("commit", "-qm", "base");
  git("switch", "-qc", "pr");
  write("web/src/lib/memo-order.ts", "export const order = () => 2;\n");
  write("web/src/lib/alone.ts", "export const alone = 2;\n");
  rmSync(join(cwd, "web/src/app/budget/page.tsx"));
  write("web/test/browser/web-server.ts", "export {};\n");
  write("web/scripts/generate.mts", "export {};\n");
  git("add", "-A");
  git("commit", "-qm", "pr");
  git("switch", "-q", "main");
  git("merge", "-q", "--no-ff", "-m", "merge", "pr");
  const output = join(cwd, "output");
  const summary = join(cwd, "summary");
  execFileSync(
    process.execPath,
    [join(import.meta.dirname, "browser-select.ts")],
    {
      cwd,
      stdio: "pipe",
      env: {
        ...process.env,
        GITHUB_OUTPUT: output,
        GITHUB_STEP_SUMMARY: summary,
      },
    },
  );
  assert.equal(
    readFileSync(output, "utf8"),
    "run=true\nspecs=/test/browser/budget\\.spec\\.ts /test/browser/memo\\.spec\\.ts\nmissed=web/src/lib/alone.ts\n",
  );
  assert.match(
    readFileSync(summary, "utf8"),
    /고를 수 없는 변경[\s\S]*generate\.mts[\s\S]*web-server\.ts/,
  );
});

test("생성한 목록으로만 화면에 들어가는 팩 파일은 그 목록을 쓰는 화면의 spec 을 고른다", () => {
  const files = new Map(
    Object.entries({
      ...FILES,
      "web/src/skins/packs/plain/pack.ts":
        'import type { Skin } from "../../skin.ts";\nexport const skin: Skin = { label: "담백한 모습" };\n',
      "web/src/skins/packs/plain/figure.css": ".skin { color: red; }\n",
      "web/src/skins/skin.ts": "export type Skin = { label: string };\n",
      "web/src/components/skin-picker.tsx":
        'import { SKINS } from "@/skins/generated/skins";\nexport const SkinPicker = () => <fieldset aria-label="모습 고르기">{SKINS.length}</fieldset>;\n',
      [`${T}skin.spec.ts`]: spec(
        "/settings",
        'await page.getByText("모습 고르기").click();',
      ),
    }),
  );
  for (const changed of [
    "web/src/skins/packs/plain/pack.ts",
    "web/src/skins/packs/plain/figure.css",
    "web/src/skins/skin.ts",
  ]) {
    const { specs, missed } = selectSpecs(files, [changed]);
    assert.deepEqual(missed, [], changed);
    assert.deepEqual(specs, [`${T}skin.spec.ts`], changed);
  }
});

test("명령은 지우거나 경로를 바꾼 컨트롤러의 옛 경로를 부르는 화면도 고른다", (context) => {
  const controller = "backend/MemoController.java";
  const java = (path: string) =>
    `@RequestMapping("${path}")\nclass MemoController {\n  @GetMapping("/{id}")\n  void read() {}\n}\n`;
  for (const next of [undefined, java("/api/v1/notes")]) {
    const cwd = mkdtempSync(join(tmpdir(), "browser-select-"));
    context.after(() => rmSync(cwd, { recursive: true, force: true }));
    const git = (...args: string[]) =>
      execFileSync(
        "git",
        ["-c", "user.name=t", "-c", "user.email=t@example.invalid", ...args],
        { cwd, stdio: "pipe" },
      );
    const write = (path: string, text: string) => {
      mkdirSync(dirname(join(cwd, path)), { recursive: true });
      writeFileSync(join(cwd, path), text);
    };
    git("init", "-q", "-b", "main");
    for (const [path, text] of Object.entries(FILES)) write(path, text);
    write(controller, java("/api/v1/memos"));
    git("add", "-A");
    git("commit", "-qm", "base");
    if (next) write(controller, next);
    else rmSync(join(cwd, controller));
    git("add", "-A");
    git("commit", "-qm", "pr");
    const output = join(cwd, "output");
    execFileSync(
      process.execPath,
      [join(import.meta.dirname, "browser-select.ts")],
      {
        cwd,
        stdio: "pipe",
        env: { ...process.env, GITHUB_OUTPUT: output, GITHUB_STEP_SUMMARY: "" },
      },
    );
    assert.match(readFileSync(output, "utf8"), /^specs=\/test\/browser\/memo/m);
  }
});
