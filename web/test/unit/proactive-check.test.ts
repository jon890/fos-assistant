import assert from "node:assert/strict";
import test from "node:test";
import {
  describeBlocker,
  describeLastCheck,
  type ProactiveCheckBlocker,
  type ProactiveCheckStatus,
} from "../../packages/shared/src/lib/proactive-check.ts";

/** 먼저 살펴보기 절의 글이다. 시작과 저장, 장애 중 끄기는 proactive-check.spec.ts 가 본다. */

type LastCheck = NonNullable<ProactiveCheckStatus["lastCheck"]>;

function last(fields: Record<string, unknown>): string {
  return describeLastCheck({
    status: "SUCCEEDED",
    outcome: null,
    invalidReason: null,
    skippedReason: null,
    ...fields,
  } as unknown as LastCheck);
}

test("결과를 읽지 못한 살펴보기는 답이 비었을 때와 형식이 틀렸을 때를 다른 말로 알린다", () => {
  assert.equal(last({ invalidReason: "EMPTY_ANSWER" }), "답을 받지 못했어요");
  assert.equal(
    last({ invalidReason: "NO_BLOCK" }),
    "결과 형식이 맞지 않아 정리하지 못했어요",
  );
  assert.equal(last({ outcome: "FINDINGS" }), "새로 알릴 것이 있었어요");
  assert.equal(last({ status: "RUNNING" }), "지금 살펴보는 중이에요");
});

test("막는 까닭은 준비 상태를 모르는 것과 켜진 도구를 나눠 할 일을 알린다", () => {
  const blocker = (code: string, toolsets: string[] = []) =>
    describeBlocker({ code, toolsets } as unknown as ProactiveCheckBlocker);
  assert.equal(
    blocker("READINESS_UNKNOWN"),
    "지금 준비 상태를 확인하지 못했어요. 매일 깨우기는 끌 수 있어요. 다시 켜려면 설정 화면을 새로 열어 주세요.",
  );
  assert.equal(
    blocker("TOOLSETS_NOT_ALLOWED", ["unknown-mcp"]),
    "unknown-mcp 도구가 켜져 있어서 살펴볼 수 없어요. 위 도구 절에서 꺼 주세요.",
  );
});
