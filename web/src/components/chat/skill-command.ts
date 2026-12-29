// node --test 가 이 파일을 직접 읽으므로 `@/` 별칭 대신 확장자를 붙인 상대 경로로 가져온다.
import {
  SKILL_NAME_PATTERN,
  type SkillListView,
} from "../../../packages/shared/src/lib/skill.ts";

/**
 * 스킬 커맨드의 이름 뒤에 올 수 있는 공백이다. Control Plane(Java) 정규식의 `\s` 와 같은 여섯 글자다.
 *
 * <p>JavaScript 의 `\s` 는 전각 공백과 NBSP 같은 유니코드 공백까지 받는다. 그대로 쓰면 Control Plane 이 커맨드로
 * 보지 않는 글에 칩이 붙고 `/` 목록이 닫혀 둘이 어긋난다.
 */
const COMMAND_SPACE = /[ \t\n\v\f\r]/;
/** 울타리를 친 코드 블록과, 네 칸 이상이나 탭으로 들여 쓴 줄이다. Control Plane 의 `SkillCommand` 와 같다. */
const CODE =
  /(?:^|(?<=[\r\n]))[ \t]{0,3}(`{3,}|~{3,})[^\r\n]*(?:\r\n|[\r\n]|$)[\s\S]*?(?:(?:^|(?<=[\r\n]))[ \t]{0,3}\1[`~]*[ \t]*(?=[\r\n]|$)|(?![\s\S]))|(?:^|(?<=[\r\n]))(?: {4}| {0,3}\t)[^\r\n]*/g;

/**
 * 커맨드로 부를 수 있는 이름이다. `skills` toolset 이 꺼져 있으면 없다.
 *
 * <p>Hermes 기본 스킬에는 점이나 밑줄이 든 이름이 있다. Control Plane 은 그 이름을 커맨드로 보지 않으므로 뺀다.
 */
export function commandSkillNames(list: SkillListView): string[] {
  if (!list.skillsToolsetEnabled) return [];
  return list.skills
    .filter((skill) => skill.enabled && SKILL_NAME_PATTERN.test(skill.name))
    .map((skill) => skill.name);
}

/** Control Plane 과 같은 이름 경계에서, 코드 블록 밖의 첫 켜진 스킬을 찾는다. */
export function findAppliedSkill(text: string, names: readonly string[]) {
  const pattern =
    /(?:^|(?<=[ \t\n\v\f\r]))\/([a-z0-9][a-z0-9-]{0,63})(?=[ \t\n\v\f\r]|$)(?! · )/g;
  for (const match of text.matchAll(pattern)) {
    const name = match[1]!;
    if (!names.includes(name) || inCodeBlock(text, match.index)) continue;
    return { name, start: match.index, end: match.index + match[0].length };
  }
  return null;
}

/**
 * 서버가 적용한 스킬 이름이 적힌 말풍선과 그 안의 자리다. 서버의 `SkillScope` 와 같은 글에서 찾는다. 단추가 넣은 글은 건너뛰고, 질문 카드의 답은
 * 메시지의 맨 앞일 때 첫 글자만 보고, 코드 블록은 글마다 따로 본다.
 */
export function findSkillBubble(
  bubbles: readonly {
    text: string;
    pressed?: boolean;
    cardAnswer?: boolean;
  }[],
  name: string,
) {
  for (const [index, bubble] of bubbles.entries()) {
    if (bubble.pressed || (bubble.cardAnswer && index > 0)) continue;
    const found = findAppliedSkill(bubble.text, [name]);
    if (found && (!bubble.cardAnswer || found.start === 0))
      return { ...found, index };
  }
  return null;
}

/**
 * 답이 시작될 때 받은 스킬 이름을 그 답이 답하는 질문 줄에 붙인다. 이력을 다시 읽기 전에도 스킬 표시가 보인다. 답에 끼웠던 글만 넘어와 연
 * 차례는 이력에서도 표시하지 않으므로 그대로 둔다.
 */
export function withAppliedSkill<
  T extends { role: string; steer?: unknown; appliedSkillName?: string | null },
>(turns: T[], name: string): T[] {
  const at = turns.findLastIndex((turn) => turn.role === "USER");
  if (at < 0 || turns[at]!.steer) return turns;
  return turns.with(at, { ...turns[at]!, appliedSkillName: name });
}

function inCodeBlock(text: string, offset: number): boolean {
  for (const block of text.matchAll(CODE)) {
    const end = block.index + block[0].length;
    if (offset >= block.index && offset <= end) return true;
  }
  return false;
}

/** 커서가 속한 슬래시 낱말의 전체 범위와 커서 앞 검색어다. */
export function findSkillQuery(value: string, caret: number) {
  let start = caret;
  while (start > 0 && !COMMAND_SPACE.test(value.charAt(start - 1))) start--;
  if (
    caret <= start ||
    value.charAt(start) !== "/" ||
    inCodeBlock(value, start)
  )
    return null;
  let end = caret;
  while (end < value.length && !COMMAND_SPACE.test(value.charAt(end))) end++;
  const token = value.slice(start + 1, end);
  if (/[\/\x60]/.test(token)) return null;
  return { start, end, query: value.slice(start + 1, caret) };
}

/** 이름에 `query` 가 들어 있는 스킬이다. 빈 `query` 는 전부다 */
export function filterSkillNames(names: string[], query: string): string[] {
  const needle = query.toLowerCase();
  return names.filter((name) => name.includes(needle));
}

/** 커맨드로 부를 수 있는 스킬마다의 설명이다. `/` 목록이 이름 아래 한 줄로 보인다 */
export function commandSkillDescriptions(
  list: SkillListView,
): Record<string, string> {
  return Object.fromEntries(
    list.skills.map((skill) => [skill.name, skill.description ?? ""]),
  );
}

/**
 * 목록 줄에 보일 설명 한 줄이다. 줄바꿈과 겹친 공백을 한 칸으로 줄인다. 길면 화면이 말줄임으로 자른다.
 */
export function skillDescriptionLine(description: string | undefined): string {
  return (description ?? "").replace(/\s+/g, " ").trim();
}

/** 고른 이름으로 낱말만 바꾸고 공백이나 줄바꿈 뒤에 커서를 둔다. */
export function withSkillCommand(
  value: string,
  token: { start: number; end: number },
  name: string,
): { value: string; caret: number } {
  const after = value.slice(token.end);
  const command = value.slice(0, token.start) + `/${name}`;
  const suffix = after || " ";
  return {
    value: command + suffix,
    caret: command.length + (suffix.startsWith("\r\n") ? 2 : 1),
  };
}

export function skillOptionId(listId: string, index: number): string {
  return `${listId}-option-${index}`;
}

/** 맡길 수 있는 전문 에이전트와 그 켜진 스킬이다. Control Plane 의 목록 API 가 준다(docs/features/chat/assistant-hub/spec.md 의 REQ10). */
export type SkillDelegationTarget = {
  agentCode: string;
  agentName: string;
  skills: string[];
  /** 스킬 이름마다의 설명이다. 설명이 없는 스킬은 목록에 이름만 보인다 */
  skillDescriptions: Record<string, string>;
};

/**
 * `/` 목록에 비서 스킬 뒤로 붙일 「에이전트 이름 · 스킬」 이다. 고르면 입력창에 `/에이전트 이름 · 스킬 ` 이 들어간다.
 * 예약 작업 지시의 꼴과 같다.
 */
export function delegationLabels(
  targets: readonly SkillDelegationTarget[],
): string[] {
  return targets.flatMap((target) =>
    target.skills.map((skill) => `${target.agentName} · ${skill}`),
  );
}

/** 「에이전트 이름 · 스킬」 항목마다의 스킬 설명이다 */
export function delegationDescriptions(
  targets: readonly SkillDelegationTarget[],
): Record<string, string> {
  return Object.fromEntries(
    targets.flatMap((target) =>
      target.skills.map((skill) => [
        `${target.agentName} · ${skill}`,
        target.skillDescriptions[skill] ?? "",
      ]),
    ),
  );
}

/** Control Plane 의 `DelegatedSkillCommand` 판별식과 같다. 이름에 줄바꿈과 가운뎃점이 없다. */
const DELEGATED_PATTERN =
  /^\/([^\n·]+?) · ([a-z0-9][a-z0-9-]{0,63})([ \t\n\v\f\r]|$)/;

/**
 * 글이 목록에 있는 「에이전트 · 스킬」 로 시작하면 맡을 에이전트를 돌려준다. 아니면 null 이고 보통 보내기로 간다.
 *
 * <p>Control Plane 이 이름이 겹치거나 이 꼴로 다시 읽히지 않는 에이전트를 목록에서 빼므로, 글 하나는 에이전트 하나로 정해진다.
 */
export function delegatedTargetOf(
  text: string,
  targets: readonly SkillDelegationTarget[],
): SkillDelegationTarget | null {
  const match = DELEGATED_PATTERN.exec(text);
  if (!match) return null;
  const name = match[1]!.trim();
  const skill = match[2]!;
  return (
    targets.find(
      (target) => target.agentName === name && target.skills.includes(skill),
    ) ?? null
  );
}
