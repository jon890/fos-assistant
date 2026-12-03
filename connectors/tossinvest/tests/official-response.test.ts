import { expect, test } from "bun:test";
import { CURRENT_OPERATIONS, SCHEMAS } from "../src/api-contract.ts";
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
    const read = (operations as any).get;
    // 등록하지 않은 투자자별 매매 랭킹(getInvestorTradingRankings)은 도구가 없다.
    if (!path.includes("ranking") || !CURRENT_OPERATIONS.has(read?.operationId))
      continue;
    const response = read?.responses?.["200"]?.content?.[
      "application/json"
    ];
    for (const example of Object.values(response.examples) as any[]) {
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
