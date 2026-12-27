/**
 * `assistant.json` 의 `agent_skills` 가 가리키는 비서용 스킬을 검사한다. 스킬 목록은 그 폴더에서 읽는다.
 *
 * fos-assistant 는 스킬마다 `SKILL.md` 와 `references/`, `templates/` 만 복사하고, 스킬은 에이전트의 셸 실행 공간에서 돈다.
 * 그래서 다른 실행 환경에서만 쓰는 도구나 문장이 스킬에 남으면 에이전트가 없는 도구를 찾다 멈춘다.
 * 플러그인 하나에만 맞는 금지어는 여기 두지 않고 그 플러그인의 테스트가 본다.
 */
import { existsSync, readdirSync, readFileSync } from "node:fs";
import { join, relative, resolve } from "node:path";

/**
 * 다른 실행 환경에서만 쓰는 도구나 문장을 막는 패턴이다. 스킬이 이런 말을 담으면 비서용 표현으로 고쳐 쓴다.
 */
const HOST_ONLY_PATTERNS: readonly RegExp[] = [
  /Claude Code/,
  /하위 에이전트|서브에이전트|subagent/i,
  /\b(WebFetch|WebSearch|AskUserQuestion|TodoWrite|NotebookEdit)\b/,
  // `Read` 도구, Read 도구, `Read`/`Write` 도구 처럼 도구 이름을 나열한 꼴을 모두 잡는다.
  /\b`?(Agent|Task|Skill|Write|Edit|Read|Bash|Grep|Glob)`?(\s*[/,·]\s*`?(Agent|Task|Skill|Write|Edit|Read|Bash|Grep|Glob)`?)*\s*도구/,
  // `${CLAUDE_PLUGIN_ROOT}` 는 실행 공간이 넘기는 env 라 잡지 않는다.
  /\$ARGUMENTS|allowed-tools|CLAUDE_PLUGIN_DATA|CLAUDE_PROJECT_DIR|~\/\.claude\b/,
];

export function hostOnlyFindings(path: string, content: string): string[] {
  return HOST_ONLY_PATTERNS.filter((pattern) => pattern.test(content)).map(
    (pattern) => `${path}: 다른 실행 환경 전용 표현이 있다 ${pattern}`,
  );
}

function filesUnder(directory: string): string[] {
  return readdirSync(directory, { withFileTypes: true })
    .sort((left, right) => left.name.localeCompare(right.name))
    .flatMap((entry) => {
      const path = join(directory, entry.name);
      if (entry.isSymbolicLink())
        throw new Error(`링크는 스킬에 넣지 않는다: ${path}`);
      return entry.isDirectory() ? filesUnder(path) : [path];
    });
}

/** 플러그인 하나의 비서용 스킬에서 빠진 `SKILL.md` 와 다른 실행 환경 전용 표현이다. 비었거나 선언이 없으면 맞다. */
export function agentSkillProblems(pluginRoot: string): string[] {
  const { agent_skills: declared } = JSON.parse(
    readFileSync(join(pluginRoot, "assistant.json"), "utf8"),
  );
  if (declared === undefined) return [];
  const root = resolve(pluginRoot, declared.path);
  return readdirSync(root, { withFileTypes: true })
    .filter((entry) => entry.isDirectory())
    .flatMap(({ name }) => {
      const directory = join(root, name);
      if (!existsSync(join(directory, "SKILL.md")))
        return [`${name}: SKILL.md 가 없다`];
      return filesUnder(directory).flatMap((file) =>
        hostOnlyFindings(
          `${name}/${relative(directory, file)}`,
          readFileSync(file, "utf8"),
        ),
      );
    });
}
