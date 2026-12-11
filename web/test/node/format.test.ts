// 코드 규칙: rule-43. package.json 의 실제 검사·수정 명령을 임시 저장소에서 실행한다.
import assert from "node:assert/strict";
import { execFileSync, spawnSync } from "node:child_process";
import {
  copyFileSync,
  mkdirSync,
  mkdtempSync,
  readFileSync,
  rmSync,
  writeFileSync,
} from "node:fs";
import { tmpdir } from "node:os";
import { delimiter, dirname, join } from "node:path";
import { test } from "node:test";

const web = join(import.meta.dirname, "../..");
const { scripts } = JSON.parse(readFileSync(join(web, "package.json"), "utf8"));

test("커밋된 web 테스트와 저장소의 이름에 공백이 있는 스크립트도 포맷을 검사하고 고친다", (t) => {
  const root = mkdtempSync(join(tmpdir(), "repo-format-"));
  t.after(() => rmSync(root, { recursive: true, force: true }));
  copyFileSync(join(web, "../.oxfmtrc.json"), join(root, ".oxfmtrc.json"));
  for (const file of [
    "web/test/sample.ts",
    "scripts/a b.ts",
    "connectors/tossinvest/src/api-contract-generated.ts",
  ]) {
    const target = join(root, file);
    mkdirSync(dirname(target), { recursive: true });
    writeFileSync(target, "export const value = {a:1}\n");
  }
  const git = (...args: string[]) => execFileSync("git", args, { cwd: root });
  git("init", "-q");
  git("add", ".");
  git(
    "-c",
    "user.name=Test",
    "-c",
    "user.email=test@example.invalid",
    "-c",
    "commit.gpgsign=false",
    "commit",
    "-qm",
    "base",
  );

  const format = (name: string) =>
    spawnSync("sh", ["-c", scripts[name]], {
      cwd: join(root, "web"),
      encoding: "utf8",
      env: {
        ...process.env,
        PATH: [join(web, "node_modules/.bin"), process.env.PATH].join(
          delimiter,
        ),
      },
    });

  const check = format("format:check");
  assert.equal(check.status, 1, check.stderr);
  assert.match(check.stdout, /web\/test\/sample\.ts/);
  assert.match(check.stdout, /scripts\/a b\.ts/);
  assert.equal(format("format:write").status, 0);
  assert.equal(format("format:check").status, 0);
  assert.equal(
    readFileSync(
      join(root, "connectors/tossinvest/src/api-contract-generated.ts"),
      "utf8",
    ),
    "export const value = {a:1}\n",
  );
});
