// 절 제목으로만 나뉜 공식 상세 페이지에서 업무, 지원 자격, 우대 사항을 나눠 읽는다.

import { cleanDetail } from "./policy.ts";

export interface PostingSections {
  mainTasks: string;
  requirements: string;
  preferred: string;
}

type SectionKind = keyof PostingSections | "end";

/** 줄 앞의 번호와 기호. 제목 앞의 `1.`, `■`, `[`, `<` 를 건너뛴다. */
const LEAD = String.raw`^(?:\d{1,2}\s*[.)]\s*)?[^\p{L}\p{N}]*`;
/** 제목 뒤에는 줄 끝이나 기호, "및 우대사항" 같은 이은 제목만 온다. 문장 속 낱말은 제목이 아니다. */
const TAIL = String.raw`(?=\s*(?:$|[^\p{L}\p{N}\s,.])|\s*(?:및|와|과|and)\s*(?:우대|자격|지원|필수|필요|담당|주요|직무|업무|requirements|qualifications))`;
/** 절을 끝내는 제목은 더 좁게 본다. "혜택(쿠폰) 서비스 개발" 에서 업무가 끊기지 않는다. */
const END_TAIL = String.raw`(?=\s*(?:$|[:：\])}>】〉》」|■◆●]))`;

function heading(names: string, tail = TAIL): RegExp {
  return new RegExp(`${LEAD}(?:${names})${tail}`, "iu");
}

// 우대 제목을 먼저 본다. "Preferred Qualifications" 가 자격 제목으로 읽히지 않는다.
const HEADINGS: readonly [SectionKind, RegExp][] = [
  [
    "preferred",
    heading(
      String.raw`우대\s*(?:사항|요건|조건|역량|경험)|이런\s*(?:경험|역량)이?\s*있(?:으면|다면)\s*(?:더\s*)?좋(?:아요|습니다|겠어요)|이런\s*분이?면\s*더\s*좋(?:아요|습니다)|preferred(?:\s+(?:qualifications|requirements|experiences?|skills?))?|nice[ -]+to[ -]+have|bonus\s+points`,
    ),
  ],
  [
    "requirements",
    heading(
      String.raw`(?:지원|응모)\s*자격(?:\s*요건)?|자격\s*(?:요건|조건|사항)|필수\s*(?:요건|자격|경험|역량|사항)|필요\s*(?:역량|경험)|이런\s*분(?:이\s*필요(?:해요|합니다)|을\s*(?:찾습니다|찾아요|찾고\s*있(?:어요|습니다)))|(?:basic\s+|minimum\s+|required\s+)?qualifications|(?:minimum\s+|job\s+)?requirements|what\s+we(?:'re|\s+are)?\s+look(?:ing)?\s+for`,
    ),
  ],
  [
    "mainTasks",
    heading(
      String.raw`(?:담당|주요|수행|모집|상세)\s*(?:업무|직무)(?:\s*(?:내용|소개))?|(?:업무|직무)\s*(?:내용|소개|상세)|(?:하는|하게\s*될|담당할)\s*(?:일|업무)|이런\s*일을\s*(?:해요|합니다|하게\s*(?:돼요|됩니다))|(?:key\s+)?responsibilities|what\s+you(?:'ll|\s+will)\s+do|job\s+description`,
    ),
  ],
  [
    "end",
    heading(
      String.raw`(?:전형|채용|선발)\s*(?:절차|일정|방법|과정|프로세스|단계|안내)|(?:접수|지원)\s*(?:기간|방법|서류|안내|절차|하기)|제출\s*서류|근무\s*(?:조건|지|지역|장소|환경|형태|시간)|고용\s*형태|처우\s*(?:조건|안내)|복리\s*후생|혜택(?:\s*및\s*복지)?|기타\s*(?:안내\s*)?(?:사항|안내)|유의\s*사항|참고\s*사항|합류\s*여정|문의(?:처|하기)?|개인정보\s*처리\s*방침|목록(?:으로)?|(?:recruitment|hiring|interview)\s+process|how\s+to\s+apply|이용\s*약관`,
      END_TAIL,
    ),
  ],
];

/**
 * 회사 정보와 저작권 표시. 여기부터는 공고의 글이 아니다.
 * "(c)" 는 글자 번호로도 쓰므로 연도나 copyright 가 이어질 때만 저작권 표시로 본다.
 */
const PAGE_FOOTER =
  /^(?:copyright\b|©|ⓒ|\(c\)\s*(?:copyright\b|(?:19|20)\d{2}(?![\d\p{L}]|\s*년)))|^사업자\s*등록\s*번호|all\s+rights\s+reserved/iu;
/** 화면 단추의 이름으로만 된 줄이다. */
const BUTTONS =
  /^(?:(?:관심\s*공고(?:\s*등록)?|공유(?:하기)?|(?:입사\s*)?지원하기|스크랩|인쇄(?:하기)?|닫기|목록(?:으로|보기)?|이전|다음|로그인|맨\s*위로|top|버튼)\s*)+$/i;

/** 줄 앞의 목록 기호. 지원 자격 목록의 "- 고용형태: 정규직" 을 절의 끝으로 보지 않는다. */
const LIST_ITEM = /^[-–•·*ㆍ]/;

const INVISIBLE =
  /<!--[\s\S]*?-->|<(head|script|style|noscript|nav|footer)\b[\s\S]*?<\/\1\s*>/gi;
const LINE_BREAK_TAG =
  /<\/?(?:p|div|br|hr|ul|ol|li|dl|dt|dd|table|thead|tbody|tr|th|td|h[1-6]|section|article|header|main|aside|pre|textarea|blockquote)(?:\s[^<>]*)?\/?>|<\/(?:b|strong)>/gi;
/** 굵은 글씨로 쪼개 적은 제목("<b>지원</b><b>자격</b>")을 잇는다. class 가 있으면 따로 그리는 제목이다. */
const SPLIT_BOLD = /<\/(b|strong)>\s*<\1(?![^<>]*\bclass=)(?:\s[^<>]*)?>/gi;

/** 페이지를 화면의 줄 단위로 읽는다. 문자 참조로 적힌 HTML 의 줄바꿈 태그도 줄을 나눈다. */
function pageLines(html: string): string[] {
  return html
    .replace(INVISIBLE, " ")
    .replace(/&#(\d+);/g, (raw, code) =>
      Number(code) <= 0x10ffff ? String.fromCodePoint(Number(code)) : raw,
    )
    .replace(SPLIT_BOLD, "")
    .replace(LINE_BREAK_TAG, "\n")
    .replace(
      /&lt;(\/?[a-z][a-z0-9]*(?:\s(?:(?!&[lg]t;)[^<>])*)?\/?)&gt;/gi,
      "<$1>",
    )
    .replace(LINE_BREAK_TAG, "\n")
    .split("\n")
    .map((line) => cleanDetail(line, Number.POSITIVE_INFINITY))
    .filter(Boolean);
}

function headingOf(
  line: string,
): { kind: SectionKind; rest: string } | undefined {
  if (PAGE_FOOTER.test(line)) return { kind: "end", rest: "" };
  for (const [kind, pattern] of HEADINGS) {
    const match = line.match(pattern);
    if (!match) continue;
    if (kind === "end" && LIST_ITEM.test(line)) continue;
    const rest = line
      .slice(match[0].length)
      .replace(/^[\s:：\])}>】〉》」|*#■◆●-]+/, "");
    return { kind, rest };
  }
  return undefined;
}

const compact = (text: string): string =>
  text.replace(/\s+/g, "").toLowerCase();

/** 첫 절 제목 앞까지의 글이다. 접수 기간 같은 안내는 이름과 값 줄을 함께 뺀다. */
function introBeforeSections(lines: string[]): string {
  const intro: string[] = [];
  for (let index = 0; index < lines.length; index++) {
    const next = headingOf(lines[index]);
    if (!next) intro.push(lines[index]);
    else if (next.kind !== "end") break;
    else if (!next.rest) index++;
  }
  return intro.join(" ");
}

/**
 * 줄 제목으로 상세 페이지의 절을 나눠 담는다. 길이로 자르지 않아 자격의 뒤쪽이 빠지지 않는다.
 *
 * 자격만 찾았으면 공고 제목 다음부터 첫 절 제목 앞까지를 업무로 둔다. 모르는 절 제목의 글도 남는다.
 * 업무와 자격을 모두 못 찾으면 메뉴나 안내 글과 가릴 수 없으므로 모두 비운다.
 * `bodyOnly` 는 메뉴가 없는 본문 상자만 넘겼다는 뜻이다. 공고 제목을 찾지 않고 처음부터 읽는다.
 */
export function readPostingSections(
  html: string,
  title: string,
  { bodyOnly = false }: { bodyOnly?: boolean } = {},
): PostingSections {
  const page = pageLines(html).filter((line) => !BUTTONS.test(line));
  const titleIndex = bodyOnly
    ? -1
    : page.findIndex((line) => compact(line).includes(compact(title)));
  // 제목 앞은 메뉴다. 메뉴의 "직무소개" 를 공고의 절로 읽지 않는다.
  const lines = page.slice(titleIndex + 1);
  const found: Record<SectionKind, string[]> = {
    mainTasks: [],
    requirements: [],
    preferred: [],
    end: [],
  };
  let current: SectionKind = "end";
  for (const line of lines) {
    const next = headingOf(line);
    if (next) current = next.kind;
    const text = next ? next.rest : line;
    if (text) found[current].push(text);
  }
  const mainTasks = found.mainTasks.join(" ");
  const requirements = found.requirements.join(" ");
  if (!mainTasks && !requirements)
    return { mainTasks: "", requirements: "", preferred: "" };
  return {
    mainTasks:
      mainTasks ||
      (bodyOnly || titleIndex >= 0 ? introBeforeSections(lines) : ""),
    requirements,
    preferred: found.preferred.join(" "),
  };
}

/** HTML 조각에서 화면에 보이는 글만 줄 순서대로 잇는다. */
export function readPageText(html: string): string {
  return pageLines(html).join(" ");
}
