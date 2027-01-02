#!/usr/bin/env node
// quality job 의 검사를 한 단계 안에서 동시에 돌린다. 하나가 실패해도 나머지를 끝까지 돌리고, 하나라도 실패하면 종료 코드가 1 이다.
//
//   node scripts/ci/run/quality-checks.ts   아래 Input 의 환경값을 읽는다
//
// 무엇을 돌릴지는 checksFor 가 정한다. 저장소 단위 검사는 바뀐 경로와 상관없이 언제나 돈다.
// 검사마다 출력을 따로 모아, 끝난 순서대로 접어서 내고 실패한 것은 맨 끝에 펼쳐서 낸다.
// 웹 검사의 결과는 web=<결과> 로 GITHUB_OUTPUT 에 쓰고, ci-required.ts 가 그 값으로 web 을 판정한다.
// 문서만 바꾼 PR 은 의존을 설치하지 않으므로 Node 내장 모듈만 쓴다. 까닭은 ADR-20261202 / ci-job-selection 의 「작은 검사를 두 job 으로 합친 까닭」 이 갖는다.
import { spawn, type ChildProcess } from "node:child_process";
import {
  appendFileSync,
  closeSync,
  mkdtempSync,
  openSync,
  readFileSync,
  realpathSync,
} from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { pathToFileURL } from "node:url";

type Command = {
  args: string[];
  // 저장소 root 기준이다. 없으면 root 에서 돈다.
  cwd?: string;
  // 이 명령에만 더하는 환경값이다. 다른 검사가 웹 빌드의 값을 읽지 않게 나눈다.
  env?: Record<string, string>;
};
// commands 는 앞이 성공해야 뒤를 돌린다. 서로 기대지 않는 것은 검사를 나눈다.
export type Check = {
  name: string;
  commands: Command[];
  // 이 이름의 검사가 끝난 뒤 시작한다. 앞 검사가 실패해도 돈다. 목록에서 앞에 있어야 한다.
  after?: string;
};

/** ci.yml 이 넘기는 값이다. 판정 값이 "true" 가 아니면 그 검사를 돌리지 않는다. */
export type Input = {
  GITHUB_EVENT_NAME?: string;
  // docs-only.ts 의 판정. "true" 일 때만 문서 테스트로 줄인다.
  DOCS_ONLY?: string;
  MIGRATION_BASE?: string;
  FEATURE_BASE?: string;
  // 지시문 변경 파일, 플러그인과 계약 조각 검사가 함께 쓰는 비교 기준과 PR 의 정보다.
  FRAGMENT_BASE?: string;
  PR_HEAD_REF?: string;
  PR_AUTHOR?: string;
  VERSION_BOT?: string;
  // 아래 넷은 경로 판정이고, 의존 설치가 성공했을 때만 true 다.
  RUN_QUALITY?: string;
  RUN_JS_QUALITY?: string;
  RUN_WEB?: string;
  RUN_GRADLE?: string;
  WEB_BUILD_CACHED?: string;
  // 플러그인의 버전 줄만 바꾼 PR 이라 hermes job 을 건너뛰었는지. 이때만 ci.yml 이 Python 을 준비한다.
  PLUGIN_VERSION_ONLY?: string;
  RUNNER_TEMP?: string;
};

export const WEB_CHECK = "웹 테스트와 타입 검사, 빌드";

const node = (...args: string[]): Command => ({ args: ["node", ...args] });
const pnpm = (...args: string[]): Command => ({
  args: ["pnpm", ...args],
  cwd: "web",
});

/** 언제나 도는 저장소 단위 검사. 의존을 설치하지 않아도 돈다. */
function repositoryChecks(input: Input): Check[] {
  const checks: Check[] = [];
  if (input.DOCS_ONLY === "true") {
    checks.push({
      name: "문서 테스트",
      commands: [
        node(
          "--test",
          "test/repo/**/*.test.ts",
          "scripts/ci/run/feature-covers.test.ts",
        ),
      ],
    });
  } else {
    checks.push(
      {
        // spec 출력은 그대로 두고, 파일별 시간을 JUnit XML 로도 남긴다(node-test-times-reporter.ts).
        name: "저장소 단위 테스트",
        commands: [
          node(
            "--test",
            // 테스트 파일이 띄운 프로그램이 남아 파일이 끝나지 않으면 그 파일만 실패시킨다. 없으면 job 의 상한까지 멈춘다.
            "--test-timeout=480000",
            "--test-reporter=spec",
            "--test-reporter-destination=stdout",
            "--test-reporter=./scripts/ci/run/node-test-times-reporter.ts",
            `--test-reporter-destination=${input.RUNNER_TEMP ?? tmpdir()}/test-times-unit.xml`,
            "test/**/*.test.ts",
            "scripts/**/*.test.ts",
            "infra/local/**/*.test.ts",
          ),
        ],
      },
      {
        // 사용자 브라우저 이미지의 시작 스크립트와 CDP 중계다. 프로필 잠금 테스트는 runner 의 perl 을 쓴다.
        name: "브라우저 이미지 단위 테스트",
        commands: [
          {
            args: [
              "npm",
              "ci",
              "--prefix",
              "browser",
              "--omit=dev",
              "--ignore-scripts",
            ],
          },
          node("--test", "browser/**/*.test.ts"),
        ],
      },
    );
  }
  checks.push({
    name: "마이그레이션 버전 검사",
    commands: [
      node(
        "scripts/checks/migrations/check-migration-versions.mjs",
        input.MIGRATION_BASE ?? "",
      ),
    ],
  });
  checks.push({
    // main push 에서도 앞 커밋과 견준다. 두 PR 이 같은 문항을 같은 rev 로 올려 차례로 머지될 수 있다.
    name: "평가 문항 rev 검사",
    commands: [
      node(
        "scripts/eval/definitions.ts",
        "--check",
        input.MIGRATION_BASE ?? "",
      ),
    ],
  });
  if (input.GITHUB_EVENT_NAME !== "pull_request") return checks;
  const pullRequest = [
    "--head-ref",
    input.PR_HEAD_REF ?? "",
    "--author",
    input.PR_AUTHOR ?? "",
    "--bot",
    input.VERSION_BOT ?? "",
  ];
  const base = input.FRAGMENT_BASE ?? "";
  checks.push(
    {
      // main 에 있는 지시문 변경 파일을 고치거나 지웠는지 본다. 이미 적용한 파일이 달라지면 서버가 뜨지 않는다(backend/core/src/main/resources/db/instructions/README.md).
      name: "지시문 변경 파일 검사",
      commands: [
        node("scripts/checks/repo/check-instruction-changes.ts", base),
      ],
    },
    {
      // 설치되는 파일을 바꾼 저장소 플러그인이 바뀐 점 조각을 더했는지, 버전을 직접 올리지 않았는지 본다(connectors/README.md 의 「버전과 바뀐 점」).
      // plugin-version 브랜치의 봇 PR 은 같은 base 의 apply 결과와 같은지 본다.
      name: "플러그인 버전 조각 검사",
      commands: [
        node(
          "scripts/checks/plugins/check-plugin-versions.ts",
          base,
          ...pullRequest,
        ),
      ],
    },
    {
      name: "기능 문서 covers 검사",
      commands: [
        node(
          "scripts/ci/run/check-feature-covers.mjs",
          input.FEATURE_BASE ?? "",
        ),
      ],
    },
    {
      // 계약을 바꾼 PR 이 변경 조각을 더했는지, 버전을 직접 올리지 않았는지 본다(contracts/README.md).
      name: "계약 변경 조각 검사",
      commands: [
        node(
          "scripts/contracts/changes.ts",
          "check",
          "--base",
          base,
          "--head",
          "HEAD",
          ...pullRequest,
        ),
      ],
    },
  );
  return checks;
}

/** 버전만 바꾼 PR 이 건너뛴 hermes job 에서 버전과 바뀐 점을 읽는 테스트만 돌린다. */
function pluginVersionChecks(input: Input): Check[] {
  if (input.PLUGIN_VERSION_ONLY !== "true") return [];
  return [
    {
      name: "플러그인 버전과 바뀐 점 읽기",
      commands: [
        // 버전 읽기 테스트가 dashboard_profile_api_support 를 불러오고, 그 파일은 starlette 를 바로 import 한다.
        // hermes job 은 starlette 를 따로 고정하지 않고 mcp==2.3.0 이 함께 설치하게 둔다(ci-hermes.yml).
        {
          args: [
            "python",
            "-m",
            "pip",
            "install",
            "mcp==2.3.0",
            "PyYAML==6.0.4",
          ],
        },
        node(
          "scripts/checks/hermes/run-hermes-python-tests.ts",
          "hermes/tests/connectors/test_plugin_versions.py",
        ),
      ],
    },
  ];
}

/** 경로 판정이 고른 품질 검사. */
function qualityChecks(input: Input): Check[] {
  if (input.RUN_QUALITY === "true")
    return [
      // 경고도 실패로 본다. 예외는 contracts/.redocly.lint-ignore.yaml 에 까닭과 함께 있다.
      { name: "계약 lint", commands: [pnpm("contracts:lint")] },
      {
        name: "품질 검사",
        commands: [
          node(
            "scripts/checks/repo/quality.ts",
            "check",
            // 판정이 없으면 Gradle 도 돌린다.
            ...(input.RUN_GRADLE === "false" ? ["--skip-backend"] : []),
          ),
        ],
      },
      ...(input.RUN_GRADLE === "false"
        ? []
        : [
            {
              // 파일이 많은 패키지를 실행 요약에 알린다. 실패시키지 않는다(rule-70).
              name: "패키지 크기 알림",
              commands: [node("scripts/checks/package-size.ts")],
            },
            {
              // 런타임 결합의 기준선과 현재 값을 실행 요약에 알린다(#3760).
              name: "런타임 결합 알림",
              commands: [node("scripts/checks/runtime-coupling.ts")],
            },
            {
              // 포맷 위반을 넣어 Gradle 을 일부러 실패시키는 테스트다. setup-gradle 은 실패한 빌드가 하나라도 있으면 저장 전 청소를 건너뛰어,
              // 쓰지 않는 빌드 결과까지 push 마다 다시 저장했다(2026-12-24, 826MB). 이 테스트의 결과만 집계에서 뺀다.
              // 품질 검사와 겹치면 Gradle 데몬을 하나 더 띄워 10여 초이던 것이 84초가 된다. 뒤에 돌려 같은 데몬을 쓴다.
              name: "포맷 회귀 테스트",
              after: "품질 검사",
              commands: [
                {
                  ...node("test/spotless-jdt.test.ts"),
                  env: { GRADLE_ACTIONS_SKIP_BUILD_RESULT_CAPTURE: "true" },
                },
              ],
            },
          ]),
    ];
  // 검사 대상이 바뀌면 Gradle 검사 없이도 저장소 전체 lint 와 포맷을 본다. quality.ts check 는 둘 다 돌린다.
  if (input.RUN_JS_QUALITY === "true")
    return [
      { name: "lint", commands: [pnpm("lint")] },
      { name: "포맷", commands: [pnpm("format:check")] },
    ];
  return [];
}

function webChecks(input: Input): Check[] {
  if (input.RUN_WEB !== "true") return [];
  const env = {
    AUTH_SECRET: "build-time-placeholder",
    ASSISTANT_JWT_SECRET: "build-time-placeholder",
    CONTROL_PLANE_BASE_URL: "http://build-time-placeholder",
    AUTH_GOOGLE_ID: "build-time-placeholder",
    AUTH_GOOGLE_SECRET: "build-time-placeholder",
    // test:node 가 이 값을 node --test 앞에 넣는다. 파일별 시간을 JUnit XML 로도 남긴다.
    NODE_TEST_REPORTER_ARGS: `--test-reporter=spec --test-reporter-destination=stdout --test-reporter=../scripts/ci/run/node-test-times-reporter.ts --test-reporter-destination=${input.RUNNER_TEMP ?? tmpdir()}/test-times-web.xml`,
  };
  return [
    {
      name: WEB_CHECK,
      // 셋 다 생성한 계약 타입을 쓰고 다시 만들어 차례로 돈다.
      commands: [
        pnpm("test:node"),
        pnpm("typecheck"),
        ...(input.WEB_BUILD_CACHED === "true"
          ? []
          : [
              {
                ...node("test/browser/web-server.ts", "--build-only"),
                cwd: "web",
              },
            ]),
      ].map((command) => ({ ...command, env })),
    },
  ];
}

export function checksFor(input: Input): Check[] {
  return [
    ...repositoryChecks(input),
    ...pluginVersionChecks(input),
    ...qualityChecks(input),
    ...webChecks(input),
  ];
}

export type Outcome = { name: string; status: number; seconds: number };

/** 돌고 있는 명령과 그 출력 파일이다. 실행이 취소되면 여기까지의 출력을 낸다. */
const running = new Map<string, { log: string; child?: ChildProcess }>();

function runCommand(command: Command, fd: number, name: string) {
  const [program, ...args] = command.args;
  return new Promise<number>((resolve) => {
    const child = spawn(program, args, {
      cwd: command.cwd,
      env: { ...process.env, ...command.env },
      // 두 출력을 한 파일에 써 순서를 지킨다.
      stdio: ["ignore", fd, fd],
    });
    const entry = running.get(name);
    if (entry) entry.child = child;
    child.on("error", (error) => {
      appendFileSync(fd, `${program}: ${error.message}\n`);
      resolve(127);
    });
    child.on("close", (code) => resolve(code ?? 1));
  });
}

const read = (log: string) => {
  const text = readFileSync(log, "utf8");
  return text === "" || text.endsWith("\n") ? text : `${text}\n`;
};

/** 앞 검사를 적은 것 말고는 모두 동시에 돌리고, 준 순서대로 결과를 낸다. */
export async function runChecks(
  checks: Check[],
  write: (text: string) => void = (text) => process.stdout.write(text),
): Promise<Outcome[]> {
  const dir = mkdtempSync(join(tmpdir(), "quality-checks-"));
  const failures: string[] = [];
  write(`동시에 돌리는 검사: ${checks.map(({ name }) => name).join(", ")}\n`);
  const started = new Map<string, Promise<Outcome>>();
  for (const [index, check] of checks.entries()) {
    const { name, commands, after } = check;
    const previous = after === undefined ? undefined : started.get(after);
    if (after !== undefined && !previous)
      throw new Error(`${name} 의 앞 검사 ${after} 가 목록 앞쪽에 없다`);
    const start = async (): Promise<Outcome> => {
      await previous;
      const log = join(dir, `${index}.log`);
      const fd = openSync(log, "a");
      const startedAt = Date.now();
      running.set(name, { log });
      let status = 0;
      for (const command of commands) {
        appendFileSync(fd, `$ ${command.args.join(" ")}\n`);
        status = await runCommand(command, fd, name);
        if (status !== 0) break;
      }
      closeSync(fd);
      running.delete(name);
      const seconds = Math.round((Date.now() - startedAt) / 1000);
      if (status === 0)
        write(
          `::group::통과 ${name} (${seconds}초)\n${read(log)}::endgroup::\n`,
        );
      else {
        // 다른 검사가 끝나지 않아 job 이 끊겨도 까닭이 남게 바로 한 번 낸다.
        write(
          `실패 ${name} (${seconds}초). 출력은 맨 끝에도 있다.\n::group::실패 ${name}\n${read(log)}::endgroup::\n`,
        );
        failures.push(
          `\n===== 실패 ${name} (종료 코드 ${status}) =====\n${read(log)}::error title=${name}::${name} 가 종료 코드 ${status} 로 실패했다\n`,
        );
      }
      return { name, status, seconds };
    };
    started.set(name, start());
  }
  const outcomes = await Promise.all(started.values());
  for (const failure of failures) write(failure);
  write("\n");
  for (const { name, status, seconds } of outcomes)
    write(`${status === 0 ? "통과" : "실패"} ${name} (${seconds}초)\n`);
  return outcomes;
}

/** ci-required.ts 가 읽는 웹 검사의 결과. 웹 검사를 돌리지 않았으면 아무것도 내지 않는다. */
export function webOutput(outcomes: Outcome[]): string {
  const web = outcomes.find(({ name }) => name === WEB_CHECK);
  return web ? `web=${web.status === 0 ? "success" : "failure"}\n` : "";
}

async function main(): Promise<void> {
  // GitHub 은 취소하거나 시간을 넘기면 신호를 보낸다. 모아 둔 출력을 잃지 않게 내고 끝낸다.
  for (const signal of ["SIGINT", "SIGTERM"] as const)
    process.once(signal, () => {
      for (const [name, { log, child }] of running) {
        process.stdout.write(`\n===== 중단 ${name} =====\n${read(log)}`);
        child?.kill(signal);
      }
      process.exit(1);
    });
  const outcomes = await runChecks(checksFor(process.env));
  if (process.env.GITHUB_OUTPUT)
    appendFileSync(process.env.GITHUB_OUTPUT, webOutput(outcomes));
  if (outcomes.some(({ status }) => status !== 0)) process.exitCode = 1;
}

if (
  process.argv[1] &&
  import.meta.url === pathToFileURL(realpathSync(process.argv[1])).href
)
  await main();
