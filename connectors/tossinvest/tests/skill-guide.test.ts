import { expect, test } from "bun:test";
import { readFileSync } from "node:fs";
import { SCHEMAS } from "../src/api-contract.ts";

const guide = readFileSync(
  new URL("../skills/tossinvest/SKILL.md", import.meta.url),
  "utf8",
);

test("스킬 지침의 거래내역 절이 기대는 공식 칸이 공식 계약에 있다", () => {
  const section = guide.split("## 거래내역과 배당")[1]?.split("\n## ")[0];
  expect(section).toBeDefined();
  expect(section).toContain("`list_transactions`");
  const transaction = Object.keys(SCHEMAS.Transaction.properties!);
  const page = Object.keys(SCHEMAS.PaginatedTransactionResponse.properties!);
  // 지침이 이름으로 가리키는 칸이 계약에서 사라지거나 이름이 바뀌면 지침이 낡은 것이다.
  for (const field of [
    "amount",
    "tax",
    "netAmount",
    "commission",
    "currency",
    "exchangeRate",
    "isCancellation",
    "settled",
    "transactionType",
    "assetClass",
    "isinCode",
  ]) {
    expect(section).toContain(`\`${field}\``);
    expect(transaction).toContain(field);
  }
  for (const field of ["nextCursor", "hasNext"]) {
    expect(section).toContain(`\`${field}\``);
    expect(page).toContain(field);
  }
  expect(SCHEMAS.TransactionType.enum).toContain("SECURITIES_TRANSFER_IN");
  expect(section).toContain("`SECURITIES_TRANSFER_IN`");
});
