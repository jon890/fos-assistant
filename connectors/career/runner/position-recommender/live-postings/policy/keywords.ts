export const ROLE_QUALIFICATION_HEADING =
  /(?:^|[\s[【:(])(?:자격\s*요건|지원\s*자격|우대\s*(?:사항|요건)|필수\s*(?:요건|경험)|필요\s*역량|What\s+we\s+look\s+for|이런\s*분이\s*필요해요|이런\s*분을\s*찾습니다|이런\s*분을\s*찾고\s*있어요|이런\s*경험(?:이)?\s*있으면\s*(?:더\s*)?좋아요|(?:basic |minimum |preferred )?qualifications|(?:minimum |job )requirements|preferred\s+(?:experiences?|skills?)|nice[ -]+to[ -]+have|bonus\s+points|(?:requirements|preferred|우대)\s*(?=[:：\]】]))(?=$|[\s\]】:：)-])/i;

/**
 * 개발 조직의 기술 직무 신호. 하나라도 있으면 수집 후보다.
 * 백엔드, 프론트엔드, 모바일, 데이터·AI, DevOps·SRE, 임베디드·게임, QA, 보안, 데이터 분석, 연구, 기술 PM·PO·기획, 리드를 모두 담는다.
 * 그 사용자에게 맞는지는 코드가 아니라 position-recommender 스킬이 「커리어: 역할 선호」 로 판단한다.
 */
export const TECH_ROLE_PATTERNS = [
  /\b(?:engineers?|engineering|developers?|development|programmers?|software|architects?|devops|devsecops|sre|site reliability|backend|back[ -]end|frontend|front[ -]end|full[ -]?stack|server|infra(?:structure)?|platform|cloud|mobile|ios|android|embedded|firmware|game client|data|machine learning|ml|ai|llm|mlops|qa|quality assurance|sdet|test automation|security|scientists?|research(?:ers?)?|analysts?|product (?:manager|owner)|pm|po|tech(?:nical)? lead|cto)\b/i,
  /개발|엔지니어|프로그래머|아키텍트|백엔드|프론트엔드|풀스택|서버|인프라|플랫폼|클라우드|모바일|임베디드|펌웨어|게임\s*클라이언트|데이터|머신\s*러닝|인공지능|품질|테스트|보안|사이언티스트|연구|분석가|프로덕트\s*(?:매니저|오너)|기획|테크\s*리드|기술\s*리드/,
] as const;

/**
 * 직무 분류에 있어도 기술 직무라고 볼 수 없는 넓은 낱말. 수집기가 모든 공고에 똑같이 넣는 "Engineering" 과
 * "경영기획", "식품연구", "인재개발" 처럼 개발 조직 밖에서도 쓰는 말이다. 이때는 제목과 업무로만 판단한다.
 * "개발" 은 앞에 소프트웨어를 뜻하는 말이 붙을 때와 "개발자" 만 남긴다. 분류 전체가 "개발" 인 것은 `isTechCategory` 가 따로 통과시킨다.
 */
export const BROAD_CATEGORY_WORDS =
  /\b(?:engineering|research)\b|(?<!\b(?:web|app|game)\s+)\bdevelopment\b|기획|품질|연구|(?<!(?:웹|앱|게임|시스템|프로그램|소프트웨어|응용|솔루션|\bSW|\bS\/W|\bIT)\s*)개발(?!자)/gi;

/**
 * 알려진 비기술 직무 제목. 제목에 있으면 기술 신호가 있어도 수집하지 않는다.
 * 기술 직무로 볼 여지가 있는 제목(PM, PO, 기획, 리드, 팀장, 연구, QA, 보안)은 넣지 않는다.
 */
export const NON_TARGET_TITLE_KEYWORDS = [
  "designer",
  "디자이너",
  "marketing",
  "marketer",
  "마케팅",
  "마케터",
  "sales",
  "세일즈",
  "영업",
  "account executive",
  "account manager",
  "business development",
  "partnership",
  "제휴",
  "사업개발",
  "사업 개발",
  "경영지원",
  "총무",
  "비서",
  "assistant",
  "어시스턴트",
  "대외협력",
  "정책 담당",
  "정책 매니저",
  "데이터 라벨링",
  "legal",
  "counsel",
  "법무",
  "변호사",
  "compliance manager",
  "컴플라이언스",
  "준법",
  "kyc",
  "aml",
  "privacy manager",
  "finance manager",
  "financial manager",
  "strategic finance",
  "재무",
  "accounting",
  "회계",
  "audit manager",
  "recruiting",
  "recruiter",
  "채용",
  "talent acquisition",
  "hr",
  "hr manager",
  "인사팀",
  "인사 담당",
  "인사담당",
  "people partner",
  "compensation",
  "technical writer",
  "테크니컬 라이터",
  "strategy manager",
  "비즈니스 애널리스트",
  "business analyst",
  "operations manager",
  "운영 매니저",
  "category md",
  "md",
  "상담원",
  "상담사",
  "상담팀",
  "고객 상담",
  "고객상담",
  "operations director",
] as const;

export const CONTRACT_KEYWORDS = [
  "계약직",
  "contract",
  "contractor",
  "temporary",
  "temp",
  "freelance",
  "프리랜서",
  "intern",
  "internship",
  "인턴",
  "체험형",
  "현장실습",
] as const;

export const JAVA_SPRING_KEYWORDS = [
  "java",
  "spring",
  "spring boot",
  "springboot",
  "jpa",
  "hibernate",
  "kotlin",
] as const;

export const HARD_DOMAIN_KEYWORDS = [
  "commerce",
  "커머스",
  "order",
  "주문",
  "payment",
  "payments",
  "결제",
  "정산",
  "페이",
  "bank",
  "뱅크",
  "은행",
  "loan",
  "대출",
  "credit",
  "여신",
  "수신",
  "증권",
  "금융",
  "search",
  "검색",
  "platform",
  "플랫폼",
  "kafka",
  "streaming",
  "backend",
  "백엔드",
  "server",
  "서버",
] as const;

export const AI_KEYWORDS = [
  "llm",
  "rag",
  "openai",
  "gemini",
  "머신러닝",
  "인공지능",
] as const;
