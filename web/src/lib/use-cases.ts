/**
 * 사용 사례 탭의 카드다(single-chat-ui design 「사용 사례」). 묶음을 정하는 API 는 Control Plane 의 `GET /api/v1/use-cases`
 * 다. Node 테스트가 읽는 런타임 모듈이라 다른 모듈을 import 하지 않는다(rule-59).
 */

/** 카드 하나다. 플러그인이 필요 없는 사례는 `connectorId` 와 `connectorTitle` 이 null 이다 */
export type UseCaseCard = {
  connectorId: string | null;
  connectorTitle: string | null;
  id: string;
  title: string;
  prompt: string;
  description: string | null;
};

/** 위 묶음은 지금 쓸 수 있는 사례, 아래 묶음은 연결하면 쓸 수 있는 사례다 */
export type UseCases = {
  available: UseCaseCard[];
  connectable: UseCaseCard[];
};

/** 「시작하기」 가 고른 글을 기본 대화에 넘기는 탭 사이 저장소의 이름이다. 주소에는 글을 넣지 않는다(design DECISION20) */
export const USE_CASE_PROMPT_KEY = "use-case-prompt";

function text(value: unknown): string | null {
  return typeof value === "string" && value.trim() !== "" ? value : null;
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
