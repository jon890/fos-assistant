import assert from "node:assert/strict";
import {
  existsSync,
  mkdtempSync,
  readFileSync,
  rmSync,
  writeFileSync,
} from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import test from "node:test";
import {
  WEB_CHECK,
  checksFor,
  runChecks,
  webOutput,
  type Check,
  type Input,
} from "./quality-checks.ts";

const names = (input: Input) => checksFor(input).map(({ name }) => name);
const ALWAYS = [
  "저장소 단위 테스트",
  "브라우저 이미지 단위 테스트",
  "마이그레이션 버전 검사",
  "평가 문항 rev 검사",
];
const PR_ONLY = [
  "지시문 변경 파일 검사",
  "플러그인 버전 조각 검사",
  "기능 문서 covers 검사",
  "계약 변경 조각 검사",
];

test("백엔드나 웹을 바꾸지 않았거나 판정이 비어도 저장소 단위 검사는 언제나 돌고, 조각과 covers 검사는 PR 에서만 돈다", () => {
  for (const value of ["false", "", undefined]) {
    const flags = {
      RUN_QUALITY: value,
      RUN_JS_QUALITY: value,
      RUN_WEB: value,
      RUN_GRADLE: value,
    };
    assert.deepEqual(names({ ...flags, GITHUB_EVENT_NAME: "pull_request" }), [
      ...ALWAYS,
      ...PR_ONLY,
    ]);
    for (const event of ["push", "schedule", "workflow_dispatch"])
      assert.deepEqual(names({ ...flags, GITHUB_EVENT_NAME: event }), ALWAYS);
  }
});

test("경로 판정이 고른 품질과 웹 검사만 더하고, Gradle 은 뺀다고 분명히 정했을 때만 뺀다", () => {
  const added = (input: Input) => names(input).slice(ALWAYS.length);
  assert.deepEqual(added({ RUN_QUALITY: "true" }), [
    "계약 lint",
    "품질 검사",
    "패키지 크기 알림",
    "런타임 결합 알림",
    "포맷 회귀 테스트",
  ]);
  assert.deepEqual(added({ RUN_QUALITY: "true", RUN_GRADLE: "false" }), [
    "계약 lint",
    "품질 검사",
  ]);
  const quality = (input: Input) =>
    checksFor({ RUN_QUALITY: "true", ...input })
      .find(({ name }) => name === "품질 검사")!
      .commands[0].args.slice(1);
  assert.deepEqual(quality({}), ["scripts/checks/repo/quality.ts", "check"]);
  assert.deepEqual(quality({ RUN_GRADLE: "false" }), [
    "scripts/checks/repo/quality.ts",
    "check",
    "--skip-backend",
  ]);
  // 품질 검사가 lint 와 포맷을 함께 돌리므로 둘 다 고르면 한 번만 돈다.
  assert.deepEqual(added({ RUN_JS_QUALITY: "true" }), ["lint", "포맷"]);
  assert.deepEqual(
    added({ RUN_QUALITY: "true", RUN_JS_QUALITY: "true", RUN_WEB: "true" }),
    [
      "계약 lint",
      "품질 검사",
      "패키지 크기 알림",
      "런타임 결합 알림",
      "포맷 회귀 테스트",
      WEB_CHECK,
    ],
  );
});

test("플러그인 버전만 바꿔 hermes job 을 건너뛰었다고 분명히 정했을 때만 버전과 바뀐 점을 읽는 테스트를 더한다", () => {
  for (const value of ["false", "", undefined])
    assert.deepEqual(names({ PLUGIN_VERSION_ONLY: value }), ALWAYS);
  assert.deepEqual(names({ PLUGIN_VERSION_ONLY: "true" }), [
    ...ALWAYS,
    "플러그인 버전과 바뀐 점 읽기",
  ]);
});

test("플러그인 버전만 보는 검사는 hermes job 이 고정한 mcp 를 함께 설치해 starlette 가 빠지지 않게 한다", () => {
  const workflow = readFileSync(".github/workflows/ci-hermes.yml", "utf8");
  const pinned = [...workflow.matchAll(/python -m pip install((?: '[^']+')+)/g)]
    .map((match) => [...match[1].matchAll(/'([^']+)'/g)].map((item) => item[1]))
    .find((requirements) =>
      requirements.some((item) => item.startsWith("mcp==")),
    );
  assert.ok(pinned, "hermes job 의 mcp 고정이 없다");
  const installed = checksFor({ PLUGIN_VERSION_ONLY: "true" }).find(
    ({ name }) => name === "플러그인 버전과 바뀐 점 읽기",
  )!.commands[0].args;
  assert.deepEqual(installed.slice(0, 4), ["python", "-m", "pip", "install"]);
  const requirements = installed.slice(4);
  assert.ok(requirements.includes("PyYAML==6.0.4"));
  const mcp = pinned.find((item) => item.startsWith("mcp=="));
  assert.ok(mcp);
  assert.ok(
    requirements.includes(mcp),
    "버전 읽기 테스트가 import 하는 starlette 는 mcp 가 함께 설치한다",
  );
  for (const requirement of requirements)
    assert.ok(
      pinned.includes(requirement),
      `hermes job 고정에 없다: ${requirement}`,
    );
});

test("웹 검사는 테스트, 타입 검사, 빌드를 차례로 돌고, 같은 입력의 빌드가 캐시에 있으면 빌드만 뺀다", () => {
  const web = (cached: string) =>
    checksFor({ RUN_WEB: "true", WEB_BUILD_CACHED: cached })
      .find(({ name }) => name === WEB_CHECK)!
      .commands.map(({ args, cwd }) => `${cwd}: ${args.join(" ")}`);
  const build = "web: node test/browser/web-server.ts --build-only";
  assert.deepEqual(web("true"), ["web: pnpm test:node", "web: pnpm typecheck"]);
  for (const cached of ["false", ""])
    assert.deepEqual(web(cached), [...web("true"), build]);
});

test("PR 이 정하는 브랜치 이름과 작성자는 셸을 거치지 않고 인자 하나로 넘어간다", () => {
  const branch = "x; echo $(id)";
  const checks = checksFor({
    GITHUB_EVENT_NAME: "pull_request",
    PR_HEAD_REF: branch,
    PR_AUTHOR: "someone",
    VERSION_BOT: "",
  });
  for (const name of ["플러그인 버전 조각 검사", "계약 변경 조각 검사"]) {
    const { args } = checks.find((check) => check.name === name)!.commands[0];
    assert.deepEqual(args.slice(args.indexOf("--head-ref")), [
      "--head-ref",
      branch,
      "--author",
      "someone",
      "--bot",
      "",
    ]);
  }
});

const script = (code: string, env?: Record<string, string>) => ({
  args: [process.execPath, "-e", code],
  env,
});

async function run(checks: Check[]) {
  let text = "";
  const outcomes = await runChecks(checks, (part) => (text += part));
  return { text, outcomes };
}

test("검사를 동시에 돌려 서로를 기다리는 두 검사도 끝난다", async () => {
  const dir = mkdtempSync(join(tmpdir(), "quality-checks-test-"));
  // 자기 파일을 만들고 상대 파일을 기다린다. 차례로 돌리면 앞 검사가 20초 뒤 실패한다.
  const meet = (mine: string, other: string) =>
    script(
      `const fs = require("node:fs");
       fs.writeFileSync(process.env.MINE, "");
       const end = Date.now() + 20_000;
       const wait = () => {
         if (fs.existsSync(process.env.OTHER)) return;
         if (Date.now() > end) process.exit(1);
         setTimeout(wait, 10);
       };
       wait();`,
      { MINE: join(dir, mine), OTHER: join(dir, other) },
    );
  try {
    const { outcomes } = await run([
      { name: "가", commands: [meet("a", "b")] },
      { name: "나", commands: [meet("b", "a")] },
    ]);
    assert.deepEqual(
      outcomes.map(({ name, status }) => [name, status]),
      [
        ["가", 0],
        ["나", 0],
      ],
    );
    assert.ok(existsSync(join(dir, "a")));
  } finally {
    rmSync(dir, { recursive: true, force: true });
  }
});

test("하나가 실패해도 나머지 결과가 모두 나오고, 검사마다 로그가 섞이지 않으며 실패한 검사는 이름과 로그가 끝에 보인다", async () => {
  const lines = (word: string, status = 0) =>
    script(
      `let i = 0;
       const next = () => {
         console.log("${word}-out-" + i); console.error("${word}-err-" + i);
         if (++i < 5) setTimeout(next, 5); else process.exitCode = ${status};
       };
       next();`,
    );
  const { text, outcomes } = await run([
    {
      name: "깨진 검사",
      commands: [lines("bad", 3), script('console.log("뒤 명령")')],
    },
    { name: "멀쩡한 검사", commands: [lines("good"), lines("next")] },
    { name: "없는 명령", commands: [{ args: ["no-such-command-here"] }] },
  ]);
  assert.deepEqual(
    outcomes.map(({ status }) => status),
    [3, 0, 127],
  );
  const block = (word: string) =>
    [0, 1, 2, 3, 4].map((i) => `${word}-out-${i}\n${word}-err-${i}\n`).join("");
  // 표준 출력과 오류의 순서를 지킨 채 한 덩어리로 나온다.
  for (const word of ["bad", "good", "next"])
    assert.ok(text.includes(block(word)), text);
  assert.ok(
    !text.includes("\n뒤 명령\n"),
    "앞 명령이 실패하면 뒤 명령은 돌지 않는다",
  );
  assert.match(text, /::group::통과 멀쩡한 검사 \(\d+초\)\n/);
  assert.match(text, /===== 실패 깨진 검사 \(종료 코드 3\) =====\n/);
  assert.match(text, /::error title=깨진 검사::/);
  assert.match(text, /::error title=없는 명령::/);
  assert.ok(
    text.indexOf("::endgroup::") < text.indexOf("===== 실패"),
    "실패한 로그는 접힌 묶음 뒤에 온다",
  );
  assert.match(
    text,
    /\n실패 깨진 검사 \(\d+초\)\n통과 멀쩡한 검사 \(\d+초\)\n실패 없는 명령 \(\d+초\)\n$/,
  );
});

test("한 검사가 실패하면 다른 검사가 도는 동안 실패 묶음과 로그를 바로 낸다", async () => {
  const dir = mkdtempSync(join(tmpdir(), "quality-checks-test-"));
  const seen = join(dir, "failure-seen");
  let text = "";
  try {
    // 도는 검사는 실패 묶음이 나온 뒤에만 통과한다. 실패를 끝에 모아 내면 20초 뒤 실패한다.
    const outcomes = await runChecks(
      [
        {
          name: "깨진 검사",
          commands: [script('console.log("깨진 까닭"); process.exitCode = 1;')],
        },
        {
          name: "도는 검사",
          commands: [
            script(
              `const end = Date.now() + 20_000;
               const wait = () => {
                 if (require("node:fs").existsSync(process.env.SEEN)) return;
                 if (Date.now() > end) process.exit(1);
                 setTimeout(wait, 10);
               };
               wait();`,
              { SEEN: seen },
            ),
          ],
        },
      ],
      (part) => {
        text += part;
        if (/::group::실패 깨진 검사\n[^]*^깨진 까닭\n::endgroup::/m.test(text))
          writeFileSync(seen, "");
      },
    );
    assert.deepEqual(
      outcomes.map(({ status }) => status),
      [1, 0],
      text,
    );
  } finally {
    rmSync(dir, { recursive: true, force: true });
  }
});

test("앞 검사를 적은 검사는 앞 검사가 실패해도 그 뒤에 돌고, 포맷 회귀 테스트는 품질 검사와 데몬을 함께 쓰려고 그렇게 돈다", async () => {
  const dir = mkdtempSync(join(tmpdir(), "quality-checks-test-"));
  const mark = join(dir, "first-done");
  try {
    const { outcomes } = await run([
      {
        name: "앞",
        commands: [
          script(
            `setTimeout(() => {
               require("node:fs").writeFileSync(process.env.MARK, "");
               process.exit(1);
             }, 100);`,
            { MARK: mark },
          ),
        ],
      },
      {
        name: "뒤",
        after: "앞",
        commands: [
          script(
            `process.exit(require("node:fs").existsSync(process.env.MARK) ? 0 : 1);`,
            { MARK: mark },
          ),
        ],
      },
    ]);
    assert.deepEqual(
      outcomes.map(({ status }) => status),
      [1, 0],
    );
  } finally {
    rmSync(dir, { recursive: true, force: true });
  }
  await assert.rejects(
    run([{ name: "뒤", after: "없는 검사", commands: [] }]),
    /목록 앞쪽에 없다/,
  );
  const checks = checksFor({ RUN_QUALITY: "true", RUN_WEB: "true" });
  assert.deepEqual(
    checks.filter(({ after }) => after).map(({ name, after }) => [name, after]),
    [["포맷 회귀 테스트", "품질 검사"]],
  );
});

test("한 검사에 준 환경값은 다른 검사에 넘어가지 않는다", async () => {
  const show = "console.log('값=' + process.env.QUALITY_CHECKS_ONLY)";
  const { text } = await run([
    {
      name: "가진 검사",
      commands: [script(show, { QUALITY_CHECKS_ONLY: "하나" })],
    },
    { name: "없는 검사", commands: [script(show)] },
  ]);
  assert.match(text, /^값=하나$/m);
  assert.match(text, /^값=undefined$/m);
});

test("웹 검사의 결과만 판정 값으로 내고, 돌리지 않았으면 비운다", () => {
  const outcome = (name: string, status: number) => ({
    name,
    status,
    seconds: 0,
  });
  assert.equal(webOutput([outcome("품질 검사", 1)]), "");
  // 다른 검사가 실패해도 웹의 결과는 그대로다.
  assert.equal(
    webOutput([outcome("품질 검사", 1), outcome(WEB_CHECK, 0)]),
    "web=success\n",
  );
  assert.equal(webOutput([outcome(WEB_CHECK, 2)]), "web=failure\n");
});
