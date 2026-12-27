import { cleanMarkupText } from "../../../lib/text.ts";
import {
  BROAD_CATEGORY_WORDS,
  NON_TARGET_TITLE_KEYWORDS,
  ROLE_QUALIFICATION_HEADING,
  TECH_ROLE_PATTERNS,
} from "./keywords.ts";

// 수집 필터는 넓게 둔다. 기술 직무면 통과시키고, 알려진 비기술 직무와 계약직·인턴만 뺀다.
// 그 사용자에게 맞는 공고인지는 position-recommender 스킬이 「커리어: 역할 선호」 로 고른다.

export function isNonTargetTitle(text: string): boolean {
  // AI Assistant는 공고의 제품명일 수 있다. 다른 비대상 직무 표현은 모두 검사한다.
  const role = text.replace(/\bAI[ /-]+assistants?\b|\bAI\s*어시스턴트/gi, " ");
  return NON_TARGET_TITLE_PATTERNS.some((pattern) => pattern.test(role));
}

const NON_TARGET_TITLE_PATTERNS = NON_TARGET_TITLE_KEYWORDS.map((keyword) => {
  const escaped = keyword
    .replace(/[.*+?^${}()|[\]\\]/g, "\\$&")
    .replaceAll(" ", "[ -]+");
  const start = /^\w/.test(keyword) ? "\\b" : "";
  const end = /\w$/.test(keyword) ? "\\b" : "";
  return new RegExp(`${start}${escaped}${end}`, "i");
});

function hasTechRole(text: string): boolean {
  return TECH_ROLE_PATTERNS.some((pattern) => pattern.test(text));
}

/** 목록이나 원문을 상세 공고로 가져올 때 쓰는 넓은 사전 검색이다. 제목, 분류, 본문 어디든 기술 직무 신호가 있으면 통과한다. */
export function isTargetRole(text: string): boolean {
  return hasTechRole(text);
}

/** 제목만으로 기술 직무인지 본다. 비기술 제목이면 기술 낱말이 있어도 아니다. */
export function isTargetRoleTitle(title: string): boolean {
  return !isNonTargetTitle(title) && hasTechRole(title);
}

export function isContractRole(text: string): boolean {
  // 영문은 단어 전체를 검사한다. JD는 호출자가 넘기지 않는다.
  return /\b(?:contract|contractor|temporary|temp|freelance|intern|internship)\b|계약직|프리랜서|인턴|체험형|현장실습/i.test(
    text,
  );
}

/** 구조화 고용형태와 제목 중 하나라도 비정규 표기가 있으면 제외한다. */
export function isIneligibleEmployment(
  title: string,
  employmentType?: string,
): boolean {
  return isContractRole(employmentType ?? "") || isContractRole(title);
}

/** 업무 칸에 담긴 전체 본문에서도 지원 조건 앞의 소개와 업무만 읽는다. */
function postingRoleDuties(text: string): string {
  return text.split(ROLE_QUALIFICATION_HEADING, 1)[0] ?? "";
}

/** 업무 제목이 있는 원문에서 소개와 업무를 각각 보존한다. */
export function extractPostingRoleDuties(
  text: string,
  dutiesHeading: RegExp,
): string {
  const duties = postingRoleDuties(text);
  const headingIndex = duties.search(dutiesHeading);
  if (headingIndex < 0) return cleanMarkupText(duties, 650);
  const introduction = cleanMarkupText(duties.slice(0, headingIndex), 650);
  const responsibilities = cleanMarkupText(duties.slice(headingIndex), 650);
  return [introduction, responsibilities].filter(Boolean).join(" ");
}

/** 공고의 직무 분류가 기술 직무를 가리키는지 본다. 넓은 낱말을 뺀 나머지에 기술 직무 신호가 있거나, 분류 전체가 "개발" 이어야 한다. */
function isTechCategory(category: string): boolean {
  return (
    !isNonTargetTitle(category) &&
    (category.trim() === "개발" ||
      hasTechRole(category.replace(BROAD_CATEGORY_WORDS, " ")))
  );
}

/**
 * 공통 직무 필터. 비기술 제목이 아니고, 제목이나 지원 조건 앞의 소개와 업무, 직무 분류에 기술 직무 신호가 있으면 통과한다.
 * 제목만으로 직무를 알 수 없고 업무 칸도 비었으면 후보로 남긴다.
 */
export function isTargetPostingRole(
  title: string,
  mainTasks: string,
  category = "",
): boolean {
  if (isNonTargetTitle(title)) return false;
  const duties = postingRoleDuties(mainTasks);
  return (
    hasTechRole(title) ||
    hasTechRole(duties) ||
    duties.trim() === "" ||
    isTechCategory(category)
  );
}
