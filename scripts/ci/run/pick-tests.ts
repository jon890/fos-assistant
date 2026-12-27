#!/usr/bin/env node
// 고른 테스트를 여러 번 돌리고 회차마다 결과를 실행 요약에 남긴다. pick-tests.yml 이 손으로 불렀을 때만 돈다.
//
//   node scripts/ci/run/pick-tests.ts check  입력만 검사한다. 오래 걸리는 준비 전에 부른다
//   node scripts/ci/run/pick-tests.ts run    입력을 다시 검사하고 돌린다. 한 회차라도 실패하면 1 로 끝난다
//
// 입력은 환경 변수로만 받는다. 허용한 글자만 있는지 본 뒤 셸을 거치지 않고 명령 인자로 준다.
//   PICK_KIND     backend, browser-service, web
//   PICK_MODULE   backend 에서만 쓴다. backend/settings.gradle.kts 의 모듈 이름이나 mysql
//   PICK_FILTERS  공백으로 나눈 필터. backend 는 Gradle 의 --tests 값, 나머지는 테스트 파일 이름이나 그 일부
//   PICK_REPEAT   1 에서 20
//
// Gradle 은 여러 모듈을 함께 고를 수 있게 필터에 맞는 테스트가 없어도 통과한다(backend/build.gradle.kts).
// 그래서 종료 코드만 보지 않고 결과 XML 에서 실제로 돌린 테스트를 센다.
import { spawnSync } from "node:child_process";
import {
  cpSync,
  existsSync,
  mkdirSync,
  mkdtempSync,
  readdirSync,
  readFileSync,
  realpathSync,
  rmSync,
  writeFileSync,
} from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { fileURLToPath, pathToFileURL } from "node:url";
import { gradleInvocation } from "../../lib/gradle-java.ts";

const ROOT = fileURLToPath(new URL("../../..", import.meta.url));
export const KINDS = ["backend", "browser-service", "web"] as const;
export const MAX_REPEAT = 20;
/** 실제 MySQL 에서 도는 테스트를 고르는 모듈 값이다. 그 테스트는 모듈의 test 태스크에서 빠져 있다. */
export const MYSQL = "mysql";
/** 이미지 안의 시작 스크립트와 Xvfb 가 있어야 도는 테스트다. browser-image.yml 이 컨테이너에서 돌린다. */
export const IMAGE_ONLY = ["server/shutdown.test.ts"];

// 첫 글자를 좁혀 필터가 옵션(-)으로 읽히지 않게 한다.
const CLASS_FILTER = /^[A-Za-z0-9_*][A-Za-z0-9_.*$]*$/;
const FILE_FILTER = /^[A-Za-z0-9_][A-Za-z0-9_./-]*$/;
const SPEC_FILTER = /^[A-Za-z0-9_][A-Za-z0-9_./-]*(?::[0-9]+)?$/;

/** 입력이 잘못됐다. message 를 그대로 보인다. */
export class InputError extends Error {}

export type Plan = {
  kind: (typeof KINDS)[number];
  module: string;
  /** backend 는 Gradle 필터, 나머지는 찾은 테스트 파일(웹은 `:줄` 이 붙을 수 있다). */
  targets: string[];
  repeat: number;
};
export type Sources = {
  modules: string[];
  serviceTests: string[];
  specs: string[];
};
export type Counts = {
  /** 건너뛴 것을 뺀, 실제로 돌린 테스트 수. */
  ran: number;
  skipped: number;
  failed: string[];
  suites: string[];
};
export type Round = Counts & { passed: boolean; seconds: number };

/** 이름이 같은 파일이 있으면 그것만, 없으면 이름에 필터가 든 파일을 모두 고른다. 하나도 없으면 멈춘다. */
export function matchFiles(filters: string[], files: string[]): string[] {
  return [
    ...new Set(
      filters.flatMap((filter) => {
        const [name, line] = filter.split(":");
        const exact = files.filter(
          (file) => file === name || file.endsWith("/" + name),
        );
        const found = exact.length
          ? exact
          : files.filter((file) => file.includes(name));
        if (found.length === 0)
          throw new InputError(`필터에 맞는 테스트 파일이 없다: ${filter}`);
        return found.map((file) => (line ? `${file}:${line}` : file));
      }),
    ),
  ];
}

export function parsePlan(
  env: Record<string, string | undefined>,
  sources: Sources,
): Plan {
  const kind = KINDS.find((name) => name === env.PICK_KIND);
  if (!kind) throw new InputError(`종류는 ${KINDS.join(", ")} 가운데 하나다.`);
  const repeat = env.PICK_REPEAT ?? "";
  if (!/^[1-9][0-9]?$/.test(repeat) || Number(repeat) > MAX_REPEAT)
    throw new InputError(`반복 횟수는 1 에서 ${MAX_REPEAT} 까지의 정수다.`);
  const module = kind === "backend" ? (env.PICK_MODULE ?? "") : "";
  const modules = [...sources.modules, MYSQL];
  if (kind === "backend" && !modules.includes(module))
    throw new InputError(`모듈은 ${modules.join(", ")} 가운데 하나다.`);
  const filters = (env.PICK_FILTERS ?? "").split(/\s+/).filter(Boolean);
  if (filters.length === 0)
    throw new InputError("테스트 필터를 하나 이상 준다.");
  const allowed = {
    backend: CLASS_FILTER,
    "browser-service": FILE_FILTER,
    web: SPEC_FILTER,
  }[kind];
  for (const filter of filters)
    // 로그의 명령(::) 으로 읽히지 않게 따옴표와 이스케이프를 붙여 보인다.
    if (!allowed.test(filter))
      throw new InputError(
        `필터에 쓸 수 없는 글자가 있다: ${JSON.stringify(filter)}`,
      );
  const plan = { kind, module, repeat: Number(repeat) };
  if (kind === "backend") return { ...plan, targets: [...new Set(filters)] };
  if (kind === "web")
    return { ...plan, targets: matchFiles(filters, sources.specs) };
  const targets = matchFiles(filters, sources.serviceTests);
  const imageOnly = targets.filter((file) => IMAGE_ONLY.includes(file));
  if (imageOnly.length > 0)
    throw new InputError(
      `브라우저 이미지 안에서만 도는 테스트다: ${imageOnly.join(", ")}. Browser image 워크플로로 돌린다.`,
    );
  return { ...plan, targets };
}

const ENTITIES: Record<string, string> = {
  lt: "<",
  gt: ">",
  amp: "&",
  quot: '"',
  apos: "'",
};

function decode(text: string): string {
  return text.replace(
    /&(?:#x([0-9a-f]+)|#([0-9]+)|(lt|gt|amp|quot|apos));/gi,
    (_, hex, decimal, name) =>
      name
        ? ENTITIES[name.toLowerCase()]
        : String.fromCodePoint(hex ? parseInt(hex, 16) : Number(decimal)),
  );
}

/** Gradle, Playwright, Node 가 낸 JUnit XML 에서 돌린 테스트를 센다. */
export function countTests(xmls: string[]): Counts {
  const counts: Counts = { ran: 0, skipped: 0, failed: [], suites: [] };
  const suites = new Set<string>();
  // 테스트가 남긴 출력에 든 태그를 테스트로 세지 않게 CDATA 를 먼저 뺀다.
  const plain = xmls.map((xml) => xml.replace(/<!\[CDATA\[[\s\S]*?\]\]>/g, ""));
  for (const [, attributes, body = ""] of plain.flatMap((xml) => [
    ...xml.matchAll(
      /<testcase((?:\s+[\w:.-]+="[^"]*")*)\s*(?:\/>|>([\s\S]*?)<\/testcase>)/g,
    ),
  ])) {
    if (/<skipped\b/.test(body)) {
      counts.skipped += 1;
      continue;
    }
    const attribute = (name: string) =>
      decode(new RegExp(`\\s${name}="([^"]*)"`).exec(attributes)?.[1] ?? "");
    // Node 는 classname 이 늘 test 라 파일 경로를 쓴다.
    const suite = (attribute("file") || attribute("classname")).replace(
      ROOT,
      "",
    );
    counts.ran += 1;
    suites.add(suite);
    if (/<(?:failure|error)\b/.test(body))
      counts.failed.push(`${suite} ${attribute("name")}`);
  }
  counts.suites = [...suites].sort();
  return counts;
}

/**
 * 회차마다 runRound 를 부른다. 돌린 테스트가 없으면 다시 돌려도 같으므로 그 회차에서 멈춘다.
 * 실패한 회차가 있어도 나머지를 돌려 얼마나 자주 실패하는지 보인다.
 */
export function runRounds(
  repeat: number,
  runRound: (round: number) => { status: number | null; xmls: string[] },
  report: (rounds: Round[]) => void,
): boolean {
  const rounds: Round[] = [];
  for (let round = 1; round <= repeat; round++) {
    const started = performance.now();
    const { status, xmls } = runRound(round);
    const counts = countTests(xmls);
    rounds.push({
      ...counts,
      passed: status === 0 && counts.ran > 0 && counts.failed.length === 0,
      seconds: (performance.now() - started) / 1000,
    });
    // 시간 제한으로 끊겨도 앞 회차가 남게 회차마다 쓴다.
    report(rounds);
    if (counts.ran === 0) break;
  }
  return rounds.length === repeat && rounds.every(({ passed }) => passed);
}

const cell = (text: string) =>
  text
    .replace(/&/g, "&amp;")
    .replace(/</g, "&lt;")
    .replace(/\|/g, "\\|")
    .replace(/\s+/g, " ");

export function summary(plan: Plan, rounds: Round[]): string {
  const passed = rounds.filter((round) => round.passed).length;
  const lines = [
    `## 고른 테스트: ${plan.kind}${plan.module && ` ${plan.module}`}`,
    "",
    `${plan.repeat}회 가운데 ${rounds.length}회를 돌려 ${passed}회 통과했다. 머지 조건으로 치지 않는다.`,
    "",
    "| 회차 | 결과 | 돌린 테스트 | 실패 | 건너뜀 | 초 |",
    "| --- | --- | --- | --- | --- | --- |",
    ...rounds.map(
      (round, index) =>
        `| ${index + 1} | ${round.ran === 0 ? "돌린 테스트 없음" : round.passed ? "통과" : "실패"} | ${round.ran} | ${round.failed.length} | ${round.skipped} | ${round.seconds.toFixed(1)} |`,
    ),
  ];
  if (rounds.some(({ ran }) => ran === 0))
    lines.push(
      "",
      plan.kind === "backend" && plan.module !== MYSQL
        ? `필터에 맞는 테스트가 없거나 시작하지 못했다. 실제 MySQL 에서 도는 테스트면 모듈에 ${MYSQL} 을 준다.`
        : "필터에 맞는 테스트가 없거나 모두 건너뛰었거나 시작하지 못했다.",
    );
  const failures = new Map<string, number[]>();
  rounds.forEach(({ failed }, index) => {
    for (const name of new Set(failed))
      failures.set(name, [...(failures.get(name) ?? []), index + 1]);
  });
  if (failures.size > 0)
    lines.push(
      "",
      "| 실패한 테스트 | 실패한 회차 |",
      "| --- | --- |",
      ...[...failures].map(
        ([name, at]) => `| ${cell(name)} | ${at.join(", ")} |`,
      ),
    );
  // 필터 여럿 가운데 하나만 맞지 않은 것을 여기서 알아본다.
  const suites = [...new Set(rounds.flatMap((round) => round.suites))];
  if (suites.length > 0)
    lines.push("", "돌린 묶음", "", ...suites.map((name) => `- ${cell(name)}`));
  return `${lines.join("\n")}\n`;
}

/** 한 회차에 부를 명령이다. 결과 XML 은 out 이나, Gradle 이면 results 의 폴더에 남는다. */
export function commandFor(plan: Plan, modules: string[], out: string) {
  if (plan.kind === "backend") {
    const mysql = plan.module === MYSQL;
    const task = mysql ? "mysqlMigrationTest" : "test";
    const tests = plan.targets.map((filter) => `--tests=${filter}`);
    return {
      cwd: "backend",
      // --rerun 이 없으면 둘째 회차부터 Gradle 이 앞선 결과를 그대로 쓰고 돌리지 않는다.
      gradle: !mysql,
      args: mysql
        ? ["../scripts/checks/migrations/check-mysql-migration.ts", ...tests]
        : [`:${plan.module}:test`, "--rerun", ...tests],
      results: (mysql ? modules : [plan.module]).map(
        (name) => `backend/${name}/build/test-results/${task}`,
      ),
      env: {},
    };
  }
  const xml = join(out, "junit.xml");
  if (plan.kind === "web")
    return {
      cwd: "web",
      gradle: false,
      args: [
        "test/browser/run.ts",
        ...plan.targets.map((spec) => `test/browser/${spec}`),
        "--reporter=list,junit",
        // 기본 폴더는 회차마다 비워져 앞 회차의 trace 가 사라진다.
        `--output=${join(out, "output")}`,
      ],
      results: [],
      env: { PLAYWRIGHT_JUNIT_OUTPUT_NAME: xml },
    };
  return {
    cwd: ".",
    gradle: false,
    args: [
      "--test",
      "--test-reporter=spec",
      "--test-reporter-destination=stdout",
      "--test-reporter=junit",
      `--test-reporter-destination=${xml}`,
      ...plan.targets.map((file) => `browser/tests/${file}`),
    ],
    results: [],
    env: {},
  };
}

function files(directory: string, suffix: string): string[] {
  return readdirSync(join(ROOT, directory), {
    recursive: true,
    encoding: "utf8",
  })
    .filter((name) => name.endsWith(suffix))
    .sort();
}

export function repositorySources(): Sources {
  const settings = readFileSync(
    join(ROOT, "backend/settings.gradle.kts"),
    "utf8",
  );
  return {
    modules: [...settings.matchAll(/\binclude\(([^)]*)\)/g)].flatMap(
      ([, names]) => [...names.matchAll(/"([^"]+)"/g)].map(([, name]) => name),
    ),
    serviceTests: files("browser/tests", ".test.ts"),
    specs: files("web/test/browser", ".spec.ts"),
  };
}

function runOnce(plan: Plan, modules: string[], out: string) {
  mkdirSync(out, { recursive: true });
  const { cwd, gradle, args, results, env } = commandFor(plan, modules, out);
  // 앞 회차의 결과를 이번 회차의 것으로 세지 않는다.
  for (const directory of results)
    rmSync(join(ROOT, directory), { recursive: true, force: true });
  const call = gradle
    ? gradleInvocation(ROOT, args)
    : { command: process.execPath, args, env: process.env };
  const { status, error } = spawnSync(call.command, call.args, {
    cwd: join(ROOT, cwd),
    env: { ...call.env, ...env },
    stdio: "inherit",
  });
  if (error) throw error;
  // 다음 회차가 지우기 전에 옮겨 실패한 회차의 결과를 artifact 로 남긴다.
  for (const directory of results)
    if (existsSync(join(ROOT, directory)))
      for (const name of files(directory, ".xml"))
        cpSync(join(ROOT, directory, name), join(out, directory, name));
  const xmls = readdirSync(out, { recursive: true, encoding: "utf8" })
    .filter((name) => name.endsWith(".xml") && !name.startsWith("output/"))
    .map((name) => readFileSync(join(out, name), "utf8"));
  return { status, xmls };
}

function main(): number {
  const command = process.argv[2];
  if (command !== "check" && command !== "run") {
    console.error("사용법: node scripts/ci/run/pick-tests.ts <check|run>");
    return 2;
  }
  const sources = repositorySources();
  let plan: Plan;
  try {
    plan = parsePlan(process.env, sources);
  } catch (error) {
    if (!(error instanceof InputError)) throw error;
    console.error(error.message);
    return 2;
  }
  console.log(
    `${plan.kind} ${plan.module} ${plan.repeat}회`.replace("  ", " "),
  );
  console.log(plan.targets.join("\n"));
  if (command === "check") return 0;
  const out = join(
    process.env.RUNNER_TEMP ?? mkdtempSync(join(tmpdir(), "fos-pick-")),
    "pick-tests",
  );
  let text = "";
  const passed = runRounds(
    plan.repeat,
    (round) => {
      console.log(`\n=== ${round}/${plan.repeat}회 ===`);
      return runOnce(plan, sources.modules, join(out, `round-${round}`));
    },
    (rounds) => {
      text = summary(plan, rounds);
      if (process.env.GITHUB_STEP_SUMMARY)
        writeFileSync(process.env.GITHUB_STEP_SUMMARY, text);
    },
  );
  console.log(`\n${text}`);
  return passed ? 0 : 1;
}

if (
  process.argv[1] &&
  import.meta.url === pathToFileURL(realpathSync(process.argv[1])).href
)
  process.exitCode = main();
