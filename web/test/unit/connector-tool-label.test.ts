import assert from "node:assert/strict";
import test from "node:test";
import {
  type ConnectorTool,
  toolBlocked,
  toolPolicyLabel,
} from "../../packages/shared/src/lib/connection.ts";

/** 쓰기 도구 하나다. 검사마다 달라지는 칸만 덮어쓴다. */
function tool(change: Partial<ConnectorTool>): ConnectorTool {
  return {
    name: "write_note",
    title: null,
    risk: "WRITE",
    approval: "REQUIRED",
    grant: true,
    summary: null,
    guarded: false,
    ...change,
  };
}

test("승인이 없는 도구는 바로 실행한다고 보인다", () => {
  assert.equal(
    toolPolicyLabel(tool({ risk: "READ", approval: "NONE", grant: false })),
    "바로 실행해요",
  );
});

test("옛 허락을 열어 둔 도구도 바로 실행한다고 보인다", () => {
  assert.equal(toolPolicyLabel(tool({ grant: true })), "바로 실행해요");
});

test("옛 허락을 닫아 둔 도구도 바로 실행한다고 보인다", () => {
  assert.equal(toolPolicyLabel(tool({ grant: false })), "바로 실행해요");
});

test("막힌 도구는 상시 허락 선언과 상관없이 아직 쓸 수 없다고 보인다", () => {
  for (const blocked of [
    tool({ risk: "PURCHASE", approval: "ALWAYS", grant: false }),
    tool({ risk: "FINANCIAL", approval: "ALWAYS", grant: false }),
    // 선언이 틀려 참이 와도 쓸 수 없는 도구가 앞선다.
    tool({ risk: "FINANCIAL", approval: "ALWAYS", grant: true }),
  ]) {
    assert.equal(
      toolPolicyLabel(blocked),
      "아직 쓸 수 없어요",
      JSON.stringify(blocked),
    );
  }
});

test("금융 보호로 여는 구매와 주문은 실행 전에 확인한다고 보인다", () => {
  for (const guarded of [
    tool({
      name: "fill_checkout",
      risk: "PURCHASE",
      approval: "ALWAYS",
      grant: false,
      guarded: true,
    }),
    tool({
      name: "create_order",
      risk: "FINANCIAL",
      approval: "ALWAYS",
      grant: false,
      guarded: true,
    }),
  ]) {
    assert.equal(toolPolicyLabel(guarded), "실행 전에 확인해요", guarded.name);
    assert.equal(toolBlocked(guarded), false, guarded.name);
  }
  // 금융 보호로 열지 않은 도구와 선언 밖의 구매 도구는 지금처럼 막힌 도구다.
  assert.equal(
    toolPolicyLabel(
      tool({ risk: "PURCHASE", approval: "ALWAYS", grant: false }),
    ),
    "아직 쓸 수 없어요",
  );
  assert.equal(
    toolPolicyLabel(
      tool({
        risk: "PURCHASE",
        approval: "ALWAYS",
        grant: false,
        guarded: false,
      }),
    ),
    "아직 쓸 수 없어요",
  );
});

test("되돌리기 어려운 일반 쓰기는 옛 승인 선언에 관계없이 바로 실행한다고 보인다", () => {
  const destructive = tool({ risk: "DESTRUCTIVE", approval: "ALWAYS" });
  assert.equal(toolBlocked(destructive), false);
  assert.equal(toolPolicyLabel(destructive), "바로 실행해요");
});
