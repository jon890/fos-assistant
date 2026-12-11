import assert from "node:assert/strict";
import { spawnSync } from "node:child_process";
import { mkdirSync, mkdtempSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { dirname, join } from "node:path";
import test from "node:test";
import {
  countDebt,
  formatTable,
  parseStoredRules,
  totals,
} from "./debt-count.ts";

const script = new URL("./debt-count.ts", import.meta.url).pathname;

function repo(files: Record<string, string>): string {
  const root = mkdtempSync(join(tmpdir(), "debt-count-"));
  for (const [name, body] of Object.entries(files)) {
    mkdirSync(dirname(join(root, name)), { recursive: true });
    writeFileSync(join(root, name), body);
  }
  return root;
}

const STORE = "backend/app/config/archunit/store";

const sample = () =>
  repo({
    "oxlint-suppressions.json": JSON.stringify({
      "a.ts": {
        "no-unused-vars": { count: 2 },
        "typescript/no-explicit-any": { count: 5 },
      },
      "b.ts": { "typescript/no-explicit-any": { count: 1 } },
    }),
    // 규칙 설명은 Java properties 형식이라 한글은 \uXXXX, 빈칸은 "\ " 로 escape 되어 있다.
    [`${STORE}/stored.rules`]:
      "#\n#Sat Nov 21 21:47:12 KST 2026\n\\uCE35\\ \\uADDC\\uCE59=one\n\\uBE48\\ \\uADDC\\uCE59=empty\n",
    [`${STORE}/one`]: "Class <a.A> 위반\nClass <b.B> 위반\n\n",
    [`${STORE}/empty`]: "",
    "scripts/checks/file-length-baseline.json": JSON.stringify({
      version: 1,
      exclusions: { "x.ts": "까닭" },
      files: { "a.ts": 500, "b.ts": 600 },
    }),
    "backend/config/checkstyle/baseline.xml":
      '<suppressions>\n<!-- <suppress checks="InComment" files="x"/> -->\n<suppress checks="FinalClass" files="A.java"/>\n<suppress checks="FinalClass" files="B.java"/>\n<suppress files="C.java" checks="EmptyBlock"/>\n</suppressions>\n',
  });

test("lint 기준은 규칙마다 위반 수의 합과 파일 수를 세고, 수가 큰 규칙부터 둔다", () => {
  const root = sample();
  try {
    const lint = countDebt(root).filter((row) => row.kind === "lint");
    assert.deepEqual(lint, [
      { kind: "lint", rule: "typescript/no-explicit-any", count: 6, files: 2 },
      { kind: "lint", rule: "no-unused-vars", count: 2, files: 1 },
    ]);
  } finally {
    rmSync(root, { recursive: true, force: true });
  }
});

test("ArchUnit 동결은 stored.rules 의 escape 를 풀어 규칙 이름을 내고 빈 줄이 아닌 줄만 세며, 위반이 0 인 규칙은 뺀다", () => {
  const root = sample();
  try {
    const arch = countDebt(root).filter((row) => row.kind === "ArchUnit");
    assert.deepEqual(arch, [
      { kind: "ArchUnit", rule: "층 규칙", count: 2, files: null },
    ]);
  } finally {
    rmSync(root, { recursive: true, force: true });
  }
});

test("stored.rules 가 가리키는 동결 파일이 없으면 0 건으로 세지 않고 규칙 이름과 파일 이름을 담은 오류로 멈춘다", () => {
  const root = repo({ [`${STORE}/stored.rules`]: "sample=missing-list\n" });
  try {
    assert.throws(
      () => countDebt(root),
      /"sample" 의 동결 파일 missing-list 이 없다/,
    );
  } finally {
    rmSync(root, { recursive: true, force: true });
  }
});

test("파일 길이 기준은 files 항목만 세고 영구 예외(exclusions)는 세지 않는다", () => {
  const root = sample();
  try {
    assert.deepEqual(
      countDebt(root).filter((row) => row.kind === "파일 길이"),
      [{ kind: "파일 길이", rule: "기준을 넘은 파일", count: 2, files: 2 }],
    );
  } finally {
    rmSync(root, { recursive: true, force: true });
  }
});

test("Checkstyle 기준은 주석 속 줄을 빼고 checks 속성마다 suppress 줄을 센다(속성 순서와 관계없다)", () => {
  const root = sample();
  try {
    assert.deepEqual(
      countDebt(root).filter((row) => row.kind === "Checkstyle"),
      [
        { kind: "Checkstyle", rule: "FinalClass", count: 2, files: 2 },
        { kind: "Checkstyle", rule: "EmptyBlock", count: 1, files: 1 },
      ],
    );
  } finally {
    rmSync(root, { recursive: true, force: true });
  }
});

test("기준 파일이 하나도 없으면 표는 비고 종류마다 합계 0 을 낸다", () => {
  const root = repo({});
  try {
    const rows = countDebt(root);
    assert.deepEqual(rows, []);
    assert.deepEqual(totals(rows), {
      lint: 0,
      ArchUnit: 0,
      "파일 길이": 0,
      Checkstyle: 0,
    });
  } finally {
    rmSync(root, { recursive: true, force: true });
  }
});

test("stored.rules 키 안의 \\= 는 규칙 이름의 일부로 읽고 첫 escape 되지 않은 = 에서 파일 이름을 나눈다", () => {
  assert.deepEqual(parseStoredRules("a\\=b\\ c=file-1\n"), [
    { rule: "a=b c", file: "file-1" },
  ]);
});

test("표의 규칙 이름에 | 가 있으면 escape 해 Markdown 표 칸이 깨지지 않는다", () => {
  const table = formatTable([
    { kind: "ArchUnit", rule: "a | b", count: 1, files: null },
  ]);
  assert.match(table, /\| ArchUnit \| a \\\| b \| 1 \| - \|/);
  assert.match(table, /\| ArchUnit \| 1 \|/);
});

test("명령으로 부르면 --root 의 기준을 읽고, --json 이면 줄과 합계를 JSON 으로 낸다", () => {
  const root = sample();
  try {
    const result = spawnSync(
      process.execPath,
      [script, "--json", "--root", root],
      { encoding: "utf8" },
    );
    assert.equal(result.status, 0, result.stderr);
    const out = JSON.parse(result.stdout) as { totals: Record<string, number> };
    assert.deepEqual(out.totals, {
      lint: 8,
      ArchUnit: 2,
      "파일 길이": 2,
      Checkstyle: 3,
    });
  } finally {
    rmSync(root, { recursive: true, force: true });
  }
});
