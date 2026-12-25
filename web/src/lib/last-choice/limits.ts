/**
 * 개수 한도는 서버의 후보 검증(`ChoiceReports`)과 도구 정의(`McpToolCatalog`)와 같다. 이름과 식별자 글은 서버 도메인(`LastChoice`)처럼
 * 200자이고, 보여 주기만 하는 글은 서버가 받는 2048자까지 받는다
 */
export const QUANTITY_MAX = 99;
export const TEXT_MAX = 2048;
export const AMOUNT_BOUND = 1_000_000_000;
export const CANDIDATES_MAX = 20;
export const VARIANTS_MAX = 100;
export const CARDS_MAX = 20;
