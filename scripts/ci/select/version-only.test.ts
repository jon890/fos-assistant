import assert from "node:assert/strict";
import { existsSync, readFileSync } from "node:fs";
import test from "node:test";
import {
  applyFragments,
  CATALOG_FIXTURE,
  repositoryPlugins,
} from "../../checks/plugins/plugin-changes.ts";
import {
  applyEntry,
  applyTree,
  ENTRY_FILE,
  KEPT_RECORDS,
  readRecordLines,
} from "../../contracts/changes.ts";
import { versionOnly, type Change } from "./version-only.ts";

const now = (path: string) =>
  existsSync(path) ? readFileSync(path, "utf8") : null;
/** 지금 저장소를 base 로 두고 바뀐 내용만 바꿔 판정한다. 값이 null 이면 지운 파일이다. */
function judge(
  edits: Record<string, string | null>,
  base: Record<string, string | null> = {},
  modes: Record<string, boolean> = {},
): boolean {
  const before = (path: string) => (path in base ? base[path] : now(path));
  const after = (path: string) => (path in edits ? edits[path] : before(path));
  const changes: Change[] = Object.keys(edits).map((path) => ({
    path,
    sameMode: modes[path] ?? true,
    before: before(path),
    after: after(path),
  }));
  return versionOnly(changes, { before, after });
}

const plugins = repositoryPlugins(process.cwd());
const inCatalog = (key: string) =>
  now(CATALOG_FIXTURE)!.includes(`connectors/${key}/CHANGELOG.md`);
/** 버전 봇이 부르는 함수로 플러그인 하나의 버전 PR 을 만든다. */
function pluginPull(key: string) {
  const fragments: Record<string, string> = {
    [`connectors/changes/${key}/one.minor.md`]: "- 하나를 바꿨다\n",
    [`connectors/changes/${key}/two.patch.md`]:
      "- 둘을 고쳤다\n- 셋도 고쳤다\n",
  };
  const edits = Object.fromEntries(
    applyFragments(
      plugins,
      (path) => fragments[path] ?? now(path),
      Object.keys(fragments),
      "2026-12-27",
    ),
  );
  return { edits, fragments };
}
const career = pluginPull("career");
const CAREER = "connectors/career";

test("버전 봇이 실제로 만드는 플러그인 변경은 버전만 바뀐 것으로 보고, 계약 자료에 든 플러그인은 모두 돌린다", () => {
  assert.ok(plugins.some(({ key }) => inCatalog(key)));
  assert.ok(plugins.some(({ key }) => !inCatalog(key)));
  for (const { key } of plugins) {
    const { edits, fragments } = pluginPull(key);
    assert.equal(judge(edits, fragments), !inCatalog(key), key);
  }
  // 커리어는 package.json 과 MCP 서버의 버전도 함께 오른다.
  assert.ok(`${CAREER}/package.json` in career.edits);
  assert.ok(`${CAREER}/src/server.ts` in career.edits);
  // 계약 자료까지 다시 만든 PR 은 backend 테스트가 읽는 파일을 바꾼 것이다.
  assert.equal(
    judge(
      { ...career.edits, [CATALOG_FIXTURE]: "{}\n" },
      { ...career.fragments },
    ),
    false,
  );
});

test("플러그인 버전 PR 에 다른 줄이나 파일이 하나라도 섞이면 버전만 바뀐 것이 아니다", () => {
  const server = `${CAREER}/src/server.ts`;
  const manifest = `${CAREER}/.claude-plugin/plugin.json`;
  const pack = `${CAREER}/package.json`;
  const changelog = `${CAREER}/CHANGELOG.md`;
  const text = (path: string) => career.edits[path]!;
  const mixed: Record<string, Record<string, string | null>> = {
    "서버 코드 한 줄": { [server]: `${text(server)}// 한 줄\n` },
    "서버 이름": {
      [server]: text(server).replace('name: "fos-career"', 'name: "other"'),
    },
    "정의 파일의 설명": {
      [manifest]: text(manifest).replace(
        '"description": "',
        '"description": "새 ',
      ),
    },
    "버전이 아닌 값": {
      [manifest]: text(manifest).replace(
        /"version": ".+"/,
        '"version": "next"',
      ),
    },
    "의존 버전": {
      [pack]: text(pack).replace(/"\^?\d+\.\d+\.\d+"$/m, '"9.9.9"'),
    },
    "package.json 만 옛 버전": { [pack]: now(pack) },
    "MCP 서버만 옛 버전": { [server]: now(server) },
    "바뀐 점의 옛 줄": {
      [changelog]: text(changelog).replace("# ", "# 고친 "),
    },
    "지운 바뀐 점": { [changelog]: null },
    "더한 조각": { "connectors/changes/career/new.patch.md": "- 새 줄\n" },
    "다른 플러그인 파일": { [`${CAREER}/src/github.ts`]: "x\n" },
    "선언 파일": { [`${CAREER}/assistant.json`]: "{}\n" },
    "백엔드 파일": { "backend/build.gradle.kts": "x\n" },
    문서: { "docs/prd.md": "x\n" },
  };
  for (const [name, extra] of Object.entries(mixed)) {
    for (const [path, value] of Object.entries(extra))
      if (path in career.edits)
        assert.notEqual(value, career.edits[path], `${name} 의 견본이 같다`);
    assert.equal(
      judge({ ...career.edits, ...extra }, career.fragments),
      false,
      name,
    );
  }
  assert.equal(
    judge(career.edits, career.fragments, { [manifest]: false }),
    false,
    "권한이 바뀐 파일",
  );
  // 버전을 올리지 않고 바뀐 점만 더하거나 조각만 지운 PR, 빈 목록도 아니다.
  assert.equal(judge({ [changelog]: text(changelog) }), false);
  assert.equal(
    judge({ "connectors/changes/career/one.minor.md": null }, career.fragments),
    false,
  );
  assert.equal(judge({}), false);
});

test("계약은 버전 값과 설명 맨 위의 기록 줄, 지운 조각만 바뀌었을 때만 버전만 바뀐 것이다", () => {
  const entry = now(ENTRY_FILE)!;
  const fragment = "contracts/changes/one.minor.md";
  const base = { [fragment]: "하나를 더한다.\n" };
  const bumped = applyEntry(
    applyEntry(entry, "minor", "하나를 더한다."),
    "patch",
    "둘을 고친다.",
  );
  const pull = (text: string) =>
    judge({ [ENTRY_FILE]: text, [fragment]: null }, base);
  assert.equal(pull(bumped), true);
  const lines = bumped.split("\n");
  const at = lines.indexOf("  description: |");
  const edit = (change: (lines: string[]) => void) => {
    const copy = [...lines];
    change(copy);
    return copy.join("\n");
  };
  for (const [name, text] of Object.entries({
    "경로 줄": `${bumped}  /api/v1/new: {}\n`,
    제목: bumped.replace("  title: ", "  title: 새 "),
    "옛 기록 줄": edit((copy) => (copy[at + 3] += " 고침")),
    "기록이 아닌 설명 줄": edit((copy) => (copy[at + 1] = "    그냥 글")),
    "다른 자리에 넣은 기록 줄": edit((copy) =>
      copy.splice(at + 5, 0, ...copy.splice(at + 1, 1)),
    ),
    "버전 값 없이 기록 줄만": bumped.replace(
      /^ {2}version: .+$/m,
      /^ {2}version: .+$/m.exec(entry)![0],
    ),
    "버전 값만": entry.replace(/^ {2}version: .+$/m, "  version: 999.0.0"),
  }))
    assert.equal(pull(text), false, name);
  // 다른 계약 파일이나 고친 조각이 섞여도 아니다.
  for (const extra of [
    { "contracts/README.md": "x\n" },
    { "contracts/.redocly.yaml": "x\n" },
    { "contracts/changes/two.patch.md": "둘.\n" },
  ])
    assert.equal(judge({ [ENTRY_FILE]: bumped, ...extra }, base), false);
});

test("버전 봇이 최근 기록만 남기고 옛 기록을 아래에서부터 지워도 계약은 버전만 바뀐 것이고, 가운데 기록을 지우면 아니다", () => {
  const fragment = "contracts/changes/one.minor.md";
  const base = { [fragment]: "하나를 더한다.\n" };
  // 옛 기록이 남기는 수보다 많은 계약이다
  let entry = now(ENTRY_FILE)!;
  for (let at = 0; at < KEPT_RECORDS + 2; at++)
    entry = applyEntry(entry, "patch", `${at} 을 고친다.`);
  const bumped = applyTree(
    new Map([[ENTRY_FILE, entry], ...Object.entries(base)]),
    [fragment],
  ).get(ENTRY_FILE)!;
  assert.equal(readRecordLines(bumped).length, KEPT_RECORDS);
  const pull = (text: string) =>
    judge(
      { [ENTRY_FILE]: text, [fragment]: null },
      { ...base, [ENTRY_FILE]: entry },
    );
  assert.equal(pull(bumped), true);
  const third = readRecordLines(bumped)[2];
  assert.equal(pull(bumped.replace(`${third}\n`, "")), false);
});
