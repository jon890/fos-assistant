/**
 * 할 일 화면 「추천」 탭과 연결 화면 예시의 템플릿 카드다(single-chat-ui design 「사용 사례」, task-catalog design 「시작 글과 비서의 지시」). 묶음을 정하는 API 는 Control Plane 의 `GET /api/v1/use-cases`
 * 다. Node 테스트가 읽는 런타임 모듈이라 다른 모듈을 import 하지 않는다(rule-59).
 */
import type { components } from "@/lib/contracts/generated/control-plane";
import type { ContractFieldsCovered } from "@/lib/contract-fields";

/** 카드 하나다. 플러그인이 필요 없는 사례는 `connectorId` 와 `connectorTitle` 이 null 이다 */
export type UseCaseCard = {
  connectorId: string | null;
  connectorTitle: string | null;
  id: string;
  title: string;
  prompt: string;
  description: string | null;
  /** 선언한 범주 이름이다. 화면이 모르는 이름은 `categoryOf` 가 「그 밖」 으로 읽는다 */
  category: string | null;
  /** 선언한 아이콘 이름이다. 화면이 모르는 이름은 `iconOf` 가 null(기본 아이콘)로 읽는다 */
  icon: string | null;
  /** 상세 창의 「이렇게 할게요」 단계다. 번호 없이 오고, 선언하지 않은 사례는 빈 배열이다 */
  steps: string[];
};

/** 템플릿 상세 창의 단추다. 「시작하기」, 「연결하기」, 단추 없는 안내 한 줄(연결을 마치면 맡길 수 있다) 가운데 하나다 */
export type TemplateAction = "start" | "connect" | "wait";

/** 위 묶음은 지금 쓸 수 있는 사례, 아래 묶음은 연결하면 쓸 수 있는 사례다 */
export type UseCases = {
  available: UseCaseCard[];
  connectable: UseCaseCard[];
};

/**
 * 화면이 정한 범주 목록과 칩의 순서다(single-chat-ui spec DECISION55). 선언은 `id` 를 쓰고, 목록에 없는 이름은 「그 밖」 이다.
 */
export const USE_CASE_CATEGORIES = [
  { id: "daily", label: "일상" },
  { id: "mail", label: "메일" },
  { id: "writing", label: "글쓰기" },
  { id: "shopping", label: "쇼핑" },
  { id: "travel", label: "여행" },
  { id: "life", label: "생활과 서류" },
  { id: "health", label: "건강" },
  { id: "money", label: "돈·투자" },
  { id: "other", label: "그 밖" },
] as const;

export type UseCaseCategory = (typeof USE_CASE_CATEGORIES)[number]["id"];

/** 칩의 「전체」 다. 범주로 거르지 않는다 */
export const ALL_CATEGORIES = "all";

export type CategoryFilter = UseCaseCategory | typeof ALL_CATEGORIES;

/**
 * 선언에 쓸 수 있는 카드 아이콘 이름이다. lucide 아이콘 이름이고 그리는 부품은 `use-case-look.tsx` 가 갖는다. 목록에 없는 이름은 기본 아이콘이다.
 */
export const USE_CASE_ICONS = [
  "chart-line",
  "cloud-sun",
  "file-text",
  "inbox",
  "map",
  "newspaper",
  "pen-line",
  "reply",
  "scale",
  "shopping-cart",
  "trending-up",
  "utensils",
  "wand-sparkles",
] as const;

export type UseCaseIcon = (typeof USE_CASE_ICONS)[number];

const CATEGORY_IDS: ReadonlySet<string> = new Set(
  USE_CASE_CATEGORIES.map((category) => category.id),
);
const ICON_NAMES: ReadonlySet<string> = new Set(USE_CASE_ICONS);

/** 범주 이름을 화면 범주로 읽는다. 없거나 모르는 이름이면 「그 밖」 이다. 비서의 제안 카드도 같은 규칙이다 */
export function categoryOfName(name: string | null): UseCaseCategory {
  return name !== null && CATEGORY_IDS.has(name)
    ? (name as UseCaseCategory)
    : "other";
}

/** 카드의 범주다. 선언하지 않았거나 모르는 이름이면 「그 밖」 이다 */
export function categoryOf(card: UseCaseCard): UseCaseCategory {
  return categoryOfName(card.category);
}

/** 카드의 아이콘이다. 선언하지 않았거나 모르는 이름이면 null 이고 화면은 기본 아이콘을 그린다 */
export function iconOf(card: UseCaseCard): UseCaseIcon | null {
  return card.icon !== null && ICON_NAMES.has(card.icon)
    ? (card.icon as UseCaseIcon)
    : null;
}

/**
 * 칩으로 보일 범주다. 두 묶음 어디에든 카드가 있는 범주만 목록 순서대로 고른다. 빈 범주의 칩은 누를 까닭이 없다. `extra` 는 비서의 제안 카드의
 * 범주 이름이다. 템플릿이 없는 범주의 제안도 칩으로 고를 수 있게 한다(task-catalog spec REQ12)
 */
export function shownCategories(
  cases: UseCases,
  extra: readonly string[] = [],
): UseCaseCategory[] {
  const present = new Set([
    ...[...cases.available, ...cases.connectable].map(categoryOf),
    ...extra.map(categoryOfName),
  ]);
  return USE_CASE_CATEGORIES.map((category) => category.id).filter((id) =>
    present.has(id),
  );
}

/** 고른 범주의 카드만 남긴다. 두 묶음은 그대로 나눠 둔다 */
export function inCategory(cases: UseCases, filter: CategoryFilter): UseCases {
  if (filter === ALL_CATEGORIES) return cases;
  const keep = (card: UseCaseCard) => categoryOf(card) === filter;
  return {
    available: cases.available.filter(keep),
    connectable: cases.connectable.filter(keep),
  };
}

/** 「시작하기」 가 고른 글을 기본 대화에 넘기는 탭 사이 저장소의 이름이다. 주소에는 글을 넣지 않는다(design DECISION20) */
export const USE_CASE_PROMPT_KEY = "use-case-prompt";

/**
 * 보낼 글을 탭 사이 저장소에 두고 기본 대화로 간다. 기본 대화가 준비되면 꺼내 한 번 보낸다(`useUseCaseHandoff`).
 * 사용 사례의 「시작하기」 와 연결 화면의 「연결하기」 가 같은 길을 쓴다(chat-service-connection spec DECISION16).
 * 저장소를 막은 브라우저는 글을 넘기지 못하고 대화로만 옮긴다.
 */
export function sendInChat(text: string, push: (href: string) => void): void {
  try {
    sessionStorage.setItem(USE_CASE_PROMPT_KEY, text);
  } catch {
    // 위 설명대로 대화로만 옮긴다.
  }
  push("/");
}

function text(value: unknown): string | null {
  return typeof value === "string" && value.trim() !== "" ? value : null;
}

function texts(value: unknown): string[] {
  return (Array.isArray(value) ? value : [])
    .map(text)
    .filter((item): item is string => item !== null)
    .map((item) => item.trim());
}

/** 근거가 있는 비서의 제안으로 시작한 글의 첫 줄이다. Control Plane 의 `SuggestionStartText.HEAD` 와 같다 */
export const SUGGESTION_HEAD = "비서의 제안";
/** 목표 글과 번호 단계 사이의 줄이다 */
const STEPS_LEAD = "\n\n이렇게 해 줘\n";

/**
 * 「시작하기」 가 보내는 글이다(task-catalog design 「시작 글과 비서의 지시」). 목표 글 아래 번호 단계를 붙여 사용자 메시지 그대로가
 * 된다. 단계가 없으면 목표 글만 보낸다. 템플릿과 비서의 제안이 같은 함수를 쓴다. 근거가 있는 제안은 머리와 근거 한 줄을 앞에 붙인다.
 */
export function startText(
  goal: string,
  steps: readonly string[],
  evidence: string | null = null,
): string {
  const lines = steps.map((step, index) => `${index + 1}) ${step}`);
  const body =
    lines.length === 0 ? goal : `${goal}${STEPS_LEAD}${lines.join("\n")}`;
  // 근거는 둘째 줄 하나여야 말풍선이 같은 글에서 다시 알아본다.
  const line = evidence?.replace(/\s+/g, " ").trim();
  return line ? `${SUGGESTION_HEAD}\n${line}\n\n${body}` : body;
}

/** 근거가 있는 비서의 제안으로 시작한 글을 나눈 것이다 */
export type SuggestionStart = {
  evidence: string;
  goal: string;
  steps: string[];
};

/**
 * `startText` 가 만든 비서의 제안 글을 다시 나눈다(task-catalog design DECISION19). 첫 줄이 머리, 둘째 줄이 근거, 셋째 줄이 빈 줄이
 * 아니면 null 이다. 번호 단계로 읽히지 않는 글은 버리지 않고 목표 글에 남긴다.
 */
export function readSuggestionStart(content: string): SuggestionStart | null {
  const [head, evidence, blank, ...rest] = content.split("\n");
  const body = rest.join("\n");
  if (head !== SUGGESTION_HEAD || !evidence?.trim() || blank !== "")
    return null;
  if (body.trim() === "") return null;
  const at = body.lastIndexOf(STEPS_LEAD);
  const lines = at > 0 ? body.slice(at + STEPS_LEAD.length).split("\n") : [];
  const numbered = lines.every((line, index) =>
    line.startsWith(`${index + 1}) `),
  );
  if (lines.length === 0 || !numbered)
    return { evidence, goal: body, steps: [] };
  return {
    evidence,
    goal: body.slice(0, at),
    steps: lines.map((line) => line.slice(line.indexOf(" ") + 1)),
  };
}

function safeCard(value: unknown): UseCaseCard | null {
  if (!value || typeof value !== "object" || Array.isArray(value)) return null;
  const row = value as Record<string, unknown>;
  const id = text(row.id);
  const title = text(row.title);
  const prompt = text(row.prompt);
  if (id === null || title === null || prompt === null) return null;
  return {
    connectorId: text(row.connectorId),
    connectorTitle: text(row.connectorTitle),
    id,
    title,
    prompt,
    description: text(row.description),
    category: text(row.category),
    icon: text(row.icon),
    steps: texts(row.steps),
  };
}

function safeCards(value: unknown): UseCaseCard[] {
  return (Array.isArray(value) ? value : [])
    .map(safeCard)
    .filter((card): card is UseCaseCard => card !== null);
}

/**
 * 응답을 계약대로 읽는다. 모양이 틀린 카드는 버린다. 아래 묶음의 카드는 연결 화면으로 가야 하므로 플러그인 번호가 없으면 버린다.
 */
export function safeUseCases(value: unknown): UseCases {
  const row =
    value && typeof value === "object" && !Array.isArray(value)
      ? (value as Record<string, unknown>)
      : {};
  return {
    available: safeCards(row.available),
    connectable: safeCards(row.connectable).filter(
      (card) => card.connectorId !== null,
    ),
  };
}

/** 카드의 고유한 열쇠다. 사례 번호는 플러그인 안에서만 유일하다 */
export function caseKey(card: UseCaseCard): string {
  return `${card.connectorId ?? "general"}:${card.id}`;
}

type S = components["schemas"];

/** 위 화면 타입이 계약의 사용 사례 칸을 모두 받는지 타입 검사가 본다 */
export const USE_CASE_CONTRACT_FIELDS: [
  ContractFieldsCovered<S["UseCaseBoard"], UseCases>,
  ContractFieldsCovered<S["UseCaseCard"], UseCaseCard>,
] = [{}, {}];
