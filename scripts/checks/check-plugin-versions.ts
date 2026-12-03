#!/usr/bin/env node
// 설치되는 파일을 바꾼 저장소 플러그인이 버전을 올렸는지 PR 의 base 와 비교한다.
// 규칙의 원본은 connectors/README.md 의 「버전과 바뀐 점」 이다. 변경 기록의 꼴은 hermes/tests/test_plugin_versions.py 가 본다.
// 사용법: node scripts/checks/check-plugin-versions.ts [base, 기본 origin/main]
import { execFileSync } from "node:child_process";
import { existsSync, readdirSync, readFileSync } from "node:fs";
import { join } from "node:path";

export type Plugin = {
  /** 정의 파일의 이름. 실패 문구에 쓴다. */
  name: string;
  /** 플러그인 root. 저장소 기준이고 `/` 로 끝나지 않는다. */
  root: string;
  /** root 밖이지만 설치본에 묶이는 범위. 커리어의 로컬 실행기 입력이 여기 든다. */
  extra?: { dir: string; skip: string };
};

export type Sources = {
  /** base 에서 그 파일의 내용. 없으면 null 이다. */
  readBase: (path: string) => string | null;
  /** 지금 작업 트리의 내용. 없으면 null 이다. */
  readCurrent: (path: string) => string | null;
};

const VERSION = /^(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)$/;
const ROOT_EXCLUDED = new Set(["README.md", "CHANGELOG.md", "ICON-SOURCE.md", ".gitignore"]);
// 플러그인 root 의 docs/ 는 묶음 빌더(connectors/package.ts 의 DOCS_DIR)가 설치본에 넣지 않는다.
const ROOT_EXCLUDED_DIR = "docs/";
const MANIFEST = ".claude-plugin/plugin.json";

function isTest(relative: string): boolean {
  return relative.startsWith("tests/") || relative.includes("/tests/") || relative.endsWith(".test.ts");
}

/** 바뀐 파일이 그 플러그인의 설치되는 파일인가. 목록에 없는 파일은 설치되는 쪽이 기본이다. */
export function isInstalled(plugin: Plugin, path: string): boolean {
  if (path.startsWith(plugin.root + "/")) {
    const relative = path.slice(plugin.root.length + 1);
    return !isTest(relative) && !ROOT_EXCLUDED.has(relative) && !relative.startsWith(ROOT_EXCLUDED_DIR);
  }
  const extra = plugin.extra;
  if (extra && path.startsWith(extra.dir + "/") && !path.startsWith(extra.skip + "/")) {
    const relative = path.slice(extra.dir.length + 1);
    return !isTest(relative) && !relative.endsWith(".md");
  }
  return false;
}

function version(text: string | null): string | null | undefined {
  if (text === null) return null;
  try {
    const value = JSON.parse(text).version;
    if (value === undefined) return null;
    return typeof value === "string" && VERSION.test(value) ? value : undefined;
  } catch {
    return undefined;
  }
}

function compare(left: string, right: string): number {
  const a = left.split(".").map(Number);
  const b = right.split(".").map(Number);
  for (let index = 0; index < 3; index++) if (a[index] !== b[index]) return a[index] - b[index];
  return 0;
}

/** 실패 문구 목록이다. 비면 통과다. */
export function checkPluginVersions(plugins: Plugin[], changed: string[], sources: Sources): string[] {
  const errors: string[] = [];
  for (const plugin of plugins) {
    const manifest = `${plugin.root}/${MANIFEST}`;
    const before = version(sources.readBase(manifest));
    // 첫 기록 예외: base 에 버전이나 변경 기록이 없던 플러그인은 비교하지 않는다(설계 DECISION8).
    if (!before || sources.readBase(`${plugin.root}/CHANGELOG.md`) === null) continue;
    const now = version(sources.readCurrent(manifest));
    if (sources.readCurrent(manifest) === null) continue;
    if (!now) {
      errors.push(`${plugin.name} 의 ${MANIFEST} 에 version 이 없거나 0.2.0 같은 숫자 세 자리가 아니다`);
      continue;
    }
    const order = compare(now, before);
    if (order < 0) {
      errors.push(`${plugin.name} 의 버전이 ${before} 에서 ${now} 로 내려갔다. 버전은 내리지 않는다`);
      continue;
    }
    const installed = changed.filter((path) => isInstalled(plugin, path));
    if (order === 0 && installed.length > 0) {
      const shown = installed.slice(0, 5).join(", ") + (installed.length > 5 ? ` 외 ${installed.length - 5}개` : "");
      errors.push(
        `${plugin.name} 의 설치되는 파일이 바뀌었는데 버전이 그대로다(${now}). ` +
          `${plugin.root}/${MANIFEST} 의 version 을 올리고 CHANGELOG.md 에 그 버전의 항목을 쓴다. 바뀐 파일: ${shown}`,
      );
    }
  }
  return errors;
}

/** 저장소의 플러그인이다. `connectors/*` 와 커리어 모듈이다. */
export function repositoryPlugins(cwd: string): Plugin[] {
  const plugins: Plugin[] = [];
  const connectors = join(cwd, "connectors");
  for (const entry of readdirSync(connectors, { withFileTypes: true })) {
    const root = `connectors/${entry.name}`;
    if (entry.isDirectory() && existsSync(join(cwd, root, MANIFEST))) plugins.push(named(cwd, root));
  }
  const career = "connectors/career/plugin";
  if (existsSync(join(cwd, career, MANIFEST))) {
    plugins.push({ ...named(cwd, career), extra: { dir: "connectors/career", skip: career } });
  }
  return plugins;
}

function named(cwd: string, root: string): Plugin {
  const name = JSON.parse(readFileSync(join(cwd, root, MANIFEST), "utf8")).name;
  return { name: typeof name === "string" ? name : root, root };
}

function git(cwd: string, args: string[]): string {
  return execFileSync("git", args, { cwd, encoding: "utf8", maxBuffer: 64 * 1024 * 1024 });
}

export function run(cwd: string, base: string): string[] {
  const point = git(cwd, ["merge-base", base, "HEAD"]).trim();
  const changed = [
    ...git(cwd, ["diff", "--name-only", "--no-renames", "-z", point]).split("\0"),
    ...git(cwd, ["ls-files", "--others", "--exclude-standard", "-z"]).split("\0"),
  ].filter(Boolean);
  const readBase = (path: string) => {
    try {
      return execFileSync("git", ["show", `${point}:${path}`], { cwd, encoding: "utf8", stdio: ["ignore", "pipe", "ignore"] });
    } catch {
      return null;
    }
  };
  const readCurrent = (path: string) => (existsSync(join(cwd, path)) ? readFileSync(join(cwd, path), "utf8") : null);
  return checkPluginVersions(repositoryPlugins(cwd), changed, { readBase, readCurrent });
}

if (import.meta.main) {
  const base = process.argv[2] ?? "origin/main";
  try {
    const errors = run(process.cwd(), base);
    if (errors.length > 0) {
      console.error(errors.join("\n"));
      process.exit(1);
    }
    console.log(`플러그인 버전 검사 통과 (기준: ${base})`);
  } catch (error) {
    console.error(error instanceof Error ? error.message : String(error));
    process.exit(1);
  }
}
