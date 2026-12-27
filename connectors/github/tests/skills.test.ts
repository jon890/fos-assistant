/** 플러그인이 설치하는 스킬의 앞머리와, 지침이 이름을 적은 도구가 선언에 있는지 본다. */
import { expect, test } from "bun:test";
import { readFileSync, readdirSync } from "node:fs";
import manifest from "../assistant.json";
import plugin from "../.claude-plugin/plugin.json";

const root = new URL(`../${plugin.skills}/`, import.meta.url);
const names = readdirSync(root).sort();
const read = (name: string) =>
  readFileSync(new URL(`${name}/SKILL.md`, root), "utf8");
const describe = (skill: string) =>
  skill.match(/^description: (.+)$/m)?.[1] ?? "";
const feedback = read("feedback");

test("스킬 둘이 함께 설치되고, 앞머리의 이름이 폴더와 같고 설명이 Hermes 의 상한 안이다", () => {
  expect(names).toEqual(["feedback", "github"]);
  for (const name of names) {
    const skill = read(name);
    expect(skill.match(/^name: (.+)$/m)?.[1]).toBe(name);
    expect(describe(skill).length).toBeGreaterThan(0);
    expect(describe(skill).length).toBeLessThanOrEqual(1024);
  }
});

test("feedback 의 설명은 색인에 보이는 앞 60자 안에서 언제 쓰고 언제 제안하는지 말한다", () => {
  // 잘릴 때 끝 세 글자가 줄임표로 바뀌어도 뜻이 남아야 한다.
  const shown = describe(feedback).slice(0, 57);
  for (const word of ["이슈로 올린다", "막혀", "불편하다고", "한 번 제안한다"])
    expect(shown).toContain(word);
});

test("feedback 이 이름을 적은 도구는 모두 선언에 있고, 두 스킬이 서로를 가리킨다", () => {
  const tools = feedback.match(/`[a-z]+(?:_[a-z]+)*_github_[a-z_]+`/g) ?? [];
  expect(tools.length).toBeGreaterThan(0);
  for (const tool of tools)
    expect(manifest.tools).toHaveProperty(tool.slice(1, -1));
  expect(feedback).toContain("`github` 스킬");
  expect(read("github")).toContain("`feedback` 스킬");
});

test("맡길 일의 예시가 부르는 스킬 커맨드는 이 플러그인의 스킬이다", () => {
  const commands = manifest.use_cases.flatMap(
    ({ prompt }) => prompt.match(/^\/([a-z0-9-]+)(?:\s|$)/)?.[1] ?? [],
  );
  expect(commands).toEqual(["feedback"]);
  expect(names).toContain(commands[0]!);
});
