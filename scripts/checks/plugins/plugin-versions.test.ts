// 플러그인 버전 조각 검사를 임시 git 저장소로 경우마다 확인한다(connectors/README.md 의 「버전과 바뀐 점」).
import assert from "node:assert/strict";
import { execFileSync, spawnSync } from "node:child_process";
import { cpSync, mkdirSync, mkdtempSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { dirname, join } from "node:path";
import test from "node:test";
import { type PullRequest, run } from "./check-plugin-versions.ts";

const SCRIPT = join(import.meta.dirname, "check-plugin-versions.ts");
const APPLY = join(import.meta.dirname, "plugin-changes.ts");
const MAIL = "connectors/mail";
const CAREER = "connectors/career";

function manifest(name: string, version?: string): string {
  return (
    JSON.stringify(
      { name, ...(version ? { version } : {}), skills: "./skills" },
      null,
      2,
    ) + "\n"
  );
}

type Repository = ReturnType<typeof open>;

/** 임시 저장소를 다루는 함수들이다. */
function open(cwd: string) {
  const git = (...args: string[]) =>
    execFileSync("git", args, { cwd, encoding: "utf8" });
  return {
    cwd,
    write: (path: string, text: string) => {
      mkdirSync(dirname(join(cwd, path)), { recursive: true });
      writeFileSync(join(cwd, path), text);
    },
    remove: (path: string) => rmSync(join(cwd, path)),
    commit: () => {
      git("add", "-A");
      git("commit", "-q", "-m", "change");
    },
    git,
    /** 검사 함수를 바로 부른다. 종료 코드와 인자 읽기는 cli 를 쓰는 테스트가 본다. */
    check: (base = "base", pull: PullRequest = {}) => run(cwd, base, pull),
    cli: (...args: string[]) => {
      const result = spawnSync(process.execPath, [SCRIPT, ...args], {
        cwd,
        encoding: "utf8",
      });
      return { code: result.status, output: result.stdout + result.stderr };
    },
  };
}

const temporary = mkdtempSync(join(tmpdir(), "plugin-versions-"));
test.after(() => rmSync(temporary, { recursive: true, force: true }));

/** base 커밋을 만든 임시 저장소다. `files` 는 base 의 내용이다. */
function repository(files: Record<string, string>): Repository {
  const repo = open(mkdtempSync(join(temporary, "repo-")));
  // 빈 template 을 주어 예시 hook 을 만들고 복사하지 않는다.
  repo.git("init", "-q", "-b", "main", "--template=");
  repo.git("config", "user.email", "test@example.com");
  repo.git("config", "user.name", "test");
  repo.git("config", "commit.gpgsign", "false");
  // 커밋 뒤에 git 이 따로 띄우는 자동 정리가 .git/objects 에 임시 파일을 만들고 지워, 그 사이 사본을 뜨면 ENOENT 로 실패한다.
  repo.git("config", "maintenance.auto", "false");
  repo.git("config", "gc.auto", "0");
  for (const [path, text] of Object.entries(files)) repo.write(path, text);
  repo.commit();
  repo.git("branch", "base");
  return repo;
}

/** 처음 부를 때 한 번 만든 저장소의 사본을 준다. 테스트마다 사본을 고치므로 서로 영향을 주지 않는다. */
function copies(build: () => Repository): () => Repository {
  let original: Repository | undefined;
  return () => {
    original ??= build();
    const cwd = mkdtempSync(join(temporary, "copy-"));
    cpSync(original.cwd, cwd, { recursive: true });
    return open(cwd);
  };
}

const RECORDED = {
  [`${MAIL}/.claude-plugin/plugin.json`]: manifest("mail", "0.1.0"),
  [`${MAIL}/CHANGELOG.md`]:
    "# 바뀐 점\n\n## 0.1.0 - 2026-12-01\n\n- 버전 기록을 시작했어요\n",
  [`${MAIL}/src/server.ts`]: "export {};\n",
  [`${MAIL}/README.md`]: "# 메일\n",
  [`${MAIL}/tests/mail.test.ts`]: "export {};\n",
  [`${CAREER}/.claude-plugin/plugin.json`]: manifest("fos-career", "0.14.1"),
  [`${CAREER}/CHANGELOG.md`]:
    "# 바뀐 점\n\n## 0.14.1 - 2026-12-01\n\n- 버전 기록을 시작했어요\n",
  [`${CAREER}/runner/plugin-local/main.ts`]: "export {};\n",
  [`${CAREER}/runner/config/sources.json`]: "{}\n",
  [`${CAREER}/runner/public/question-bank/cs/questions.json`]: "[]\n",
  [`${CAREER}/README.md`]: "# 커리어\n",
};

const recorded = copies(() => repository(RECORDED));

const MAIL_FRAGMENT = "connectors/changes/mail/search.minor.md";
const CAREER_FRAGMENT = "connectors/changes/career/local.patch.md";

test("설치되는 파일을 바꾸고 조각을 더하지 않으면 조각 자리를 알리며 실패한다", () => {
  const repo = recorded();
  repo.write(`${MAIL}/src/server.ts`, "export const changed = 1;\n");
  repo.commit();
  const errors = repo.check();
  assert.match(
    errors.join("\n"),
    /mail 의 설치되는 파일이 바뀌었는데 바뀐 점 조각이 없다/,
  );
  assert.match(errors.join("\n"), /connectors\/changes\/mail\//);
  assert.match(errors.join("\n"), /connectors\/mail\/src\/server\.ts/);
});

test("명령줄은 실패하면 문구와 함께 1로, 통과하면 0으로 끝나고 PR 인자를 읽는다", () => {
  const plain = recorded();
  plain.write(`${MAIL}/src/server.ts`, "export const changed = 1;\n");
  plain.commit();
  const failed = plain.cli("base");
  assert.equal(failed.code, 1);
  assert.match(failed.output, /바뀐 점 조각이 없다/);
  const passed = versionPr().cli(
    "base",
    "--head-ref",
    BOT.headRef!,
    "--author",
    BOT.author!,
    "--bot",
    BOT.bot!,
  );
  assert.equal(passed.code, 0, passed.output);
  assert.match(passed.output, /플러그인 버전 검사 통과/);
});

test("커밋하지 않은 작업 트리의 변경과 새 파일도 본다", () => {
  const repo = recorded();
  repo.write(`${MAIL}/skills/mail/SKILL.md`, "# 새 스킬\n");
  assert.equal(repo.check().length, 1);
});

test("설치되는 파일을 바꾸고 조각을 더하면 버전과 CHANGELOG.md 를 그대로 둬도 통과한다", () => {
  const repo = recorded();
  repo.write(`${MAIL}/src/server.ts`, "export const changed = 1;\n");
  repo.write(MAIL_FRAGMENT, "- 보낸 사람으로 메일을 찾을 수 있어요\n");
  repo.commit();
  const errors = repo.check();
  assert.deepEqual(errors, []);
});

test("PR 이 버전을 직접 올리면 되돌리고 조각을 쓰라고 실패한다", () => {
  const repo = recorded();
  repo.write(`${MAIL}/src/server.ts`, "export const changed = 1;\n");
  repo.write(MAIL_FRAGMENT, "- 고쳤어요\n");
  repo.write(`${MAIL}/.claude-plugin/plugin.json`, manifest("mail", "0.1.1"));
  repo.commit();
  const errors = repo.check();
  assert.match(errors.join("\n"), /0\.1\.0 에서 0\.1\.1 으로 바뀌었다/);
});

test("PR 이 CHANGELOG.md 를 고치면 실패한다", () => {
  const repo = recorded();
  repo.write(
    `${MAIL}/CHANGELOG.md`,
    "# 바뀐 점\n\n## 0.1.0 - 2026-12-01\n\n- 고쳐 쓴 줄\n",
  );
  repo.commit();
  const errors = repo.check();
  assert.match(errors.join("\n"), /mail 의 CHANGELOG\.md 를 고쳤다/);
});

test("테스트와 README, 플러그인 root 의 docs/ 만 바꾸면 조각 없이 통과한다", () => {
  const repo = recorded();
  repo.write(`${MAIL}/tests/mail.test.ts`, "export const changed = 1;\n");
  repo.write(`${MAIL}/README.md`, "# 메일 설명\n");
  repo.write(`${CAREER}/README.md`, "# 커리어 설명\n");
  repo.write(
    `${MAIL}/docs/adr/ADR-20261203-mail.md`,
    "## ADR-20261203 / mail: 결정\n",
  );
  repo.write(
    `${CAREER}/docs/adr/ADR-20261203-career.md`,
    "## ADR-20261203 / career: 결정\n",
  );
  repo.commit();
  assert.deepEqual(repo.check(), []);
});

test("설치되는 파일을 바꾸지 않고 조각만 더하면 실패한다", () => {
  const repo = recorded();
  repo.write(MAIL_FRAGMENT, "- 고쳤어요\n");
  repo.commit();
  const errors = repo.check();
  assert.match(errors.join("\n"), /조각만 더했다/);
});

for (const path of [
  `${CAREER}/runner/plugin-local/main.ts`,
  `${CAREER}/runner/config/sources.json`,
  `${CAREER}/runner/public/question-bank/cs/questions.json`,
]) {
  test(`커리어 실행기의 묶음 입력 ${path} 만 바꿔도 career 폴더의 조각을 요구한다`, () => {
    const repo = recorded();
    repo.write(path, "changed\n");
    repo.commit();
    const errors = repo.check();
    assert.match(errors.join("\n"), /fos-career 의 설치되는 파일이 바뀌었는데/);
    repo.write(CAREER_FRAGMENT, "- 안정성을 고쳤어요\n");
    repo.commit();
    assert.deepEqual(repo.check(), []);
  });
}

for (const [name, path, text, message] of [
  [
    "등급이 없는 이름",
    "connectors/changes/mail/search.md",
    "- 고쳤어요\n",
    /조각 이름은/,
  ],
  [
    "플러그인이 없는 폴더",
    "connectors/changes/notes/search.patch.md",
    "- 고쳤어요\n",
    /notes 에 맞는 플러그인이 없다/,
  ],
  [
    "목록 줄이 아닌 본문",
    MAIL_FRAGMENT,
    "고쳤어요\n",
    /`- ` 로 시작하는 목록 줄/,
  ],
  ["빈 본문", MAIL_FRAGMENT, "\n", /조각 본문이 비었다/],
  ["10줄을 넘는 본문", MAIL_FRAGMENT, "- 줄\n".repeat(11), /10줄 이하/],
  ["300자를 넘는 줄", MAIL_FRAGMENT, `- ${"가".repeat(301)}\n`, /300자 이하/],
  [
    "C1 제어 문자가 든 줄",
    MAIL_FRAGMENT,
    "- 검색\u0085결과를 고쳤어요\n",
    /제어 문자/,
  ],
  [
    "줄 구분 문자가 든 줄",
    MAIL_FRAGMENT,
    "- 검색\u2028결과를 고쳤어요\n",
    /제어 문자/,
  ],
] as const) {
  test(`조각 꼴 검사: ${name}이면 실패한다`, () => {
    const repo = recorded();
    repo.write(`${MAIL}/src/server.ts`, "export const changed = 1;\n");
    repo.write(path, text);
    repo.commit();
    const errors = repo.check();
    assert.match(errors.join("\n"), message);
  });
}

test("이미 main 에 있는 조각을 고치면 실패한다", () => {
  const repo = repository({ ...RECORDED, [MAIL_FRAGMENT]: "- 고쳤어요\n" });
  repo.write(MAIL_FRAGMENT, "- 다르게 고쳤어요\n");
  repo.commit();
  const errors = repo.check();
  assert.match(
    errors.join("\n"),
    /이미 main 에 있는 조각은 고치거나 지우지 않는다/,
  );
});

const OLD_FRAGMENT = "plugin-changes/mail/search.minor.md";

test("옛 자리에 조각을 더하면 새 자리를 알리며 실패한다", () => {
  const repo = recorded();
  repo.write(`${MAIL}/src/server.ts`, "export const changed = 1;\n");
  repo.write(OLD_FRAGMENT, "- 고쳤어요\n");
  repo.commit();
  const errors = repo.check().join("\n");
  assert.ok(
    errors.includes(`${OLD_FRAGMENT} 를 ${MAIL_FRAGMENT} 로 옮긴다`),
    errors,
  );
});

test("main 에 남은 옛 자리의 조각은 그 파일을 건드리지 않는 PR 과 버전 PR 에서도 실패한다", () => {
  const repo = repository({ ...RECORDED, [OLD_FRAGMENT]: "- 고쳤어요\n" });
  repo.write(`${MAIL}/README.md`, "# 메일 설명\n");
  repo.commit();
  for (const pull of [{}, BOT])
    assert.ok(
      repo.check("base", pull).join("\n").includes(`${OLD_FRAGMENT} 를`),
    );
});

test("옛 자리의 조각을 내용 그대로 옮기기만 한 PR 은 통과하고, 내용을 바꿔 옮기면 실패한다", () => {
  const repo = repository({ ...RECORDED, [OLD_FRAGMENT]: "- 고쳤어요\n" });
  repo.remove(OLD_FRAGMENT);
  repo.write(MAIL_FRAGMENT, "- 고쳤어요\n");
  repo.commit();
  assert.deepEqual(repo.check(), []);
  repo.write(MAIL_FRAGMENT, "- 다르게 썼어요\n");
  repo.commit();
  assert.match(repo.check().join("\n"), /조각만 더했다/);
});

test("옮긴 조각은 설치되는 파일을 바꾼 PR 의 조각으로 세지 않는다", () => {
  const repo = repository({ ...RECORDED, [OLD_FRAGMENT]: "- 고쳤어요\n" });
  repo.remove(OLD_FRAGMENT);
  repo.write(MAIL_FRAGMENT, "- 고쳤어요\n");
  repo.write(`${MAIL}/src/server.ts`, "export const changed = 1;\n");
  repo.commit();
  assert.match(repo.check().join("\n"), /바뀐 점 조각이 없다/);
});

test("base 에 CHANGELOG.md 가 없던 플러그인은 첫 기록이라 버전과 첫 항목을 직접 쓴다", () => {
  const before = {
    ...RECORDED,
    [`${MAIL}/.claude-plugin/plugin.json`]: manifest("mail", "1.1.0"),
  };
  delete (before as Record<string, string>)[`${MAIL}/CHANGELOG.md`];
  const repo = repository(before);
  repo.write(`${MAIL}/src/server.ts`, "export const changed = 1;\n");
  repo.write(`${MAIL}/.claude-plugin/plugin.json`, manifest("mail", "0.1.0"));
  repo.write(
    `${MAIL}/CHANGELOG.md`,
    "# 바뀐 점\n\n## 0.1.0 - 2026-12-02\n\n- 버전 기록을 시작했어요\n",
  );
  repo.commit();
  assert.deepEqual(repo.check(), []);
});

test("새 플러그인은 비교하지 않는다", () => {
  const repo = recorded();
  repo.write(
    "connectors/notes/.claude-plugin/plugin.json",
    manifest("notes", "0.1.0"),
  );
  repo.write("connectors/notes/src/server.ts", "export {};\n");
  repo.commit();
  assert.deepEqual(repo.check(), []);
});

test("설치되는 파일을 플러그인 밖으로 옮겨도 그 플러그인의 조각을 요구한다", () => {
  const repo = recorded();
  // 내용이 같은 파일을 옮기면 git 은 이름 바꿈으로 읽는다. 옛 경로도 바뀐 파일로 세야 한다.
  repo.write("shared/server.ts", "export {};\n");
  repo.remove(`${MAIL}/src/server.ts`);
  repo.commit();
  const errors = repo.check();
  assert.match(
    errors.join("\n"),
    /mail 의 설치되는 파일이 바뀌었는데 바뀐 점 조각이 없다/,
  );
});

/**
 * PR CI 의 체크아웃을 흉내 낸다. PR 브랜치는 낡은 base(이벤트의 base.sha)에서 갈라졌고,
 * 그 뒤 main 에 버전 PR 이 들어왔다. CI 는 그 main 과 브랜치를 합친 merge 커밋(첫째 부모가 main)을 받는다.
 */
const staleBaseMerge = copies(() => {
  const repo = recorded();
  repo.git("checkout", "-q", "-b", "feature", "base");
  repo.write(`${MAIL}/README.md`, "# 메일\n\n설명을 고쳤다.\n");
  repo.commit();
  repo.git("checkout", "-q", "main");
  repo.write(`${MAIL}/.claude-plugin/plugin.json`, manifest("mail", "0.2.0"));
  repo.write(
    `${MAIL}/CHANGELOG.md`,
    "# 바뀐 점\n\n## 0.2.0 - 2026-12-10\n\n- 보낸 사람으로 찾을 수 있어요\n\n## 0.1.0 - 2026-12-01\n\n- 버전 기록을 시작했어요\n",
  );
  repo.commit();
  repo.git("merge", "-q", "--no-ff", "-m", "merge", "feature");
  return repo;
});

test("낡은 base 로 비교하면 그 뒤 main 에 들어온 버전 PR 의 변경을 이 PR 의 변경으로 잘못 잡는다(재현)", () => {
  const repo = staleBaseMerge();
  const errors = repo.check();
  assert.match(
    errors.join("\n"),
    /mail 의 .* version 이 0\.1\.0 에서 0\.2\.0 으로 바뀌었다/,
  );
});

test("CI 가 합친 main(merge 커밋의 첫째 부모)과 비교하면 플러그인을 고치지 않은 PR 은 통과한다", () => {
  const repo = staleBaseMerge();
  assert.deepEqual(repo.check("HEAD^1"), []);
});

test("버전 PR 이 만들어진 뒤 main 이 다른 커밋으로 나아가도 merge 커밋의 첫째 부모와 비교하면 통과한다", () => {
  const repo = versionPr();
  repo.git("checkout", "-q", "main");
  repo.write("docs/other.md", "# 다른 변경\n");
  repo.commit();
  repo.git("merge", "-q", "--no-ff", "-m", "merge", "plugin-version");
  assert.deepEqual(repo.check("HEAD^1", BOT), []);
});

/** base 에 조각 둘이 차례로 들어온 저장소에서 apply 를 돌린 버전 PR 이다. */
const versionPr = copies(() => {
  const repo = recorded();
  repo.write(`${MAIL}/src/server.ts`, "export const changed = 1;\n");
  repo.write(MAIL_FRAGMENT, "- 보낸 사람으로 찾을 수 있어요\n");
  repo.commit();
  repo.write(CAREER_FRAGMENT, "- 안정성을 고쳤어요\n");
  repo.commit();
  repo.git("branch", "-f", "base", "HEAD");
  repo.git("checkout", "-q", "-b", "plugin-version");
  execFileSync(process.execPath, [APPLY, "apply", "--date", "2026-12-10"], {
    cwd: repo.cwd,
  });
  repo.commit();
  return repo;
});

const BOT: PullRequest = {
  headRef: "plugin-version",
  author: "version-bot[bot]",
  bot: "version-bot[bot]",
};

test("버전 PR 은 같은 base 의 apply 결과와 같으면 통과한다", () => {
  const repo = versionPr();
  const errors = repo.check("base", BOT);
  assert.deepEqual(errors, []);
});

test("버전 PR 이 apply 결과와 다른 줄을 담으면 실패한다", () => {
  const repo = versionPr();
  repo.write(
    `${MAIL}/CHANGELOG.md`,
    "# 바뀐 점\n\n## 0.2.0 - 2026-12-10\n\n- 손으로 바꾼 줄\n",
  );
  repo.write(`${MAIL}/src/server.ts`, "export const sneaked = 1;\n");
  repo.commit();
  const errors = repo.check("base", BOT);
  assert.match(
    errors.join("\n"),
    /apply 결과와 다르다: connectors\/mail\/CHANGELOG\.md/,
  );
  assert.match(
    errors.join("\n"),
    /apply 결과만 담아야 한다: connectors\/mail\/src\/server\.ts/,
  );
});

test("버전 PR 이 버전에서 나오는 연결 카탈로그 계약 자료를 함께 다시 만들어도 통과한다", () => {
  const repo = versionPr();
  repo.write(
    "test/resources/connector-argument-catalog.json",
    '{"connectors": []}\n',
  );
  repo.commit();
  const errors = repo.check("base", BOT);
  assert.deepEqual(errors, []);
});

test("봇이 아닌 계정이 plugin-version 브랜치로 PR 을 열면 실패한다", () => {
  const repo = versionPr();
  const errors = repo.check("base", { ...BOT, author: "someone" });
  assert.match(errors.join("\n"), /plugin-version 브랜치는 버전 봇만 쓴다/);
});
