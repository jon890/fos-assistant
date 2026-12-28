// 진입점의 명령을 가짜 docker 와 임시 집 폴더로 돌려, 부르는 Docker 명령과 종료 코드, 만드는 파일의 자리와 권한을 고정한다.
// 실제 Docker 와 사용자의 슬롯 데이터는 건드리지 않는다.
import assert from "node:assert/strict";
import { spawn, spawnSync } from "node:child_process";
import { once } from "node:events";
import {
  existsSync,
  mkdirSync,
  mkdtempSync,
  readdirSync,
  readFileSync,
  rmSync,
  statSync,
  symlinkSync,
  writeFileSync,
} from "node:fs";
import { availableParallelism, tmpdir } from "node:os";
import { delimiter, join } from "node:path";
import { text } from "node:stream/consumers";
import { after, describe, test as nodeTest, type TestContext } from "node:test";

const ENTRY = join(import.meta.dirname, "../local-stack.ts");
const EMAIL = "admin@example.com";

/** 받은 인자를 적고, 스택이 읽는 물음에만 정해진 답을 준다. 슬롯의 망은 이미 지워진 것으로 답한다. */
const FAKE_DOCKER = `#!/bin/sh
echo "$*" >> "$FAKE_DOCKER_LOG"
if [ -n "$FAKE_DOCKER_FAIL" ]; then
  case "$*" in *"$FAKE_DOCKER_FAIL"*) echo "가짜 docker 실패" >&2; exit 1 ;; esac
fi
if [ -n "$FAKE_DOCKER_UP" ]; then
  case "$*" in "ps --filter "*"$FAKE_DOCKER_UP "*) echo running1 ;; esac
fi
case "$*" in
  "info "*) echo '{"SecurityOptions":[],"MemTotal":68719476736}' ;;
  "ps -aq --filter label=fos-browser "*) echo browser1 ;;
  "ps -aq --filter label=fos-local-sandbox-slot="*) echo sandbox1 ;;
  "ps --format "*) printf '%b' "$FAKE_DOCKER_PS" ;;
  "system df "*) printf 'Build Cache\\t%s\\n' "\${FAKE_DOCKER_CACHE:-1GB}" ;;
  "network inspect "*-sandbox) ;;
  "network inspect "*) exit 1 ;;
  "inspect "*) exit 1 ;;
  "exec "*) exit "\${FAKE_DOCKER_EXEC:-0}" ;;
  "compose "*" config") exit 7 ;;
esac
`;

/** 원본을 받는 단계에서 멈춘다. 그 앞의 준비까지만 보고 네트워크는 쓰지 않는다. */
const fakeGit = (real: string) => `#!/bin/sh
case " $* " in *" fetch "*) echo "가짜 git 은 받지 않는다" >&2; exit 1 ;; esac
exec "${real}" "$@"
`;

// 명령마다 진입점의 프로세스를 새로 띄워 그 시작이 시간의 대부분이다. 테스트마다 집 폴더와 docker 기록이 따로라
// 함께 돌린다. 모아 두었다가 이 파일 끝의 describe 가 부른다.
const cases: [string, (t: TestContext) => Promise<void>][] = [];
const test = (...one: (typeof cases)[number]) => void cases.push(one);

/** 모든 테스트가 나눠 쓰는 가짜 명령과, 진입점의 컴파일 캐시다. */
const shared = mkdtempSync(join(tmpdir(), "local-stack-shared-"));
after(() => rmSync(shared, { recursive: true, force: true }));
const bin = join(shared, "bin");
mkdirSync(bin);
const realGit = spawnSync("sh", ["-c", "command -v git"], {
  encoding: "utf-8",
}).stdout.trim();
for (const [name, script] of [
  ["docker", FAKE_DOCKER],
  ["git", fakeGit(realGit)],
  // PyYAML 이 있는지만 물어본다
  ["python3", "#!/bin/sh\nexit 0\n"],
])
  writeFileSync(join(bin, name), script, { mode: 0o755 });

function stack(t: TestContext) {
  const root = mkdtempSync(join(tmpdir(), "local-stack-commands-"));
  t.after(() => rmSync(root, { recursive: true, force: true }));
  const home = join(root, "home");
  const calls = join(root, "docker.log");
  mkdirSync(home);
  const userEnv = join(root, "user.env");
  writeFileSync(userEnv, `ASSISTANT_FIRST_ADMIN_EMAIL=${EMAIL}\n`, {
    mode: 0o600,
  });
  const inherited = Object.entries(process.env).filter(
    ([key]) => !/^(GIT_|FOS_LOCAL_|DOCKER_)/.test(key),
  );
  const share = join(home, ".local/share/fos-assistant");
  const env = (extra: Record<string, string>) => ({
    ...Object.fromEntries(inherited),
    PATH: `${bin}${delimiter}${process.env.PATH}`,
    HOME: home,
    NODE_COMPILE_CACHE: join(shared, "compile-cache"),
    FOS_LOCAL_ENV: userEnv,
    FAKE_DOCKER_LOG: calls,
    FAKE_DOCKER_PS: "",
    ...extra,
  });
  return {
    /** 기본 슬롯의 데이터 자리다. */
    data: join(share, "local-stack"),
    slots: join(share, "local-stack-slots"),
    root,
    async run(args: string[], extra: Record<string, string> = {}) {
      writeFileSync(calls, "");
      const child = spawn(process.execPath, [ENTRY, ...args], {
        env: env(extra),
        stdio: ["ignore", "pipe", "pipe"],
      });
      const [stdout, stderr, [code]] = await Promise.all([
        text(child.stdout),
        text(child.stderr),
        once(child, "close"),
      ]);
      return {
        code: code as number | null,
        output: stdout + stderr,
        docker: readFileSync(calls, "utf-8").split("\n").filter(Boolean),
      };
    },
    /** 이 테스트가 잠금을 쥔다. 돌려준 함수로 푼다. */
    hold(name: string): () => void {
      const lock = join(share, name);
      mkdirSync(lock, { recursive: true });
      writeFileSync(join(lock, "pid"), String(process.pid));
      return () => rmSync(lock, { recursive: true });
    },
    /** 명령이 잠금을 기다린다고 알릴 때까지 돌린다. 돌려준 함수는 끝까지 기다려 결과를 낸다. */
    async runUntilWaiting(args: string[]) {
      const child = spawn(process.execPath, [ENTRY, ...args], {
        env: env({}),
        stdio: ["ignore", "pipe", "pipe"],
      });
      t.after(() => child.kill());
      const closed = once(child, "close");
      let output = "";
      await new Promise<void>((resolve, reject) => {
        const read = (chunk: Buffer) => {
          output += chunk;
          if (output.includes("차례를 기다린다")) resolve();
        };
        child.stdout.on("data", read);
        child.stderr.on("data", read);
        child.on("close", () =>
          reject(new Error(`기다리지 않고 끝났다: ${output}`)),
        );
      });
      return async () => ({ code: (await closed)[0], output });
    },
  };
}

const mode = (file: string) => statSync(file).mode & 0o777;
const read = (file: string) => readFileSync(file, "utf-8");

test("down 은 만드는 쪽을 멈추고 브라우저와 실행 공간을 지운 뒤 compose 를 내리고, 데이터와 주인을 남긴 채 0 으로 끝난다", async (t) => {
  const s = stack(t);
  const run = join(s.data, "run");
  mkdirSync(run, { recursive: true });
  writeFileSync(join(run, "compose.env"), "");
  const owner = {
    worktree: s.root,
    branch: "feat/a",
    since: "2026-12-23T01:00:00.000Z",
  };
  writeFileSync(join(run, "owner.json"), JSON.stringify(owner));
  const { code, docker, output } = await s.run(["--slot", "default", "down"]);
  assert.equal(code, 0, output);
  const compose = `compose --env-file ${join(run, "compose.env")} -f ${join(import.meta.dirname, "../compose.yml")}`;
  assert.deepEqual(docker, [
    `${compose} stop web backend hermes`,
    "ps -aq --filter label=fos-browser --filter network=fos-local",
    "rm -f browser1",
    "ps -aq --filter label=fos-local-sandbox-slot=fos-local-sandbox",
    "rm -f sandbox1",
    "network inspect fos-local-sandbox",
    "network rm fos-local-sandbox",
    `${compose} down`,
    "network inspect fos-local",
  ]);
  assert.ok(existsSync(join(run, "compose.env")));
  const { down, ...kept } = JSON.parse(read(join(run, "owner.json")));
  assert.deepEqual(kept, owner);
  assert.ok(!Number.isNaN(Date.parse(down)));
});

test("remove 는 기본 슬롯을 거절하고, 다른 슬롯은 볼륨까지 내린 뒤 데이터 자리와 번호를 지운다", async (t) => {
  const s = stack(t);
  const refused = await s.run(["--slot", "default", "remove"]);
  assert.equal(refused.code, 2);
  assert.match(refused.output, /기본 슬롯은 remove 로 지우지 않는다/);
  assert.deepEqual(refused.docker, []);

  const data = join(s.slots, "a");
  mkdirSync(join(data, "run"), { recursive: true });
  writeFileSync(join(data, "run/compose.env"), "");
  const { code, docker, output } = await s.run(["--slot", "a", "remove"]);
  assert.equal(code, 0, output);
  assert.ok(docker.some((line) => line.endsWith(" down --volumes")));
  assert.ok(docker.includes("network rm fos-local-a-sandbox"));
  assert.ok(!existsSync(data));
  assert.deepEqual(readdirSync(join(s.slots, ".claims")), []);
});

test("logs, login, compose 는 이 슬롯의 컨테이너로 넘기고 실패와 종료 코드를 그대로 알린다", async (t) => {
  const s = stack(t);
  const at = (...args: string[]) => ["--slot", "default", ...args];
  assert.deepEqual((await s.run(at("logs", "web", "--follow"))).docker, [
    "logs --tail 200 -f fos-local-web",
  ]);
  const wrong = await s.run(at("logs", "db"));
  assert.equal(wrong.code, 2);
  assert.match(
    wrong.output,
    /mysql, docker-proxy, hermes, backend, web 가운데/,
  );
  const login = await s.run(at("login", "grok"), { FAKE_DOCKER_EXEC: "3" });
  assert.equal(login.code, 2);
  assert.match(login.output, /연결이 끝나지 않았다/);
  assert.match(
    login.docker.at(-1) ?? "",
    /^exec -it -u \d+:\d+ -e HERMES_HOME=\/opt\/data fos-local-hermes hermes auth add /,
  );
  assert.equal((await s.run(at("compose", "config"))).code, 7);
});

test("up 은 비밀값을 소유자만 읽는 파일에만 두고 출력하지 않으며, 다시 띄워도 같은 값을 쓴다", async (t) => {
  const s = stack(t);
  // 원본을 받는 단계에서 멈추므로 실패로 끝난다. 비밀값은 그 앞에서 만든다
  const up = () => s.run(["--slot", "default", "up", "hermes"]);
  const first = await up();
  assert.equal(first.code, 2);
  assert.match(first.output, /^git -C .* 실패 \(exit 1\)$/m);

  const names = [
    "auth-secret",
    "dashboard-token",
    "eval-mysql-password",
    "financial-digest-key",
    "jwt-secret",
    "kek.keys",
    "listener-key",
    "mysql-password",
    "mysql-root-password",
  ];
  const secrets = join(s.data, "secrets");
  assert.deepEqual(readdirSync(secrets).sort(), names);
  const values = names.map((name) => read(join(secrets, name)).trim());
  for (const name of names)
    assert.equal(mode(join(secrets, name)), 0o600, name);

  const keys = (service: string) => {
    const file = join(s.data, `run/${service}.env`);
    assert.equal(mode(file), 0o600, service);
    return read(file)
      .trim()
      .split("\n")
      .map((line) => line.split("=")[0]);
  };
  assert.deepEqual(keys("mysql"), [
    "MYSQL_DATABASE",
    "MYSQL_USER",
    "MYSQL_PASSWORD",
    "MYSQL_ROOT_PASSWORD",
  ]);
  assert.deepEqual(keys("hermes"), [
    "HERMES_DASHBOARD_PROFILE_API_SECRET",
    "API_SERVER_KEY",
  ]);
  assert.deepEqual(keys("backend"), [
    "DB_PASSWORD",
    "EVAL_DB_PASSWORD",
    "ASSISTANT_JWT_SECRET",
    "HERMES_DASHBOARD_TOKEN",
    "ASSISTANT_FIRST_ADMIN_EMAIL",
    // 평가 사용자에게만 여는 지어낸 계좌다. 승인 카드를 띄우는 데 쓴다
    "ASSISTANT_FINANCIAL_ALLOWED_ACCOUNTS",
  ]);
  assert.deepEqual(keys("web"), [
    "ASSISTANT_JWT_SECRET",
    "AUTH_SECRET",
    "AUTH_GOOGLE_ID",
    "AUTH_GOOGLE_SECRET",
  ]);

  const second = await up();
  assert.deepEqual(
    names.map((name) => read(join(secrets, name)).trim()),
    values,
  );
  for (const { output, docker } of [first, second])
    for (const [index, value] of values.entries())
      assert.ok(
        !`${output}${docker.join("\n")}`.includes(value),
        `${names[index]} 이 출력이나 docker 인자에 나왔다`,
      );
});

test("다른 워크트리가 돌리는 슬롯에 up 하면 표시와 데이터를 바꾸지 않고 멈추고, --take-over 를 주면 이어받는다", async (t) => {
  const s = stack(t);
  const owner = join(s.data, "run/owner.json");
  mkdirSync(join(s.data, "run"), { recursive: true });
  const before = JSON.stringify({
    worktree: s.root,
    branch: "feat/a",
    since: "2026-12-23T01:00:00.000Z",
  });
  writeFileSync(owner, before);
  const running = { FAKE_DOCKER_PS: "id\\tfos-local-web\\tfos-local\\t1\\n" };
  const refused = await s.run(["--slot", "default", "up", "hermes"], running);
  assert.equal(refused.code, 2);
  assert.match(refused.output, /다른 워크트리가 쓰고 있다/);
  assert.equal(read(owner), before);
  assert.ok(!existsSync(join(s.data, "secrets")));

  await s.run(["--slot", "default", "up", "hermes", "--take-over"], running);
  assert.notEqual(JSON.parse(read(owner)).worktree, s.root);
  assert.ok(existsSync(join(s.data, "secrets")));
});

/** 번호를 잡고 한 번 띄운 적이 있는 슬롯을 둔다. `owner` 는 주인 워크트리이거나, 글자 그대로 적을 표시다. */
function addSlot(
  s: ReturnType<typeof stack>,
  name: string,
  index: number,
  owner?: { worktree: string } | { raw: string },
) {
  const data = join(s.slots, name);
  mkdirSync(join(data, "run"), { recursive: true });
  mkdirSync(join(s.slots, ".claims"), { recursive: true });
  writeFileSync(join(s.slots, ".claims", String(index)), name);
  writeFileSync(join(data, "run/compose.env"), "");
  if (owner)
    writeFileSync(
      join(data, "run/owner.json"),
      "raw" in owner
        ? owner.raw
        : JSON.stringify({
            ...owner,
            branch: "feat/a",
            since: "2026-12-23T01:00:00.000Z",
          }),
    );
  return data;
}

function worktree(s: ReturnType<typeof stack>, name: string): string {
  const path = join(s.root, name);
  mkdirSync(path);
  return path;
}

const removeOwned = (
  s: ReturnType<typeof stack>,
  path: string,
  extra: Record<string, string> = {},
) => s.run(["--slot", "default", "remove-owned", path], extra);

/** 지우는 Docker 명령이 하나도 없었는지 본다. */
const nothingRemoved = (docker: string[]) =>
  assert.deepEqual(
    docker.filter((line) => /^(rm|network rm|compose|builder) /.test(line)),
    [],
  );

test("remove-owned 는 워크트리가 내린 슬롯을 볼륨과 데이터, 번호까지 지우고 다른 워크트리의 슬롯은 까닭을 알리고 남긴다", async (t) => {
  const s = stack(t);
  const mine = worktree(s, "mine");
  const other = worktree(s, "other");
  const a = addSlot(s, "a", 1, { worktree: mine });
  const b = addSlot(s, "b", 2, { worktree: other });
  assert.equal((await s.run(["--slot", "a", "down"])).code, 0);

  const { code, docker, output } = await removeOwned(s, mine);
  assert.equal(code, 0, output);
  assert.ok(!existsSync(a));
  assert.deepEqual(
    docker.filter((line) => line.endsWith(" down --volumes")).length,
    1,
  );
  assert.ok(existsSync(b));
  assert.deepEqual(readdirSync(join(s.slots, ".claims")), ["2"]);
  assert.match(output, /슬롯 a 을 MySQL 볼륨과 데이터까지 지웠다/);
  assert.match(output, /슬롯 b 은 남겼다. 다른 워크트리가 주인이다: .*other/);
});

test("remove-owned 는 워크트리가 기본 슬롯의 주인이어도 기본 슬롯을 지우지 않는다", async (t) => {
  const s = stack(t);
  const mine = worktree(s, "mine");
  mkdirSync(join(s.data, "run"), { recursive: true });
  writeFileSync(
    join(s.data, "run/owner.json"),
    JSON.stringify({ worktree: mine, branch: "b", since: "2026-12-23" }),
  );
  const { code, docker, output } = await removeOwned(s, mine);
  assert.equal(code, 0, output);
  assert.match(output, /슬롯 default 은 남겼다. 기본 슬롯은 지우지 않는다/);
  assert.ok(existsSync(join(s.data, "run/owner.json")));
  nothingRemoved(docker);
});

test("remove-owned 는 compose 의 것이든 망에 붙은 브라우저나 실행 공간이든 도는 컨테이너가 있는 슬롯을 남긴다", async (t) => {
  const s = stack(t);
  const mine = worktree(s, "mine");
  const data = addSlot(s, "a", 1, { worktree: mine });
  for (const up of [
    "label=com.docker.compose.project=fos-local-a",
    "network=fos-local-a",
    "network=fos-local-a-sandbox",
  ]) {
    const { code, docker, output } = await removeOwned(s, mine, {
      FAKE_DOCKER_UP: up,
    });
    assert.equal(code, 0, output);
    assert.match(output, /슬롯 a 은 남겼다. 도는 컨테이너가 있다: running1/);
    assert.ok(existsSync(data), up);
    nothingRemoved(docker);
  }
});

test("remove-owned 는 도는 컨테이너가 있는지 Docker 가 답하지 못하면 슬롯을 남기고 까닭을 알린다", async (t) => {
  const s = stack(t);
  const mine = worktree(s, "mine");
  const data = addSlot(s, "a", 1, { worktree: mine });
  const { code, docker, output } = await removeOwned(s, mine, {
    FAKE_DOCKER_FAIL: "ps --filter",
  });
  assert.equal(code, 0, output);
  assert.match(output, /슬롯 a 을 정리하지 못했다: .*가짜 docker 실패/);
  assert.ok(existsSync(data));
  nothingRemoved(docker);
});

test("remove-owned 는 주인 표시가 없거나 깨졌거나 절대 경로가 아닌 슬롯을 남긴다", async (t) => {
  const s = stack(t);
  const mine = worktree(s, "mine");
  const kept = [
    addSlot(s, "none", 1),
    addSlot(s, "broken", 2, { raw: "{broken" }),
    addSlot(s, "relative", 3, { worktree: "mine" }),
  ];
  const { code, docker, output } = await removeOwned(s, mine);
  assert.equal(code, 0, output);
  for (const name of ["none", "broken", "relative"])
    assert.ok(
      output.includes(`슬롯 ${name} 은 남겼다. 주인을 확인하지 못했다`),
      output,
    );
  assert.ok(kept.every((data) => existsSync(data)));
  nothingRemoved(docker);
});

test("remove-owned 는 다른 워크트리가 --take-over 로 이어받은 슬롯을 앞 주인의 경로로 지우지 않는다", async (t) => {
  const s = stack(t);
  const mine = worktree(s, "mine");
  const data = addSlot(s, "a", 1, { worktree: mine });
  // 소유를 적은 뒤 원본을 받는 단계에서 멈춘다
  await s.run(["--slot", "a", "up", "hermes", "--take-over"], {
    FAKE_DOCKER_PS: "id\\tfos-local-a-web\\tfos-local-a\\t1\\n",
  });
  assert.notEqual(
    JSON.parse(read(join(data, "run/owner.json"))).worktree,
    mine,
  );
  const { code, docker, output } = await removeOwned(s, mine);
  assert.equal(code, 0, output);
  assert.match(output, /슬롯 a 은 남겼다. 다른 워크트리가 주인이다/);
  assert.ok(existsSync(data));
  nothingRemoved(docker);
});

test("remove-owned 는 앞부분만 같은 경로를 다른 워크트리로 본다", async (t) => {
  const s = stack(t);
  const mine = worktree(s, "mine");
  const longer = addSlot(s, "a", 1, { worktree: worktree(s, "mine-2") });
  const inside = addSlot(s, "b", 2, { worktree: join(mine, "nested") });
  const parent = addSlot(s, "c", 3, { worktree: s.root });
  const { code, docker, output } = await removeOwned(s, mine);
  assert.equal(code, 0, output);
  assert.ok([longer, inside, parent].every((data) => existsSync(data)));
  nothingRemoved(docker);
});

test("remove-owned 는 심볼릭 링크를 풀어 같은 워크트리면 지우고, 이미 지운 워크트리는 남은 상위 폴더까지 푼다", async (t) => {
  const s = stack(t);
  const real = worktree(s, "real");
  symlinkSync(real, join(s.root, "link"));
  mkdirSync(join(real, "wt"));
  const alive = addSlot(s, "a", 1, { worktree: join(real, "wt") });
  assert.equal((await removeOwned(s, join(s.root, "link/wt"))).code, 0);
  assert.ok(!existsSync(alive));

  const gone = addSlot(s, "b", 1, { worktree: join(real, "gone") });
  assert.equal((await removeOwned(s, join(s.root, "link/gone"))).code, 0);
  assert.ok(!existsSync(gone));
});

test("remove-owned 는 다른 up 이 슬롯을 띄우는 중이면 지우지 않고, 그 잠금도 풀지 않는다", async (t) => {
  const s = stack(t);
  const mine = worktree(s, "mine");
  const data = addSlot(s, "a", 1, { worktree: mine });
  const lock = join(s.slots, "../local-stack-start.lock");
  mkdirSync(lock);
  writeFileSync(join(lock, "pid"), String(process.pid));
  const { code, docker, output } = await removeOwned(s, mine);
  assert.equal(code, 0, output);
  assert.match(output, /슬롯 a 은 남겼다. 슬롯을 띄우는 중인 up 이 있어/);
  assert.ok(existsSync(data));
  assert.ok(existsSync(lock));
  nothingRemoved(docker);
});

test("remove-owned 는 한 슬롯을 지우지 못해도 까닭을 알리고 다음 슬롯을 지운 뒤 0 으로 끝난다", async (t) => {
  const s = stack(t);
  const mine = worktree(s, "mine");
  const a = addSlot(s, "a", 1, { worktree: mine });
  const b = addSlot(s, "b", 2, { worktree: mine });
  const { code, output } = await removeOwned(s, mine, {
    FAKE_DOCKER_FAIL: `${join(a, "run/compose.env")} `,
  });
  assert.equal(code, 0, output);
  assert.match(output, /슬롯 a 을 정리하지 못했다: .*가짜 docker 실패/);
  assert.ok(existsSync(a));
  assert.ok(!existsSync(b));
  assert.ok(!existsSync(join(s.slots, "../local-stack-start.lock")));
});

test("remove-owned 는 지울 슬롯이 없어도 빌드 캐시를 보고, 상한을 넘을 때만 상한까지 줄인다", async (t) => {
  const s = stack(t);
  const mine = worktree(s, "mine");
  const prunes = async (cache: string) =>
    (await removeOwned(s, mine, { FAKE_DOCKER_CACHE: cache })).docker.filter(
      (line) => line.startsWith("builder prune"),
    );
  assert.deepEqual(await prunes("19GB"), []);
  assert.deepEqual(await prunes("21GB"), [
    "builder prune -f --keep-storage 20000000000",
  ]);
});

test("remove-owned 는 경로가 없거나 상대 경로이거나 .. 이 들었으면 아무것도 하지 않고 실패한다", async (t) => {
  const s = stack(t);
  for (const paths of [[], ["mine"], [`${s.root}/a/../mine`]]) {
    const { code, docker } = await s.run([
      "--slot",
      "default",
      "remove-owned",
      ...paths,
    ]);
    assert.equal(code, 2);
    assert.deepEqual(docker, []);
  }
});

test("시작 잠금을 기다리는 사이 슬롯이 지워지면 up 은 지워진 번호로 띄우지 않고, 다시 실행하라고 알리고 멈춘다", async (t) => {
  const s = stack(t);
  const data = addSlot(s, "a", 2, { worktree: worktree(s, "mine") });
  const release = s.hold("local-stack-start.lock");
  const finish = await s.runUntilWaiting(["--slot", "a", "up", "hermes"]);
  assert.equal((await s.run(["--slot", "a", "remove"])).code, 0);
  release();

  const { code, output } = await finish();
  assert.equal(code, 2, output);
  assert.match(output, /슬롯 a 이 지워져 번호 2 를 쓸 수 없다.*다시 실행/);
  assert.ok(!existsSync(data));
  assert.deepEqual(readdirSync(join(s.slots, ".claims")), []);
});

test("remove-owned 둘이 겹치면 뒤의 것이 앞의 정리를 기다렸다가 자기 슬롯을 지운다", async (t) => {
  const s = stack(t);
  const mine = worktree(s, "mine");
  const data = addSlot(s, "a", 1, { worktree: mine });
  // 앞의 정리가 슬롯을 지우는 동안에는 두 잠금을 함께 쥔다
  const releaseRemove = s.hold("local-stack-remove.lock");
  const releaseStart = s.hold("local-stack-start.lock");
  const finish = await s.runUntilWaiting([
    "--slot",
    "default",
    "remove-owned",
    mine,
  ]);
  assert.ok(existsSync(data));
  releaseStart();
  releaseRemove();

  const { code, output } = await finish();
  assert.equal(code, 0, output);
  assert.match(output, /슬롯 a 을 MySQL 볼륨과 데이터까지 지웠다/);
  assert.doesNotMatch(output, /띄우는 중인 up/);
  assert.ok(!existsSync(data));
});

describe(
  "로컬 스택의 명령",
  { concurrency: Math.min(4, availableParallelism()) },
  () => {
    for (const [name, run] of cases) nodeTest(name, run);
  },
);
