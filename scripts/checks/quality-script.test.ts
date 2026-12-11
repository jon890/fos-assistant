import assert from "node:assert/strict";
import { spawnSync } from "node:child_process";
import { accessSync, constants } from "node:fs";
import { mkdtemp, rm, writeFile } from "node:fs/promises";
import { tmpdir } from "node:os";
import { join } from "node:path";
import test from "node:test";

const ROOT = join(import.meta.dirname, "../..");
const QUALITY = join(ROOT, "scripts/checks/quality.ts");
const QUALITY_REPORT = join(ROOT, "scripts/checks/quality-report.mjs");

test("quality.ts 는 인자 없이 부르면 2 로 끝나고 사용법을 표준 오류에 낸다", () => {
  const result = spawnSync(process.execPath, [QUALITY], { encoding: "utf8" });

  assert.equal(result.status, 2);
  assert.match(result.stderr, /check/);
  assert.match(result.stderr, /fix/);
  assert.equal(result.stdout, "");
});

test("quality.ts 는 모르는 인자를 받으면 2 로 끝나고 사용법을 낸다", () => {
  const result = spawnSync(process.execPath, [QUALITY, "lint"], {
    encoding: "utf8",
  });

  assert.equal(result.status, 2);
  assert.match(result.stderr, /check/);
  assert.match(result.stderr, /fix/);
});

test("quality.ts 는 실행 권한이 있고 quality-report.mjs 는 Node 로 부를 수 있다", () => {
  accessSync(QUALITY, constants.X_OK);

  const result = spawnSync("node", [QUALITY_REPORT, "--root", ROOT], {
    encoding: "utf8",
    env: {
      ...process.env,
      QUALITY_CHECKSTYLE_REPORTS: "/nonexistent/main.xml",
    },
  });
  assert.equal(result.status, 0);
});

test("quality-report.mjs 는 경고만 경고 목록에 내고 oxlint error 와 기준 파일 오류는 실패한 위반 절에 낸다", async () => {
  const dir = await mkdtemp(join(tmpdir(), "quality-report-"));
  try {
    const checkstyle = join(dir, "main.xml");
    await writeFile(
      checkstyle,
      `<?xml version="1.0" encoding="UTF-8"?>
<checkstyle version="14.3.0">
<file name="${dir}/A.java">
<error line="1" severity="warning" message="File length is 567 lines (max allowed is 500)." source="com.puppycrawl.tools.checkstyle.checks.sizes.FileLengthCheck"/>
<error line="7" severity="error" message="Checkstyle 실패 항목 &lt;X&gt;" source="com.puppycrawl.tools.checkstyle.checks.imports.UnusedImportsCheck"/>
</file>
</checkstyle>
`,
    );
    const oxlint = join(dir, "oxlint.json");
    const label = (line: number) => [
      { span: { offset: 0, length: 1, line, column: 1 } },
    ];
    await writeFile(
      oxlint,
      JSON.stringify({
        diagnostics: [
          {
            code: "eslint(max-lines-per-function)",
            severity: "warning",
            filename: "b.ts",
            message: "함수가 150줄을 넘는다",
            labels: label(1),
          },
          {
            code: "eslint(no-restricted-globals)",
            severity: "error",
            filename: "b.ts",
            message: "fetch 금지",
            labels: label(9),
          },
          {
            code: "typescript(no-explicit-any)",
            severity: "error",
            filename: "c.ts",
            message: "any 금지",
            labels: label(3),
          },
          {
            severity: "error",
            filename: "",
            message: "There are suppressions that do not occur anymore.",
            help: "Run `oxlint --prune-suppressions`",
            labels: [],
          },
        ],
      }),
    );

    const result = spawnSync(
      "node",
      [
        QUALITY_REPORT,
        "--root",
        dir,
        "--checkstyle",
        checkstyle,
        "--oxlint",
        oxlint,
      ],
      { encoding: "utf8" },
    );

    assert.equal(result.status, 0);
    const [failed, warnings] = result.stdout.split("경고 목록(실패 아님)");
    assert.match(failed, /실패한 위반\(oxlint\)/);
    assert.match(failed, /\[oxlint no-restricted-globals\] 1건/);
    assert.match(failed, /b\.ts:9 fetch 금지/);
    assert.match(failed, /\[oxlint typescript\/no-explicit-any\] 1건/);
    assert.match(
      failed,
      /\[oxlint 기준 파일\] 1건\n    oxlint-suppressions\.json There are suppressions that do not occur anymore\. Run `oxlint --prune-suppressions`/,
    );
    assert.match(warnings, /\[Checkstyle FileLength\] 1건/);
    assert.match(warnings, /A\.java:1 File length is 567 lines/);
    assert.match(warnings, /\[oxlint max-lines-per-function\] 1건/);
    assert.match(warnings, /b\.ts:1 함수가 150줄을 넘는다/);
    assert.doesNotMatch(warnings, /Checkstyle 실패 항목/);
    assert.doesNotMatch(warnings, /fetch 금지/);
    assert.doesNotMatch(result.stdout, /UnusedImports/);
  } finally {
    await rm(dir, { recursive: true, force: true });
  }
});

test("quality-report.mjs 는 입력 보고서가 없으면 보고서 없음으로 알리고 0 으로 끝난다", () => {
  const result = spawnSync(
    "node",
    [
      QUALITY_REPORT,
      "--checkstyle",
      "/nonexistent/main.xml",
      "--oxlint",
      "/nonexistent/oxlint.json",
    ],
    { encoding: "utf8" },
  );

  assert.equal(result.status, 0);
  assert.match(result.stdout, /Checkstyle: 보고서 없음/);
  assert.match(result.stdout, /oxlint: 보고서 없음/);
  assert.doesNotMatch(result.stdout, /실패한 위반/);
});
