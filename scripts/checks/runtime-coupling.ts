#!/usr/bin/env node
// #3760: 런타임 결합의 기준선과 현재 값을 같은 방식으로 센다. 운영 동작과 통과 기준은 바꾸지 않는다.
import { execFileSync } from "node:child_process";
import { appendFileSync, readFileSync } from "node:fs";
import { join } from "node:path";
import { fileURLToPath } from "node:url";

const ROOT = fileURLToPath(new URL("../..", import.meta.url));
const SOURCE =
  /^backend\/[^/]+\/src\/main\/java\/com\/bifos\/assistant\/(.+\.java)$/;
const HERMES_IMPORT =
  /^\s*import\s+(?:static\s+)?com\.bifos\.assistant\.hermes\.[\w.*]+\s*;/m;
const DTO_IMPORT =
  /^\s*import\s+(?:static\s+)?com\.bifos\.assistant\.hermes\.application\.dto\.[\w.*]+\s*;/m;
const KIND_COMPARISON =
  /(?:[!=]=\s*RuntimeKind\s*\.\s*[A-Z_][A-Z_0-9]*\b|\bRuntimeKind\s*\.\s*[A-Z_][A-Z_0-9]*\s*[!=]=)/g;

type Counts = {
  hermesImportFiles: number;
  applicationDtoImportFiles: number;
  runtimeKindComparisons: number;
};
export type Coupling = Record<string, Counts>;
const empty = (): Counts => ({
  hermesImportFiles: 0,
  applicationDtoImportFiles: 0,
  runtimeKindComparisons: 0,
});

/** 주석과 문자열 안에 적은 예를 코드의 의존으로 세지 않는다. Java 타입을 해석하는 검사는 아니다. */
function sourceCode(text: string): string {
  return text.replace(
    /"""[\s\S]*?"""|"(?:\\.|[^"\\])*"|'(?:\\.|[^'\\])*'|\/\*[\s\S]*?\*\/|\/\/[^\r\n]*/g,
    (part) => part.replace(/[^\r\n]/g, " "),
  );
}

/** 운영 Java 파일만 최상위 업무 패키지별로 센다. Hermes 패키지 자신의 의존은 뺀다. */
export function measure(
  files: readonly string[],
  read: (file: string) => string,
): Coupling {
  const rows = new Map<string, Counts>();
  for (const file of new Set(files)) {
    const match = SOURCE.exec(file);
    if (!match) continue;
    const relative = match[1];
    const name = relative.includes("/") ? relative.split("/")[0] : "(root)";
    if (name === "hermes") continue;
    const code = sourceCode(read(file));
    const counts = rows.get(name) ?? empty();
    counts.hermesImportFiles += Number(HERMES_IMPORT.test(code));
    counts.applicationDtoImportFiles += Number(
      /(?:^|\/)application\//.test(relative) && DTO_IMPORT.test(code),
    );
    counts.runtimeKindComparisons += [...code.matchAll(KIND_COMPARISON)].length;
    rows.set(name, counts);
  }
  return Object.fromEntries(
    [...rows]
      .filter(([, counts]) => Object.values(counts).some(Boolean))
      .toSorted(([a], [b]) => a.localeCompare(b)),
  );
}

export function total(coupling: Coupling): Counts {
  const result = empty();
  for (const counts of Object.values(coupling)) {
    result.hermesImportFiles += counts.hermesImportFiles;
    result.applicationDtoImportFiles += counts.applicationDtoImportFiles;
    result.runtimeKindComparisons += counts.runtimeKindComparisons;
  }
  return result;
}

const cell = (value: number, previous: number) => {
  const delta = value - previous;
  return delta === 0
    ? String(value)
    : `${value} (${delta > 0 ? "+" : ""}${delta})`;
};

function row(name: string, current: Counts, previous: Counts): string {
  return `| ${name} | ${cell(current.hermesImportFiles, previous.hermesImportFiles)} | ${cell(current.applicationDtoImportFiles, previous.applicationDtoImportFiles)} | ${cell(current.runtimeKindComparisons, previous.runtimeKindComparisons)} |`;
}

/** 기준선에 없던 패키지와 의존이 사라진 패키지도 함께 보여 준다. */
export function report(
  current: Coupling,
  baseline: Coupling,
  sourceCommit: string,
): string {
  const names = [
    ...new Set([...Object.keys(current), ...Object.keys(baseline)]),
  ].sort();
  return [
    "### 런타임 결합 기준선",
    "",
    `기준 커밋: \`${sourceCommit}\`. 괄호는 기준보다 늘거나 줄어든 수다. 실패시키지 않고 알린다.`,
    "Hermes 패키지 밖 운영 Java 파일의 import 선언, application 안의 직접 DTO import 파일 수, RuntimeKind 상수와의 ==/!= 비교 횟수만 센다.",
    "",
    "| 업무 패키지 | Hermes import 파일 | application DTO import 파일 | RuntimeKind 직접 비교 |",
    "| --- | ---: | ---: | ---: |",
    row("전체", total(current), total(baseline)),
    ...names.map((name) =>
      row(name, current[name] ?? empty(), baseline[name] ?? empty()),
    ),
  ].join("\n");
}

export function measureRepository(root = ROOT): Coupling {
  const files = execFileSync("git", ["ls-files", "-z", "--", "backend"], {
    cwd: root,
    encoding: "utf8",
    maxBuffer: 64 * 1024 * 1024,
  })
    .split("\0")
    .filter(Boolean);
  return measure(files, (file) => readFileSync(join(root, file), "utf8"));
}

if (import.meta.main) {
  const baseline = JSON.parse(
    readFileSync(
      new URL("./runtime-coupling-baseline.json", import.meta.url),
      "utf8",
    ),
  ) as {
    sourceCommit: string;
    packages: Coupling;
  };
  const text = report(
    measureRepository(),
    baseline.packages,
    baseline.sourceCommit,
  );
  console.log(text);
  if (process.env.GITHUB_STEP_SUMMARY)
    appendFileSync(process.env.GITHUB_STEP_SUMMARY, `${text}\n`);
}
