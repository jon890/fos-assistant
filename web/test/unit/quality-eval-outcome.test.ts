import assert from "node:assert/strict";
import test from "node:test";
import {
  evalReceipt,
  readEvalReceipt,
  startOutcome,
} from "../../packages/admin/src/lib/quality-eval-outcome.ts";

const receipt = {
  publicId: "0195f1aa-0000-7000-8000-000000000001",
  status: "RUNNING",
};
test("접수된 평가와 이미 도는 평가는 번호와 상태를 유지한다", async () => {
  for (const status of [202, 200]) {
    const found = await startOutcome(
      Promise.resolve(Response.json(receipt, { status })),
      "여기에",
    );
    assert.equal(found.error, false);
    assert.deepEqual(found.receipt, receipt);
  }
});

test("없는 번호와 상태, HTML, 204, 응답 유실과 서버 오류는 접수 여부를 모른다", async () => {
  for (const response of [
    Response.json({}, { status: 202 }),
    Response.json({ ...receipt, publicId: "../other" }, { status: 200 }),
    Response.json({ ...receipt, status: "UNKNOWN" }, { status: 200 }),
    new Response("<html>not a receipt</html>", { status: 200 }),
    new Response(null, { status: 204 }),
    Response.json({ code: "INTERNAL_ERROR" }, { status: 500 }),
    Response.json({ code: "UPSTREAM_TIMEOUT" }, { status: 408 }),
    Response.json({ code: "VALIDATION_FAILED" }, { status: 400 }),
    Response.json({ code: "QUALITY_RUN_BUSY" }, { status: 429 }),
  ]) {
    const found = await startOutcome(Promise.resolve(response), "여기에");
    assert.equal(found.error, true);
    assert.equal(found.uncertain, true);
    assert.equal(found.receipt, undefined);
  }
  const lost = await startOutcome(
    Promise.reject(new Error("connection lost")),
    "여기에",
  );
  assert.equal(lost.uncertain, true);
});

test("명시적 거절은 그 까닭을 그대로 보여 준다", async () => {
  const found = await startOutcome(
    Promise.resolve(
      Response.json({ code: "QUALITY_RUN_BUSY" }, { status: 409 }),
    ),
    "여기에",
  );
  assert.equal(found.error, true);
  assert.equal(found.uncertain, undefined);
  assert.match(found.text, /다른 평가가 돌고 있거나/);
});

test("받은 평가 번호와 같은 응답의 상태만 다시 확인한다", async () => {
  const completed = { ...receipt, status: "PASSED" };
  assert.deepEqual(
    await readEvalReceipt(
      Promise.resolve(Response.json(completed)),
      receipt.publicId,
    ),
    completed,
  );
  assert.equal(
    await readEvalReceipt(
      Promise.resolve(
        Response.json({
          ...completed,
          publicId: "0195f1aa-0000-7000-8000-000000000002",
        }),
      ),
      receipt.publicId,
    ),
    undefined,
  );
  assert.equal(
    await readEvalReceipt(
      Promise.resolve(new Response(null, { status: 404 })),
      receipt.publicId,
    ),
    undefined,
  );
  assert.equal(
    await readEvalReceipt(
      Promise.reject(new Error("offline")),
      receipt.publicId,
    ),
    undefined,
  );
  assert.equal(evalReceipt(null), undefined);
});
