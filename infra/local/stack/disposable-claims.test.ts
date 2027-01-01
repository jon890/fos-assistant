import assert from "node:assert/strict";
import { spawn, spawnSync } from "node:child_process";
import { randomUUID } from "node:crypto";
import {
  chmodSync,
  existsSync,
  linkSync,
  mkdirSync,
  mkdtempSync,
  readFileSync,
  readdirSync,
  realpathSync,
  rmSync,
  symlinkSync,
  writeFileSync,
} from "node:fs";
import { tmpdir } from "node:os";
import { join, resolve } from "node:path";
import test from "node:test";
import { DisposableClaims } from "./disposable-claims.ts";
import { disposableSlotName } from "../shared/disposable-namespace.ts";

const entry = resolve(import.meta.dirname, "disposable-slot.ts");
const config = resolve(import.meta.dirname, "../shared/config.ts");
const localStack = resolve(import.meta.dirname, "../local-stack.ts");

function withHome(work: (home: string) => void): void {
  const home = realpathSync(mkdtempSync(join(tmpdir(), "disposable-claim-")));
  try {
    work(home);
  } finally {
    rmSync(home, { recursive: true, force: true });
  }
}

function environment(home: string) {
  const clean = Object.fromEntries(
    Object.entries(process.env).filter(
      ([key]) => !/^(FOS_LOCAL_|GIT_)/.test(key),
    ),
  );
  return { ...clean, HOME: home };
}

function denyDocker(home: string) {
  const bin = join(home, "deny-docker");
  const log = join(home, "unexpected-docker");
  mkdirSync(bin, { recursive: true });
  writeFileSync(
    join(bin, "docker"),
    '#!/bin/sh\n: > "$DOCKER_TEST_LOG"\nexit 99\n',
    { mode: 0o700 },
  );
  return {
    env: {
      ...environment(home),
      PATH: bin + ":" + process.env.PATH,
      DOCKER_TEST_LOG: log,
    },
    log,
  };
}

function fixtureRoot(home: string) {
  return join(home, ".local/share/fos-assistant/local-regress-disposable");
}

function cli(
  home: string,
  generation: string,
  command = "claim",
  extra: string[] = [],
) {
  return spawnSync(
    process.execPath,
    [entry, command, "--generation", generation, ...extra],
    {
      env: environment(home),
      encoding: "utf8",
    },
  );
}

function readView(result: ReturnType<typeof cli>) {
  assert.equal(result.status, 0, result.stderr);
  return JSON.parse(result.stdout);
}

test("실제 명령으로 예약하고 재조회해도 같은 세대이고 데이터·일반 슬롯은 만들지 않는다", () =>
  withHome((home) => {
    const generation = randomUUID();
    const claimed = readView(cli(home, generation));
    assert.equal(claimed.state, "CLAIMED");
    assert.equal(claimed.generation, generation);
    assert.equal(claimed.slot, disposableSlotName(generation));
    assert.equal(claimed.adminEmail, "regress@quality.invalid");
    assert.equal(existsSync(claimed.dataRoot), false);
    assert.equal(
      existsSync(join(home, ".local/share/fos-assistant/local-stack-slots")),
      false,
    );
    assert.deepEqual(readView(cli(home, generation, "inspect")), claimed);
    assert.deepEqual(readView(cli(home, generation)), claimed);
    assert.equal(readdirSync(join(fixtureRoot(home), "claims")).length, 1);
  }));

test("예약되지 않은 세대 조회와 틀린 입력은 파일도 슬롯도 만들지 않는다", () =>
  withHome((home) => {
    assert.notEqual(cli(home, randomUUID(), "inspect").status, 0);
    assert.notEqual(cli(home, "default").status, 0);
    assert.notEqual(
      cli(home, randomUUID(), "claim", ["--slot", "default"]).status,
      0,
    );
    assert.equal(existsSync(fixtureRoot(home)), false);
  }));

test("다른 세대나 워크트리, 깨진 표는 덮어쓰지 않는다", () =>
  withHome((home) => {
    const root = fixtureRoot(home);
    const store = new DisposableClaims(root, home);
    const other = join(home, "other");
    mkdirSync(other);
    const generation = randomUUID();
    const claim = store.claim(generation, home);
    assert.throws(() => store.claim(generation, other));
    const file = join(root, "claims", claim.slot + ".json");
    const before = readFileSync(file, "utf8");
    writeFileSync(file, before.replace(generation, randomUUID()));
    const broken = readFileSync(file, "utf8");
    assert.throws(() => store.claim(generation, home));
    assert.throws(() => store.inspect(generation));
    assert.equal(readFileSync(file, "utf8"), broken);
  }));

test("링크나 다른 사람이 읽을 수 있는 소유표는 받아들이지 않는다", () =>
  withHome((home) => {
    const root = fixtureRoot(home);
    const store = new DisposableClaims(root, home);
    const generation = randomUUID();
    const claim = store.claim(generation, home);
    const file = join(root, "claims", claim.slot + ".json");
    chmodSync(file, 0o644);
    assert.throws(() => store.inspect(generation));
    assert.throws(() => store.claim(generation, home));
    chmodSync(file, 0o600);
    const saved = join(home, "saved");
    writeFileSync(saved, readFileSync(file), { mode: 0o600 });
    rmSync(file);
    symlinkSync(saved, file);
    assert.throws(() => store.inspect(generation));
    assert.throws(() => store.claim(generation, home));
  }));

test("실제 일반 local-stack 명령은 예약된 합성 이름과 경로를 받지 않는다", () =>
  withHome((home) => {
    const generation = randomUUID();
    const claim = readView(cli(home, generation));
    const denied = denyDocker(home);
    for (const command of [
      "up",
      "remove",
      "down",
      "reset-db",
      "open",
      "compose",
      "route-watch",
    ]) {
      const result = spawnSync(
        process.execPath,
        [localStack, "--slot", claim.slot, command],
        {
          env: denied.env,
          encoding: "utf8",
        },
      );
      assert.notEqual(result.status, 0, command);
      assert.match(result.stderr, /합성 검증 전용 슬롯/);
    }
    assert.equal(existsSync(denied.log), false);
    const alias = join(home, "alias");
    symlinkSync(fixtureRoot(home), alias);
    const symlinked = spawnSync(
      process.execPath,
      ["--input-type=module", "-e", `await import(${JSON.stringify(config)})`],
      {
        env: {
          ...environment(home),
          FOS_LOCAL_SLOT: "default",
          FOS_LOCAL_STACK_HOME: join(alias, "data", claim.slot),
        },
        encoding: "utf8",
      },
    );
    assert.notEqual(symlinked.status, 0);
    assert.match(symlinked.stderr, /합성 검증 전용 데이터 자리/);
    const reservedFromEnv = spawnSync(
      process.execPath,
      ["--input-type=module", "-e", `await import(${JSON.stringify(config)})`],
      {
        env: { ...environment(home), FOS_LOCAL_SLOT: claim.slot },
        encoding: "utf8",
      },
    );
    assert.notEqual(reservedFromEnv.status, 0);
    assert.match(reservedFromEnv.stderr, /합성 검증 전용 슬롯/);
    for (const key of ["FOS_LOCAL_STACK_HOME", "FOS_LOCAL_CODEX_AUTH"]) {
      const result = spawnSync(
        process.execPath,
        [
          "--input-type=module",
          "-e",
          `await import(${JSON.stringify(config)})`,
        ],
        {
          env: {
            ...environment(home),
            FOS_LOCAL_SLOT: "default",
            [key]: claim.dataRoot,
          },
          encoding: "utf8",
        },
      );
      assert.notEqual(result.status, 0);
      assert.match(result.stderr, /합성 검증 전용 데이터 자리/);
    }
    assert.equal(
      existsSync(join(home, ".local/share/fos-assistant/local-stack-slots")),
      false,
    );
  }));

test("기동·시작·정리 미구현 명령은 기록을 바꾸지 않는다", () =>
  withHome((home) => {
    const generation = randomUUID();
    const claimed = readView(cli(home, generation));
    for (const command of ["up", "authorize", "cleanup", "remove"]) {
      assert.notEqual(cli(home, generation, command).status, 0);
      assert.deepEqual(readView(cli(home, generation, "inspect")), claimed);
    }
  }));

test("두 프로세스의 같은 세대 예약은 하나의 완성 기록으로 끝난다", async () => {
  const home = realpathSync(mkdtempSync(join(tmpdir(), "disposable-race-")));
  try {
    const generation = randomUUID();
    const claim = () =>
      new Promise<string>((done, reject) => {
        const child = spawn(
          process.execPath,
          [entry, "claim", "--generation", generation],
          { env: environment(home) },
        );
        let out = "";
        child.stdout.on("data", (data) => (out += data));
        child.on("error", reject);
        child.on("exit", (code) =>
          code === 0 ? done(out) : reject(new Error("claim failed")),
        );
      });
    const [a, b] = await Promise.all([claim(), claim()]);
    assert.equal(a, b);
    assert.equal(readdirSync(join(fixtureRoot(home), "claims")).length, 1);
  } finally {
    rmSync(home, { recursive: true, force: true });
  }
});

test("일반 remove-owned 는 자기 워크트리의 옛 번호표가 있어도 합성 이름을 지우지 않는다", () =>
  withHome((home) => {
    const generation = randomUUID();
    const claim = readView(cli(home, generation));
    const slots = join(home, ".local/share/fos-assistant/local-stack-slots");
    mkdirSync(join(slots, ".claims"), { recursive: true });
    writeFileSync(join(slots, ".claims", "1"), claim.slot);
    const run = join(slots, claim.slot, "run");
    mkdirSync(run, { recursive: true });
    writeFileSync(
      join(run, "owner.json"),
      JSON.stringify({
        worktree: claim.ownerWorktree,
        branch: "test",
        since: new Date().toISOString(),
      }),
    );
    const bin = join(home, "bin");
    const seen = join(home, "docker.log");
    mkdirSync(bin);
    writeFileSync(
      join(bin, "docker"),
      '#!/bin/sh\nprintf "%s\\n" "$*" >> "$DOCKER_TEST_LOG"\nprintf "Build Cache\\t0B\\n"\n',
      { mode: 0o700 },
    );
    const result = spawnSync(
      process.execPath,
      [localStack, "--slot", "default", "remove-owned", claim.ownerWorktree],
      {
        env: {
          ...environment(home),
          PATH: bin + ":" + process.env.PATH,
          DOCKER_TEST_LOG: seen,
        },
        encoding: "utf8",
      },
    );
    assert.equal(result.status, 0, result.stderr);
    assert.match(result.stderr, /합성 검증 세대의 정확한 정리 증거가 필요하다/);
    assert.equal(readFileSync(join(slots, ".claims", "1"), "utf8"), claim.slot);
    assert.equal(existsSync(join(run, "owner.json")), true);
    assert.match(readFileSync(seen, "utf8"), /^system df /);
    assert.doesNotMatch(readFileSync(seen, "utf8"), /ps|remove|down|rm /);
  }));

test("예약은 HOME 아래 링크와 다른 사람이 쓸 수 있는 상위 폴더를 거절한다", () =>
  withHome((home) => {
    const other = join(home, "other");
    mkdirSync(other, { mode: 0o700 });
    symlinkSync(other, join(home, ".local"));
    assert.notEqual(cli(home, randomUUID()).status, 0);
    assert.deepEqual(readdirSync(other), []);
    rmSync(join(home, ".local"));
    mkdirSync(join(home, ".local"), { mode: 0o777 });
    chmodSync(join(home, ".local"), 0o777);
    assert.notEqual(cli(home, randomUUID()).status, 0);
    assert.deepEqual(readdirSync(join(home, ".local")), []);
  }));

test("일반 이름의 데이터와 번호표가 합성 자리로 연결돼 있어도 쓰지 않는다", () =>
  withHome((home) => {
    const generation = randomUUID();
    const claim = readView(cli(home, generation));
    mkdirSync(claim.dataRoot, { recursive: true });
    const slots = join(home, ".local/share/fos-assistant/local-stack-slots");
    mkdirSync(join(slots, ".claims"), { recursive: true });
    writeFileSync(join(slots, ".claims", "1"), "ordinary");
    symlinkSync(claim.dataRoot, join(slots, "ordinary"));
    const importConfig = (name: string) =>
      spawnSync(
        process.execPath,
        [
          "--input-type=module",
          "-e",
          `await import(${JSON.stringify(config)})`,
        ],
        {
          env: { ...environment(home), FOS_LOCAL_SLOT: name },
          encoding: "utf8",
        },
      );
    const alias = importConfig("ordinary");
    assert.notEqual(alias.status, 0);
    assert.match(alias.stderr, /합성 검증 전용 데이터 자리/);
    assert.equal(readFileSync(join(slots, ".claims", "1"), "utf8"), "ordinary");
    rmSync(join(slots, ".claims"), { recursive: true });
    symlinkSync(join(fixtureRoot(home), "claims"), join(slots, ".claims"));
    const numberAlias = importConfig("another");
    assert.notEqual(numberAlias.status, 0);
    assert.match(numberAlias.stderr, /합성 검증 전용 데이터 자리/);
    assert.equal(readdirSync(join(fixtureRoot(home), "claims")).length, 1);
  }));

test("일반 remove-owned 는 다른 이름의 합성 데이터 링크를 지우지 않는다", () =>
  withHome((home) => {
    const claim = readView(cli(home, randomUUID()));
    mkdirSync(join(claim.dataRoot, "run"), { recursive: true });
    writeFileSync(
      join(claim.dataRoot, "run/owner.json"),
      JSON.stringify({
        worktree: claim.ownerWorktree,
        branch: "test",
        since: new Date().toISOString(),
      }),
    );
    const slots = join(home, ".local/share/fos-assistant/local-stack-slots");
    mkdirSync(join(slots, ".claims"), { recursive: true });
    writeFileSync(join(slots, ".claims", "1"), "ordinary");
    symlinkSync(claim.dataRoot, join(slots, "ordinary"));
    const bin = join(home, "bin");
    const seen = join(home, "docker.log");
    mkdirSync(bin);
    writeFileSync(
      join(bin, "docker"),
      '#!/bin/sh\nprintf "%s\\n" "$*" >> "$DOCKER_TEST_LOG"\nprintf "Build Cache\\t0B\\n"\n',
      { mode: 0o700 },
    );
    const result = spawnSync(
      process.execPath,
      [localStack, "--slot", "default", "remove-owned", claim.ownerWorktree],
      {
        env: {
          ...environment(home),
          PATH: bin + ":" + process.env.PATH,
          DOCKER_TEST_LOG: seen,
        },
        encoding: "utf8",
      },
    );
    assert.equal(result.status, 0, result.stderr);
    assert.match(result.stderr, /합성 검증 전용 데이터 자리/);
    assert.equal(existsSync(join(claim.dataRoot, "run/owner.json")), true);
    assert.equal(readFileSync(join(slots, ".claims", "1"), "utf8"), "ordinary");
    assert.match(readFileSync(seen, "utf8"), /^system df /);
    assert.doesNotMatch(readFileSync(seen, "utf8"), /ps|remove|down|rm /);
  }));

test("홈 위의 공동 쓰기 폴더에서 홈 이름을 바꿔 같은 세대를 새로 예약하지 못한다", () =>
  withHome((home) => {
    const shared = join(home, "shared");
    mkdirSync(shared, { mode: 0o777 });
    chmodSync(shared, 0o777);
    const nestedHome = join(shared, "home");
    mkdirSync(nestedHome, { mode: 0o700 });
    assert.notEqual(cli(nestedHome, randomUUID()).status, 0);
    assert.equal(existsSync(fixtureRoot(nestedHome)), false);
  }));

test("일반 데이터 자리의 제어 파일과 마운트가 합성 데이터로 연결되면 입구에서 막는다", () =>
  withHome((home) => {
    const claim = readView(cli(home, randomUUID()));
    mkdirSync(claim.dataRoot, { recursive: true });
    const slots = join(home, ".local/share/fos-assistant/local-stack-slots");
    mkdirSync(join(slots, ".claims"), { recursive: true });
    writeFileSync(join(slots, ".claims", "1"), "ordinary");
    const ordinary = join(slots, "ordinary");
    mkdirSync(ordinary);
    const denied = denyDocker(home);
    for (const name of ["run", "secrets", "hermes-home", "browser-profiles"]) {
      symlinkSync(claim.dataRoot, join(ordinary, name));
      const check = spawnSync(
        process.execPath,
        [localStack, "--slot", "ordinary", "up"],
        {
          env: denied.env,
          encoding: "utf8",
        },
      );
      assert.notEqual(check.status, 0);
      assert.match(check.stderr, /합성 검증 전용 데이터 자리/);
      rmSync(join(ordinary, name));
    }
    mkdirSync(join(ordinary, "run"));
    writeFileSync(join(claim.dataRoot, "marker"), "fixture");
    symlinkSync(
      join(claim.dataRoot, "marker"),
      join(ordinary, "run", "compose.env"),
    );
    const nested = spawnSync(
      process.execPath,
      [localStack, "--slot", "ordinary", "up"],
      {
        env: denied.env,
        encoding: "utf8",
      },
    );
    assert.notEqual(nested.status, 0);
    assert.match(nested.stderr, /합성 검증 전용 데이터 자리/);
    assert.equal(
      readFileSync(join(claim.dataRoot, "marker"), "utf8"),
      "fixture",
    );
    assert.equal(existsSync(denied.log), false);
  }));

test("아직 로그인하지 않은 일반 슬롯의 빈 auth 링크는 허용하고 합성 자리의 빈 링크는 막는다", () =>
  withHome((home) => {
    const claim = readView(cli(home, randomUUID()));
    const top = join(
      home,
      ".local/share/fos-assistant/local-stack/hermes-home",
    );
    mkdirSync(join(top, "codex-auth"), { recursive: true });
    symlinkSync("codex-auth/auth.json", join(top, "auth.json"));
    const importConfig = () =>
      spawnSync(
        process.execPath,
        [
          "--input-type=module",
          "-e",
          `await import(${JSON.stringify(config)})`,
        ],
        {
          env: { ...environment(home), FOS_LOCAL_SLOT: "default" },
          encoding: "utf8",
        },
      );
    assert.equal(importConfig().status, 0);
    rmSync(join(top, "auth.json"));
    symlinkSync(
      join(claim.dataRoot, "missing-auth.json"),
      join(top, "auth.json"),
    );
    const alias = importConfig();
    assert.notEqual(alias.status, 0);
    assert.match(alias.stderr, /합성 검증 전용 데이터 자리/);
  }));

test("일반 run 파일의 hard link와 Langfuse 환경 파일 링크는 합성 소유표를 건드리지 않는다", () =>
  withHome((home) => {
    const claim = readView(cli(home, randomUUID()));
    const file = join(fixtureRoot(home), "claims", claim.slot + ".json");
    const before = readFileSync(file, "utf8");
    const ordinary = join(home, ".local/share/fos-assistant/local-stack");
    mkdirSync(join(ordinary, "run"), { recursive: true });
    mkdirSync(join(ordinary, "langfuse"));
    const denied = denyDocker(home);
    const check = () =>
      spawnSync(process.execPath, [localStack, "--slot", "default", "status"], {
        env: denied.env,
        encoding: "utf8",
      });
    // status 도 일반 스택의 같은 진입 경계를 사용한다. 실제 Docker 호출은 모두 대역에서 막는다.
    linkSync(file, join(ordinary, "run", "compose.env"));
    const hard = check();
    assert.notEqual(hard.status, 0);
    assert.match(
      hard.stderr,
      /합성 검증 전용 데이터 자리|제어 파일의 hard link/,
    );
    rmSync(join(ordinary, "run", "compose.env"));
    symlinkSync(file, join(ordinary, "langfuse", "compose.env"));
    const linked = check();
    assert.notEqual(linked.status, 0);
    assert.match(linked.stderr, /합성 검증 전용 데이터 자리/);
    assert.equal(existsSync(denied.log), false);
    assert.equal(readFileSync(file, "utf8"), before);
  }));

test("관리 profile 의 Langfuse 설정 링크는 합성 소유표를 바꾸지 않는다", () =>
  withHome((home) => {
    const claim = readView(cli(home, randomUUID()));
    const file = join(fixtureRoot(home), "claims", claim.slot + ".json");
    const before = readFileSync(file, "utf8");
    const ordinary = join(home, ".local/share/fos-assistant/local-stack");
    const profile = join(ordinary, "hermes-home/profiles/test");
    mkdirSync(join(profile, "plugins/fos-ctx"), { recursive: true });
    writeFileSync(join(profile, ".fos-assistant-managed"), "");
    mkdirSync(join(ordinary, "langfuse"));
    writeFileSync(join(ordinary, "langfuse/enabled"), "");
    const source = join(ordinary, "src/hermes-official-plugins/langfuse");
    mkdirSync(source, { recursive: true });
    writeFileSync(join(source, "plugin.py"), "# synthetic\n");
    const run = () =>
      spawnSync(
        process.execPath,
        [
          "--input-type=module",
          "--eval",
          `import(${JSON.stringify(resolve(import.meta.dirname, "langfuse.ts"))}).then(m => m.syncLangfuseProfiles())`,
        ],
        { env: denyDocker(home).env, encoding: "utf8" },
      );
    const config = join(profile, "config.yaml");
    for (const makeLink of [symlinkSync, linkSync]) {
      makeLink(file, config);
      const result = run();
      assert.notEqual(result.status, 0);
      assert.match(
        result.stderr,
        /합성 검증 전용 데이터 자리|제어 파일의 hard link/,
      );
      assert.equal(readFileSync(file, "utf8"), before);
      rmSync(config);
    }
    assert.deepEqual(readView(cli(home, claim.generation, "inspect")), claim);
  }));

test("관리 profile plugin 의 부모 링크를 통하여 합성 데이터를 바꿀 수 없다", () =>
  withHome((home) => {
    const claim = readView(cli(home, randomUUID()));
    const data = claim.dataRoot;
    const sentinel = join(data, "fos-ctx", "sentinel");
    mkdirSync(join(data, "fos-ctx"), { recursive: true });
    writeFileSync(sentinel, "keep");
    const ordinary = join(home, ".local/share/fos-assistant/local-stack");
    const profile = join(ordinary, "hermes-home/profiles/test");
    mkdirSync(profile, { recursive: true });
    writeFileSync(join(profile, ".fos-assistant-managed"), "");
    writeFileSync(join(profile, "config.yaml"), "plugins:\n  enabled: []\n");
    symlinkSync(data, join(profile, "plugins"));
    const bundle = join(home, "bundle");
    mkdirSync(join(bundle, "profile-plugins/fos-ctx"), { recursive: true });
    writeFileSync(join(bundle, "profile-plugins/fos-ctx/updated"), "synthetic");
    const run = spawnSync(
      process.execPath,
      [
        "--input-type=module",
        "--eval",
        `import(${JSON.stringify(resolve(import.meta.dirname, "managed-profiles.ts"))}).then(m => m.syncPolicyPluginProfiles(${JSON.stringify(bundle)}, ${JSON.stringify(join(ordinary, "hermes-home/profiles"))}))`,
      ],
      { env: denyDocker(home).env, encoding: "utf8" },
    );
    assert.notEqual(run.status, 0);
    assert.match(run.stderr, /합성 검증 전용 데이터 자리/);
    assert.equal(readFileSync(sentinel, "utf8"), "keep");
    assert.deepEqual(readdirSync(join(data, "fos-ctx")), ["sentinel"]);
  }));

test("모델 설정 writer 의 이전 .route 임시 파일은 합성 소유표를 바꾸지 않는다", () =>
  withHome((home) => {
    const claim = readView(cli(home, randomUUID()));
    const file = join(fixtureRoot(home), "claims", claim.slot + ".json");
    const before = readFileSync(file, "utf8");
    const ordinary = join(home, "ordinary-model");
    mkdirSync(ordinary);
    const config = join(ordinary, "config.yaml");
    writeFileSync(config, "before\n");
    const script = resolve(import.meta.dirname, "model-route.ts");
    for (const makeLink of [symlinkSync, linkSync]) {
      writeFileSync(config, "before\n");
      makeLink(file, config + ".route");
      const result = spawnSync(
        process.execPath,
        [
          "--input-type=module",
          "--eval",
          `const { CONFIG_WRITE } = await import(${JSON.stringify(script)}); const { spawnSync } = await import('node:child_process'); const r = spawnSync('python3', ['-c', CONFIG_WRITE], {input: JSON.stringify({root:${JSON.stringify(ordinary)},files:{'config.yaml':{from:'before\\n',to:'after\\n'}}}),encoding:'utf8'}); console.error(r.stderr); process.exitCode=r.status;`,
        ],
        { env: denyDocker(home).env, encoding: "utf8" },
      );
      assert.equal(result.status, 0, result.stderr);
      assert.equal(readFileSync(file, "utf8"), before);
      assert.equal(readFileSync(config, "utf8"), "after\n");
      rmSync(config + ".route");
      assert.deepEqual(readdirSync(ordinary), ["config.yaml"]);
    }
    assert.deepEqual(readView(cli(home, claim.generation, "inspect")), claim);
  }));

test("공용 쉬게 함과 모델 상태의 이전 PID 임시 파일은 합성 소유표를 바꾸지 않는다", () =>
  withHome((home) => {
    const claim = readView(cli(home, randomUUID()));
    const file = join(fixtureRoot(home), "claims", claim.slot + ".json");
    const before = readFileSync(file, "utf8");
    const run = join(home, "ordinary-model-state");
    mkdirSync(run);
    const route = resolve(
      import.meta.dirname,
      "../model-account/route-state.ts",
    );
    const stack = resolve(import.meta.dirname, "model-route.ts");
    const result = spawnSync(
      process.execPath,
      [
        "--input-type=module",
        "--eval",
        `const fs = await import('node:fs'); const assert = (await import('node:assert/strict')).default; const {setRestedLocked} = await import(${JSON.stringify(stack)}); const {writeRoute,readRoute} = await import(${JSON.stringify(route)}); const run=${JSON.stringify(run)}, claim=${JSON.stringify(file)}, before=${JSON.stringify(before)}; const rest=run+'/rest.json', state=run+'/provider-route.json'; for(const link of [fs.symlinkSync,fs.linkSync]){link(claim,rest+'.'+process.pid);link(claim,state+'.'+process.pid); const r=setRestedLocked(rest,['codex'],true); assert.equal(typeof r['openai-codex'],'number'); const expected={tiers:{},files:{},notice:'synthetic'};writeRoute({run},expected);assert.deepEqual(readRoute({run}),expected);assert.equal(fs.statSync(state).mode&0o777,0o600);assert.equal(fs.readFileSync(claim,'utf8'),before);fs.rmSync(rest+'.'+process.pid);fs.rmSync(state+'.'+process.pid);assert.deepEqual(fs.readdirSync(run).sort(),['provider-route.json','rest.json']);}`,
      ],
      { env: denyDocker(home).env, encoding: "utf8" },
    );
    assert.equal(result.status, 0, result.stderr);
    assert.deepEqual(readView(cli(home, claim.generation, "inspect")), claim);
  }));

test("일반 슬롯 번호를 잡는 이전 PID 임시 표는 합성 소유표를 바꾸지 않는다", () =>
  withHome((home) => {
    const claim = readView(cli(home, randomUUID()));
    const file = join(fixtureRoot(home), "claims", claim.slot + ".json");
    const before = readFileSync(file, "utf8");
    const slots = join(home, "ordinary-slots");
    const result = spawnSync(
      process.execPath,
      [
        "--input-type=module",
        "--eval",
        `const fs=await import('node:fs');const assert=(await import('node:assert/strict')).default; const {claimSlotIndex}=await import(${JSON.stringify(config)}); const root=${JSON.stringify(slots)},claim=${JSON.stringify(file)},before=${JSON.stringify(before)}; fs.mkdirSync(root+'/.claims',{recursive:true}); const path=root+'/.claims/.draft-'+process.pid+'-1'; fs.linkSync(claim,path);assert.equal(claimSlotIndex('ordinary',root),1);assert.equal(fs.readFileSync(claim,'utf8'),before);assert.equal(fs.readFileSync(root+'/.claims/1','utf8'),'ordinary');fs.rmSync(path);assert.deepEqual(fs.readdirSync(root+'/.claims'),['1']);`,
      ],
      { env: denyDocker(home).env, encoding: "utf8" },
    );
    assert.equal(result.status, 0, result.stderr);
    assert.deepEqual(readView(cli(home, claim.generation, "inspect")), claim);
  }));
