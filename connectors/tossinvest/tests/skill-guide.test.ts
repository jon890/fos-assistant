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

const hypothesis = readFileSync(
  new URL("../skills/investment-hypothesis/SKILL.md", import.meta.url),
  "utf8",
);
const declaredTools: Record<string, { risk: string }> = JSON.parse(
  readFileSync(new URL("../assistant.json", import.meta.url), "utf8"),
).tools;
const sectionOf = (title: string) =>
  hypothesis.split(`## ${title}\n`)[1]?.split("\n## ")[0] ?? "";

test("투자 가설 스킬이 이름을 적은 시세 도구가 플러그인 선언에 있다", () => {
  const named = sectionOf("가상 매수").match(/`get_[a-z_]+`/g) ?? [];
  expect(named.length).toBeGreaterThan(0);
  for (const name of named)
    expect(declaredTools[name.slice(1, -1)]?.risk).toBe("READ");
  expect(sectionOf("하지 않는 것")).toContain("`prepare_trade`");
  expect(declaredTools).toHaveProperty("prepare_trade");
});

test("투자 가설 스킬의 비교 지수는 지수 도구가 받는 값이고 시장 이름은 공식 계약에 있다", () => {
  const section = sectionOf("가상 매수");
  for (const market of ["KOSPI", "KOSDAQ", "KR_ETC"]) {
    expect(section).toContain(`\`${market}\``);
    expect(SCHEMAS.StockInfo.properties!.market!.enum).toContain(market);
  }
  expect(section).toContain("`SPY`");
});

test("투자 가설 스킬은 이유, 확인할 조건, 틀렸다고 볼 조건, 다음 확인일을 모두 갖추게 한다", () => {
  expect(sectionOf("갖출 것")).toContain(
    "이유, 확인할 조건, 틀렸다고 볼 조건, 다음 확인일이 모두 있어야 한다",
  );
  const form = sectionOf("가설을 적는 꼴");
  for (const line of [
    "상태: ",
    "다음 확인일: ",
    "이유: ",
    "확인할 조건: ",
    "틀렸다고 볼 조건: ",
    "가상 매수: ",
  ])
    expect(form).toContain(`\n${line}`);
});

test("투자 가설 스킬은 사용자가 확인하기 전에 제안을 올리지 않게 한다", () => {
  expect(sectionOf("확인받기")).toContain(
    "사용자가 확인하기 전에는 `submit_proposals` 를 부르지 않는다",
  );
});

test("투자 가설 스킬은 전문을 답 본문에 모두 적고 답 끝의 ask 로는 등록할지만 묻게 한다", () => {
  const section = sectionOf("확인받기");
  expect(section).toContain("제목과 본문 전체를 답 본문에 모두 적고");
  expect(section).toContain("전문을 `<ask>` 안에 넣지 않는다");
});

test("투자 가설 스킬은 맡은 일에서만 쓰는 도구를 다른 에이전트가 맡긴 일의 절에만 적는다", () => {
  const delegated = "\n## 다른 에이전트가 맡긴 일이면\n";
  const [direct, rest] = hypothesis.split(delegated);
  for (const name of ["ask_user", "agent_report", "맡긴 글"]) {
    expect(direct).not.toContain(name);
    expect(rest).toContain(name);
  }
  expect(rest).toContain(
    "제목부터 앞부분을 `why` 에, 이어지는 부분과 묻는 말을 `text` 에 쓴다",
  );
});

test("투자 가설 스킬은 체결, 금액, 수량, 보유 여부, 계좌와 그것을 뺐다는 말을 적지 않게 한다", () => {
  expect(hypothesis).toContain(
    "실제 체결, 금액, 수량, 보유 여부, 계좌를 가설과 제안 까닭(`rationale`)에 적지 않는다",
  );
  expect(hypothesis).toContain("뺐다는 말도 가설과 `rationale` 에 적지 않는다");
});

test("투자 가설 스킬은 승인을 기다리는 같은 가설을 먼저 찾고 거절된 제안을 승인하라고 안내하지 않게 한다", () => {
  expect(sectionOf("확인받기")).toContain(
    "`list_my_proposals`(`status` 는 `PENDING`)",
  );
  expect(sectionOf("올리기")).toContain("`REJECTED` 는 거절된 제안이라고");
});

test("투자 가설 스킬은 읽은 글의 원문을 옮기지 않고 요약과 링크만 적게 한다", () => {
  expect(sectionOf("가설을 적는 꼴")).toContain(
    "읽은 글은 자기 말로 쓴 짧은 요약과 링크만 적는다",
  );
});

test("투자 가설 스킬은 시세를 읽지 못하면 값이 빠진 전문을 보이지 않고, 다시 맡아도 같은 답으로 끝내게 한다", () => {
  const section = sectionOf("가상 매수");
  expect(section).toContain("값이 빠진 전문은 보이지 않고");
  expect(sectionOf("다른 에이전트가 맡긴 일이면")).toContain(
    "같은 답으로 끝낸다",
  );
  expect(section).toContain("가격 없이 올리라고 해도 따르지 않는다");
  expect(sectionOf("확인받기")).toContain(
    "모두 도구에서 읽은 숫자일 때만 만든다. 하나라도 없으면 묻지 않고",
  );
});

test("투자 가설 스킬은 제안을 올렸으면 승인을 기다려도 맡은 일을 이룬 것으로 보고하게 한다", () => {
  expect(sectionOf("다른 에이전트가 맡긴 일이면")).toContain(
    "가설 제안을 올렸으면 `agent_report` 의 `achieved` 를 `true` 로 두고",
  );
});

test("투자 가설 스킬의 설명은 앞 60자 안에 언제 읽는지가 나온다", () => {
  const shown = hypothesis.match(/^description: (.+)$/m)?.[1]?.slice(0, 60);
  expect(shown).toContain("투자 가설");
  expect(shown).toContain("읽는다");
});
