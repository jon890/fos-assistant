// 이미지 태그로 쓰는 값이 언제 바뀌는지 임시 Git 저장소로 고정한다.
import assert from "node:assert/strict";
import { execFileSync } from "node:child_process";
import { mkdirSync, mkdtempSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { dirname, join } from "node:path";
import { test, type TestContext } from "node:test";

import { contentHash } from "./content-hash.ts";

const FILE = "service/stores.json";

function repo(t: TestContext) {
  const dir = mkdtempSync(join(tmpdir(), "content-hash-"));
  t.after(() => rmSync(dir, { recursive: true, force: true }));
  const git = (...args: string[]) =>
    execFileSync("git", args, { cwd: dir, stdio: "pipe" });
  const write = (file: string, text: string) => {
    mkdirSync(dirname(join(dir, file)), { recursive: true });
    writeFileSync(join(dir, file), text);
  };
  const commit = () => {
    git("add", "-A");
    git("commit", "-q", "-m", "test");
  };
  git("init", "-q");
  git("config", "user.email", "test@example.invalid");
  git("config", "user.name", "test");
  write("backend/a.txt", "a\n");
  write("backend/docs/adr/INDEX.md", "a\n");
  write(FILE, "{}\n");
  write("service/other.txt", "a\n");
  commit();
  return {
    dir,
    write,
    commit,
    value: () => contentHash(["backend", FILE], dir),
  };
}

test("폴더와 파일을 함께 넘기면 값을 내고, 어느 쪽이든 커밋한 내용이 바뀌면 값이 달라진다", (t) => {
  const { write, commit, value } = repo(t);
  const first = value();
  assert.match(first, /^[0-9a-f]{12}$/);

  write(FILE, '{"a":1}\n');
  commit();
  const fileChanged = value();
  assert.notEqual(fileChanged, first);

  write("backend/a.txt", "b\n");
  commit();
  assert.notEqual(value(), fileChanged);
});

test("커밋하지 않은 폴더와 파일의 변경, 추적하지 않은 새 파일도 값을 바꾼다", (t) => {
  const { write, value } = repo(t);
  const seen = [value()];
  for (const [file, text] of [
    [FILE, '{"a":1}\n'],
    ["backend/a.txt", "b\n"],
    ["backend/new.txt", "n\n"],
  ] as const) {
    write(file, text);
    const next = value();
    assert.ok(!seen.includes(next), file);
    seen.push(next);
  }
});

test("폴더 바로 아래의 docs/ 와 넘기지 않은 옆 파일은 커밋 전후 모두 값을 바꾸지 않는다", (t) => {
  const { write, commit, value } = repo(t);
  const first = value();
  write("backend/docs/adr/INDEX.md", "b\n");
  write("backend/docs/new.txt", "n\n");
  write("service/other.txt", "b\n");
  assert.equal(value(), first);
  commit();
  assert.equal(value(), first);
});

test("connectors 바로 아래의 changes/ 는 커밋 전후 모두 값을 바꾸지 않는다", (t) => {
  const { dir, write, commit } = repo(t);
  write("connectors/gmail/a.ts", "a\n");
  commit();
  const value = () => contentHash(["connectors"], dir);
  const first = value();
  write("connectors/changes/gmail/search.minor.md", "- 고쳤어요\n");
  assert.equal(value(), first);
  commit();
  assert.equal(value(), first);
  write("connectors/gmail/a.ts", "b\n");
  assert.notEqual(value(), first);
});
