// 플러그인 버전 조각 검사를 임시 git 저장소로 경우마다 확인한다(connectors/README.md 의 「버전과 바뀐 점」).
import assert from "node:assert/strict";
import { execFileSync, spawnSync } from "node:child_process";
import { mkdirSync, mkdtempSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { dirname, join } from "node:path";
import test from "node:test";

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

/** base 커밋을 만든 임시 저장소다. `files` 는 base 의 내용이다. */
function repository(files: Record<string, string>) {
  const cwd = mkdtempSync(join(tmpdir(), "plugin-versions-"));
  const git = (...args: string[]) =>
    execFileSync("git", args, { cwd, encoding: "utf8" });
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
    cwd,
    write,
    remove: (path: string) => rmSync(join(cwd, path)),
    commit: () => {
      git("add", "-A");
      git("commit", "-q", "-m", "change");
    },
    git,
    check: (...args: string[]) => {
      const result = spawnSync(process.execPath, [SCRIPT, "base", ...args], {
        cwd,
        encoding: "utf8",
      });
      return { code: result.status, output: result.stdout + result.stderr };
    },
    cleanup: () => rmSync(cwd, { recursive: true, force: true }),
  };
}

const RECORDED = {
  [`${MAIL}/.claude-plugin/plugin.json`]: manifest("mail", "0.1.0"),
  [`${MAIL}/CHANGELOG.md`]:
    "# 바뀐 점\n\n## 0.1.0 - 2026-12-01\n\n- 버전 기록을 시작했어요\n",
  [`${MAIL}/src/server.ts`]: "export {};\n",
  [`${MAIL}/README.md`]: "# 메일\n",
  [`${MAIL}/tests/mail.test.ts`]: "export {};\n",
  [`${CAREER}/plugin/.claude-plugin/plugin.json`]: manifest(
    "fos-career",
    "0.14.1",
  ),
  [`${CAREER}/plugin/CHANGELOG.md`]:
    "# 바뀐 점\n\n## 0.14.1 - 2026-12-01\n\n- 버전 기록을 시작했어요\n",
  [`${CAREER}/scripts/plugin-local/main.ts`]: "export {};\n",
  [`${CAREER}/config/sources.json`]: "{}\n",
  [`${CAREER}/public/question-bank/cs/questions.json`]: "[]\n",
  [`${CAREER}/README.md`]: "# 커리어\n",
};

function withRepository(
  files: Record<string, string>,
  body: (repo: ReturnType<typeof repository>) => void,
) {
  const repo = repository(files);
  try {
    body(repo);
  } finally {
    repo.cleanup();
  }
}

const MAIL_FRAGMENT = "plugin-changes/mail/search.minor.md";
const CAREER_FRAGMENT = "plugin-changes/career/local.patch.md";

test("설치되는 파일을 바꾸고 조각을 더하지 않으면 조각 자리를 알리며 실패한다", () => {
  withRepository(RECORDED, (repo) => {
    repo.write(`${MAIL}/src/server.ts`, "export const changed = 1;\n");
    repo.commit();
    const result = repo.check();
    assert.equal(result.code, 1);
    assert.match(
      result.output,
      /mail 의 설치되는 파일이 바뀌었는데 바뀐 점 조각이 없다/,
    );
    assert.match(result.output, /plugin-changes\/mail\//);
    assert.match(result.output, /connectors\/mail\/src\/server\.ts/);
  });
});

test("커밋하지 않은 작업 트리의 변경과 새 파일도 본다", () => {
  withRepository(RECORDED, (repo) => {
    repo.write(`${MAIL}/skills/mail/SKILL.md`, "# 새 스킬\n");
    assert.equal(repo.check().code, 1);
  });
});

test("설치되는 파일을 바꾸고 조각을 더하면 버전과 CHANGELOG.md 를 그대로 둬도 통과한다", () => {
  withRepository(RECORDED, (repo) => {
    repo.write(`${MAIL}/src/server.ts`, "export const changed = 1;\n");
    repo.write(MAIL_FRAGMENT, "- 보낸 사람으로 메일을 찾을 수 있어요\n");
    repo.commit();
    const result = repo.check();
    assert.equal(result.code, 0, result.output);
  });
});

test("PR 이 버전을 직접 올리면 되돌리고 조각을 쓰라고 실패한다", () => {
  withRepository(RECORDED, (repo) => {
    repo.write(`${MAIL}/src/server.ts`, "export const changed = 1;\n");
    repo.write(MAIL_FRAGMENT, "- 고쳤어요\n");
    repo.write(`${MAIL}/.claude-plugin/plugin.json`, manifest("mail", "0.1.1"));
    repo.commit();
    const result = repo.check();
    assert.equal(result.code, 1);
    assert.match(result.output, /0\.1\.0 에서 0\.1\.1 으로 바뀌었다/);
  });
});

test("PR 이 CHANGELOG.md 를 고치면 실패한다", () => {
  withRepository(RECORDED, (repo) => {
    repo.write(
      `${MAIL}/CHANGELOG.md`,
      "# 바뀐 점\n\n## 0.1.0 - 2026-12-01\n\n- 고쳐 쓴 줄\n",
    );
    repo.commit();
    const result = repo.check();
    assert.equal(result.code, 1);
    assert.match(result.output, /mail 의 CHANGELOG\.md 를 고쳤다/);
  });
});

test("테스트와 README, 플러그인 root 의 docs/ 만 바꾸면 조각 없이 통과한다", () => {
  withRepository(RECORDED, (repo) => {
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
    assert.equal(repo.check().code, 0, repo.check().output);
  });
});

test("설치되는 파일을 바꾸지 않고 조각만 더하면 실패한다", () => {
  withRepository(RECORDED, (repo) => {
    repo.write(MAIL_FRAGMENT, "- 고쳤어요\n");
    repo.commit();
    const result = repo.check();
    assert.equal(result.code, 1);
    assert.match(result.output, /조각만 더했다/);
  });
});

for (const path of [
  `${CAREER}/scripts/plugin-local/main.ts`,
  `${CAREER}/config/sources.json`,
  `${CAREER}/public/question-bank/cs/questions.json`,
]) {
  test(`커리어의 plugin 밖 묶음 입력 ${path} 만 바꿔도 career 폴더의 조각을 요구한다`, () => {
    withRepository(RECORDED, (repo) => {
      repo.write(path, "changed\n");
      repo.commit();
      const result = repo.check();
      assert.equal(result.code, 1);
      assert.match(result.output, /fos-career 의 설치되는 파일이 바뀌었는데/);
      repo.write(CAREER_FRAGMENT, "- 안정성을 고쳤어요\n");
      repo.commit();
      assert.equal(repo.check().code, 0, repo.check().output);
    });
  });
}

for (const [name, path, text, message] of [
  [
    "등급이 없는 이름",
    "plugin-changes/mail/search.md",
    "- 고쳤어요\n",
    /조각 이름은/,
  ],
  [
    "플러그인이 없는 폴더",
    "plugin-changes/notes/search.patch.md",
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
    withRepository(RECORDED, (repo) => {
      repo.write(`${MAIL}/src/server.ts`, "export const changed = 1;\n");
      repo.write(path, text);
      repo.commit();
      const result = repo.check();
      assert.equal(result.code, 1);
      assert.match(result.output, message);
    });
  });
}

test("이미 main 에 있는 조각을 고치면 실패한다", () => {
  withRepository({ ...RECORDED, [MAIL_FRAGMENT]: "- 고쳤어요\n" }, (repo) => {
    repo.write(MAIL_FRAGMENT, "- 다르게 고쳤어요\n");
    repo.commit();
    const result = repo.check();
    assert.equal(result.code, 1);
    assert.match(
      result.output,
      /이미 main 에 있는 조각은 고치거나 지우지 않는다/,
    );
  });
});

test("base 에 CHANGELOG.md 가 없던 플러그인은 첫 기록이라 버전과 첫 항목을 직접 쓴다", () => {
  const before = {
    ...RECORDED,
    [`${MAIL}/.claude-plugin/plugin.json`]: manifest("mail", "1.1.0"),
  };
  delete (before as Record<string, string>)[`${MAIL}/CHANGELOG.md`];
  withRepository(before, (repo) => {
    repo.write(`${MAIL}/src/server.ts`, "export const changed = 1;\n");
    repo.write(`${MAIL}/.claude-plugin/plugin.json`, manifest("mail", "0.1.0"));
    repo.write(
      `${MAIL}/CHANGELOG.md`,
      "# 바뀐 점\n\n## 0.1.0 - 2026-12-02\n\n- 버전 기록을 시작했어요\n",
    );
    repo.commit();
    assert.equal(repo.check().code, 0);
  });
});

test("새 플러그인은 비교하지 않는다", () => {
  withRepository(RECORDED, (repo) => {
    repo.write(
      "connectors/notes/.claude-plugin/plugin.json",
      manifest("notes", "0.1.0"),
    );
    repo.write("connectors/notes/src/server.ts", "export {};\n");
    repo.commit();
    assert.equal(repo.check().code, 0);
  });
});

test("설치되는 파일을 플러그인 밖으로 옮겨도 그 플러그인의 조각을 요구한다", () => {
  withRepository(RECORDED, (repo) => {
    // 내용이 같은 파일을 옮기면 git 은 이름 바꿈으로 읽는다. 옛 경로도 바뀐 파일로 세야 한다.
    repo.write("shared/server.ts", "export {};\n");
    repo.remove(`${MAIL}/src/server.ts`);
    repo.commit();
    const result = repo.check();
    assert.equal(result.code, 1);
    assert.match(
      result.output,
      /mail 의 설치되는 파일이 바뀌었는데 바뀐 점 조각이 없다/,
    );
  });
});

/**
 * PR CI 의 체크아웃을 흉내 낸다. PR 브랜치는 낡은 base(이벤트의 base.sha)에서 갈라졌고,
 * 그 뒤 main 에 버전 PR 이 들어왔다. CI 는 그 main 과 브랜치를 합친 merge 커밋(첫째 부모가 main)을 받는다.
 */
function withStaleBaseMerge(
  body: (repo: ReturnType<typeof repository>) => void,
) {
  withRepository(RECORDED, (repo) => {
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
    body(repo);
  });
}

test("낡은 base 로 비교하면 그 뒤 main 에 들어온 버전 PR 의 변경을 이 PR 의 변경으로 잘못 잡는다(재현)", () => {
  withStaleBaseMerge((repo) => {
    const result = repo.check();
    assert.equal(result.code, 1);
    assert.match(
      result.output,
      /mail 의 .* version 이 0\.1\.0 에서 0\.2\.0 으로 바뀌었다/,
    );
  });
});

test("CI 가 합친 main(merge 커밋의 첫째 부모)과 비교하면 플러그인을 고치지 않은 PR 은 통과한다", () => {
  withStaleBaseMerge((repo) => {
    const result = spawnSync(process.execPath, [SCRIPT, "HEAD^1"], {
      cwd: repo.cwd,
      encoding: "utf8",
    });
    assert.equal(result.status, 0, result.stdout + result.stderr);
  });
});

test("버전 PR 이 만들어진 뒤 main 이 다른 커밋으로 나아가도 merge 커밋의 첫째 부모와 비교하면 통과한다", () => {
  withVersionPr((repo) => {
    repo.git("checkout", "-q", "main");
    repo.write("docs/other.md", "# 다른 변경\n");
    repo.commit();
    repo.git("merge", "-q", "--no-ff", "-m", "merge", "plugin-version");
    const result = spawnSync(process.execPath, [SCRIPT, "HEAD^1", ...BOT], {
      cwd: repo.cwd,
      encoding: "utf8",
    });
    assert.equal(result.status, 0, result.stdout + result.stderr);
  });
});

/** base 에 조각 둘이 차례로 들어온 저장소에서 apply 를 돌린 버전 PR 을 만든다. */
function withVersionPr(body: (repo: ReturnType<typeof repository>) => void) {
  withRepository(RECORDED, (repo) => {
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
    body(repo);
  });
}

const BOT = [
  "--head-ref",
  "plugin-version",
  "--author",
  "version-bot[bot]",
  "--bot",
  "version-bot[bot]",
];

test("버전 PR 은 같은 base 의 apply 결과와 같으면 통과한다", () => {
  withVersionPr((repo) => {
    const result = repo.check(...BOT);
    assert.equal(result.code, 0, result.output);
  });
});

test("버전 PR 이 apply 결과와 다른 줄을 담으면 실패한다", () => {
  withVersionPr((repo) => {
    repo.write(
      `${MAIL}/CHANGELOG.md`,
      "# 바뀐 점\n\n## 0.2.0 - 2026-12-10\n\n- 손으로 바꾼 줄\n",
    );
    repo.write(`${MAIL}/src/server.ts`, "export const sneaked = 1;\n");
    repo.commit();
    const result = repo.check(...BOT);
    assert.equal(result.code, 1);
    assert.match(
      result.output,
      /apply 결과와 다르다: connectors\/mail\/CHANGELOG\.md/,
    );
    assert.match(
      result.output,
      /apply 결과만 담아야 한다: connectors\/mail\/src\/server\.ts/,
    );
  });
});

test("버전 PR 이 버전에서 나오는 연결 카탈로그 계약 자료를 함께 다시 만들어도 통과한다", () => {
  withVersionPr((repo) => {
    repo.write(
      "test/resources/connector-argument-catalog.json",
      '{"connectors": []}\n',
    );
    repo.commit();
    const result = repo.check(...BOT);
    assert.equal(result.code, 0, result.output);
  });
});

test("봇이 아닌 계정이 plugin-version 브랜치로 PR 을 열면 실패한다", () => {
  withVersionPr((repo) => {
    const result = repo.check(
      "--head-ref",
      "plugin-version",
      "--author",
      "someone",
      "--bot",
      "version-bot[bot]",
    );
    assert.equal(result.code, 1);
    assert.match(result.output, /plugin-version 브랜치는 버전 봇만 쓴다/);
  });
});
