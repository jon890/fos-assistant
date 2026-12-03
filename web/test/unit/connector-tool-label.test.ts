import assert from "node:assert/strict";
import test from "node:test";
import { type ConnectorTool, toolBlocked, toolPolicyLabel } from "../../src/lib/connection.ts";

/** 쓰기 도구 하나다. 검사마다 달라지는 칸만 덮어쓴다. */
function tool(change: Partial<ConnectorTool>): ConnectorTool {
  return { name: "write_note", title: null, risk: "WRITE", approval: "REQUIRED", grant: true, ...change };
}

test("승인이 없는 도구는 바로 실행한다고 보인다", () => {
  assert.equal(toolPolicyLabel(tool({ risk: "READ", approval: "NONE", grant: false })), "바로 실행해요");
});

test("상시 허락을 줄 수 있는 승인 도구는 실행 전에 묻는다고 보인다", () => {
  assert.equal(toolPolicyLabel(tool({ grant: true })), "실행 전에 물어봐요");
});

test("상시 허락을 닫은 승인 도구는 실행할 때마다 묻는다고 보인다", () => {
  assert.equal(toolPolicyLabel(tool({ grant: false })), "실행할 때마다 물어봐요");
});

test("막힌 도구는 상시 허락 선언과 상관없이 아직 쓸 수 없다고 보인다", () => {
  for (const blocked of [
    tool({ approval: "ALWAYS", grant: false }),
    tool({ risk: "DESTRUCTIVE", approval: "ALWAYS", grant: false }),
    tool({ risk: "FINANCIAL", approval: "ALWAYS", grant: false }),
    // 선언이 틀려 참이 와도 쓸 수 없는 도구가 앞선다.
    tool({ approval: "ALWAYS", grant: true }),
  ]) {
    assert.equal(toolPolicyLabel(blocked), "아직 쓸 수 없어요", JSON.stringify(blocked));
  }
});

test("금융 보호로 여는 구매와 금융 도구는 다른 승인 도구처럼 실행할 때마다 묻는다고 보이고 막힌 도구가 아니다", () => {
  for (const guarded of [
    tool({ name: "fill_checkout", risk: "PURCHASE", approval: "ALWAYS", grant: false, guarded: true }),
    tool({ name: "create_order", risk: "FINANCIAL", approval: "ALWAYS", grant: false, guarded: true }),
  ]) {
    assert.equal(toolPolicyLabel(guarded), "실행할 때마다 물어봐요", guarded.name);
    assert.equal(toolBlocked(guarded), false, guarded.name);
  }
  // 금융 보호 표시가 없는 옛 응답과 선언 밖의 구매 도구는 지금처럼 막힌 도구다.
  assert.equal(toolPolicyLabel(tool({ risk: "PURCHASE", approval: "ALWAYS", grant: false })), "아직 쓸 수 없어요");
  assert.equal(toolPolicyLabel(tool({ risk: "PURCHASE", approval: "ALWAYS", grant: false, guarded: false })), "아직 쓸 수 없어요");
});
