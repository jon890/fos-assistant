// PR 의 변경이 플러그인이나 계약의 버전 줄과 바뀐 점뿐인지 줄마다 본다. ci-paths.mjs 가 부른다.
//
// 브랜치 이름과 작성자는 보지 않는다. 아래에 맞지 않는 줄이나 파일이 하나라도 있으면 false 이고, 그때는 경로 규칙대로 모두 돌린다.
// 이 판정으로 건너뛰는 검사와 까닭은 docs/adr/ADR-20261202-ci-job-selection.md 의 「버전만 바꾼 PR」 이 갖는다.
// 의존 없이 돌고 required job 은 scripts/ci 만 받으므로, 이 폴더 밖을 import 하지 않는다. 버전 봇이 쓰는 꼴과 같은지는 테스트가 실제 apply 로 본다.

/** 바뀐 파일 하나. 없던 쪽은 null 이다. */
export type Change = {
  path: string;
  /** 있던 파일의 종류와 권한이 그대로인지. 지운 파일은 보지 않는다. */
  sameMode: boolean;
  before: string | null;
  after: string | null;
};
/** PR 을 합친 뒤와 앞의 파일 내용. 없으면 null 이다. */
export type Reader = {
  before: (path: string) => string | null;
  after: (path: string) => string | null;
};

/** 플러그인 버전과 바뀐 점을 담는 계약 자료다. backend 테스트가 읽으므로 여기 든 플러그인은 건너뛰지 않는다. */
const CATALOG = "test/resources/connector-argument-catalog.json";
const CONTRACT = "contracts/control-plane/openapi.yaml";
const FRAGMENT =
  /^(?:contracts\/changes|connectors\/changes\/[a-z0-9-]+)\/[a-z0-9._-]+\.(?:major|minor|patch)\.md$/;
const MANIFEST = ".claude-plugin/plugin.json";
const PLUGIN_FILE =
  /^connectors\/([a-z0-9-]+)\/(\.claude-plugin\/plugin\.json|\.codex-plugin\/plugin\.json|plugin\.json|package\.json|src\/server\.ts|CHANGELOG\.md)$/;
/** 버전 PR 이 정의 파일과 함께 올리는 파일이다. */
const SYNCED = [
  ".codex-plugin/plugin.json",
  "plugin.json",
  "package.json",
  "src/server.ts",
];

const JSON_VERSION = /^( {2}"version": ")(\d+\.\d+\.\d+)(",?)$/;
const SERVER_VERSION =
  /^(.*new McpServer\(\{ name: "[a-z0-9-]+", version: ")(\d+\.\d+\.\d+)("\s*\}.*)$/;
const CONTRACT_VERSION = /^( {2}version: )(\d+\.\d+\.\d+)()$/;
const CONTRACT_DESCRIPTION = "  description: |";
const CONTRACT_RECORD = /^ {4}\d+\.\d+\.\d+ 은 .+$/;

const versionLine = (path: string) =>
  path.endsWith(".ts") ? SERVER_VERSION : JSON_VERSION;

/** 버전 줄이 정확히 하나면 그 값이다. */
function versionIn(path: string, text: string | null): string | undefined {
  const found = (text ?? "")
    .split("\n")
    .flatMap((line) => versionLine(path).exec(line)?.[2] ?? []);
  return found.length === 1 ? found[0] : undefined;
}

/** 줄 하나만 다르고 그 줄도 버전 값만 다른지. */
function onlyVersionLine(
  before: readonly string[],
  after: readonly string[],
  pattern: RegExp,
): boolean {
  if (before.length !== after.length) return false;
  const changed = before.flatMap((line, at) => (line === after[at] ? [] : at));
  if (changed.length !== 1) return false;
  const old = pattern.exec(before[changed[0]]);
  const now = pattern.exec(after[changed[0]]);
  return !!old && !!now && old[1] === now[1] && old[3] === now[3];
}

/** 있던 줄은 그대로 두고 한 자리에 줄을 더하기만 했는지. */
function onlyInserted(before: string, after: string): boolean {
  const old = before.split("\n");
  const now = after.split("\n");
  if (now.length <= old.length) return false;
  let head = 0;
  while (head < old.length && old[head] === now[head]) head++;
  const added = now.length - old.length;
  return old.slice(head).every((line, at) => line === now[head + added + at]);
}

/** 설명 줄의 앞과 바로 아래의 기록 줄, 그 뒤로 나눈다. */
function contractParts(text: string) {
  const lines = text.split("\n");
  const at = lines.indexOf(CONTRACT_DESCRIPTION);
  if (at < 0) return undefined;
  let end = at + 1;
  while (end < lines.length && CONTRACT_RECORD.test(lines[end])) end++;
  return {
    head: lines.slice(0, at),
    records: lines.slice(at + 1, end),
    rest: lines.slice(end).join("\n"),
  };
}

/**
 * 계약은 `info.version` 값과 설명 맨 위의 기록 줄만 바뀌었는지. 새 기록은 위에 더하고, 옛 기록은 아래에서부터 지울 수 있다.
 * 버전 PR 이 최근 기록만 남기기 때문이다. 있던 버전의 기록을 고친 것은 버전 PR 이 아니다.
 */
function onlyContractVersion(before: string, after: string): boolean {
  const old = contractParts(before);
  const now = contractParts(after);
  if (!old || !now || old.rest !== now.rest) return false;
  const version = (record: string) => record.trim().split(" ")[0];
  const known = new Set(old.records.map(version));
  const kept = now.records.findIndex((record) => known.has(version(record)));
  const added = kept < 0 ? now.records.length : kept;
  return (
    added > 0 &&
    now.records.slice(added).every((line, at) => line === old.records[at]) &&
    // 버전 줄은 info 안, 설명보다 위에 있다.
    onlyVersionLine(old.head, now.head, CONTRACT_VERSION)
  );
}

/** 버전을 올린 플러그인의 다른 파일도 같은 값으로 올랐는지. 어긋나면 그것을 잡는 테스트까지 모두 돌린다. */
function pluginInStep(plugin: string, read: Reader): boolean {
  const root = `connectors/${plugin}`;
  const manifest = `${root}/${MANIFEST}`;
  const old = versionIn(manifest, read.before(manifest));
  const now = versionIn(manifest, read.after(manifest));
  if (!old || !now || old === now) return false;
  if ((read.after(CATALOG) ?? "").includes(`/${root}/CHANGELOG.md"`))
    return false;
  return SYNCED.map((name) => `${root}/${name}`).every((path) =>
    versionIn(path, read.before(path)) === old
      ? versionIn(path, read.after(path)) === now
      : read.before(path) === read.after(path),
  );
}

/** 바뀐 것이 버전 줄과 바뀐 점뿐이고 버전이 하나라도 올랐는지. */
export function versionOnly(changes: readonly Change[], read: Reader): boolean {
  const plugins = new Set<string>();
  let contract = false;
  for (const { path, sameMode, before, after } of changes) {
    if (FRAGMENT.test(path)) {
      // 조각은 반영하며 지울 때만이다. 더하거나 고친 조각은 버전 PR 이 아니다.
      if (after !== null) return false;
      continue;
    }
    if (before === null || after === null || !sameMode) return false;
    const [, plugin, file] = PLUGIN_FILE.exec(path) ?? [];
    if (path === CONTRACT) {
      if (!onlyContractVersion(before, after)) return false;
      contract = true;
    } else if (file === "CHANGELOG.md") {
      if (!onlyInserted(before, after)) return false;
      plugins.add(plugin);
    } else if (file) {
      const pattern = versionLine(path);
      if (!onlyVersionLine(before.split("\n"), after.split("\n"), pattern))
        return false;
      plugins.add(plugin);
    } else return false;
  }
  return (
    (contract || plugins.size > 0) &&
    [...plugins].every((plugin) => pluginInStep(plugin, read))
  );
}
