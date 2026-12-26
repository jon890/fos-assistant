#!/usr/bin/env node
// 코드 규칙: rule-46. 까닭과 예외는 docs/code-rules/INDEX.md를 본다.
// 공개 저장소에 적으면 안 되는 운영 정보가 들어갔는지 검사한다.
//
// 판정 기준은 AGENTS.md 의 「공개 저장소」 절이 소유한다.
//
// **이 파일에 감출 값을 적지 않는다.**
// 여기 적으면 무엇을 감추는지가 아니라 감추려던 값 자체가 공개된다.
// 그래서 두 층으로 나눈다.
//
//   형태 패턴   key 를 꺼내는 명령처럼 값이 아니라 모양인 것. 이 파일이 갖는다
//   값 목록     컨테이너 이름, 포트, 경로처럼 우리 환경의 값. 비공개 저장소가 갖는다
//
// 값 목록은 fos-home-infra 의 `config/public-repo-denylist.txt` 에서 읽는다.
// 한 줄에 확장 정규식 하나이고 `#` 로 시작하는 줄은 건너뛴다. 정규식은 git grep -E 가 해석한다.
// 그 저장소가 없으면 형태 패턴만 검사하고 그 사실을 알린다.
//
// 사용법: node scripts/checks/repo/check-public-safe.ts
//
// 종료 코드
//   0  찾지 못했다
//   1  의심스러운 줄을 찾았다
//   2  검사를 돌리지 못했다
import { spawnSync } from "node:child_process";
import { readFileSync } from "node:fs";
import { homedir } from "node:os";
import { fileURLToPath } from "node:url";

const ROOT = fileURLToPath(new URL("../../..", import.meta.url));

// AGENTS.md 를 빼지 않는다. 그 문서에 값을 예시로 적어 두 번 새어 나갔다.
const EXCLUDES = [
  ":(exclude)scripts/checks/repo/check-public-safe.ts",
  // 컨테이너가 자기 자신을 부르는 헬스체크다. 우리 환경의 값이 아니다.
  ":(exclude)backend/Dockerfile",
  ":(exclude)web/Dockerfile",
];

// 값이 아니라 모양이라 이 파일에 적어도 된다. [패턴, 까닭]
const SHAPES: Array<[string, string]> = [
  ["API_SERVER_KEY[[:space:]]*=", "key 를 꺼내는 명령"],
  ["docker[[:space:]]+exec", "컨테이너 안에서 명령을 돌리는 방법"],
  [
    "ssh[[:space:]]+homeserver.*(curl|grep|cat|docker|sed|awk)",
    "운영 서버에서 명령을 실행하는 방법",
  ],
  ["127\\.0\\.0\\.1:[0-9]{4}", "내부 주소와 포트"],
];

const GUIDE = `위 줄을 고친다. 판정 기준은 AGENTS.md 의 「공개 저장소」 절이다.

- 무엇을 확인해야 하는지만 적고, 실행 방법은 fos-home-infra 를 가리킨다
- 측정한 결과 수치는 적어도 된다. 그것을 얻은 명령을 적지 않는 것이다
- 조사 기록은 저장소 밖에 둔다`;

// git 이 추적하는 파일만 본다. .gitignore 아래는 공개되지 않는다. 찾지 못했거나 git grep 이 실패하면 null 이다.
function grep(pattern: string): string | null {
  const result = spawnSync(
    "git",
    ["grep", "-nE", pattern, "--", ".", ...EXCLUDES],
    { cwd: ROOT, encoding: "utf8", maxBuffer: 256 * 1024 * 1024 },
  );
  return result.status === 0 ? result.stdout.replace(/\n+$/, "") : null;
}

export function publicDenylistPath(env: NodeJS.ProcessEnv) {
  return (
    env.PUBLIC_REPO_DENYLIST ||
    `${homedir()}/personal/fos-home-infra/config/public-repo-denylist.txt`
  );
}

function main(): number {
  const denylist = publicDenylistPath(process.env);
  let found = false;
  const report = (hits: string, reason: string) => {
    console.log(`[${reason}]`);
    console.log(
      hits
        .split("\n")
        .map((line) => `  ${line}`)
        .join("\n"),
    );
    console.log();
    found = true;
  };

  for (const [pattern, reason] of SHAPES) {
    const hits = grep(pattern);
    if (hits !== null) report(hits, reason);
  }

  let patterns: string[] | null = null;
  try {
    patterns = readFileSync(denylist, "utf8").split("\n");
  } catch {
    patterns = null;
  }
  if (patterns !== null) {
    for (const line of patterns) {
      if (line === "" || line.startsWith("#")) continue;
      const hits = grep(line);
      if (hits !== null) report(hits, "비공개 목록에 걸렸다");
    }
  } else {
    console.log("알림: 값 목록을 읽지 못해 형태 패턴만 검사했다.");
    console.log(`  찾은 자리: ${denylist}`);
    console.log("  그 파일은 비공개 저장소 fos-home-infra 가 소유한다.");
    console.log("  경로가 다르면 PUBLIC_REPO_DENYLIST 로 준다.");
    console.log();
  }

  if (!found) {
    console.log("통과: 공개 저장소에 적으면 안 되는 것을 찾지 못했다");
    return 0;
  }
  console.log(GUIDE);
  return 1;
}

if (import.meta.main) {
  try {
    process.exitCode = main();
  } catch (error) {
    console.error(error instanceof Error ? error.message : String(error));
    process.exitCode = 2;
  }
}
