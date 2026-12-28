#!/usr/bin/env node
// 저장소 플러그인의 버전과 바뀐 점 조각을 PR 의 base 와 비교한다.
// 규칙의 원본은 connectors/README.md 의 「버전과 바뀐 점」 이다. 변경 기록의 꼴은 hermes/tests/connectors/test_plugin_versions.py 가 본다.
//
//   node scripts/checks/plugins/check-plugin-versions.ts [base, 기본 origin/main] [--head-ref <브랜치>] [--author <로그인>] [--bot <로그인>]
//
// 일반 PR: 설치되는 파일을 바꾼 플러그인은 조각을 더하고, 버전과 CHANGELOG.md 는 고치지 않는다.
// 버전 PR(plugin-version 브랜치, 버전 봇): 같은 base 에 plugin-changes.ts apply 를 돌린 결과만 담는다.
// 다만 버전에서 나오는 연결 카탈로그 계약 자료(CATALOG_FIXTURE)도 함께 담을 수 있다. 그 내용은 hermes-python 이 본다.
import { execFileSync } from "node:child_process";
import { existsSync, readFileSync } from "node:fs";
import { join } from "node:path";
import { fragmentOrder } from "../../contracts/changes.ts";
import {
  applyFragments,
  CATALOG_FIXTURE,
  CHANGES_DIR,
  fragmentLines,
  isInstalled,
  MANIFEST,
  manifestVersion,
  OLD_CHANGES_DIR,
  parseFragmentPath,
  PLUGIN_VERSION_BRANCH,
  type Plugin,
  type Read,
  repositoryPlugins,
} from "./plugin-changes.ts";

export type Sources = {
  /** base 에서 그 파일의 내용. 없으면 null 이다. */
  readBase: Read;
  /** 지금 작업 트리의 내용. 없으면 null 이다. */
  readCurrent: Read;
};

function shown(paths: readonly string[]): string {
  return (
    paths.slice(0, 5).join(", ") +
    (paths.length > 5 ? ` 외 ${paths.length - 5}개` : "")
  );
}

function checkFragmentFiles(
  plugins: readonly Plugin[],
  changed: readonly string[],
  sources: Sources,
): string[] {
  const errors: string[] = [];
  for (const path of changed.filter((item) => item.startsWith(CHANGES_DIR))) {
    if (sources.readBase(path) !== null) {
      errors.push(
        `이미 main 에 있는 조각은 고치거나 지우지 않는다. 버전 PR 이 반영한다: ${path}`,
      );
      continue;
    }
    const fragment = parseFragmentPath(path);
    if (!fragment) {
      errors.push(
        `조각 이름은 ${CHANGES_DIR}<폴더>/<이름>.<major|minor|patch>.md 여야 한다: ${path}`,
      );
      continue;
    }
    if (!plugins.some((plugin) => plugin.key === fragment.key)) {
      errors.push(
        `조각 폴더 ${fragment.key} 에 맞는 플러그인이 없다. connectors/ 아래 플러그인 폴더 이름을 쓴다: ${path}`,
      );
      continue;
    }
    const body = sources.readCurrent(path);
    if (body === null) continue;
    try {
      fragmentLines(body);
    } catch (error) {
      errors.push(
        `${error instanceof Error ? error.message : String(error)}: ${path}`,
      );
    }
  }
  return errors;
}

/** 옛 자리에 남은 파일마다 새 자리를 알려 주는 실패 문구다. 버전 봇이 그 자리를 읽지 않아 조용히 빠진다. */
function misplacedFragments(paths: readonly string[]): string[] {
  return paths.map(
    (path) =>
      `바뀐 점 조각은 ${CHANGES_DIR}<폴더>/ 에 둔다. ${path} 를 ${CHANGES_DIR}${path.slice(OLD_CHANGES_DIR.length)} 로 옮긴다`,
  );
}

/** 옛 자리의 조각을 내용 그대로 새 자리로 옮긴 것이다. 위 문구를 따른 PR 이 통과하게 더한 조각으로 세지 않는다. */
function isMoved(path: string, sources: Sources): boolean {
  const old = OLD_CHANGES_DIR + path.slice(CHANGES_DIR.length);
  const body = sources.readBase(old);
  return (
    body !== null &&
    sources.readCurrent(old) === null &&
    sources.readCurrent(path) === body
  );
}

/** 일반 PR 의 실패 문구 목록이다. 비면 통과다. */
export function checkPluginVersions(
  plugins: Plugin[],
  changed: string[],
  sources: Sources,
): string[] {
  const errors = checkFragmentFiles(plugins, changed, sources);
  for (const plugin of plugins) {
    const manifest = `${plugin.root}/${MANIFEST}`;
    const changelog = `${plugin.root}/CHANGELOG.md`;
    const before = manifestVersion(sources.readBase(manifest));
    // 첫 기록 예외: base 에 버전이나 변경 기록이 없던 플러그인은 버전과 첫 항목을 직접 쓴다(설계 DECISION8).
    if (!before || sources.readBase(changelog) === null) continue;
    const currentManifest = sources.readCurrent(manifest);
    if (currentManifest === null) continue;
    const now = manifestVersion(currentManifest);
    if (now !== before) {
      errors.push(
        `${plugin.name} 의 ${MANIFEST} version 이 ${before} 에서 ${now ?? "읽을 수 없는 값"} 으로 바뀌었다. ` +
          `버전은 머지 뒤 버전 PR 이 올린다. 되돌리고 ${CHANGES_DIR}${plugin.key}/ 에 조각을 더한다`,
      );
    }
    if (sources.readCurrent(changelog) !== sources.readBase(changelog)) {
      errors.push(
        `${plugin.name} 의 CHANGELOG.md 를 고쳤다. 바뀐 점은 ${CHANGES_DIR}${plugin.key}/ 의 조각으로 쓰고 버전 PR 이 옮긴다`,
      );
    }
    const added = changed.filter(
      (path) =>
        parseFragmentPath(path)?.key === plugin.key &&
        sources.readBase(path) === null &&
        !isMoved(path, sources),
    );
    const installed = changed.filter((path) => isInstalled(plugin, path));
    if (installed.length > 0 && added.length === 0) {
      errors.push(
        `${plugin.name} 의 설치되는 파일이 바뀌었는데 바뀐 점 조각이 없다. ` +
          `${CHANGES_DIR}${plugin.key}/<이름>.<major|minor|patch>.md 에 사용자가 읽을 \`- \` 줄을 쓴다. 바뀐 파일: ${shown(installed)}`,
      );
    }
    if (added.length > 0 && installed.length === 0) {
      errors.push(
        `${plugin.name} 의 설치되는 파일을 바꾸지 않았는데 조각만 더했다: ${shown(added)}`,
      );
    }
  }
  return errors;
}

/** 버전 PR 의 실패 문구 목록이다. order 는 base 의 조각이 main 에 들어온 순서다. */
export function checkVersionPr(
  plugins: Plugin[],
  changed: string[],
  sources: Sources,
  order: readonly string[],
  date: string,
): string[] {
  let expected: Map<string, string | null>;
  try {
    expected = applyFragments(plugins, sources.readBase, order, date);
  } catch (error) {
    return [error instanceof Error ? error.message : String(error)];
  }
  const errors: string[] = [];
  for (const [path, text] of expected) {
    if (sources.readCurrent(path) !== text)
      errors.push(
        `버전 PR 의 변경이 같은 base 의 apply 결과와 다르다: ${path}`,
      );
  }
  // 카탈로그 계약 자료는 버전에서 나오지만 Python producer 가 만들어 여기서 재현하지 않는다.
  const unexpected = changed.filter(
    (path) => !expected.has(path) && path !== CATALOG_FIXTURE,
  );
  if (unexpected.length > 0)
    errors.push(`버전 PR 은 apply 결과만 담아야 한다: ${shown(unexpected)}`);
  return errors;
}

/** 버전 PR 이 쓴 날짜. 바뀐 CHANGELOG.md 의 첫 항목 제목에서 읽는다. */
export function entryDate(plugins: readonly Plugin[], read: Read): string {
  for (const plugin of plugins) {
    const match = /^## \S+ - (\d{4}-\d{2}-\d{2})$/m.exec(
      read(`${plugin.root}/CHANGELOG.md`) ?? "",
    );
    if (match) return match[1];
  }
  return new Date().toISOString().slice(0, 10);
}

function git(cwd: string, args: string[]): string {
  return execFileSync("git", args, {
    cwd,
    encoding: "utf8",
    maxBuffer: 64 * 1024 * 1024,
  });
}

export type PullRequest = { headRef?: string; author?: string; bot?: string };

export function run(
  cwd: string,
  base: string,
  pull: PullRequest = {},
): string[] {
  const point = git(cwd, ["merge-base", base, "HEAD"]).trim();
  const changed = [
    ...git(cwd, ["diff", "--name-only", "--no-renames", "-z", point]).split(
      "\0",
    ),
    ...git(cwd, ["ls-files", "--others", "--exclude-standard", "-z"]).split(
      "\0",
    ),
  ].filter(Boolean);
  const readBase: Read = (path) => {
    try {
      return execFileSync("git", ["show", `${point}:${path}`], {
        cwd,
        encoding: "utf8",
        stdio: ["ignore", "pipe", "ignore"],
      });
    } catch {
      return null;
    }
  };
  const readCurrent: Read = (path) =>
    existsSync(join(cwd, path)) ? readFileSync(join(cwd, path), "utf8") : null;
  const plugins = repositoryPlugins(cwd);
  // 바뀐 파일만이 아니라 남아 있는 파일을 모두 본다. main 에 들어간 것도 잡는다.
  const misplaced = misplacedFragments(
    git(cwd, [
      "ls-files",
      "--cached",
      "--others",
      "--exclude-standard",
      "-z",
      "--",
      OLD_CHANGES_DIR,
    ])
      .split("\0")
      .filter((path) => path !== "" && existsSync(join(cwd, path))),
  );
  if (pull.headRef !== PLUGIN_VERSION_BRANCH)
    return [
      ...misplaced,
      ...checkPluginVersions(plugins, changed, { readBase, readCurrent }),
    ];
  if (!pull.bot || pull.author !== pull.bot)
    return [`${PLUGIN_VERSION_BRANCH} 브랜치는 버전 봇만 쓴다`];
  const fragments = git(cwd, [
    "ls-tree",
    "-r",
    "--name-only",
    "-z",
    point,
    "--",
    CHANGES_DIR,
  ])
    .split("\0")
    .filter(Boolean);
  const changedPlugins = plugins.filter((plugin) =>
    changed.includes(`${plugin.root}/CHANGELOG.md`),
  );
  return [
    ...misplaced,
    ...checkVersionPr(
      plugins,
      changed,
      { readBase, readCurrent },
      fragmentOrder(point, fragments, cwd),
      entryDate(changedPlugins, readCurrent),
    ),
  ];
}

function option(args: string[], name: string): string | undefined {
  const index = args.indexOf(name);
  const value = index >= 0 ? args[index + 1] : undefined;
  return value && !value.startsWith("--") ? value : undefined;
}

if (import.meta.main) {
  const args = process.argv.slice(2);
  const base = args[0] && !args[0].startsWith("--") ? args[0] : "origin/main";
  try {
    const errors = run(process.cwd(), base, {
      headRef: option(args, "--head-ref"),
      author: option(args, "--author"),
      bot: option(args, "--bot"),
    });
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
