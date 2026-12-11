#!/usr/bin/env node
// 기존 위반을 얼려 둔 기준 파일의 수를 한 표로 낸다. 아침마다 기준을 줄여 가며 줄어든 만큼을 확인할 때 쓴다.
//
//   node scripts/dev/debt-count.ts [--json] [--root <저장소 root>]
//
// 읽는 기준 파일과 세는 단위는 아래와 같다. 기준의 뜻은 docs/code-rules/rule-45.md 와 backend/docs/code-architecture.md 가 갖는다.
// - lint: oxlint-suppressions.json. 규칙마다 위반 수(count)의 합과 파일 수
// - ArchUnit: backend/app/config/archunit/store/. stored.rules 가 규칙 설명과 기준 파일을 잇고, 기준 파일의 빈 줄이 아닌 줄 하나가 위반 하나다
// - 파일 길이: scripts/checks/file-length-baseline.json 의 files 항목 수. exclusions 는 영구 예외라 세지 않는다
// - Checkstyle: backend/config/checkstyle/baseline.xml 의 <suppress> 줄. checks 속성(규칙)마다 센다
// 기준 파일이 없으면 그 종류는 0 으로 낸다. 형식이 깨졌거나 stored.rules 가 가리키는 동결 파일이 없으면 오류로 끝난다.
import { existsSync, readFileSync } from "node:fs";
import { join, resolve } from "node:path";
import { fileURLToPath } from "node:url";

export type DebtRow = {
  kind: string;
  rule: string;
  count: number;
  files: number | null;
};

const readText = (file: string) =>
  existsSync(file) ? readFileSync(file, "utf8") : null;

/** oxlint-suppressions.json: { 파일: { 규칙: { count } } } */
export function lintRows(root: string): DebtRow[] {
  const text = readText(join(root, "oxlint-suppressions.json"));
  if (text === null) return [];
  const data = JSON.parse(text) as Record<
    string,
    Record<string, { count?: number }>
  >;
  const byRule = new Map<string, { count: number; files: number }>();
  for (const rules of Object.values(data)) {
    for (const [rule, value] of Object.entries(rules)) {
      const entry = byRule.get(rule) ?? { count: 0, files: 0 };
      entry.count += value.count ?? 0;
      entry.files += 1;
      byRule.set(rule, entry);
    }
  }
  return [...byRule].map(([rule, v]) => ({
    kind: "lint",
    rule,
    count: v.count,
    files: v.files,
  }));
}

/** Java properties 의 키와 값에서 `\uXXXX` 와 `\ ` 같은 escape 를 푼다. */
export function unescapeProperty(text: string): string {
  return text
    .replace(/\\u([0-9a-fA-F]{4})/g, (_, hex: string) =>
      String.fromCharCode(parseInt(hex, 16)),
    )
    .replace(/\\(.)/g, "$1");
}

/** stored.rules 의 `설명=기준 파일 이름` 줄을 읽는다. 키의 `=` 는 `\=` 로 escape 되어 있다. */
export function parseStoredRules(
  text: string,
): { rule: string; file: string }[] {
  const out: { rule: string; file: string }[] = [];
  for (const line of text.split(/\r?\n/)) {
    if (!line.trim() || line.startsWith("#") || line.startsWith("!")) continue;
    const m = /^((?:\\.|[^\\=])*)=(.*)$/.exec(line);
    if (!m) throw new Error(`stored.rules 줄을 읽지 못했다: ${line}`);
    out.push({ rule: unescapeProperty(m[1]).trim(), file: m[2].trim() });
  }
  return out;
}

export function archUnitRows(root: string): DebtRow[] {
  const store = join(root, "backend/app/config/archunit/store");
  const rules = readText(join(store, "stored.rules"));
  if (rules === null) return [];
  return parseStoredRules(rules).map(({ rule, file }) => {
    const body = readText(join(store, file));
    if (body === null)
      throw new Error(
        `ArchUnit 규칙 "${rule}" 의 동결 파일 ${file} 이 없다. stored.rules 와 store 폴더를 맞춘다.`,
      );
    return {
      kind: "ArchUnit",
      rule,
      count: body.split(/\r?\n/).filter((line) => line.trim()).length,
      files: null,
    };
  });
}

export function fileLengthRows(root: string): DebtRow[] {
  const text = readText(join(root, "scripts/checks/file-length-baseline.json"));
  if (text === null) return [];
  const data = JSON.parse(text) as { files?: Record<string, number> };
  const count = Object.keys(data.files ?? {}).length;
  return [{ kind: "파일 길이", rule: "기준을 넘은 파일", count, files: count }];
}

export function checkstyleRows(root: string): DebtRow[] {
  const text = readText(join(root, "backend/config/checkstyle/baseline.xml"));
  if (text === null) return [];
  const body = text.replace(/<!--[\s\S]*?-->/g, "");
  const byRule = new Map<string, number>();
  for (const m of body.matchAll(/<suppress\b([^>]*)\/?>/g)) {
    const rule = /\bchecks\s*=\s*"([^"]*)"/.exec(m[1])?.[1] ?? "(규칙 모름)";
    byRule.set(rule, (byRule.get(rule) ?? 0) + 1);
  }
  return [...byRule].map(([rule, count]) => ({
    kind: "Checkstyle",
    rule,
    count,
    files: count,
  }));
}

export const KINDS = ["lint", "ArchUnit", "파일 길이", "Checkstyle"] as const;

/** 종류 순서대로, 종류 안에서는 수가 큰 규칙부터 둔다. 수가 0 인 규칙은 뺀다. */
export function countDebt(root: string): DebtRow[] {
  const rows = [
    ...lintRows(root),
    ...archUnitRows(root),
    ...fileLengthRows(root),
    ...checkstyleRows(root),
  ];
  return rows
    .filter((row) => row.count > 0)
    .sort(
      (a, b) =>
        KINDS.indexOf(a.kind as (typeof KINDS)[number]) -
          KINDS.indexOf(b.kind as (typeof KINDS)[number]) ||
        b.count - a.count ||
        a.rule.localeCompare(b.rule),
    );
}

export function totals(rows: DebtRow[]): Record<string, number> {
  return Object.fromEntries(
    KINDS.map((kind) => [
      kind,
      rows
        .filter((row) => row.kind === kind)
        .reduce((sum, row) => sum + row.count, 0),
    ]),
  );
}

export function formatTable(rows: DebtRow[]): string {
  const cell = (text: string) => text.replace(/\|/g, "\\|");
  const lines = ["| 종류 | 규칙 | 수 | 파일 수 |", "| --- | --- | --- | --- |"];
  for (const row of rows)
    lines.push(
      `| ${row.kind} | ${cell(row.rule)} | ${row.count} | ${row.files ?? "-"} |`,
    );
  lines.push("", "| 종류 | 합계 |", "| --- | --- |");
  for (const [kind, sum] of Object.entries(totals(rows)))
    lines.push(`| ${kind} | ${sum} |`);
  return lines.join("\n");
}

function main(argv: string[]) {
  const rootIndex = argv.indexOf("--root");
  const root =
    rootIndex >= 0
      ? resolve(argv[rootIndex + 1])
      : fileURLToPath(new URL("../..", import.meta.url));
  const rows = countDebt(root);
  console.log(
    argv.includes("--json")
      ? JSON.stringify({ rows, totals: totals(rows) }, null, 2)
      : formatTable(rows),
  );
}

if (
  process.argv[1] &&
  resolve(process.argv[1]) === fileURLToPath(import.meta.url)
)
  main(process.argv.slice(2));
