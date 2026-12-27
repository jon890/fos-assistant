import assert from "node:assert/strict";
import { execFileSync } from "node:child_process";
import { mkdirSync, mkdtempSync, readFileSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import test from "node:test";

import {
  BUNDLE_DIR,
  canonical,
  check,
  hashOf,
  problems,
  type Files,
} from "./definitions.ts";

const question = (id: string, text: string, more: object = {}) => ({
  id,
  tag: "갈래",
  turns: [{ text }],
  ...more,
});
const files = (questions: object[], more: object = {}): Files =>
  new Map([
    [
      "demo.json",
      JSON.stringify({ id: "demo", title: "보기", questions, ...more }),
    ],
  ]);
const BASE = files([question("a", "처음"), question("b", "둘째")]);

test("칸의 순서와 빈칸, 수의 표기를 없앤 글과 해시가 서버와 함께 쓰는 예시와 같다", () => {
  const example = JSON.parse(
    readFileSync(
      join(
        import.meta.dirname,
        "../../backend/quality/src/test/resources/quality/definition-hash.json",
      ),
      "utf8",
    ),
  ) as { body: object; json: string; hash: string };
  assert.equal(canonical(example.body), example.json);
  assert.equal(hashOf(example.body), example.hash);
});

test("더한 문항, rev 를 올린 글, 칸의 순서만 바뀐 글, 로컬 시나리오만 고친 묶음은 통과한다", () => {
  for (const head of [
    BASE,
    files([
      question("a", "처음"),
      question("c", "새 문항"),
      question("b", "둘째"),
    ]),
    files([question("a", "고침", { rev: 2 }), question("b", "둘째")]),
    files([
      { turns: [{ text: "처음" }], tag: "갈래", id: "a" },
      question("b", "둘째"),
    ]),
    files([question("a", "처음"), question("b", "둘째")], {
      localScenarios: { x: { title: "로컬" } },
    }),
  ])
    assert.deepEqual(problems(BASE, BASE, head), []);
});

test("글을 고치고 rev 를 올리지 않거나 rev 를 낮추면 실패하고 올릴 값을 알린다", () => {
  const [error] = problems(
    BASE,
    BASE,
    files([question("a", "고침"), question("b", "둘째")]),
  );
  assert.match(error!, /demo\.json a: .*rev 를 2 이상/);
  const raised = files([
    question("a", "고침", { rev: 2 }),
    question("b", "둘째"),
  ]);
  assert.match(problems(raised, raised, BASE)[0]!, /rev 를 3 이상/);
  assert.equal(
    problems(
      BASE,
      BASE,
      files([question("a", "처음"), question("b", "둘째")], { title: "새" }),
    ).length,
    1,
    "묶음의 글도 같다",
  );
});

test("문항이나 묶음이 사라지면 실패하고, 순서를 바꾸면 묶음의 rev 를 올려야 한다", () => {
  assert.match(
    problems(BASE, BASE, files([question("a", "처음")]))[0]!,
    /demo\.json b: 문항이 사라졌다/,
  );
  assert.match(
    problems(BASE, BASE, new Map())[0]!,
    /demo\.json: 묶음이 사라졌다/,
  );
  const swapped = [question("b", "둘째"), question("a", "처음")];
  assert.match(problems(BASE, BASE, files(swapped))[0]!, /순서/);
  assert.deepEqual(problems(BASE, BASE, files(swapped, { rev: 2 })), []);
});

test("main 이 먼저 고친 문항은 뒤처진 브랜치의 잘못이 아니고, 같은 rev 로 함께 고치면 실패한다", () => {
  const main = files([
    question("a", "main 의 글", { rev: 2 }),
    question("b", "둘째"),
    question("c", "main 이 더함"),
  ]);
  assert.deepEqual(problems(main, BASE, BASE), []);
  assert.match(
    problems(
      main,
      BASE,
      files([question("a", "다른 글", { rev: 2 }), question("b", "둘째")]),
    )[0]!,
    /rev 를 3 이상/,
  );
});

test("틀린 rev 와 참 거짓이 아닌 표시, 겹친 문항, 파일 이름과 다른 id 를 거절한다", () => {
  for (const head of [
    files([question("a", "처음", { rev: 0 })]),
    files([question("a", "처음", { rev: "2" })]),
    files([question("a", "처음", { local: "true" })]),
    files([question("a", "처음"), question("a", "또")]),
    files([question("a", "처음")], { id: "other" }),
    files([]),
  ])
    assert.equal(problems(new Map(), new Map(), head).length, 1);
});

test("기준 커밋과 작업 트리의 파일을 견준다", () => {
  const root = mkdtempSync(join(tmpdir(), "eval-definitions-"));
  const git = (...args: string[]) =>
    execFileSync(
      "git",
      ["-c", "user.name=t", "-c", "user.email=t@example.com", ...args],
      { cwd: root, encoding: "utf8" },
    ).trim();
  const write = (found: Files) => {
    mkdirSync(join(root, BUNDLE_DIR), { recursive: true });
    for (const [name, text] of found)
      writeFileSync(join(root, BUNDLE_DIR, name), text);
  };
  git("init", "-q");
  write(BASE);
  git("add", ".");
  git("commit", "-q", "-m", "검사가 생기기 전");
  const unchecked = git("rev-parse", "HEAD");
  mkdirSync(join(root, "scripts/eval"), { recursive: true });
  writeFileSync(join(root, "scripts/eval/definitions.ts"), "");
  git("add", ".");
  git("commit", "-q", "-m", "처음");
  const base = git("rev-parse", "HEAD");
  assert.deepEqual(check(base, root), []);
  write(files([question("a", "고침"), question("b", "둘째")]));
  const [error] = check(base, root);
  assert.match(error!, /demo\.json a: .*rev 를 2 이상.*지금 1/);
  assert.deepEqual(
    check(unchecked, root),
    [],
    "검사가 생기기 전의 기준과는 rev 를 견주지 않는다",
  );
  write(files([question("a", "고침", { rev: 0 }), question("b", "둘째")]));
  assert.equal(check(unchecked, root).length, 1, "모양은 그래도 본다");
});
