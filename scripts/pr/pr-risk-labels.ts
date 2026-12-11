#!/usr/bin/env node
// 바뀐 파일 경로를 받아 PR 에 붙일 위험 라벨을 한 줄에 하나씩 낸다.
//
// 판정은 경로 규칙만으로 한다. LLM 이 매기는 점수는 같은 PR 에서도 실행마다 달라져
// 머지 기준으로 쓸 수 없다. 규칙이 틀렸으면 이 파일을 고친다.
//
// 사용법:
//   git diff --name-only origin/main...HEAD | node scripts/pr/pr-risk-labels.ts
//   gh pr diff 12 --name-only | node scripts/pr/pr-risk-labels.ts
//   node scripts/pr/pr-risk-labels.ts $(git diff --name-only origin/main...HEAD)
//
// 인자가 있으면 인자를 경로로 쓰고 표준 입력은 읽지 않는다.
// 인자가 없고 표준 입력이 터미널이면 입력을 기다리며 멈추지 않도록 사용법을 stderr 로 내고 종료 코드 2 로 끝낸다.
// 라벨이 하나도 없으면 아무것도 내지 않고 종료 코드 0 으로 끝난다.
// Claude 리뷰 workflow 가 기본 브랜치의 이 파일을 그대로 돌리므로 Node 내장 모듈만 쓴다.

// 규칙의 `*` 는 `/` 를 포함한 아무 글자열이다(셸 case 패턴과 같다).
type Rule = { label: string; paths: string[]; skip?: string[] };

export const RULES: Rule[] = [
  {
    label: "위험:마이그레이션",
    paths: [
      "backend/src/main/resources/db/migration/*",
      "backend/src/main/java/db/migration/*",
      "backend/src/main/resources/db/comments/*",
      "backend/core/src/main/resources/db/migration/*",
      "backend/core/src/main/java/db/migration/*",
      "backend/core/src/main/resources/db/comments/*",
    ],
  },
  {
    label: "위험:보안",
    paths: [
      "backend/src/main/java/com/bifos/assistant/shared/auth/*",
      "backend/src/main/java/com/bifos/assistant/shared/config/SecurityConfig.java",
      "backend/src/main/java/com/bifos/assistant/mcp/*",
      "backend/src/main/java/com/bifos/assistant/admin/mcp/*",
      "backend/src/main/java/com/bifos/assistant/people/application/SignInPolicy.java",
      "backend/core/src/main/java/com/bifos/assistant/shared/auth/*",
      "backend/core/src/main/java/com/bifos/assistant/shared/config/SecurityConfig.java",
      "backend/core/src/main/java/com/bifos/assistant/mcp/*",
      "backend/admin/src/main/java/com/bifos/assistant/admin/mcp/*",
      "backend/core/src/main/java/com/bifos/assistant/people/application/SignInPolicy.java",
      "web/src/auth.ts",
      "web/src/lib/control-plane.ts",
      "web/src/app/api/*",
      "scripts/checks/check-public-safe.ts",
      "hermes/plugins/*",
    ],
  },
  {
    label: "위험:Hermes연동",
    // Control Plane 과 Hermes 사이의 계약(요청·응답 모양, profile 설정, Hermes 내부 지점, 가짜 Hermes)이 바뀌는 곳만 본다.
    // 기능 문서는 기능 루프가 독립 verify 를 받고, 플러그인(connector)의 코드·스킬·README 는 플러그인 자체 테스트가 지킨다.
    // hermes/plugins/ 는 보안 라벨이 따로 본다.
    paths: [
      "backend/src/main/java/com/bifos/assistant/hermes/*",
      "backend/src/test/java/com/bifos/assistant/testsupport/HermesWire.java",
      "backend/core/src/main/java/com/bifos/assistant/hermes/*",
      "backend/core/src/testFixtures/java/com/bifos/assistant/testsupport/HermesWire.java",
      "test/e2e/fake-hermes.ts",
      "test/e2e/fake-hermes/*",
      "hermes/docs/contract/*.md",
      "hermes/profile-template/*",
      // 연동 기준 버전(hermes_contract.py 의 HERMES_VERSION)과 Hermes 소스에 대는 계약 테스트다.
      "hermes/tests/*contract*",
      "scripts/checks/check-hermes-contract.ts",
    ],
  },
  {
    label: "위험:배포설정",
    paths: [
      "backend/Dockerfile",
      "web/Dockerfile",
      "backend/src/main/resources/application*.yml",
      "backend/core/src/main/resources/application*.yml",
      ".github/workflows/*",
    ],
  },
  {
    label: "위험:금융",
    paths: [
      "connectors/tossinvest/*",
      "backend/src/main/java/com/bifos/assistant/connector/financial/*",
      "backend/src/main/java/com/bifos/assistant/connector/approval/application/*Financial*",
      "backend/src/main/java/com/bifos/assistant/connector/approval/application/dto/Financial*",
      "backend/core/src/main/java/com/bifos/assistant/connector/financial/*",
      "backend/core/src/main/java/com/bifos/assistant/connector/approval/application/*Financial*",
      "backend/core/src/main/java/com/bifos/assistant/connector/approval/application/dto/Financial*",
    ],
  },
];

function matches(pattern: string, path: string): boolean {
  const source = pattern
    .split("*")
    .map((part) => part.replace(/[.+?^${}()|[\]\\]/g, "\\$&"))
    .join("[\\s\\S]*");
  return new RegExp(`^${source}$`).test(path);
}

/** 바뀐 경로 목록에 붙을 라벨을 RULES 순서로 낸다. 빈 줄은 건너뛴다. */
export function riskLabels(paths: string[]): string[] {
  const changed = paths.filter((path) => path !== "");
  return RULES.filter((rule) =>
    changed.some(
      (path) =>
        !(rule.skip ?? []).some((pattern) => matches(pattern, path)) &&
        rule.paths.some((pattern) => matches(pattern, path)),
    ),
  ).map((rule) => rule.label);
}

const USAGE = [
  "사용법: 바뀐 파일 경로를 인자나 표준 입력으로 넘긴다.",
  "  node scripts/pr/pr-risk-labels.ts <경로>...",
  "  git diff --name-only origin/main...HEAD | node scripts/pr/pr-risk-labels.ts",
].join("\n");

/**
 * 판정할 경로를 고른다. 인자가 있으면 인자를, 없으면 표준 입력을 쓴다.
 * 인자가 없고 표준 입력이 터미널이면 null 을 내 호출자가 사용법을 알리고 끝내게 한다.
 */
export async function inputPaths(
  args: string[],
  stdinIsTTY: boolean,
  readStdin: () => Promise<string>,
): Promise<string[] | null> {
  if (args.length > 0) return args;
  if (stdinIsTTY) return null;
  return (await readStdin()).split("\n");
}

/**
 * 표준 입력을 끝까지 비동기로 읽는다.
 * readFileSync(0) 는 앞 명령이 아직 쓰지 않은 non-blocking 파이프에서 EAGAIN 으로 죽으므로 쓰지 않는다.
 */
export async function readAll(
  stream: AsyncIterable<string | Buffer>,
): Promise<string> {
  const chunks: Buffer[] = [];
  for await (const chunk of stream)
    chunks.push(typeof chunk === "string" ? Buffer.from(chunk) : chunk);
  return Buffer.concat(chunks).toString("utf8");
}

if (import.meta.main) {
  const paths = await inputPaths(
    process.argv.slice(2),
    process.stdin.isTTY === true,
    () => readAll(process.stdin),
  );
  if (paths === null) {
    console.error(USAGE);
    process.exit(2);
  }
  for (const label of riskLabels(paths)) console.log(label);
}
