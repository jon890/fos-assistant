#!/usr/bin/env node
// 옛 평평한 자리의 기능 문서를 영역 폴더 아래 기능 폴더로 옮기고, 저장소의 링크와 경로를 새 자리로 고치고, 영역 목록 파일을 다시 만든다.
// 규칙은 docs/adr/ADR-20261201-feature-areas.md, 기능 id 와 영역의 대응은 scripts/docs/feature-areas.json 이 갖는다.
//
// 다시 돌려도 결과가 같다. 열린 PR 이 main 을 합친 뒤 옛 자리(`docs/features/<id>.md`, `docs/features/<id>/`)에 더한 파일이 있으면 이 스크립트로 옮긴다.
// 대응표에 없는 id 를 옛 자리에서 만나면 아무것도 옮기지 않고 멈춘다. feature-areas.json 의 features 에 그 id 를 더한 뒤 다시 돌린다.
// 이미 적용된 Flyway 마이그레이션은 고치지 않는다(주석까지 체크섬에 든다).
// git 이 옮긴 기능 README 에 옛 파일의 수정을 합쳐 넣어 옛 자리 기준으로 남은 링크도, 옛 자리 기준으로 풀리면 고친다.
//
// 사용법: node scripts/docs/move-features.ts [--check]
//   --check: 아무것도 바꾸지 않고, 옮기거나 고칠 것이 있으면 목록을 보이고 1 로 끝난다.
import { execFileSync } from "node:child_process";
import {
  existsSync,
  mkdirSync,
  readdirSync,
  readFileSync,
  renameSync,
  rmdirSync,
  writeFileSync,
} from "node:fs";
import { dirname, join, posix } from "node:path";
import {
  AREA_DATA,
  FEATURES_DIR,
  REPO_ROOT,
  STATUSES,
  newPathOf,
  readFeatures,
  renderAreaIndex,
  renderRootIndex,
  statusOf,
} from "./feature-docs.ts";

// 마이그레이션은 체크섬 때문에, 두 테스트는 옛 꼴의 예를 일부러 갖고 있어서 고치지 않는다.
const SKIP = [
  /^backend\/(?:src\/main|core\/src\/main)\/resources\/db\/(?:migration|comments)\//,
  /^backend\/(?:src\/main|core\/src\/main)\/java\/db\/migration\//,
  /^scripts\/docs\/feature-areas\.json$/,
  /^test\/repo\/doc-files\.test\.ts$/,
  /^scripts\/docs\/move-features\.test\.ts$/,
];
const TEXT =
  /\.(?:md|ts|tsx|mts|mjs|js|cjs|java|kt|kts|py|json|ya?ml|txt|sql|sh|toml|properties|html|css|template)$/;

function git(...args: string[]): string {
  return execFileSync("git", args, {
    cwd: REPO_ROOT,
    encoding: "utf8",
    maxBuffer: 64 * 1024 * 1024,
  });
}

function listFiles(...pathspec: string[]): string[] {
  return git("ls-files", "-z", "-co", "--exclude-standard", "--", ...pathspec)
    .split("\0")
    .filter((file) => file !== "" && existsSync(join(REPO_ROOT, file)));
}

/** 옮길 파일의 옛 경로와 새 경로다. 대응표에 없는 옛 자리 파일이 있으면 그 목록을 함께 낸다. */
export function planMoves(files: string[]): {
  moves: Map<string, string>;
  unknown: string[];
} {
  const moves = new Map<string, string>();
  const unknown: string[] = [];
  for (const file of files) {
    if (!file.startsWith(`${FEATURES_DIR}/`)) continue;
    const target = newPathOf(file);
    if (target !== file) {
      moves.set(file, target);
      continue;
    }
    const rest = file.slice(FEATURES_DIR.length + 1);
    const first = rest.split("/")[0];
    if (rest === "README.md" || first in AREA_DATA.areas) continue;
    unknown.push(file);
  }
  return { moves, unknown };
}

const SCHEME = /^[a-z][a-z0-9+.-]*:/i;

/** 링크 대상 하나를 고친다. `from` 은 이 문서의 옛 경로, `to` 는 새 경로다. 바꿀 것이 없으면 그대로 돌려준다. */
export function rewriteTarget(
  target: string,
  from: string,
  to: string,
): string {
  if (
    target === "" ||
    target.startsWith("#") ||
    target.startsWith("/") ||
    SCHEME.test(target)
  )
    return target;
  const hashAt = target.indexOf("#");
  const pathPart = hashAt < 0 ? target : target.slice(0, hashAt);
  const hash = hashAt < 0 ? "" : target.slice(hashAt);
  if (pathPart === "") return target;
  const trailing = pathPart.endsWith("/") ? "/" : "";
  const resolved = posix.normalize(posix.join(posix.dirname(from), pathPart));
  if (resolved.startsWith("..")) return target;
  const mapped = newPathOf(resolved);
  if (mapped === resolved && from === to) return target;
  let relative = posix.relative(posix.dirname(to), mapped) || ".";
  if (trailing) relative += "/";
  return `${relative}${hash}`;
}

/** Markdown 링크 대상을 `from` 기준으로 풀어 `to` 기준으로 다시 쓴다. */
export function rewriteMarkdownLinks(
  markdown: string,
  from: string,
  to: string,
): string {
  return mapLinks(markdown, (target) => rewriteTarget(target, from, to));
}

/**
 * 기능 폴더 안 파일의 옛 자리다. git 이 옮긴 파일에 옛 파일의 수정을 합쳐 넣으면 그 줄의 링크는 옛 자리 기준으로 남는다.
 * `docs/features/<영역>/<id>/README.md` 는 `docs/features/<id>.md`, 그 밖의 파일은 `docs/features/<id>/...` 였다.
 */
export function oldPathOf(file: string): string | undefined {
  const match = /^docs\/features\/[^/]+\/([^/]+)\/(.+)$/.exec(file);
  if (!match) return undefined;
  return match[2] === "README.md"
    ? `docs/features/${match[1]}.md`
    : `docs/features/${match[1]}/${match[2]}`;
}

/** 지금 자리에서 풀리지 않는 링크가 옛 자리 기준으로는 풀리면 새 자리 기준으로 고친다. */
export function repairStaleLinks(
  markdown: string,
  file: string,
  exists: (repoPath: string) => boolean,
): string {
  const old = oldPathOf(file);
  if (!old) return markdown;
  const resolvedFrom = (from: string, target: string) =>
    posix.normalize(posix.join(posix.dirname(from), target.split("#")[0]));
  return mapLinks(markdown, (target) => {
    if (
      target === "" ||
      target.startsWith("#") ||
      target.startsWith("/") ||
      SCHEME.test(target)
    )
      return target;
    if (exists(resolvedFrom(file, target))) return target;
    const next = rewriteTarget(target, old, file);
    return next !== target && exists(resolvedFrom(file, next)) ? next : target;
  });
}

/** Markdown 의 인라인 링크와 참조 링크 대상마다 `map` 을 부른다. 코드 펜스 안은 그대로 둔다. */
function mapLinks(markdown: string, map: (target: string) => string): string {
  let fence: string | null = null;
  return markdown
    .split("\n")
    .map((line) => {
      const marker = /^\s*(`{3,}|~{3,})/.exec(line)?.[1];
      if (fence) {
        if (marker && marker[0] === fence[0] && marker.length >= fence.length)
          fence = null;
        return line;
      }
      if (marker) {
        fence = marker;
        return line;
      }
      const reference = /^(\s*\[[^\]]+\]:\s*)(\S+)(.*)$/.exec(line);
      if (reference)
        return `${reference[1]}${map(reference[2])}${reference[3]}`;
      return line.replace(
        /(\]\()(<[^>]*>|[^)\s]+)/g,
        (_, open: string, target: string) => {
          const bracketed = target.startsWith("<");
          const inner = bracketed ? target.slice(1, -1) : target;
          const next = map(inner);
          return `${open}${bracketed ? `<${next}>` : next}`;
        },
      );
    })
    .join("\n");
}

/** 저장소 root 기준 경로 `docs/features/...` 를 글 어디서든 고친다. `web/docs/features` 처럼 앞에 다른 마디가 붙은 것은 그대로 둔다. */
export function rewriteRootPaths(text: string): string {
  return text.replace(
    /(?<![A-Za-z0-9_-]\/)(?<![A-Za-z0-9_-])docs\/features\/[A-Za-z0-9._/-]*/g,
    (match) => {
      const core = match.replace(/\.+$/, "");
      return `${newPathOf(core)}${match.slice(core.length)}`;
    },
  );
}

/** 상태 줄이 없는 기능 README 에 넣을 값이다. 처음 옮길 때 한 번만 쓰고, 그 뒤에는 README 의 줄이 원본이다. */
export function guessStatus(
  markdown: string,
  hasSpec: boolean,
  hasDesign: boolean,
): string {
  const head = markdown.split("\n").slice(0, 15).join("\n");
  if (/(?:^|\n)(?:## 요구\s*\n+)?아직 구현하지 않았다/.test(head))
    return hasDesign ? "설계까지" : hasSpec ? "스펙만" : "구현됨";
  return STATUSES[0];
}

/** 제목 바로 아래에 상태 줄을 넣는다. */
export function insertStatus(markdown: string, status: string): string {
  const lines = markdown.split("\n");
  const title = lines.findIndex((line) => /^#\s/.test(line));
  if (title < 0) return `상태: ${status}\n\n${markdown}`;
  lines.splice(title + 1, 0, "", `상태: ${status}`);
  return lines.join("\n");
}

/** 옮기고 남은 빈 옛 기능 폴더를 지운다. git 은 빈 폴더를 추적하지 않아 작업 트리에만 남는다. */
function removeEmptyDirs(dir: string): boolean {
  let empty = true;
  for (const entry of readdirSync(dir, { withFileTypes: true })) {
    if (!entry.isDirectory() || !removeEmptyDirs(join(dir, entry.name)))
      empty = false;
  }
  if (empty && dir !== join(REPO_ROOT, FEATURES_DIR)) rmdirSync(dir);
  return empty;
}

function main(argv: string[]): number {
  const check = argv.includes("--check");
  const { moves, unknown } = planMoves(listFiles(FEATURES_DIR));
  if (unknown.length) {
    console.error(
      `대응표에 없는 옛 자리 파일이 있다. scripts/docs/feature-areas.json 의 features 에 id 와 영역을 더한다:\n${unknown.join("\n")}`,
    );
    return 2;
  }
  const changes: string[] = [...moves].map(
    ([from, to]) => `옮김 ${from} -> ${to}`,
  );
  const reverse = new Map([...moves].map(([from, to]) => [to, from]));
  if (!check) {
    for (const [from, to] of moves) {
      mkdirSync(join(REPO_ROOT, dirname(to)), { recursive: true });
      const tracked = git("ls-files", "--", from).trim() !== "";
      if (tracked) git("mv", from, to);
      else renameSync(join(REPO_ROOT, from), join(REPO_ROOT, to));
    }
    removeEmptyDirs(join(REPO_ROOT, FEATURES_DIR));
  }
  for (const file of listFiles()) {
    if (SKIP.some((pattern) => pattern.test(file)) || !TEXT.test(file))
      continue;
    // --check 는 옮기기 전 자리에서, 옮긴 뒤에는 새 자리에서 읽는다. 링크는 옛 자리 기준으로 풀어 새 자리 기준으로 다시 쓴다.
    const from = check ? file : (reverse.get(file) ?? file);
    const to = check ? (moves.get(file) ?? file) : file;
    const text = readFileSync(join(REPO_ROOT, file), "utf8");
    let next = file.endsWith(".md")
      ? rewriteMarkdownLinks(text, from, to)
      : text;
    // 옮긴 뒤에만 고친다. --check 는 옮기기 전이라 지금 자리의 파일로 판단할 수 없다.
    if (!check && file.endsWith(".md"))
      next = repairStaleLinks(next, to, (repoPath) =>
        existsSync(join(REPO_ROOT, repoPath)),
      );
    next = rewriteRootPaths(next);
    if (next !== text) {
      changes.push(`고침 ${to}`);
      if (!check) writeFileSync(join(REPO_ROOT, file), next);
    }
  }
  if (check) {
    if (changes.length) console.log(changes.join("\n"));
    console.log(
      changes.length
        ? `바꿀 것 ${changes.length}건. node scripts/docs/move-features.ts 로 고친다.`
        : "옮기거나 고칠 것이 없다.",
    );
    return changes.length ? 1 : 0;
  }
  for (const entry of readFeatures()) {
    if (entry.status) continue;
    const readme = join(
      REPO_ROOT,
      FEATURES_DIR,
      entry.area,
      entry.id,
      "README.md",
    );
    if (!existsSync(readme)) continue;
    const markdown = readFileSync(readme, "utf8");
    if (statusOf(markdown)) continue;
    writeFileSync(
      readme,
      insertStatus(
        markdown,
        guessStatus(markdown, entry.hasSpec, entry.hasDesign),
      ),
    );
    changes.push(`상태 줄 ${entry.area}/${entry.id}`);
  }
  const entries = readFeatures();
  writeFileSync(join(REPO_ROOT, FEATURES_DIR, "README.md"), renderRootIndex());
  for (const area of Object.keys(AREA_DATA.areas)) {
    mkdirSync(join(REPO_ROOT, FEATURES_DIR, area), { recursive: true });
    writeFileSync(
      join(REPO_ROOT, FEATURES_DIR, area, "README.md"),
      renderAreaIndex(area, entries),
    );
  }
  console.log(changes.length ? changes.join("\n") : "옮기거나 고칠 것이 없다.");
  console.log(
    "영역 목록 파일을 다시 만들었다. 상태 줄이 없는 기능 README 가 있으면 넣었으니 값을 확인한다.",
  );
  return 0;
}

if (import.meta.main) process.exitCode = main(process.argv.slice(2));
