// 플러그인 버전 올림 검사를 임시 git 저장소로 경우마다 확인한다(docs/features/connectors/plugin-version/design.md 의 「검증 전략」 REQ3).
import assert from "node:assert/strict";
import { execFileSync, spawnSync } from "node:child_process";
import { mkdirSync, mkdtempSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { dirname, join } from "node:path";
import test from "node:test";

const SCRIPT = join(import.meta.dirname, "check-plugin-versions.ts");
const MAIL = "connectors/mail";
const CAREER = "connectors/career";

function manifest(name: string, version?: string): string {
  return JSON.stringify({ name, ...(version ? { version } : {}), skills: "./skills" }, null, 2) + "\n";
}

/** base 커밋을 만든 임시 저장소다. `files` 는 base 의 내용이다. */
function repository(files: Record<string, string>) {
  const cwd = mkdtempSync(join(tmpdir(), "plugin-versions-"));
  const git = (...args: string[]) => execFileSync("git", args, { cwd, encoding: "utf8" });
  git("init", "-q", "-b", "main");
  git("config", "user.email", "test@example.com");
  git("config", "user.name", "test");
  const write = (path: string, text: string) => {
    mkdirSync(dirname(join(cwd, path)), { recursive: true });
    writeFileSync(join(cwd, path), text);
  };
  for (const [path, text] of Object.entries(files)) write(path, text);
  git("add", "-A");
  git("commit", "-q", "-m", "base");
  git("branch", "base");
  return {
    write,
    remove: (path: string) => rmSync(join(cwd, path)),
    commit: () => {
      git("add", "-A");
      git("commit", "-q", "-m", "change");
    },
    check: () => {
      const result = spawnSync(process.execPath, [SCRIPT, "base"], { cwd, encoding: "utf8" });
      return { code: result.status, output: result.stdout + result.stderr };
    },
    cleanup: () => rmSync(cwd, { recursive: true, force: true }),
  };
}

const RECORDED = {
  [`${MAIL}/.claude-plugin/plugin.json`]: manifest("mail", "0.1.0"),
  [`${MAIL}/CHANGELOG.md`]: "# 바뀐 점\n\n## 0.1.0 - 2026-12-01\n\n- 버전 기록을 시작했어요\n",
  [`${MAIL}/src/server.ts`]: "export {};\n",
  [`${MAIL}/README.md`]: "# 메일\n",
  [`${MAIL}/tests/mail.test.ts`]: "export {};\n",
  [`${CAREER}/plugin/.claude-plugin/plugin.json`]: manifest("fos-career", "0.14.1"),
  [`${CAREER}/plugin/CHANGELOG.md`]: "# 바뀐 점\n\n## 0.14.1 - 2026-12-01\n\n- 버전 기록을 시작했어요\n",
  [`${CAREER}/scripts/plugin-local/main.ts`]: "export {};\n",
  [`${CAREER}/config/sources.json`]: "{}\n",
  [`${CAREER}/public/question-bank/cs/questions.json`]: "[]\n",
  [`${CAREER}/README.md`]: "# 커리어\n",
};

function withRepository(files: Record<string, string>, body: (repo: ReturnType<typeof repository>) => void) {
  const repo = repository(files);
  try {
    body(repo);
  } finally {
    repo.cleanup();
  }
}

test("설치되는 파일만 바꾸고 버전을 그대로 두면 플러그인 이름을 알리며 실패한다", () => {
  withRepository(RECORDED, (repo) => {
    repo.write(`${MAIL}/src/server.ts`, "export const changed = 1;\n");
    repo.commit();
    const result = repo.check();
    assert.equal(result.code, 1);
    assert.match(result.output, /mail 의 설치되는 파일이 바뀌었는데 버전이 그대로다/);
    assert.match(result.output, /connectors\/mail\/src\/server\.ts/);
  });
});

test("커밋하지 않은 작업 트리의 변경과 새 파일도 본다", () => {
  withRepository(RECORDED, (repo) => {
    repo.write(`${MAIL}/skills/mail/SKILL.md`, "# 새 스킬\n");
    assert.equal(repo.check().code, 1);
  });
});

test("버전을 올리면 통과한다", () => {
  withRepository(RECORDED, (repo) => {
    repo.write(`${MAIL}/src/server.ts`, "export const changed = 1;\n");
    repo.write(`${MAIL}/.claude-plugin/plugin.json`, manifest("mail", "0.1.1"));
    repo.commit();
    assert.equal(repo.check().code, 0);
  });
});

test("테스트와 README, CHANGELOG.md, 플러그인 root 의 docs/ 만 바꾸면 통과한다", () => {
  withRepository(RECORDED, (repo) => {
    repo.write(`${MAIL}/tests/mail.test.ts`, "export const changed = 1;\n");
    repo.write(`${MAIL}/README.md`, "# 메일 설명\n");
    repo.write(`${MAIL}/CHANGELOG.md`, "# 바뀐 점\n\n## 0.1.0 - 2026-12-01\n\n- 고쳐 쓴 줄\n");
    repo.write(`${CAREER}/README.md`, "# 커리어 설명\n");
    repo.write(`${MAIL}/docs/adr/ADR-20261203-mail.md`, "## ADR-20261203 / mail: 결정\n");
    repo.write(`${CAREER}/docs/adr/ADR-20261203-career.md`, "## ADR-20261203 / career: 결정\n");
    repo.commit();
    assert.equal(repo.check().code, 0, repo.check().output);
  });
});

for (const path of [
  `${CAREER}/scripts/plugin-local/main.ts`,
  `${CAREER}/config/sources.json`,
  `${CAREER}/public/question-bank/cs/questions.json`,
]) {
  test(`커리어의 plugin 밖 묶음 입력 ${path} 만 바꿔도 버전 올림을 요구한다`, () => {
    withRepository(RECORDED, (repo) => {
      repo.write(path, "changed\n");
      repo.commit();
      const result = repo.check();
      assert.equal(result.code, 1);
      assert.match(result.output, /fos-career 의 설치되는 파일이 바뀌었는데/);
    });
  });
}

test("버전을 내리면 실패한다", () => {
  withRepository(RECORDED, (repo) => {
    repo.write(`${MAIL}/.claude-plugin/plugin.json`, manifest("mail", "0.0.9"));
    repo.commit();
    const result = repo.check();
    assert.equal(result.code, 1);
    assert.match(result.output, /0\.1\.0 에서 0\.0\.9 로 내려갔다/);
  });
});

test("버전은 글자가 아니라 숫자로 비교한다", () => {
  withRepository(RECORDED, (repo) => {
    repo.write(`${MAIL}/src/server.ts`, "export const changed = 1;\n");
    repo.write(`${MAIL}/.claude-plugin/plugin.json`, manifest("mail", "0.10.0"));
    repo.commit();
    assert.equal(repo.check().code, 0);
  });
});

test("base 에 버전이 있었는데 지금 version 이 없거나 꼴이 틀리면 실패한다", () => {
  for (const changed of [manifest("mail"), JSON.stringify({ name: "mail", version: "1.0" })]) {
    withRepository(RECORDED, (repo) => {
      repo.write(`${MAIL}/.claude-plugin/plugin.json`, changed);
      repo.commit();
      assert.equal(repo.check().code, 1);
    });
  }
});

test("base 에 CHANGELOG.md 가 없던 플러그인은 첫 기록이라 비교하지 않는다", () => {
  const before = { ...RECORDED, [`${MAIL}/.claude-plugin/plugin.json`]: manifest("mail", "1.1.0") };
  delete (before as Record<string, string>)[`${MAIL}/CHANGELOG.md`];
  withRepository(before, (repo) => {
    // 설치되는 파일을 바꾸고 버전을 그대로 둬도, 버전을 내려도 통과한다.
    repo.write(`${MAIL}/src/server.ts`, "export const changed = 1;\n");
    repo.write(`${MAIL}/.claude-plugin/plugin.json`, manifest("mail", "0.1.0"));
    repo.write(`${MAIL}/CHANGELOG.md`, "# 바뀐 점\n\n## 0.1.0 - 2026-12-02\n\n- 버전 기록을 시작했어요\n");
    repo.commit();
    assert.equal(repo.check().code, 0);
  });
});

test("새 플러그인은 비교하지 않는다", () => {
  withRepository(RECORDED, (repo) => {
    repo.write("connectors/notes/.claude-plugin/plugin.json", manifest("notes", "0.1.0"));
    repo.write("connectors/notes/src/server.ts", "export {};\n");
    repo.commit();
    assert.equal(repo.check().code, 0);
  });
});

test("설치되는 파일을 플러그인 밖으로 옮겨도 그 플러그인의 버전 올림을 요구한다", () => {
  withRepository(RECORDED, (repo) => {
    // 내용이 같은 파일을 옮기면 git 은 이름 바꿈으로 읽는다. 옛 경로도 바뀐 파일로 세야 한다.
    repo.write("shared/server.ts", "export {};\n");
    repo.remove(`${MAIL}/src/server.ts`);
    repo.commit();
    const result = repo.check();
    assert.equal(result.code, 1);
    assert.match(result.output, /mail 의 설치되는 파일이 바뀌었는데 버전이 그대로다/);
  });
});
