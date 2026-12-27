import { afterEach, expect, test } from "bun:test";
import { mkdir, mkdtemp, rm, symlink, writeFile } from "node:fs/promises";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { agentSkillProblems, hostOnlyFindings } from "./agent-skills.ts";
import { checkBundle } from "./plugin-check-bundle.ts";

const temporary: string[] = [];
afterEach(async () => {
  for (const root of temporary.splice(0))
    await rm(root, { recursive: true, force: true });
});

async function plugin(files: Record<string, string>) {
  const root = await mkdtemp(join(tmpdir(), "agent-skills-test-"));
  temporary.push(root);
  for (const [name, body] of Object.entries(files)) {
    await mkdir(join(root, name, ".."), { recursive: true });
    await writeFile(join(root, name), body);
  }
  return root;
}

const declared = JSON.stringify({ agent_skills: { path: "./for-agents" } });

test("agent_skills 를 선언하지 않은 플러그인은 검사할 스킬이 없다", async () => {
  const root = await plugin({
    "assistant.json": "{}",
    "agent-skills/sample/SKILL.md": "Claude Code 에서만 돈다.",
  });
  expect(agentSkillProblems(root)).toEqual([]);
});

test("선언한 폴더의 스킬을 모두 읽어 SKILL.md 가 없는 폴더와 참고 문서의 전용 표현을 찾는다", async () => {
  const root = await plugin({
    "assistant.json": declared,
    "for-agents/README.md": "스킬이 아닌 안내다. Claude Code 를 말해도 된다.",
    "for-agents/good/SKILL.md": "`write_file` 로 쓴다.",
    "for-agents/bad/SKILL.md": "맞는 본문이다.",
    "for-agents/bad/references/guide.md": "WebFetch 로 읽는다.",
    "for-agents/empty/notes.md": "본문이 없다.",
  });
  const problems = agentSkillProblems(root).sort();
  expect(problems).toHaveLength(2);
  expect(problems[0]).toStartWith("bad/references/guide.md: ");
  expect(problems[1]).toBe("empty: SKILL.md 가 없다");
});

test("스킬 안의 링크를 거절한다", async () => {
  const root = await plugin({
    "assistant.json": declared,
    "for-agents/sample/SKILL.md": "본문",
  });
  await symlink("SKILL.md", join(root, "for-agents/sample/link.md"));
  expect(() => agentSkillProblems(root)).toThrow("링크는 스킬에 넣지 않는다");
});

test("다른 실행 환경 전용 표현 검사는 실행 환경 문장, 하위 에이전트와 그 환경의 도구 이름을 잡는다", () => {
  for (const text of [
    "이 스킬은 Claude Code 에서만 돈다.",
    "공고마다 하위 에이전트를 띄운다.",
    "WebFetch 로 회사 블로그를 읽는다.",
    "`Write` 도구로 결과 파일을 쓴다.",
    "~/.claude/skills 를 읽는다.",
    "~/.claude 아래를 본다.",
    "Read 도구로 큐를 읽는다.",
    "`Read`/`Write` 도구로 결과를 고친다.",
    "인자는 $ARGUMENTS 로 받는다.",
    "allowed-tools: Bash",
    "${CLAUDE_PLUGIN_DATA} 에 남긴다.",
    "${CLAUDE_PROJECT_DIR} 에서 연다.",
  ])
    expect(hostOnlyFindings("sample.md", text), text).not.toEqual([]);
  expect(
    hostOnlyFindings(
      "sample.md",
      "`write_file` 로 결과 파일을 쓴다. `${CLAUDE_PLUGIN_ROOT}` 는 셸이 푼다.",
    ),
  ).toEqual([]);
});

test("플러그인의 묶음 검사가 비서용 스킬의 문제를 알리고 실패한다", async () => {
  const root = await plugin({
    "assistant.json": declared,
    "for-agents/bad/SKILL.md": "WebFetch 로 읽는다.",
  });
  await expect(checkBundle(root, false)).rejects.toThrow(
    "bad/SKILL.md: 다른 실행 환경 전용 표현이 있다",
  );
});
