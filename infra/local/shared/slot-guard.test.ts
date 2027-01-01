import assert from "node:assert/strict";
import { spawnSync } from "node:child_process";
import {
  copyFileSync,
  mkdirSync,
  mkdtempSync,
  rmSync,
  writeFileSync,
} from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { after, before, test } from "node:test";

// config.ts 는 불러올 때 슬롯을 정한다. 그래서 임시 저장소에 두 파일을 복사하고 별도 프로세스에서 불러 본다.
// 집 폴더도 임시 폴더라 실제 슬롯의 번호 표와 데이터 자리를 건드리지 않고, 주소를 출력만 하고 요청은 보내지 않는다.
let root: string;
let main: string;
let linked: string;
let script: string;

/** git hook 에서 돌 때의 GIT_DIR 이나 셸의 슬롯 값이 임시 저장소에 섞이지 않게 한 환경이다. */
function cleanEnv(): NodeJS.ProcessEnv {
  const entries = Object.entries(process.env).filter(
    ([key]) => !/^(GIT_|FOS_LOCAL_)/.test(key),
  );
  return { ...Object.fromEntries(entries), HOME: join(root, "home") };
}

function git(...args: string[]): void {
  const run = spawnSync(
    "git",
    ["-c", "user.name=test", "-c", "user.email=test@example.com", ...args],
    { cwd: main, encoding: "utf-8", env: cleanEnv() },
  );
  assert.equal(run.status, 0, run.stderr);
}

before(() => {
  root = mkdtempSync(join(tmpdir(), "local-slot-guard-"));
  main = join(root, "main");
  linked = join(root, "linked");
  script = join(root, "verify.mjs");
  mkdirSync(join(main, "infra/local/shared"), { recursive: true });
  mkdirSync(join(root, "home"));
  writeFileSync(join(main, "package.json"), '{"type":"module"}');
  for (const name of ["config.ts", "api.ts", "disposable-namespace.ts"])
    copyFileSync(
      join(import.meta.dirname, name),
      join(main, "infra/local/shared", name),
    );
  git("init", "--quiet");
  git("add", ".");
  git("commit", "--quiet", "--no-verify", "-m", "init");
  git("worktree", "add", "--quiet", linked);
  // worker 가 저장소 밖에 만드는 검증 스크립트처럼 api.ts 만 불러 쓴다
  writeFileSync(
    script,
    `const { BASE_URL } = await import(process.argv[2] + "/infra/local/shared/api.ts");
console.log(BASE_URL);`,
  );
});

after(() => rmSync(root, { recursive: true, force: true }));

function run(checkout: string, args: string[], slot?: string) {
  const env = cleanEnv();
  if (slot !== undefined) env.FOS_LOCAL_SLOT = slot;
  return spawnSync(process.execPath, [script, checkout, ...args], {
    cwd: root,
    env,
    encoding: "utf-8",
  });
}

/** 멈추지 않고 얻은 Control Plane 주소다. */
function address(result: ReturnType<typeof run>): string {
  assert.equal(result.status, 0, result.stderr);
  return result.stdout.trim();
}

test("연결된 워크트리에서 api.ts 만 불러 쓰는 스크립트도 슬롯 이름이 없으면 주소를 얻기 전에 멈추고 고르는 방법을 알린다", () => {
  const result = run(linked, []);
  assert.notEqual(result.status, 0);
  assert.equal(result.stdout, "");
  assert.match(result.stderr, /--slot <이름>/);
  assert.match(result.stderr, /--slot default/);
  assert.match(result.stderr, /FOS_LOCAL_SLOT/);
});

test("메인 체크아웃은 슬롯 이름이 없으면 지금처럼 기본 슬롯을 쓰고, 연결된 워크트리는 default 를 적으면 같은 슬롯을 쓴다", () => {
  const base = address(run(main, []));
  assert.equal(address(run(main, ["--slot", "default"])), base);
  assert.equal(address(run(linked, ["--slot", "default"])), base);
  assert.equal(address(run(linked, ["--slot=default"])), base);
  assert.equal(address(run(linked, [], "default")), base);
});

test("연결된 워크트리에서 전용 슬롯 이름을 주면 기본 슬롯이 아닌 그 슬롯의 주소를 쓴다", () => {
  const own = address(run(linked, ["--slot", "a"]));
  assert.notEqual(own, address(run(main, [])));
  assert.equal(address(run(linked, [], "a")), own);
});

test("슬롯 이름 자리가 비어 있으면 메인 체크아웃에서도 기본 슬롯으로 넘어가지 않고 멈춘다", () => {
  for (const result of [
    run(main, ["--slot"]),
    run(main, ["--slot", ""]),
    run(main, ["--slot="]),
    run(main, [], ""),
  ]) {
    assert.notEqual(result.status, 0);
    assert.equal(result.stdout, "");
    assert.match(result.stderr, /슬롯 이름이 비어 있다/);
  }
});
