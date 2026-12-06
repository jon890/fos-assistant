import assert from "node:assert/strict";
import { test } from "node:test";
import { check, ENTRY_FILE, readRecordLines, readVersion, type Tree } from "./changes.ts";

const ENTRY = `openapi: 3.0.3
info:
  title: Control Plane API
  version: 1.0.0
  description: |
    1.0.0 은 지금 코드에서 처음 뽑은 계약이다.
paths: {}
`;
const CHAT = "paths: {}\n";

function tree(files: Record<string, string>): Tree {
  return new Map(Object.entries(files));
}
const BASE = tree({ [ENTRY_FILE]: ENTRY, "contracts/control-plane/chat.yaml": CHAT });

test("첫 계약은 조각 없이 1.0.0 으로 들어올 수 있다", () => {
  assert.deepEqual(check({ base: tree({}), head: BASE }), []);
});

test("첫 계약의 버전이 1.0.0 이 아니면 실패한다", () => {
  const head = tree({ [ENTRY_FILE]: ENTRY.replace("version: 1.0.0", "version: 0.1.0") });
  assert.equal(check({ base: tree({}), head }).length, 1);
});

test("계약을 바꾸고 조각을 더하면 통과한다", () => {
  const head = tree({ ...Object.fromEntries(BASE), "contracts/control-plane/chat.yaml": "paths:\n  /x: {}\n", "contracts/changes/add-x.minor.md": "경로를 더했다.\n" });
  assert.deepEqual(check({ base: BASE, head }), []);
});

test("조각 없이 계약을 바꾸면 실패한다", () => {
  const head = tree({ ...Object.fromEntries(BASE), "contracts/control-plane/chat.yaml": "paths:\n  /x: {}\n" });
  assert.match(check({ base: BASE, head })[0], /조각을 더해야/);
});

test("계약을 바꾸지 않고 조각만 더하면 실패한다", () => {
  const head = tree({ ...Object.fromEntries(BASE), "contracts/changes/add-x.minor.md": "설명\n" });
  assert.match(check({ base: BASE, head })[0], /조각만 더했다/);
});

test("버전을 직접 올리면 실패한다", () => {
  const head = tree({
    ...Object.fromEntries(BASE),
    [ENTRY_FILE]: ENTRY.replace("version: 1.0.0", "version: 1.1.0"),
    "contracts/changes/bump.minor.md": "설명\n",
  });
  assert.ok(check({ base: BASE, head }).some((error) => /info\.version/.test(error)));
});

test("기록 줄을 직접 더하면 실패한다", () => {
  const head = tree({
    ...Object.fromEntries(BASE),
    [ENTRY_FILE]: ENTRY.replace("    1.0.0 은", "    1.1.0 은 x 를 더했다.\n    1.0.0 은"),
    "contracts/changes/bump.minor.md": "설명\n",
  });
  assert.ok(check({ base: BASE, head }).some((error) => /기록 줄/.test(error)));
});

test("base 에 있던 조각을 지우거나 고치면 실패한다", () => {
  const base = tree({ ...Object.fromEntries(BASE), "contracts/changes/old.patch.md": "옛 조각\n" });
  const removed = tree(Object.fromEntries(BASE));
  assert.ok(check({ base, head: removed }).some((error) => /기존 변경 조각/.test(error)));
  const edited = tree({ ...Object.fromEntries(BASE), "contracts/changes/old.patch.md": "바뀐 조각\n" });
  assert.ok(check({ base, head: edited }).some((error) => /기존 변경 조각/.test(error)));
});

test("조각 이름 형식이 틀리면 실패한다", () => {
  for (const name of ["contracts/changes/x.md", "contracts/changes/x.huge.md", "contracts/changes/sub/x.minor.md", "contracts/changes/X.minor.md"]) {
    const head = tree({ ...Object.fromEntries(BASE), "contracts/control-plane/chat.yaml": "paths:\n  /x: {}\n", [name]: "설명\n" });
    assert.ok(check({ base: BASE, head }).some((error) => /조각 이름/.test(error)), name);
  }
});

test("contract-version 브랜치는 버전 봇 검사가 들어오기 전까지 실패한다", () => {
  assert.equal(check({ base: BASE, head: BASE, headRef: "contract-version" }).length, 1);
});

test("조각과 계약 밖 파일만 바꾸면 통과한다", () => {
  const head = tree({ ...Object.fromEntries(BASE), "contracts/README.md": "설명\n" });
  assert.deepEqual(check({ base: BASE, head }), []);
});

test("버전과 기록 줄을 줄 단위로 읽는다", () => {
  assert.equal(readVersion(ENTRY), "1.0.0");
  assert.deepEqual(readRecordLines(ENTRY), ["    1.0.0 은 지금 코드에서 처음 뽑은 계약이다."]);
});
