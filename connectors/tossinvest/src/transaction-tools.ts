import { z } from "zod";
import { SCHEMAS, type PaginatedTransactionResponse } from "./api-contract.ts";
import type { Tossinvest } from "./client.ts";
import { TossinvestError } from "./errors.ts";
import { officialFields } from "./official-response.ts";
import type { RegisterTool } from "./tool-registration.ts";

/** 공식 `TransactionType` enum 이다. 모델이 고를 값을 도구 schema 에서 본다. */
const TRANSACTION_TYPES = SCHEMAS.TransactionType.enum as [string, ...string[]];
const DATE = /^\d{4}-\d{2}-\d{2}$/;
/** 공식 기본 20 은 쪽 넘기기 호출이 많다. 한 쪽이 MCP 결과 상한 안에 넉넉히 들도록 50 으로 둔다. */
const DEFAULT_LIMIT = 50;
const MAX_LIMIT = 100;

export interface TransactionInput {
  transactionTypes?: string[];
  from?: string;
  to?: string;
  cursor?: string;
  limit?: number;
}

/** 실제 날짜(`YYYY-MM-DD`)만 받는다. 2월 30일처럼 없는 날짜는 거절한다. */
function dateValue(raw: string | undefined): string | null {
  const text = raw?.trim() ?? "";
  if (text === "") return null;
  if (!DATE.test(text)) throw new TossinvestError("TOSSINVEST_INVALID_INPUT");
  const [year, month, day] = text.split("-").map(Number) as [
    number,
    number,
    number,
  ];
  const date = new Date(Date.UTC(year, month - 1, day));
  if (
    date.getUTCFullYear() !== year ||
    date.getUTCMonth() !== month - 1 ||
    date.getUTCDate() !== day
  )
    throw new TossinvestError("TOSSINVEST_INVALID_INPUT");
  return text;
}

/**
 * 공식 거래내역 query 를 만든다. 공식 서버가 400 으로 거절할 인자는 HTTP 전에 거절한다.
 * 유형은 공식 `style: form`, `explode: false` 대로 쉼표 하나로 잇고, 비면 보내지 않아 전체 유형이다.
 */
export function transactionQuery(input: TransactionInput): URLSearchParams {
  const query = new URLSearchParams();
  const types = [...new Set(input.transactionTypes ?? [])];
  if (types.some((type) => !TRANSACTION_TYPES.includes(type)))
    throw new TossinvestError("TOSSINVEST_INVALID_INPUT");
  if (types.length) query.set("transactionTypes", types.join(","));
  const from = dateValue(input.from);
  const to = dateValue(input.to);
  // 같은 꼴의 날짜 글은 글자 순서가 날짜 순서다.
  if (from !== null && to !== null && from > to)
    throw new TossinvestError("TOSSINVEST_INVALID_INPUT");
  if (from !== null) query.set("from", from);
  if (to !== null) query.set("to", to);
  const limit = input.limit ?? DEFAULT_LIMIT;
  if (!Number.isInteger(limit) || limit < 1 || limit > MAX_LIMIT)
    throw new TossinvestError("TOSSINVEST_INVALID_INPUT");
  query.set("limit", String(limit));
  // 커서는 해석하지 않고 직전 결과의 nextCursor 를 그대로 보낸다.
  if (input.cursor !== undefined && input.cursor !== "")
    query.set("cursor", input.cursor);
  return query;
}

export function registerTransactionTools(
  register: RegisterTool,
  client: Tossinvest,
) {
  register(
    "list_transactions",
    {
      transactionTypes: z.array(z.enum(TRANSACTION_TYPES)).optional(),
      from: z.string().optional(),
      to: z.string().optional(),
      cursor: z.string().optional(),
      limit: z.number().optional(),
    },
    { readOnlyHint: true },
    async (input) => {
      const envelope = await client.request("/api/v1/transactions", {
        query: transactionQuery(input),
        account: true,
      });
      // 합계와 정리는 하지 않는다. 공식 한 쪽을 그대로 주고 이 쪽의 건수만 더한다.
      const result = officialFields(
        envelope.result,
        SCHEMAS.PaginatedTransactionResponse,
      ) as PaginatedTransactionResponse;
      return { result, count: result.transactions.length, metadata: {} };
    },
  );
}
