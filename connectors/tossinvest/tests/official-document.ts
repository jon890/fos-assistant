import type { ContractSchema, Parameter } from "../src/api-contract.ts";
import { isObject, type JsonObject } from "../src/values.ts";

/** 공식 OpenAPI 원문에서 테스트가 읽는 칸이다. 계약 schema 는 제품의 `ContractSchema` 를 그대로 쓴다. */
export interface OfficialDocument {
  info: { version: string };
  paths: Record<
    string,
    Partial<Record<"get" | "post" | "delete", OfficialOperation>>
  >;
  components: {
    schemas: Record<string, ContractSchema>;
    parameters: Record<string, OfficialParameter>;
    responses: Record<string, OfficialResponse>;
  };
}

/** `required` 를 적지 않으면 선택 값이라는 뜻이다. */
type OfficialParameter = Omit<Parameter, "required"> & { required?: boolean };

export interface OfficialOperation {
  operationId: string;
  description: string;
  parameters?: ({ $ref: string } | OfficialParameter)[];
  requestBody?: { content: Record<string, OfficialContent> };
  responses: Record<string, OfficialResponse>;
}

interface OfficialResponse {
  $ref?: string;
  content: Record<string, OfficialContent>;
}

export interface OfficialExample {
  result?: unknown;
  error?: { code: string };
}

interface OfficialContent {
  schema: ContractSchema;
  example?: OfficialExample;
  examples?: Record<string, { value: OfficialExample }>;
}

/** GET 의 200 JSON 응답 계약이다. */
export function successContent(document: OfficialDocument, path: string) {
  return document.paths[path]!.get!.responses["200"]!.content[
    "application/json"
  ]!;
}

/** GET 의 200 예시다. `Result` 는 생성한 계약 타입에서 고르고, 고르지 않으면 `result` 는 모르는 값이다. */
export function successExamples<Result = unknown>(
  document: OfficialDocument,
  path: string,
) {
  return successContent(document, path).examples as Record<
    string,
    { value: { result: Result } }
  >;
}

/** GET 의 200 예시 하나다. `example` 이 없으면 `examples` 의 첫 값이다. */
export function successExample<Result = unknown>(
  document: OfficialDocument,
  path: string,
) {
  const { example, examples = {} } = successContent(document, path);
  return (example ?? Object.values(examples)[0]!.value) as { result: Result };
}

/** 예시의 `result` 가 객체 목록인지 확인하고 돌려준다. */
export function resultRows(example: OfficialExample): JsonObject[] {
  const { result } = example;
  if (!Array.isArray(result) || !result.every(isObject))
    throw new Error("OFFICIAL_EXAMPLE_RESULT_NOT_ROWS");
  return result;
}

interface TradingVolume {
  buyVolume: string;
  sellVolume: string;
  netBuyVolume: string;
}

interface CreditTradeDetail {
  newQuantity: string;
  returnQuantity: string;
  balanceQuantity: string;
  balanceRate: string;
  tradingRate: string;
}

/** 종목 통계 다섯 가지의 기록이다. 키는 공식 경로의 마지막 조각이다. */
export interface StatisticsRecords {
  "investor-trading": {
    date: string;
    updatedAt: string;
    individual?: TradingVolume | null;
    foreigner: TradingVolume;
    institution: TradingVolume & {
      breakdown?: Record<string, TradingVolume> | null;
    };
    otherCorporation?: TradingVolume | null;
    foreignerHolding?: {
      holdingQuantity: string;
      limitQuantity: string;
      holdingRate: string;
    } | null;
    cfd?: {
      buyBalanceQuantity: string;
      buyBalanceRate: string;
      sellBalanceQuantity: string;
      sellBalanceRate: string;
    } | null;
  };
  "program-trades": {
    date: string;
    arbitrage: TradingVolume;
    nonArbitrage: TradingVolume;
  };
  "short-selling": {
    date: string;
    updatedAt: string;
    shortSellingVolume: string;
    shortSellingAmount: string;
    shortSellingVolumeRate?: string | null;
    shortSellingAmountRate?: string | null;
  };
  "credit-trades": {
    date: string;
    updatedAt: string;
    marginLoan?: CreditTradeDetail | null;
    stockLoan?: CreditTradeDetail | null;
  };
  "securities-lending": {
    date: string;
    updatedAt: string;
    executionQuantity: string;
    repaymentQuantity: string;
    balanceQuantity: string;
    balanceAmount: string;
  };
}

export type StatisticsSegment = keyof StatisticsRecords;

/** 어느 통계의 기록인지 정하지 않고 읽을 때 쓴다. 통계마다 없는 칸이 있어 모두 선택 값이다. */
export type AnyStatisticsRecord = Partial<
  StatisticsRecords["investor-trading"] &
    StatisticsRecords["program-trades"] &
    StatisticsRecords["short-selling"] &
    StatisticsRecords["credit-trades"] &
    StatisticsRecords["securities-lending"]
>;

export interface StatisticsResult<
  Segment extends StatisticsSegment = StatisticsSegment,
> {
  records: StatisticsRecords[Segment][];
  nextUntil?: string | null;
}

/** 종목 통계의 200 응답 계약이다. 예시의 모양은 위 기록 타입으로 읽는다. */
export function statisticsContent<Segment extends StatisticsSegment>(
  document: OfficialDocument,
  segment: Segment,
) {
  return successContent(
    document,
    `/api/v1/stocks/{symbol}/${segment}`,
  ) as OfficialContent & {
    examples: Record<string, { value: { result: StatisticsResult<Segment> } }>;
  };
}
