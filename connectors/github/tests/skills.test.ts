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

test("github 이 이름을 적은 도구는 모두 선언에 있고, 선언한 도구와 오류 코드를 빠짐없이 안내한다", () => {
  const github = read("github");
  const named = new Set(
    [...github.matchAll(/`([a-z]+(?:_[a-z]+)*_github_[a-z_]+)`/g)].map(
      ([, name]) => name!,
    ),
  );
  expect([...named].sort()).toEqual(Object.keys(manifest.tools).sort());
  for (const code of Object.keys(manifest.errors))
    expect(github).toContain(`| \`${code}\` |`);
});

test("프로필은 읽기, 바꿀 줄 보이기, 고치기, 올라간 README 확인의 차례로 하고 커리어의 일은 적지 않는다", () => {
  const github = read("github");
  const section = github.split("## 프로필 README")[1]!.split("\n## ")[0]!;
  const order = [
    "1. `get_github_profile`",
    "2. 사용자가 시킨 곳만",
    "`update_github_profile` 을 한 번 부른다",
    "`verified` 가 참이면",
  ].map((step) => section.indexOf(step));
  expect(order.every((at) => at >= 0)).toBe(true);
  expect(order).toEqual([...order].sort((a, b) => a - b));
  for (const word of ["커리어", "배지", "원고"])
    expect(github).not.toContain(word);
});

test("feedback 은 저장소에 쓸 수 없는 계정에 앱 설치 대신 관리자에게 알리라고 하고, 다시 제안하지 않게 한다", () => {
  const line = feedback
    .split("\n")
    .find((item) => item.includes("`GITHUB_REPO_NOT_ACCESSIBLE`"));
  expect(line).toContain("`GITHUB_PERMISSION_MISSING`");
  expect(line).toContain("관리자에게 직접 알려 달라고");
  expect(line).toContain("다시 제안하지 않는다");
});

test("맡길 일의 예시는 기본 비서에 스킬이 없어도 거절되지 않게 스킬 커맨드 없이 쓴다", () => {
  expect(manifest.use_cases.find(({ id }) => id === "feedback")?.prompt).toBe(
    "비서를 쓰다가 방금 불편했던 점을 이슈로 올려 줘",
  );
  for (const { prompt } of manifest.use_cases)
    expect(prompt.startsWith("/")).toBe(false);
});
