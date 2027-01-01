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
// 값 목록은 PUBLIC_REPO_DENYLIST 가 가리키는 파일, 그다음 사용자 설정에서 찾는다.
// 한 줄에 확장 정규식 하나이고 `#` 로 시작하는 줄은 건너뛴다. 정규식은 git grep -E 가 해석한다.
// 설정이 없으면 형태 패턴만 검사한다. 설정한 목록을 읽지 못하면 검사 실패다.
// PUBLIC_REPO_DENYLIST_REQUIRED=1 이면 목록이 없거나 비어 있을 때도 검사 실패다.
//
// 사용법: node scripts/checks/repo/check-public-safe.ts
//
// 종료 코드
//   0  찾지 못했다
//   1  의심스러운 줄을 찾았다
//   2  검사를 돌리지 못했다
import { spawnSync } from "node:child_process";
import { lstatSync, readFileSync } from "node:fs";
import { homedir } from "node:os";
import { join } from "node:path";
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
    "ssh[[:space:]]+[^[:space:]]+.*(curl|grep|cat|docker|sed|awk)",
    "운영 서버에서 명령을 실행하는 방법",
  ],
  ["127\\.0\\.0\\.1:[0-9]{4}", "내부 주소와 포트"],
];

const GUIDE = `위 파일을 고친다. 판정 기준은 AGENTS.md 의 「공개 저장소」 절이다.

- 무엇을 확인해야 하는지만 적고, 실행 방법은 비공개 운영 문서를 가리킨다
- 측정한 결과 수치는 적어도 된다. 그것을 얻은 명령을 적지 않는 것이다
- 조사 기록은 저장소 밖에 둔다`;

// 공개 파일 이름만 받고, 비공개 정규식은 명령 인자와 실패 로그에 남기지 않는다.
function grep(patterns: string[]): string[] {
  const result = spawnSync(
    "git",
    ["grep", "-lzE", "-f", "-", "--", ".", ...EXCLUDES],
    {
      cwd: ROOT,
      encoding: "utf8",
      input: patterns.join("\n") + "\n",
      maxBuffer: 256 * 1024 * 1024,
    },
  );
  if (result.status === 1) return [];
  if (result.status !== 0) throw new Error("공개 정보 검사 실패");
  return result.stdout.split("\0").filter(Boolean);
}

export function publicDenylistPath(env: NodeJS.ProcessEnv) {
  return (
    env.PUBLIC_REPO_DENYLIST ||
    join(
      env.XDG_CONFIG_HOME || join(homedir(), ".config"),
      "fos-assistant",
      "public-repo-denylist.txt",
    )
  );
}

function main(): number {
  const denylist = publicDenylistPath(process.env);
  let found = false;
  const report = (files: string[], reason: string) => {
    if (!files.length) return;
    console.log(`[${reason}]`);
    for (const file of files) console.log(`  ${JSON.stringify(file)}`);
    found = true;
  };

  for (const [pattern, reason] of SHAPES) report(grep([pattern]), reason);

  // 기본 설정이 끊어진 링크라면 목록이 사라진 것이므로 조용히 건너뛰지 않는다.
  const configured =
    process.env.PUBLIC_REPO_DENYLIST ||
    lstatSync(denylist, { throwIfNoEntry: false });
  const patterns = configured
    ? readFileSync(denylist, "utf8")
        .split(/\r?\n/)
        .filter((line) => line !== "" && !line.startsWith("#"))
    : [];
  if (
    patterns.length === 0 &&
    process.env.PUBLIC_REPO_DENYLIST_REQUIRED === "1"
  ) {
    console.error(
      "비공개 값 목록이 없거나 비어 있어 필수 검사를 완료하지 못했다.",
    );
    return 2;
  }
  if (patterns.length) report(grep(patterns), "비공개 목록에 걸렸다");
  else {
    console.log("알림: 값 목록이 없거나 비어 형태 패턴만 검사했다.");
    console.log("  목록 파일은 PUBLIC_REPO_DENYLIST 로 지정한다.");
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
  } catch {
    console.error(
      "공개 정보 검사를 마치지 못했다. Git과 PUBLIC_REPO_DENYLIST 설정을 확인한다.",
    );
    process.exitCode = 2;
  }
}
