// node --test 의 결과를 테스트 파일마다 <testsuite> 하나인 JUnit XML 로 낸다. CI 가 test-times-* artifact 로 올려 orch 가 파일별 시간을 모은다.
//
//   node --test --test-reporter=spec --test-reporter-destination=stdout \
//     --test-reporter=./scripts/ci/run/node-test-times-reporter.ts --test-reporter-destination=<결과 XML> <테스트 파일...>
//
// node 의 기본 junit reporter 는 top-level 테스트를 <testsuite> 없이 <testcase> 로만 내서, <testsuite> 를 묶음으로 읽는 orch 가 시간을 읽지 못한다.
// 파일 시간은 실행기가 파일 하나를 끝낼 때 내는 파일 단위 test:complete 의 시간이다. 프로세스 시작과 import, 최상위 코드의 시간이 들어간다.
// 그 이벤트가 없으면(--test-isolation=none) top-level 테스트(nesting 0) 시간의 합을 쓴다.
// 파일 이름은 저장소 root 기준 경로다. web 에서 돌려도 root 의 테스트와 이름이 겹치지 않게 하려는 것이다.
import { existsSync } from "node:fs";
import { dirname, join, relative } from "node:path";

export type FileTimes = {
  name: string;
  tests: number;
  failures: number;
  seconds: number;
  cases: { name: string; seconds: number; failed: boolean }[];
};

type TestEvent = {
  type: string;
  data?: {
    name?: string;
    nesting?: number;
    file?: string;
    details?: { duration_ms?: number; passed?: boolean; error?: unknown };
  };
};

/** cwd 에서 위로 올라가며 .git 이 있는 폴더를 찾는다. 워크트리는 .git 이 파일이다. 없으면 cwd 를 쓴다. */
export function repoRoot(cwd: string): string {
  for (let dir = cwd; ; dir = dirname(dir)) {
    if (existsSync(join(dir, ".git"))) return dir;
    if (dirname(dir) === dir) return cwd;
  }
}

/** 실행기가 파일마다 내는 이벤트는 이름이 그 파일 경로(실행할 때 준 꼴)다. 테스트 이벤트는 이름이 테스트 제목이다. */
function isFileEvent(data: NonNullable<TestEvent["data"]>): boolean {
  const { name, file } = data;
  return Boolean(
    name &&
    file &&
    (file === name || file.endsWith(`/${name.replace(/^\.\//, "")}`)),
  );
}

/** top-level 테스트를 파일별로 모으고, 파일 단위 이벤트가 있으면 그 시간을 파일 시간으로 쓴다. 파일 순서는 처음 본 순서다. */
export function collect(events: TestEvent[], root: string): FileTimes[] {
  const files = new Map<
    string,
    FileTimes & { boundary: number | null; loadFailed: boolean }
  >();
  const entry = (file: string | undefined) => {
    const name = file
      ? relative(root, file).split("\\").join("/")
      : "(파일 모름)";
    const found = files.get(name) ?? {
      name,
      tests: 0,
      failures: 0,
      seconds: 0,
      cases: [],
      boundary: null,
      loadFailed: false,
    };
    files.set(name, found);
    return found;
  };
  for (const event of events) {
    const data = event.data ?? {};
    if (data.nesting !== 0) continue;
    const seconds = (data.details?.duration_ms ?? 0) / 1000;
    if (isFileEvent(data)) {
      const f = entry(data.file);
      if (event.type === "test:complete") {
        f.boundary = seconds;
        f.loadFailed = data.details?.passed === false;
      }
      continue;
    }
    if (event.type !== "test:pass" && event.type !== "test:fail") continue;
    const f = entry(data.file);
    const failed = event.type === "test:fail";
    f.tests += 1;
    f.failures += failed ? 1 : 0;
    f.seconds += seconds;
    f.cases.push({ name: data.name ?? "", seconds, failed });
  }
  return [...files.values()].map(({ boundary, loadFailed, ...f }) => {
    // 테스트 밖(import, 최상위 코드)에서 실패한 파일은 테스트 실패가 없어도 실패로 둔다.
    const failures = loadFailed && f.failures === 0 ? 1 : f.failures;
    const cases =
      failures > f.failures
        ? [...f.cases, { name: "(파일 실행 실패)", seconds: 0, failed: true }]
        : f.cases;
    return {
      ...f,
      failures,
      cases,
      tests: Math.max(f.tests, cases.length),
      seconds: boundary ?? f.seconds,
    };
  });
}

function escapeXml(text: string): string {
  return text.replace(
    /[<>&"']/g,
    (c) =>
      ({
        "<": "&lt;",
        ">": "&gt;",
        "&": "&amp;",
        '"': "&quot;",
        "'": "&apos;",
      })[c] as string,
  );
}

const sec = (n: number) => n.toFixed(3);

export function toJunit(files: FileTimes[]): string {
  const lines = ['<?xml version="1.0" encoding="utf-8"?>', "<testsuites>"];
  for (const f of files) {
    const name = escapeXml(f.name);
    lines.push(
      `  <testsuite name="${name}" file="${name}" tests="${f.tests}" failures="${f.failures}" errors="0" time="${sec(f.seconds)}">`,
    );
    for (const c of f.cases) {
      const open = `    <testcase name="${escapeXml(c.name)}" classname="${name}" time="${sec(c.seconds)}"`;
      lines.push(c.failed ? `${open}><failure/></testcase>` : `${open}/>`);
    }
    lines.push("  </testsuite>");
  }
  lines.push("</testsuites>", "");
  return lines.join("\n");
}

export default async function* reporter(
  source: AsyncIterable<TestEvent>,
): AsyncGenerator<string> {
  const events: TestEvent[] = [];
  for await (const event of source) events.push(event);
  yield toJunit(collect(events, repoRoot(process.cwd())));
}
