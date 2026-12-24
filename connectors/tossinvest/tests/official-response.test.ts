import { expect, test } from "bun:test";
import {
  CURRENT_OPERATIONS,
  SCHEMAS,
  type PaginatedTransactionResponse,
} from "../src/api-contract.ts";
import { successExamples } from "./official-document.ts";
import { officialFields } from "../src/official-response.ts";
import { official as canonical } from "./official-fixture.ts";
import {
  boundaryCases,
  withExtensions,
} from "./conditional-boundary-fixture.ts";

test("공용 투영은 공식 조건조회 $ref·allOf·배열·nullable와 선택 필드 부재를 보존한다", () => {
  for (const row of boundaryCases()) {
    expect(
      officialFields(withExtensions(row), {
        $ref: "#/components/schemas/ConditionalOrderDetailResponse",
      }),
    ).toEqual(row);
    const page = {
      conditionalOrders: [row, { ...row, conditionalOrderId: "next" }],
      nextCursor: null,
      hasNext: false,
    };
    expect(
      officialFields(
        { ...page, token: "synthetic-sensitive" },
        SCHEMAS.PaginatedConditionalOrderResponse,
      ),
    ).toEqual(page);
  }
});

test("공용 투영은 고정한 공식 랭킹 응답 예시의 모든 알려진 값을 보존한다", () => {
  let count = 0;
  for (const [path, operations] of Object.entries(canonical.paths)) {
    const read = operations.get;
    // 등록하지 않은 투자자별 매매 랭킹(getInvestorTradingRankings)은 도구가 없다.
    if (
      !path.includes("ranking") ||
      !read ||
      !CURRENT_OPERATIONS.has(read.operationId)
    )
      continue;
    for (const example of Object.values(successExamples(canonical, path))) {
      expect(
        officialFields(
          example.value.result,
          path.includes("sectors")
            ? SCHEMAS.SectorRankingResponse
            : SCHEMAS.RankingResponse,
        ),
      ).toEqual(example.value.result);
      count++;
    }
  }
  expect(count).toBe(7);
});

test.each([
  {},
  { type: "object" },
  { type: "object", additionalProperties: true },
  { type: "object", additionalProperties: { type: "string" } },
  { oneOf: [{ type: "object" }] },
  { anyOf: [{ type: "object" }] },
  { $ref: "#/components/schemas/NotInOfficialContract" },
  { type: "array" },
  { properties: { nested: {} } },
])("미지원 객체 구조 %j는 민감 확장 원문 대신 전체 오류로 막는다", (schema) => {
  const value =
    schema.type === "array"
      ? [{ token: "synthetic-sensitive" }]
      : {
          token: "synthetic-sensitive",
          nested: { token: "synthetic-sensitive" },
        };
  expect(() => officialFields(value, schema)).toThrow("TOSSINVEST_UNAVAILABLE");
});

test("기본형 하나를 감싼 allOf 는 값을 그대로 두고, 객체를 감싼 allOf 는 공식 칸만 남긴다", () => {
  const transaction = successExamples<PaginatedTransactionResponse>(
    canonical,
    "/api/v1/transactions",
  ).trades!.value.result.transactions[0]!;
  expect(SCHEMAS.Transaction.properties!.currency!.allOf).toHaveLength(1);
  expect(
    officialFields(
      { ...transaction, token: "synthetic-sensitive" },
      SCHEMAS.Transaction,
    ),
  ).toEqual(transaction);
  expect(
    officialFields("USD", {
      allOf: [{ $ref: "#/components/schemas/Currency" }],
    }),
  ).toBe("USD");
  // 기본형 schema 를 감쌌어도 객체 값은 원문으로 내보내지 않는다.
  expect(() =>
    officialFields(
      { token: "synthetic-sensitive" },
      { allOf: [{ $ref: "#/components/schemas/Currency" }] },
    ),
  ).toThrow("TOSSINVEST_UNAVAILABLE");
});
