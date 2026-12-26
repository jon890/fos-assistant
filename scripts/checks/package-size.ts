#!/usr/bin/env node
// 코드 규칙: rule-70. 한 패키지의 최상위 타입이 기준을 넘으면 "나눌 때가 됐다" 고 알린다. 실패시키지 않는다.
//
//   node scripts/checks/package-size.ts   표준 출력에 표를 내고, CI 에서는 실행 요약에도 쓴다
//
// `application` 직하와 `service`, `support` 는 더해 센다. 폴더만 나눠서 알림을 피하지 못하게 한다.
// 막는 상한은 ArchUnit 규칙 APPLICATION_PACKAGE_SIZE 가 갖는다. 이 스크립트는 그 앞에서 나눌 후보만 보인다.
import { appendFileSync, readdirSync, realpathSync } from "node:fs";
import { basename, dirname, join } from "node:path";
import { fileURLToPath, pathToFileURL } from "node:url";

const ROOT = fileURLToPath(new URL("../..", import.meta.url));
const SOURCES = "src/main/java/com/bifos/assistant";

/** 한 패키지에 이보다 많으면 알린다. */
export const NOTICE_LIMIT = 15;

export type PackageSize = { name: string; count: number };

/** java 파일 경로(`com/bifos/assistant` 아래의 상대 경로)를 패키지마다 세어 기준을 넘은 것만 많은 순서로 돌려준다. `service` 와 `support` 는 `application` 에 더한다. */
export function oversized(
  files: string[],
  limit = NOTICE_LIMIT,
): PackageSize[] {
  const counts = new Map<string, number>();
  for (const file of files) {
    if (!file.endsWith(".java") || basename(file) === "package-info.java")
      continue;
    const name = dirname(file)
      .replace(/(^|\/)application\/(service|support)$/, "$1application")
      .replaceAll("/", ".");
    counts.set(name, (counts.get(name) ?? 0) + 1);
  }
  return [...counts]
    .map(([name, count]) => ({ name, count }))
    .filter(({ count }) => count > limit)
    .toSorted((a, b) => b.count - a.count || a.name.localeCompare(b.name));
}

/** 실행 요약에 쓸 글. 기준을 넘은 패키지가 없으면 비어 있다. */
export function report(packages: PackageSize[], limit = NOTICE_LIMIT): string {
  if (packages.length === 0) return "";
  return [
    "### 나눌 때가 된 백엔드 패키지",
    "",
    `한 패키지에 파일이 ${limit}개를 넘은 곳이 ${packages.length}곳이다. 실패가 아니라 알림이다. 나누는 기준은 docs/code-rules/rule-70.md 가 갖는다.`,
    "",
    "<details><summary>목록</summary>",
    "",
    "| 패키지 | 파일 |",
    "| --- | ---: |",
    ...packages.map(({ name, count }) => `| \`${name}\` | ${count} |`),
    "",
    "</details>",
  ].join("\n");
}

/** Gradle 모듈마다의 운영 소스를 모은다. 여러 모듈에 나뉜 같은 패키지는 합쳐 센다. */
export function sourceFiles(root = ROOT): string[] {
  const backend = join(root, "backend");
  return readdirSync(backend, { withFileTypes: true })
    .filter((entry) => entry.isDirectory())
    .flatMap((module) => {
      try {
        return readdirSync(join(backend, module.name, SOURCES), {
          recursive: true,
          encoding: "utf8",
        });
      } catch (error) {
        if ((error as NodeJS.ErrnoException).code === "ENOENT") return [];
        throw error;
      }
    });
}

if (
  process.argv[1] &&
  import.meta.url === pathToFileURL(realpathSync(process.argv[1])).href
) {
  const text = report(oversized(sourceFiles()));
  console.log(text || `파일이 ${NOTICE_LIMIT}개를 넘은 패키지가 없다.`);
  if (text && process.env.GITHUB_STEP_SUMMARY)
    appendFileSync(process.env.GITHUB_STEP_SUMMARY, `${text}\n`);
}
