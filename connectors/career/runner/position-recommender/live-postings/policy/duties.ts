import { cleanMarkupText } from "../../../lib/text.ts";

/** 본문에서 지원 조건이 시작하는 절 제목이다. 본문을 나눌 때만 쓰고 공고를 고르거나 빼는 데 쓰지 않는다. */
const ROLE_QUALIFICATION_HEADING =
  /(?:^|[\s[【:(])(?:자격\s*요건|지원\s*자격|우대\s*(?:사항|요건)|필수\s*(?:요건|경험)|필요\s*역량|What\s+we\s+look\s+for|이런\s*분이\s*필요해요|이런\s*분을\s*찾습니다|이런\s*분을\s*찾고\s*있어요|이런\s*경험(?:이)?\s*있으면\s*(?:더\s*)?좋아요|(?:basic |minimum |preferred )?qualifications|(?:minimum |job )requirements|preferred\s+(?:experiences?|skills?)|nice[ -]+to[ -]+have|bonus\s+points|(?:requirements|preferred|우대)\s*(?=[:：\]】]))(?=$|[\s\]】:：)-])/i;

/** 업무 제목이 있는 원문에서 지원 조건 앞의 소개와 업무를 각각 보존한다. */
export function extractPostingRoleDuties(
  text: string,
  dutiesHeading: RegExp,
): string {
  const duties = text.split(ROLE_QUALIFICATION_HEADING, 1)[0] ?? "";
  const headingIndex = duties.search(dutiesHeading);
  if (headingIndex < 0) return cleanMarkupText(duties, 650);
  const introduction = cleanMarkupText(duties.slice(0, headingIndex), 650);
  const responsibilities = cleanMarkupText(duties.slice(headingIndex), 650);
  return [introduction, responsibilities].filter(Boolean).join(" ");
}
