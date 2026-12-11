#!/usr/bin/env node
// Claude Code 의 PostToolUse hook 이다. Bash 로 git commit 을 한 뒤 PR 운영 코드 줄 수와 층 섞임을 재고,
// 경고 기준에 가깝거나 서버 쪽(backend, hermes, connectors)과 web 을 함께 크게 바꾸면 다른 층의 남은 일을 다음 PR 로 미루라는 안내를 에이전트에게 보인다.
// 기준과 세는 규칙은 pr-size.mjs 가 갖는다. 이 스크립트는 그 --json 결과만 읽는다.
// commit 을 막지 않는다. 무엇이 실패해도 아무것도 내지 않고 0 으로 끝난다.
// 설정은 저장소 root 의 .claude/settings.json 에 있다.
import { execFileSync, spawnSync } from "node:child_process";
import { readFileSync } from "node:fs";
import { fileURLToPath, pathToFileURL } from "node:url";

export const WARN_RATIO = 0.8;
const SIZE_SCRIPT = fileURLToPath(new URL("./pr-size.mjs", import.meta.url));

// 명령 안에 git commit 이 있는지 본다. `git add . && git commit -m ...`, `git -C dir commit` 도 잡는다.
export function isGitCommit(command) {
  return (
    typeof command === "string" &&
    /(?:^|[\s;&|(])git\s+(?:-[cC]\s+\S+\s+)*commit(?:\s|$)/.test(command)
  );
}

// main 과 분리된 HEAD(branch 가 빈 값)는 재지 않는다.
export function shouldSkip({ branch }) {
  return !branch || branch === "main";
}

// size 는 pr-size.mjs --json 의 결과다. 안내할 것이 없으면 null 이다.
export function advice(size) {
  const production = size.counts.production;
  const max = size.max_lines;
  const mixed = size.warnings.some((warning) => warning.code === "layer_mix");
  const near = production >= max * WARN_RATIO;
  if (!near && !mixed) return null;
  const lines = [];
  if (near)
    lines.push(
      `PR 운영 코드 변경이 ${production}줄로 경고 기준 ${max}줄의 ${Math.round(WARN_RATIO * 100)}% 이상이다(scripts/pr/pr-size.mjs 기준).`,
    );
  if (mixed)
    lines.push(
      `서버 쪽(backend, hermes, connectors) 운영 코드 ${size.layers.server}줄과 web 운영 코드 ${size.layers.web}줄을 함께 바꿨다. PR 은 backend 기능 PR 다음에 web 연동 PR 로 나눈다(AGENTS.md 「머지는 PR 로 한다」).`,
    );
  lines.push(
    "이 PR 이 한 층만 담는지 확인한다. 다른 층의 남은 phase 는 이 PR 에 넣지 말고 계획서 deferred 와 PR 본문 「남은 범위」 로 미루고 코디네이터에게 status 로 알린다. 확인받은 스펙의 PR 단위 안에서 미루는 것이라 사용자에게 묻지 않는다.",
  );
  if (production > max || mixed)
    lines.push(
      "막지는 않는다. 같은 층의 일이라 나누지 않으면 PR 본문에 까닭을 적는다.",
    );
  return lines.join("\n");
}

function run(cmd, args, cwd, timeout) {
  return execFileSync(cmd, args, {
    cwd,
    encoding: "utf8",
    timeout,
    stdio: ["ignore", "pipe", "ignore"],
  }).trim();
}

function currentBranch(cwd) {
  try {
    return run("git", ["symbolic-ref", "--short", "-q", "HEAD"], cwd, 2000);
  } catch {
    return "";
  }
}

function measure(cwd) {
  const base = run("git", ["merge-base", "origin/main", "HEAD"], cwd, 2000);
  const env = { ...process.env };
  for (const key of ["GITHUB_OUTPUT", "GITHUB_STEP_SUMMARY", "GITHUB_ACTIONS"])
    delete env[key];
  const result = spawnSync(
    process.execPath,
    [SIZE_SCRIPT, base, "HEAD", "--json"],
    { cwd, env, encoding: "utf8", timeout: 6000 },
  );
  return JSON.parse(result.stdout);
}

export function main(input) {
  if (!isGitCommit(input?.tool_input?.command)) return null;
  const cwd = input.cwd || process.cwd();
  const branch = currentBranch(cwd);
  if (shouldSkip({ branch })) return null;
  const text = advice(measure(cwd));
  return (
    text && {
      hookSpecificOutput: {
        hookEventName: "PostToolUse",
        additionalContext: text,
      },
    }
  );
}

if (
  process.argv[1] &&
  import.meta.url === pathToFileURL(process.argv[1]).href
) {
  try {
    const output = main(JSON.parse(readFileSync(0, "utf8")));
    if (output) process.stdout.write(JSON.stringify(output));
  } catch {
    // hook 이 실패해도 commit 과 대화를 막지 않는다.
  }
  process.exitCode = 0;
}
