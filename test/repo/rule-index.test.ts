import assert from "node:assert/strict";
import { readFileSync, readdirSync } from "node:fs";
import { join, normalize } from "node:path";
import test from "node:test";

const ROOT = join(import.meta.dirname, "../..");
const DIRECTORY = "docs/code-rules";
const ARCHITECTURE =
  "backend/app/src/test/java/com/bifos/assistant/architecture/ArchitectureRules.java";

interface RuleRow {
  number: number;
  sentence: string;
  checks: string;
}

const RULE_HEADER = "| 번호 | 규칙 한 문장 | 검사 |";
const MOVED_HEADER = "| 번호 | 넘긴 곳 |";

/** 머리 줄로 시작하는 표의 본문 행을 돌려준다. 표가 없으면 undefined 다. */
function tableOf(markdown: string, header: string): string[] | undefined {
  const lines = markdown.split("\n");
  const start = lines.indexOf(header);
  if (start < 0) return undefined;
  const end = lines.findIndex((line, i) => i > start && !line.startsWith("|"));
  return lines.slice(start + 2, end < 0 ? lines.length : end);
}

function rowsOf(lines: string[]): RuleRow[] {
  return lines.flatMap((line) => {
    const row =
      /^\| \[rule-([1-9]\d*)\]\(rule-\1\.md\) \| ([^|\n]+) \| ([^|\n]+) \|$/.exec(
        line,
      );
    return row
      ? [{ number: Number(row[1]), sentence: row[2], checks: row[3] }]
      : [];
  });
}

interface MovedRow {
  number: number;
  note: string;
}

function movedRowsOf(lines: string[]): MovedRow[] {
  return lines.flatMap((line) => {
    const row = /^\| \[rule-([1-9]\d*)\]\(rule-\1\.md\) \| ([^|\n]+) \|$/.exec(
      line,
    );
    return row ? [{ number: Number(row[1]), note: row[2] }] : [];
  });
}

/**
 * 합치거나 폐지한 번호를 확인한다.
 * 파일은 제목과 넘긴 곳 한 문장만 갖고, 합친 번호는 지금 쓰는 규칙을 가리켜야 옛 `[rule-N]` 참조가 한 번에 새 번호를 찾는다.
 */
function movedProblemsOf(
  lines: string[],
  files: Map<string, string>,
  active: Set<number>,
): { problems: string[]; numbers: Set<number> } {
  const problems: string[] = [];
  const numbers = new Set<number>();
  const rows = movedRowsOf(lines);
  if (lines.length !== rows.length)
    problems.push("넘긴 번호 행 형식이 잘못됐다");
  for (const row of rows) {
    const id = `rule-${row.number}`;
    if (numbers.has(row.number) || active.has(row.number))
      problems.push(`${id}: 번호 중복`);
    numbers.add(row.number);
    const merged = /^\[rule-([1-9]\d*)\]\(rule-\1\.md\)로 합쳤다\.$/.exec(
      row.note,
    );
    if (merged && !active.has(Number(merged[1])))
      problems.push(`${id}: 합친 곳이 지금 쓰는 규칙이 아니다`);
    if (!merged && !/^폐지했다\. \S.*\.$/.test(row.note))
      problems.push(`${id}: 합친 곳이나 폐지 까닭이 필요하다`);
    const body = files.get(`${id}.md`);
    if (body === undefined) problems.push(`${id}: 파일이 없다`);
    else if (body !== `# ${id}\n\n${row.note}\n`)
      problems.push(`${id}: 넘긴 곳이 목록과 다르다`);
  }
  return { problems, numbers };
}

/**
 * 지금 번호마다 검사 소스가 적어도 되는 번호다. 자기 번호와 그 번호로 합친 옛 번호뿐이다.
 * 검사 소스가 아직 옛 번호를 적고 있어도 넘긴 파일이 지금 번호로 이어 주기 때문이다.
 */
function citedNumbersOf(number: number, moved: MovedRow[]): string {
  const merged = moved
    .filter(({ note }) => note.startsWith(`[rule-${number}](`))
    .map((row) => row.number);
  return `(?:${[number, ...merged].join("|")})`;
}

/** 목록과 파일을 함께 받아 누락과 중복, 본문·검사 연결의 차이를 보고한다. */
function problemsOf(
  index: string,
  files: Map<string, string>,
  readSource: (file: string) => string | undefined,
): string[] {
  const problems: string[] = [];
  const ruleLines = tableOf(index, RULE_HEADER) ?? [];
  const rows = rowsOf(ruleLines);
  const movedLines = tableOf(index, MOVED_HEADER) ?? [];
  const movedRows = movedRowsOf(movedLines);
  const numbers = new Set<number>();
  if (rows.length === 0) problems.push("규칙 목록이 비어 있다");
  // 표 머리 두 줄 이외에는 모두 규칙 행이어야 잘못 쓴 행이 조용히 빠지지 않는다.
  if (ruleLines.length !== rows.length)
    problems.push("목록 행 형식이 잘못됐다");
  for (const row of rows) {
    const id = `rule-${row.number}`;
    if (numbers.has(row.number)) problems.push(`${id}: 번호 중복`);
    numbers.add(row.number);
    if (!row.sentence.endsWith("."))
      problems.push(`${id}: 규칙 한 문장이 필요하다`);
    const body = files.get(`${id}.md`);
    if (body === undefined) {
      problems.push(`${id}: 파일이 없다`);
      continue;
    }
    if (!body.startsWith(`# ${id}\n\n${row.sentence}\n`))
      problems.push(`${id}: 제목이나 규칙 문장이 다르다`);
    if (/^검사: (.+)$/m.exec(body)?.[1] !== row.checks)
      problems.push(`${id}: 검사 연결이 다르다`);
    if (row.checks.includes("[리뷰]")) {
      for (const section of ["까닭", "예외와 검토 범위", "이 저장소의 사례"]) {
        if (!new RegExp(`^## ${section}\\n\\n\\S`, "m").test(body))
          problems.push(`${id}: ${section}이 비어 있다`);
      }
    } else if (!/^검사: .+\n\n(?:## 까닭\n\n)?[^#\s]/m.test(body)) {
      // 도구가 모두 막는 규칙은 절을 나누지 않고 까닭과 검사 코드에 없는 예외만 짧게 적는다. 제목 줄은 까닭으로 세지 않는다.
      problems.push(`${id}: 까닭이 비어 있다`);
    }
    for (const [, target] of body.matchAll(/\[[^\]]+\]\(([^)]+)\)/g)) {
      if (/^https?:/.test(target)) continue;
      const source = normalize(join(DIRECTORY, target.split("#")[0]));
      if (source.startsWith("..") || readSource(source) === undefined)
        problems.push(`${id}: 본문 링크가 없다: ${target}`);
    }
    const links = [
      ...row.checks.matchAll(/\[([^\]]+)\]\(\.\.\/\.\.\/([^)]+)\)/g),
    ];
    if (
      links.length === 0 ||
      row.checks
        .replace(/\[[^\]]+\]\(\.\.\/\.\.\/[^)]+\)/g, "")
        .replace(/[,\s]/g, "") !== ""
    ) {
      problems.push(`${id}: 검사 이름과 소스 링크가 필요하다`);
    }
    // 도구와 리뷰가 함께 검사하는 규칙은 도구가 보지 못하는 부분을 따로 적는다.
    if (
      links.length > 1 &&
      links.some(([, name]) => name === "리뷰") &&
      !/^## 리뷰가 보는 것\n\n\S/m.test(body)
    ) {
      problems.push(`${id}: 리뷰가 보는 것이 비어 있다`);
    }
    const cited = citedNumbersOf(row.number, movedRows);
    for (const [, name, source] of links) {
      if (
        normalize(source) !== source ||
        source.startsWith("..") ||
        source.startsWith("/")
      ) {
        problems.push(`${id}: 검사 경로가 저장소 밖이다`);
        continue;
      }
      const code = readSource(source);
      if (code === undefined) {
        problems.push(`${id}: 검사 소스가 없다: ${source}`);
        continue;
      }
      // JSON은 주석을 지원하지 않는다. npm script 이름 자체를 연결한다.
      if (source.endsWith(".json")) {
        if (!code.includes(`"${name}"`))
          problems.push(`${id}: script 이름이 없다`);
      } else if (!new RegExp(`\\brule-${cited}\\b`).test(code)) {
        problems.push(`${id}: 검사 코드가 번호를 참조하지 않는다: ${source}`);
      }
      if (source === ARCHITECTURE) {
        const declaration = new RegExp(
          `/\\*\\* rule-${cited}: [^*]*\\*/\\s+public static final ArchRule ${name}\\b`,
        );
        if (!declaration.test(code))
          problems.push(`${id}: ArchRule 선언과 번호가 다르다`);
      }
      if (source.endsWith("checkstyle.xml") && !code.includes(`"${name}"`))
        problems.push(`${id}: Checkstyle 이름이 없다`);
      if (source.endsWith("oxlint.config.ts") && !code.includes(`"${name}"`))
        problems.push(`${id}: oxlint 규칙 이름이 없다`);
    }
  }
  const moved = movedProblemsOf(movedLines, files, numbers);
  problems.push(...moved.problems);
  for (const file of files.keys()) {
    const match = /^rule-([1-9]\d*)\.md$/.exec(file);
    const number = Number(match?.[1]);
    if (!match || (!numbers.has(number) && !moved.numbers.has(number)))
      problems.push(`${file}: 목록에 없는 파일`);
  }
  return problems;
}

function readSource(file: string): string | undefined {
  try {
    return readFileSync(join(ROOT, file), "utf8");
  } catch (error) {
    if ((error as NodeJS.ErrnoException).code === "ENOENT") return undefined;
    throw error;
  }
}

test("규칙 목록과 파일의 번호·문장·검사 및 코드 역참조가 같다", () => {
  const files = new Map(
    readdirSync(join(ROOT, DIRECTORY))
      .filter((file) => file !== "INDEX.md")
      .map((file) => [file, readFileSync(join(ROOT, DIRECTORY, file), "utf8")]),
  );
  const index = readSource(`${DIRECTORY}/INDEX.md`)!;
  assert.deepEqual(problemsOf(index, files, readSource), []);
});

test("모든 ArchRule은 목록에 한 번씩 연결된다", () => {
  const code = readSource(ARCHITECTURE)!;
  const declarations = [...code.matchAll(/public static final ArchRule (\w+)/g)]
    .map((match) => match[1])
    .sort();
  const links = [
    ...readSource(`${DIRECTORY}/INDEX.md`)!.matchAll(
      /\[([A-Z][A-Z_0-9]+)\]\(([^)]+)\)/g,
    ),
  ]
    .filter((match) => match[2] === `../../${ARCHITECTURE}`)
    .map((match) => match[1])
    .sort();
  assert.ok(declarations.length > 0);
  assert.deepEqual(links, declarations);
});

/**
 * 도구로 지킬 방법을 찾지 못해 리뷰로만 보는 규칙이다. 늘리지 않는다.
 * 새 조건은 있는 규칙에 합치거나 모듈 문서에 둔다(INDEX.md 의 "채택 기준").
 */
const REVIEW_ONLY = new Set([63, 66]);

/** 검사 칸이 리뷰뿐인 번호다. */
function reviewOnlyOf(index: string): number[] {
  return rowsOf(tableOf(index, RULE_HEADER) ?? [])
    .filter((row) => /^\[리뷰\]\([^)]+\)$/.test(row.checks.trim()))
    .map((row) => row.number);
}

test("리뷰로만 지키는 규칙은 정해진 번호뿐이고 새로 늘지 않는다", () => {
  assert.deepEqual(
    reviewOnlyOf(readSource(`${DIRECTORY}/INDEX.md`)!),
    [...REVIEW_ONLY],
    "정적 검사를 연결하거나 있는 규칙, 모듈 문서로 옮긴다. 줄었으면 REVIEW_ONLY 에서도 뺀다",
  );
});

/**
 * 지금 쓰는 규칙 수의 상한이다. 늘리지 않는다.
 * 새 조건은 있는 규칙에 합친다(INDEX.md 의 "채택 기준"). 규칙을 합치면 이 값도 줄인다.
 */
const RULE_LIMIT = 33;

test("지금 쓰는 규칙은 상한을 넘지 않는다", () => {
  const rows = rowsOf(
    tableOf(readSource(`${DIRECTORY}/INDEX.md`)!, RULE_HEADER) ?? [],
  );
  assert.ok(
    rows.length <= RULE_LIMIT,
    `규칙이 ${rows.length}개다. 새 조건은 같은 까닭의 규칙에 합친다`,
  );
});

test("리뷰뿐인 규칙만 세고 도구가 함께 보는 규칙은 세지 않는다", () => {
  const withTool = ROW.replaceAll("rule-1", "rule-2").replace(
    "[리뷰]",
    "[검사](../../tool.txt), [리뷰]",
  );
  assert.deepEqual(reviewOnlyOf(HEADER + ROW + withTool), [1]);
});

const HEADER = "| 번호 | 규칙 한 문장 | 검사 |\n| --- | --- | --- |\n";
const ROW =
  "| [rule-1](rule-1.md) | 기존 동작을 지킨다. | [리뷰](../../review.txt) |\n";
const BODY =
  "# rule-1\n\n기존 동작을 지킨다.\n\n검사: [리뷰](../../review.txt)\n\n## 까닭\n\n회귀를 막는다.\n\n## 예외와 검토 범위\n\n리뷰로 판단한다.\n\n## 이 저장소의 사례\n\n기존 구현을 확인한다.\n";
const SOURCE = () => "rule-1";

test("규칙 목록 검사는 정상 연결을 허용한다", () => {
  assert.deepEqual(
    problemsOf(HEADER + ROW, new Map([["rule-1.md", BODY]]), SOURCE),
    [],
  );
});

test("중복·누락·잘못된 번호·빈 목록을 거절한다", () => {
  const files = new Map([["rule-1.md", BODY]]);
  assert.match(
    problemsOf(HEADER + ROW + ROW, files, SOURCE).join("\n"),
    /번호 중복/,
  );
  assert.match(
    problemsOf(HEADER + ROW, new Map(), SOURCE).join("\n"),
    /파일이 없다/,
  );
  assert.match(problemsOf(HEADER, files, SOURCE).join("\n"), /비어 있다/);
  for (const row of [
    ROW.replaceAll("rule-1", "rule-0"),
    ROW.replace("(rule-1.md)", "(rule-2.md)"),
  ]) {
    assert.match(problemsOf(HEADER + row, files, SOURCE).join("\n"), /행 형식/);
  }
  files.set("rule-2.md", BODY);
  assert.match(
    problemsOf(HEADER + ROW, files, SOURCE).join("\n"),
    /목록에 없는 파일/,
  );
});

test("문장·검사·까닭이 어긋나거나 검사 역참조가 없으면 거절한다", () => {
  for (const [body, message] of [
    [BODY.replace("기존 동작을 지킨다.", "다른 동작이다."), /규칙 문장/],
    [BODY.replace("검사: [리뷰]", "검사: [다른 검사]"), /검사 연결/],
    [BODY.replace("회귀를 막는다.", ""), /까닭이 비어/],
  ] as const) {
    assert.match(
      problemsOf(HEADER + ROW, new Map([["rule-1.md", body]]), SOURCE).join(
        "\n",
      ),
      message,
    );
  }
  const files = new Map([["rule-1.md", BODY]]);
  assert.match(
    problemsOf(HEADER + ROW, files, () => undefined).join("\n"),
    /검사 소스가 없다/,
  );
  assert.match(
    problemsOf(HEADER + ROW, files, () => "rule-10").join("\n"),
    /번호를 참조하지 않는다/,
  );
});

test("검사 링크의 이름·경로와 본문의 끊어진 사례 링크를 거절한다", () => {
  for (const checks of [
    "리뷰",
    "[리뷰](../../missing.txt)",
    "[리뷰](../../../outside.txt)",
  ]) {
    const row = ROW.replace("[리뷰](../../review.txt)", checks);
    const body = BODY.replace("[리뷰](../../review.txt)", checks);
    assert.notDeepEqual(
      problemsOf(HEADER + row, new Map([["rule-1.md", body]]), () => undefined),
      [],
    );
  }
  const body = BODY + "\n[사례](../../missing.java)\n";
  assert.match(
    problemsOf(HEADER + ROW, new Map([["rule-1.md", body]]), (file) =>
      file === "review.txt" ? "rule-1" : undefined,
    ).join("\n"),
    /본문 링크가 없다/,
  );
});

test("도구와 리뷰를 함께 연결한 규칙은 리뷰가 보는 것 절이 있어야 한다", () => {
  const checks = "[검사](../../tool.txt), [리뷰](../../review.txt)";
  const row = ROW.replace("[리뷰](../../review.txt)", checks);
  const body = BODY.replace("[리뷰](../../review.txt)", checks);
  const read = () => "rule-1";
  assert.match(
    problemsOf(HEADER + row, new Map([["rule-1.md", body]]), read).join("\n"),
    /리뷰가 보는 것/,
  );
  const withSection =
    body + "\n## 리뷰가 보는 것\n\n도구가 보지 못하는 부분이다.\n";
  assert.deepEqual(
    problemsOf(HEADER + row, new Map([["rule-1.md", withSection]]), read),
    [],
  );
});

const MOVED = "\n## 넘긴 번호\n\n| 번호 | 넘긴 곳 |\n| --- | --- |\n";

test("합친 번호는 지금 쓰는 규칙을 가리키는 한 문장 파일로 남긴다", () => {
  const note = "[rule-1](rule-1.md)로 합쳤다.";
  const moved = `| [rule-2](rule-2.md) | ${note} |\n`;
  const files = new Map([
    ["rule-1.md", BODY],
    ["rule-2.md", `# rule-2\n\n${note}\n`],
  ]);
  assert.deepEqual(problemsOf(HEADER + ROW + MOVED + moved, files, SOURCE), []);
  // 파일이 옛 본문을 그대로 갖거나 목록과 다른 곳을 가리키면 거절한다.
  files.set("rule-2.md", BODY.replaceAll("rule-1", "rule-2"));
  assert.match(
    problemsOf(HEADER + ROW + MOVED + moved, files, SOURCE).join("\n"),
    /넘긴 곳이 목록과 다르다/,
  );
  // 합친 곳이 넘긴 번호이거나 없는 번호면 옛 참조가 한 번에 새 번호를 찾지 못한다.
  const chained =
    moved + "| [rule-3](rule-3.md) | [rule-2](rule-2.md)로 합쳤다. |\n";
  files.set("rule-2.md", `# rule-2\n\n${note}\n`);
  files.set("rule-3.md", "# rule-3\n\n[rule-2](rule-2.md)로 합쳤다.\n");
  assert.match(
    problemsOf(HEADER + ROW + MOVED + chained, files, SOURCE).join("\n"),
    /rule-3: 합친 곳이 지금 쓰는 규칙이 아니다/,
  );
});

test("검사 소스는 지금 번호나 그 번호로 합친 옛 번호만 적을 수 있다", () => {
  const moved =
    "| [rule-2](rule-2.md) | [rule-1](rule-1.md)로 합쳤다. |\n" +
    "| [rule-3](rule-3.md) | 폐지했다. rule-1 이 막는다. |\n";
  const files = new Map([
    ["rule-1.md", BODY],
    ["rule-2.md", "# rule-2\n\n[rule-1](rule-1.md)로 합쳤다.\n"],
    ["rule-3.md", "# rule-3\n\n폐지했다. rule-1 이 막는다.\n"],
  ]);
  const check = (source: string) =>
    problemsOf(HEADER + ROW + MOVED + moved, files, () => source);
  assert.deepEqual(check("rule-1"), []);
  assert.deepEqual(check("rule-2"), []);
  for (const other of ["rule-3", "rule-20", "rule-12"])
    assert.match(check(other).join("\n"), /번호를 참조하지 않는다/);
});

test("합친 ArchRule 은 옛 번호를 적은 선언도 지금 번호로 찾는다", () => {
  const link = `[A_RULE](../../${ARCHITECTURE})`;
  const row = ROW.replace("[리뷰](../../review.txt)", link);
  const files = new Map([
    [
      "rule-1.md",
      `# rule-1\n\n기존 동작을 지킨다.\n\n검사: ${link}\n\n까닭이다.\n`,
    ],
    ["rule-2.md", "# rule-2\n\n[rule-1](rule-1.md)로 합쳤다.\n"],
  ]);
  const moved = "| [rule-2](rule-2.md) | [rule-1](rule-1.md)로 합쳤다. |\n";
  const check = (number: number) =>
    problemsOf(
      HEADER + row + MOVED + moved,
      files,
      () =>
        `/** rule-1, rule-2 */\n/** rule-${number}: 까닭. */\n    public static final ArchRule A_RULE = x;`,
    );
  assert.deepEqual(check(1), []);
  assert.deepEqual(check(2), []);
  assert.match(check(3).join("\n"), /ArchRule 선언과 번호가 다르다/);
});

test("도구만 연결한 규칙은 절 없이 까닭만 있어도 되지만 비우지 못한다", () => {
  const checks = "[검사](../../tool.txt)";
  const row = ROW.replace("[리뷰](../../review.txt)", checks);
  const short = `# rule-1\n\n기존 동작을 지킨다.\n\n검사: ${checks}\n`;
  const check = (body: string) =>
    problemsOf(HEADER + row, new Map([["rule-1.md", body]]), SOURCE);
  assert.deepEqual(check(`${short}\n회귀를 막는다.\n`), []);
  assert.deepEqual(check(`${short}\n## 까닭\n\n회귀를 막는다.\n`), []);
  // 제목만 있고 내용이 없는 절은 까닭으로 세지 않는다.
  for (const empty of [
    "",
    "\n## 까닭\n",
    "\n## 까닭\n\n## 이 저장소의 사례\n\n기존 구현을 확인한다.\n",
    "\n## 이 저장소의 사례\n\n기존 구현을 확인한다.\n",
  ])
    assert.match(check(short + empty).join("\n"), /까닭이 비어 있다/);
});

test("폐지한 번호는 까닭을 적고 지금 쓰는 번호와 겹치지 않는다", () => {
  const note = "폐지했다. rule-1 이 같은 의존을 막는다.";
  const files = new Map([
    ["rule-1.md", BODY],
    ["rule-2.md", `# rule-2\n\n${note}\n`],
  ]);
  assert.deepEqual(
    problemsOf(
      HEADER + ROW + MOVED + `| [rule-2](rule-2.md) | ${note} |\n`,
      files,
      SOURCE,
    ),
    [],
  );
  files.set("rule-2.md", "# rule-2\n\n폐지했다.\n");
  assert.match(
    problemsOf(
      HEADER + ROW + MOVED + "| [rule-2](rule-2.md) | 폐지했다. |\n",
      files,
      SOURCE,
    ).join("\n"),
    /폐지 까닭이 필요하다/,
  );
  files.set("rule-1.md", BODY);
  assert.match(
    problemsOf(
      HEADER + ROW + MOVED + "| [rule-1](rule-1.md) | 폐지했다. 겹친다. |\n",
      files,
      SOURCE,
    ).join("\n"),
    /rule-1: 번호 중복/,
  );
  assert.match(
    problemsOf(
      HEADER + ROW + MOVED + "| rule-2 | 형식이 틀렸다. |\n",
      files,
      SOURCE,
    ).join("\n"),
    /넘긴 번호 행 형식/,
  );
});

test("지침과 리뷰 기준의 규칙 표는 넘긴 번호를 가리키지 않는다", () => {
  const index = readSource(`${DIRECTORY}/INDEX.md`)!;
  const active = new Set(
    rowsOf(tableOf(index, RULE_HEADER) ?? []).map((row) => row.number),
  );
  for (const file of [
    "AGENTS.md",
    "docs/code-review.md",
    "backend/AGENTS.md",
    "web/AGENTS.md",
    "hermes/AGENTS.md",
    "connectors/AGENTS.md",
  ]) {
    const cited = [...readSource(file)!.matchAll(/\brule-([1-9]\d*)\b/g)].map(
      (match) => Number(match[1]),
    );
    assert.ok(cited.length > 0, `${file}: 규칙 번호가 없다`);
    assert.deepEqual(
      [...new Set(cited)]
        .filter((number) => !active.has(number))
        .map((number) => `rule-${number}`),
      [],
      `${file}: ${DIRECTORY}/INDEX.md 의 지금 번호로 고친다`,
    );
  }
});
