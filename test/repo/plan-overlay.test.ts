import assert from "node:assert/strict";
import { existsSync, readFileSync } from "node:fs";
import { join } from "node:path";
import test from "node:test";

/**
 * plan 스킬은 .claude/plan-overlay.md 의 표에서 계획 검사 값을 읽는다.
 * 값이 원본(구조 테스트의 상수, 실제 테스트 폴더)과 어긋나면 계획 검사가 엉뚱한 기준으로 경고하므로 여기서 대조한다.
 */
const ROOT = join(import.meta.dirname, "../..");
const read = (file: string) => readFileSync(join(ROOT, file), "utf8");

function overlayRows(): Map<string, string[]> {
  const rows = new Map<string, string[]>();
  for (const line of read(".claude/plan-overlay.md").split("\n")) {
    const cells = /^\|\s*([^|]+?)\s*\|\s*(.+?)\s*\|$/.exec(line);
    if (!cells) continue;
    rows.set(
      cells[1],
      [...cells[2].matchAll(/`([^`]+)`/g)].map((match) => match[1]),
    );
  }
  return rows;
}

const rows = overlayRows();
const row = (name: string) => {
  const values = rows.get(name);
  assert.ok(
    values && values.length > 0,
    `plan 오버레이에 「${name}」 행이 없거나 인라인 코드 값이 없다`,
  );
  return values;
};

test("패키지 클래스 상한은 구조 테스트의 application 클래스 상한과 같고 service 와 support 도 센다", () => {
  const limit = /static final int APPLICATION_SIZE_LIMIT = (\d+);/.exec(
    read(
      "backend/app/src/test/java/com/bifos/assistant/architecture/PackageLayoutRules.java",
    ),
  )?.[1];
  assert.ok(limit, "PackageLayoutRules.APPLICATION_SIZE_LIMIT 를 찾지 못했다");
  assert.deepEqual(row("패키지 클래스 상한"), [limit]);
  assert.deepEqual(
    row("패키지 클래스 대상"),
    ["shared", "user", "core", "quality", "admin", "app"].flatMap((module) =>
      ["", "service/", "support/"].map(
        (role) =>
          `backend/${module}/src/main/java/**/application/${role}*.java`,
      ),
    ),
  );
});

test("느린 e2e 는 브라우저 테스트가 실제로 있는 폴더를 가리킨다", () => {
  for (const glob of row("느린 e2e")) {
    const fixed = glob.slice(0, glob.indexOf("*"));
    assert.ok(
      fixed.includes("/") && existsSync(join(ROOT, fixed)),
      `느린 e2e 의 ${glob} 이 가리키는 ${fixed} 가 없다`,
    );
  }
});
