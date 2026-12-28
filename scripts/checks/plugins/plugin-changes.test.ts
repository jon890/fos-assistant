// 플러그인 바뀐 점 조각을 버전과 CHANGELOG.md 로 반영하는 apply 를 확인한다(connectors/README.md 의 「버전과 바뀐 점」).
import assert from "node:assert/strict";
import { execFileSync } from "node:child_process";
import {
  existsSync,
  mkdirSync,
  mkdtempSync,
  readFileSync,
  rmSync,
  writeFileSync,
} from "node:fs";
import { tmpdir } from "node:os";
import { dirname, join } from "node:path";
import test from "node:test";
import {
  applyFragments,
  bumpVersion,
  CHANGES_DIR,
  fragmentLines,
  insertEntry,
  type Plugin,
  type Read,
} from "./plugin-changes.ts";

const SCRIPT = join(import.meta.dirname, "plugin-changes.ts");
const MAIL: Plugin = { name: "mail", root: "connectors/mail", key: "mail" };
const CAREER: Plugin = {
  name: "fos-career",
  root: "connectors/career",
  key: "career",
};
const CHANGELOG =
  "# 바뀐 점\n\n## 0.1.0 - 2026-12-01\n\n- 버전 기록을 시작했어요\n";

function manifest(name: string, version: string): string {
  return JSON.stringify({ name, version, skills: "./skills" }, null, 2) + "\n";
}

function reader(files: Record<string, string>): Read {
  return (path) => files[path] ?? null;
}

test("조각 자리는 묶음 빌더와 배포 이미지가 읽지 않는 connectors/changes/ 다", () => {
  // 묶음 빌더는 connectors/ 바로 아래 폴더를 reserved-dirs.json 의 것만 빼고 모두 플러그인으로 읽어 assistant.json 이 없으면 빌드가 실패한다.
  assert.equal(CHANGES_DIR, "connectors/changes/");
  const root = join(import.meta.dirname, "../../..");
  const reserved = JSON.parse(
    readFileSync(join(root, "connectors/core/reserved-dirs.json"), "utf8"),
  );
  assert.ok(reserved.repository_only.includes("changes"));
  const ignore = readFileSync(
    join(root, "connectors/Dockerfile.dockerignore"),
    "utf8",
  ).split("\n");
  for (const name of reserved.repository_only)
    assert.ok(ignore.includes(`connectors/${name}`), name);
});

test("조각 줄의 글자 수는 판독기처럼 `- ` 뒤 글을 코드 포인트로 세어 300자까지 받는다", () => {
  assert.deepEqual(fragmentLines(`- ${"가".repeat(300)}\n`), [
    `- ${"가".repeat(300)}`,
  ]);
  assert.deepEqual(fragmentLines(`- ${"😀".repeat(300)}\n`), [
    `- ${"😀".repeat(300)}`,
  ]);
  assert.throws(() => fragmentLines(`- ${"가".repeat(301)}\n`), /300자 이하/);
});

test("등급마다 버전 자리를 하나 올리고 아래 자리는 0 으로 둔다", () => {
  assert.equal(bumpVersion("0.1.9", "patch"), "0.1.10");
  assert.equal(bumpVersion("0.1.9", "minor"), "0.2.0");
  assert.equal(bumpVersion("0.21.3", "major"), "1.0.0");
});

test("새 항목은 머리 뒤, 옛 첫 항목 앞에 빈 줄을 두고 들어간다", () => {
  assert.equal(
    insertEntry(CHANGELOG, "0.2.0", "2026-12-10", ["- 새 줄"]),
    "# 바뀐 점\n\n## 0.2.0 - 2026-12-10\n\n- 새 줄\n\n## 0.1.0 - 2026-12-01\n\n- 버전 기록을 시작했어요\n",
  );
  assert.equal(
    insertEntry("# 바뀐 점\n", "0.1.0", "2026-12-10", ["- 첫 줄"]),
    "# 바뀐 점\n\n## 0.1.0 - 2026-12-10\n\n- 첫 줄\n",
  );
});

test("조각은 들어온 순서대로 한 칸씩 버전을 올리고 항목마다 쓴 뒤 지운다", () => {
  const files = {
    [`${MAIL.root}/.claude-plugin/plugin.json`]: manifest("mail", "0.1.0"),
    [`${MAIL.root}/CHANGELOG.md`]: CHANGELOG,
    "connectors/changes/mail/a.patch.md": "- 고쳤어요\n",
    "connectors/changes/mail/b.minor.md":
      "- 보낸 사람으로 찾을 수 있어요\n- 안정성을 고쳤어요\n",
  };
  const out = applyFragments(
    [MAIL],
    reader(files),
    [
      "connectors/changes/mail/a.patch.md",
      "connectors/changes/mail/b.minor.md",
    ],
    "2026-12-10",
  );
  assert.equal(
    out.get(`${MAIL.root}/.claude-plugin/plugin.json`),
    manifest("mail", "0.2.0"),
  );
  assert.equal(
    out.get(`${MAIL.root}/CHANGELOG.md`),
    "# 바뀐 점\n\n## 0.2.0 - 2026-12-10\n\n- 보낸 사람으로 찾을 수 있어요\n- 안정성을 고쳤어요\n\n" +
      "## 0.1.1 - 2026-12-10\n\n- 고쳤어요\n\n## 0.1.0 - 2026-12-01\n\n- 버전 기록을 시작했어요\n",
  );
  assert.equal(out.get("connectors/changes/mail/a.patch.md"), null);
  assert.equal(out.get("connectors/changes/mail/b.minor.md"), null);
});

test("커리어는 package.json 과 MCP 서버가 알리는 버전도 같은 값으로 올린다", () => {
  const files = {
    [`${CAREER.root}/.claude-plugin/plugin.json`]: manifest(
      "fos-career",
      "0.21.0",
    ),
    [`${CAREER.root}/package.json`]:
      '{\n  "name": "fos-career",\n  "version": "0.21.0"\n}\n',
    [`${CAREER.root}/src/server.ts`]:
      'const server = new McpServer({ name: "fos-career", version: "0.21.0" });\n',
    [`${CAREER.root}/CHANGELOG.md`]: CHANGELOG.replace("0.1.0", "0.21.0"),
    "connectors/changes/career/fix.patch.md": "- 고쳤어요\n",
  };
  const out = applyFragments(
    [MAIL, CAREER],
    reader(files),
    ["connectors/changes/career/fix.patch.md"],
    "2026-12-10",
  );
  assert.equal(
    out.get(`${CAREER.root}/.claude-plugin/plugin.json`),
    manifest("fos-career", "0.21.1"),
  );
  assert.equal(
    out.get(`${CAREER.root}/package.json`),
    '{\n  "name": "fos-career",\n  "version": "0.21.1"\n}\n',
  );
  assert.equal(
    out.get(`${CAREER.root}/src/server.ts`),
    'const server = new McpServer({ name: "fos-career", version: "0.21.1" });\n',
  );
});

test("버전이 다른 package.json 은 정의 파일의 버전을 따라 바꾸지 않는다", () => {
  const files = {
    [`${MAIL.root}/.claude-plugin/plugin.json`]: manifest("mail", "0.1.0"),
    [`${MAIL.root}/package.json`]: '{ "version": "3.0.0" }\n',
    [`${MAIL.root}/CHANGELOG.md`]: CHANGELOG,
    "connectors/changes/mail/a.patch.md": "- 고쳤어요\n",
  };
  const out = applyFragments(
    [MAIL],
    reader(files),
    ["connectors/changes/mail/a.patch.md"],
    "2026-12-10",
  );
  assert.equal(out.has(`${MAIL.root}/package.json`), false);
});

test("꼴이 틀린 조각이나 플러그인이 없는 폴더면 아무것도 쓰지 않고 실패한다", () => {
  const files = {
    [`${MAIL.root}/.claude-plugin/plugin.json`]: manifest("mail", "0.1.0"),
    "connectors/changes/mail/a.patch.md": "고쳤어요\n",
    "connectors/changes/notes/a.patch.md": "- 고쳤어요\n",
  };
  assert.throws(
    () =>
      applyFragments(
        [MAIL],
        reader(files),
        ["connectors/changes/mail/a.patch.md"],
        "2026-12-10",
      ),
    /목록 줄/,
  );
  assert.throws(
    () =>
      applyFragments(
        [MAIL],
        reader(files),
        ["connectors/changes/notes/a.patch.md"],
        "2026-12-10",
      ),
    /플러그인이 없다/,
  );
});

test("apply 명령은 main 에 먼저 들어온 조각을 먼저 반영하고 조각 파일을 지운다", () => {
  const cwd = mkdtempSync(join(tmpdir(), "plugin-changes-"));
  const git = (...args: string[]) =>
    execFileSync("git", args, { cwd, encoding: "utf8" });
  const write = (path: string, text: string) => {
    mkdirSync(dirname(join(cwd, path)), { recursive: true });
    writeFileSync(join(cwd, path), text);
  };
  try {
    git("init", "-q", "-b", "main");
    git("config", "user.email", "test@example.com");
    git("config", "user.name", "test");
    write(`${MAIL.root}/.claude-plugin/plugin.json`, manifest("mail", "0.1.0"));
    write(`${MAIL.root}/CHANGELOG.md`, CHANGELOG);
    git("add", "-A");
    git("commit", "-q", "-m", "base");
    // 이름 순과 들어온 순서가 반대가 되게 z 를 먼저 넣는다.
    write("connectors/changes/mail/z.minor.md", "- 먼저 들어온 줄\n");
    git("add", "-A");
    git("commit", "-q", "-m", "first");
    write("connectors/changes/mail/a.patch.md", "- 나중에 들어온 줄\n");
    git("add", "-A");
    git("commit", "-q", "-m", "second");
    execFileSync(process.execPath, [SCRIPT, "apply", "--date", "2026-12-10"], {
      cwd,
      encoding: "utf8",
    });
    assert.equal(
      JSON.parse(
        readFileSync(
          join(cwd, MAIL.root, ".claude-plugin/plugin.json"),
          "utf8",
        ),
      ).version,
      "0.2.1",
    );
    const changelog = readFileSync(
      join(cwd, MAIL.root, "CHANGELOG.md"),
      "utf8",
    );
    assert.match(
      changelog,
      /^# 바뀐 점\n\n## 0\.2\.1 - 2026-12-10\n\n- 나중에 들어온 줄\n\n## 0\.2\.0 - 2026-12-10\n\n- 먼저 들어온 줄\n/,
    );
    assert.equal(
      existsSync(join(cwd, "connectors/changes/mail/z.minor.md")),
      false,
    );
    assert.equal(
      existsSync(join(cwd, "connectors/changes/mail/a.patch.md")),
      false,
    );
  } finally {
    rmSync(cwd, { recursive: true, force: true });
  }
});
