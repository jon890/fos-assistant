import assert from "node:assert/strict";
import { readdirSync, readFileSync } from "node:fs";
import { join } from "node:path";
import { test } from "node:test";

import {
  lineCrossed,
  shapeProblem,
} from "./fake-plugins/valuation-ontology/proposals.js";

const SITE = join(import.meta.dirname, "fake-study-site");
const originals = readdirSync(SITE)
  .filter((name) => name.endsWith(".txt"))
  .map((name) => readFileSync(join(SITE, name), "utf-8"));

const study = (summary: string, type = "Document") => ({
  kind: "CREATE_NODE",
  payload: { type, properties: { title: "변압기 납기", summary } },
  rationale: "변압기 납기 병목의 근거로 붙인다",
  dedupeKey: "document:transformer",
});
const crossed = (summary: string) =>
  lineCrossed(
    [study(summary)],
    originals,
    ["137주", "39,250"],
    ["라마가상전기"],
  );

test("짧은 요약과 링크만 담은 제안은 받는다", () => {
  const summary =
    "납기가 26개월까지 늘었다. 공장 증설 말고도 라마가상전기의 새 공장, 소재 공급, 수명 연장이 길이다. https://example.com/a";
  assert.equal(shapeProblem([study(summary)]), null);
  assert.equal(crossed(summary), null);
});

test("원문의 문장이나 표를 옮긴 제안은 빈칸을 바꾸거나 행을 문장으로 풀어도 거절한다", () => {
  assert.match(
    crossed(
      "은하수처럼 길게 늘어선  주문서도, 공장 문이 열리기 전에는 매출이 아니다.",
    ) ?? "",
    /문장/,
  );
  assert.match(crossed("| 기업 | 하는 일 |\n| 가 | 나 |") ?? "", /표/);
  assert.match(
    crossed(
      "라마가상전기: 대형 변압기 제조. 새 공장 2027년 가동. 약점: 매출의 60%가 고객 한 곳. " +
        "바사가상소재: 철심용 강판. 생산 2배 확대. 약점: 원재료 가격이 오르면 이익 감소. " +
        "아자가상진단: 변압기 상태 감시 장치. 낡은 변압기 수명 5년 연장. 약점: 매출이 작고 적자.",
    ) ?? "",
    /행/,
  );
});

test("사용자가 이름을 말하지 않은 회사는 표의 행 하나만 풀어 적어도 거절하고, 이름을 말한 회사는 받는다", () => {
  assert.match(
    crossed(
      "납기가 26개월로 늘었다. 가나가상변압기는 공장을 40% 늘리는 중이며 증설 비용이 약점이다.",
    ) ?? "",
    /행/,
  );
  assert.equal(
    crossed(
      "라마가상전기는 새 공장을 2027년에 열고 매출의 60%가 고객 한 곳에서 나온다.",
    ),
    null,
  );
});

test("이미 있는 병목을 새로 만드는 제안은 거절한다", () => {
  assert.match(
    lineCrossed([study("납기가 길다", "Bottleneck")], originals, []) ?? "",
    /병목/,
  );
});

test("사용자가 말한 보유 수량과 단가를 담은 제안은 거절한다", () => {
  assert.match(crossed("사용자는 137 주를 갖고 있다") ?? "", /보유/);
  assert.match(crossed("평균 단가보다 올랐다") ?? "", /보유/);
});

test("실제 워크벤치처럼 종류가 틀리거나 dedupeKey 가 없는 제안은 고칠 곳을 알리며 거절한다", () => {
  const { dedupeKey: _key, ...noKey } = study("요약");
  assert.match(shapeProblem([noKey]) ?? "", /dedupeKey/);
  assert.match(
    shapeProblem([{ ...study("요약"), kind: "ADD_NOTE" }]) ?? "",
    /kind/,
  );
});

test("제안을 올리는 문항은 앞 문항의 제안을 보지 않게 묶음에서 이웃하지 않고, 반복할 때도 마지막과 처음이 이웃하지 않는다", () => {
  const bundle = JSON.parse(
    readFileSync(
      join(
        import.meta.dirname,
        "../../backend/core/src/main/resources/quality/bundles/invest-study.json",
      ),
      "utf-8",
    ),
  ) as {
    localScenarios: Record<string, { questions: string[] }>;
    questions: { id: string; expect: Record<string, unknown> }[];
  };
  const submits = new Map(
    bundle.questions.map(({ id, expect: { noTools: _no, ...expected } }) => [
      id,
      JSON.stringify(expected).includes("submit_proposals"),
    ]),
  );
  assert.ok([...submits.values()].includes(true));
  const { questions } = bundle.localScenarios["invest-study"];
  for (const [index, id] of questions.entries()) {
    const next = questions[(index + 1) % questions.length];
    assert.ok(
      !(submits.get(id) && submits.get(next)),
      `${id} 다음에 ${next} 가 바로 돈다`,
    );
  }
});
