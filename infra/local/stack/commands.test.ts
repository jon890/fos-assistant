// 진입점의 명령을 가짜 docker 와 임시 집 폴더로 돌려, 부르는 Docker 명령과 종료 코드, 만드는 파일의 자리와 권한을 고정한다.
// 실제 Docker 와 사용자의 슬롯 데이터는 건드리지 않는다.
import assert from "node:assert/strict";
import { spawnSync } from "node:child_process";
import {
  existsSync,
  mkdirSync,
  mkdtempSync,
  readdirSync,
  readFileSync,
  rmSync,
  statSync,
  writeFileSync,
} from "node:fs";
import { tmpdir } from "node:os";
import { delimiter, join } from "node:path";
import { test, type TestContext } from "node:test";

const ENTRY = join(import.meta.dirname, "../local-stack.ts");
const EMAIL = "admin@example.com";

/** 받은 인자를 적고, 스택이 읽는 물음에만 정해진 답을 준다. 슬롯의 망은 이미 지워진 것으로 답한다. */
const FAKE_DOCKER = `#!/bin/sh
echo "$*" >> "$FAKE_DOCKER_LOG"
case "$*" in
  "info "*) echo '{"SecurityOptions":[],"MemTotal":68719476736}' ;;
  "ps -aq --filter label=fos-browser "*) echo browser1 ;;
  "ps -aq --filter label=fos-local-sandbox-slot="*) echo sandbox1 ;;
  "ps --format "*) printf '%b' "$FAKE_DOCKER_PS" ;;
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

function stack(t: TestContext) {
  const root = mkdtempSync(join(tmpdir(), "local-stack-commands-"));
  t.after(() => rmSync(root, { recursive: true, force: true }));
  const bin = join(root, "bin");
  const home = join(root, "home");
  const calls = join(root, "docker.log");
  mkdirSync(bin);
  mkdirSync(home);
  const realGit = spawnSync("sh", ["-c", "command -v git"], {
    encoding: "utf-8",
  }).stdout.trim();
  for (const [name, text] of [
    ["docker", FAKE_DOCKER],
    ["git", fakeGit(realGit)],
    // PyYAML 이 있는지만 물어본다
    ["python3", "#!/bin/sh\nexit 0\n"],
  ])
    writeFileSync(join(bin, name), text, { mode: 0o755 });
  const userEnv = join(root, "user.env");
  writeFileSync(userEnv, `ASSISTANT_FIRST_ADMIN_EMAIL=${EMAIL}\n`, {
    mode: 0o600,
  });
  const inherited = Object.entries(process.env).filter(
    ([key]) => !/^(GIT_|FOS_LOCAL_|DOCKER_)/.test(key),
  );
  const share = join(home, ".local/share/fos-assistant");
  return {
    /** 기본 슬롯의 데이터 자리다. */
    data: join(share, "local-stack"),
    slots: join(share, "local-stack-slots"),
    root,
    run(args: string[], extra: Record<string, string> = {}) {
      writeFileSync(calls, "");
      const result = spawnSync(process.execPath, [ENTRY, ...args], {
        encoding: "utf-8",
        env: {
          ...Object.fromEntries(inherited),
          PATH: `${bin}${delimiter}${process.env.PATH}`,
          HOME: home,
          FOS_LOCAL_ENV: userEnv,
          FAKE_DOCKER_LOG: calls,
          FAKE_DOCKER_PS: "",
          ...extra,
        },
      });
      return {
        code: result.status,
        output: result.stdout + result.stderr,
        docker: readFileSync(calls, "utf-8").split("\n").filter(Boolean),
      };
    },
  };
}

const mode = (file: string) => statSync(file).mode & 0o777;
const read = (file: string) => readFileSync(file, "utf-8");

test("down 은 만드는 쪽을 멈추고 브라우저와 실행 공간을 지운 뒤 compose 를 내리고, 데이터는 남긴 채 0 으로 끝난다", (t) => {
  const s = stack(t);
  const run = join(s.data, "run");
  mkdirSync(run, { recursive: true });
  writeFileSync(join(run, "compose.env"), "");
  writeFileSync(join(run, "owner.json"), "{}");
  const { code, docker, output } = s.run(["--slot", "default", "down"]);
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
  assert.ok(!existsSync(join(run, "owner.json")));
});

test("remove 는 기본 슬롯을 거절하고, 다른 슬롯은 볼륨까지 내린 뒤 데이터 자리와 번호를 지운다", (t) => {
  const s = stack(t);
  const refused = s.run(["--slot", "default", "remove"]);
  assert.equal(refused.code, 2);
  assert.match(refused.output, /기본 슬롯은 remove 로 지우지 않는다/);
  assert.deepEqual(refused.docker, []);

  const data = join(s.slots, "a");
  mkdirSync(join(data, "run"), { recursive: true });
  writeFileSync(join(data, "run/compose.env"), "");
  const { code, docker, output } = s.run(["--slot", "a", "remove"]);
  assert.equal(code, 0, output);
  assert.ok(docker.some((line) => line.endsWith(" down --volumes")));
  assert.ok(docker.includes("network rm fos-local-a-sandbox"));
  assert.ok(!existsSync(data));
  assert.deepEqual(readdirSync(join(s.slots, ".claims")), []);
});

test("logs, login, compose 는 이 슬롯의 컨테이너로 넘기고 실패와 종료 코드를 그대로 알린다", (t) => {
  const s = stack(t);
  const at = (...args: string[]) => ["--slot", "default", ...args];
  assert.deepEqual(s.run(at("logs", "web", "--follow")).docker, [
    "logs --tail 200 -f fos-local-web",
  ]);
  const wrong = s.run(at("logs", "db"));
  assert.equal(wrong.code, 2);
  assert.match(
    wrong.output,
    /mysql, docker-proxy, hermes, backend, web 가운데/,
  );
  const login = s.run(at("login", "grok"), { FAKE_DOCKER_EXEC: "3" });
  assert.equal(login.code, 2);
  assert.match(login.output, /연결이 끝나지 않았다/);
  assert.match(
    login.docker.at(-1) ?? "",
    /^exec -it -u \d+:\d+ -e HERMES_HOME=\/opt\/data fos-local-hermes hermes auth add /,
  );
  assert.equal(s.run(at("compose", "config")).code, 7);
});

test("up 은 비밀값을 소유자만 읽는 파일에만 두고 출력하지 않으며, 다시 띄워도 같은 값을 쓴다", (t) => {
  const s = stack(t);
  // 원본을 받는 단계에서 멈추므로 실패로 끝난다. 비밀값은 그 앞에서 만든다
  const up = () => s.run(["--slot", "default", "up", "hermes"]);
  const first = up();
  assert.equal(first.code, 2);
  assert.match(first.output, /^git -C .* 실패 \(exit 1\)$/m);

  const names = [
    "auth-secret",
    "dashboard-token",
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

  const second = up();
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

test("다른 워크트리가 돌리는 슬롯에 up 하면 표시와 데이터를 바꾸지 않고 멈추고, --take-over 를 주면 이어받는다", (t) => {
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
  const refused = s.run(["--slot", "default", "up", "hermes"], running);
  assert.equal(refused.code, 2);
  assert.match(refused.output, /다른 워크트리가 쓰고 있다/);
  assert.equal(read(owner), before);
  assert.ok(!existsSync(join(s.data, "secrets")));

  s.run(["--slot", "default", "up", "hermes", "--take-over"], running);
  assert.notEqual(JSON.parse(read(owner)).worktree, s.root);
  assert.ok(existsSync(join(s.data, "secrets")));
});
