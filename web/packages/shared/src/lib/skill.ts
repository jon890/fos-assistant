import type { components } from "../../build/contracts/control-plane.ts";
/** 스킬 이름 형식이다. 백엔드의 `SkillStore` 가 두는 64자 상한과 같다. `new` 는 백엔드가 따로 거절한다. */
export const SKILL_NAME_PATTERN = /^[a-z0-9][a-z0-9-]{0,63}$/;

/**
 * Hermes 가 가진 스킬까지 포함한 스킬 이름 형식이다. 켜고 끄기처럼 Hermes 기본 스킬도 다루는 경로가 쓴다.
 * Hermes 는 소문자, 숫자, 점, 밑줄, 붙임표로 64자까지 받는다(`hermes/docs/contract/skills.md`). 첫 글자를
 * 영문 소문자나 숫자로 묶어 `.` 과 `..` 같은 이름이 경로에 들어가지 않게 한다. 백엔드 `SkillService` 와 같다.
 */
export const HERMES_SKILL_NAME_PATTERN = /^[a-z0-9][a-z0-9._-]{0,63}$/;

/** 스킬 하나의 호출 수와 마지막 호출 시각이다. 호출이 없으면 `lastInvokedAt` 은 null 이다. */
export type SkillUsageView = components["schemas"]["SkillUsageView"];

/** 스킬 목록의 한 줄이다. `usage` 는 관리하는 사람에게만 온다. */
export type SkillItemView = components["schemas"]["SkillItemView"];

export type SkillListView = components["schemas"]["SkillListView"];

/** 참고 파일의 경로와 UTF-8 바이트 크기다. */
export type SkillFileView = components["schemas"]["SkillFileView"];

/** 올린 스킬 하나다. `body` 는 앞머리를 포함한 `SKILL.md` 원문이다. */
export type SkillDetailView = components["schemas"]["SkillDetailView"];

/**
 * 스킬 묶음 문제의 까닭이다. 백엔드 `SkillPackageReason` 과 같은 값이며 함께 고친다.
 * 받기가 내는 값(`NOT_ZIP` 부터 `UNSAFE_ENTRY`)과 검사, 에이전트 판정이 내는 값이 섞여 있다.
 */
export type SkillPackageReason = components["schemas"]["SkillPackageReason"];

/** 묶음의 파일 하나가 지금 스킬과 견줘 어떻게 바뀌는가다. 백엔드 `SkillPackageChange` 와 같다. */
export type SkillPackageChange = components["schemas"]["SkillPackageChange"];

/** 묶음의 문제 하나다. 묶음 전체의 문제면 `path` 가 null 이다. */
export type SkillPackageProblemView =
  components["schemas"]["SkillPackageProblemView"];

/** 묶음의 파일 하나다. `REMOVED` 면 크기는 지금 스킬의 크기다. */
export type SkillPackageFileView =
  components["schemas"]["SkillPackageFileView"];

/**
 * 스킬 묶음 미리보기다. 문제가 있어도 같은 모양으로 오고, `problems` 가 비어야 올릴 수 있다.
 * 앞머리를 읽지 못했으면 `name` 과 `description`, `skillMdHead` 가 null 이다.
 * `baseDigest` 는 같은 이름의 지금 스킬이 있을 때만 차 있고 덮어쓸 때 함께 보낸다.
 */
export type SkillPackagePreviewView =
  components["schemas"]["SkillPackagePreviewView"];

/**
 * 내가 부른 스킬의 호출 이력 한 줄이다. 에이전트와 스킬 이름마다 하나다.
 *
 * <p>`lastConversationId` 는 마지막 호출이 속한 대화의 공개 식별자이고, 그 대화를 지웠으면 null 이다.
 * `agentCode` 는 관리자에게만 오고 그 밖의 사용자에게는 null 이다.
 * 행이 없는 에이전트는 `agentName` 이 null 이다.
 */
export type SkillUsageRow = {
  agentCode: string | null;
  agentName: string | null;
  skillName: string;
  count: number;
  lastInvokedAt: string;
  lastConversationId: string | null;
};

/**
 * 새 스킬의 description 이 넘을 수 없는 글자 수다. Hermes 가 새 스킬을 만들 때 거는 한도다.
 * backend/core/src/main/java/com/bifos/assistant/skill/library/application/SkillService.java 의 같은 이름 상수와 함께 고친다.
 */
export const MAX_NEW_DESCRIPTION_CHARS = 60;

/**
 * description 이 넘을 수 없는 글자 수다. Hermes 가 저장할 때마다 거는 한도다.
 * backend/core/src/main/java/com/bifos/assistant/skill/library/application/SkillService.java 의 같은 이름 상수와 함께 고친다.
 */
export const MAX_DESCRIPTION_CHARS = 1024;

/**
 * 새 스킬의 60자 한도에 견주는 description 글자 수다. 앞뒤 공백을 뺀 뒤 양 끝의 `'` 와 `"` 를 몇 개든 빼고,
 * 이모지가 둘로 세어지지 않게 code point 로 센다. 백엔드 `SkillFrontmatter.indexedDescriptionLength` 와 함께 고친다.
 */
export function indexedDescriptionLength(value: string): number {
  return Array.from(
    value
      .trim()
      .replace(/^['"]+/, "")
      .replace(/['"]+$/, ""),
  ).length;
}

/**
 * 화면이 description 글자 수를 세도 되는 값인지 본다. 여러 줄이면 서버가 값을 이어 붙이고, 백슬래시나 `''` 는
 * YAML 이 따옴표 안에서 한 글자로 줄이며, 여는 따옴표가 남았으면 뒤에 주석이 붙어 따옴표를 못 벗긴 것이다.
 * 이런 값을 화면이 세면 서버보다 많이 세어 저장할 수 있는 값을 막으므로, 세지 않고 서버에 맡긴다.
 */
export function isCountableDescription(
  value: string,
  multiline: boolean,
): boolean {
  return !multiline && !/[\\]|''|^['"]/.test(value);
}

/** 앞머리 뒤의 글이 공백뿐이 아니면 참이다. 백엔드는 본문이 빈 스킬을 거절한다. */
export function hasBodyAfterFrontmatter(rest: string): boolean {
  return rest.trim() !== "";
}
