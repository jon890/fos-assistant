import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import test from "node:test";
import { greenRunsPath, lastGreen } from "./push-base.ts";

test("중간 커밋의 CI 가 취소됐으면 그 앞에서 통과한 커밋을 기준으로 삼아 건너뛴 커밋의 변경도 검사한다", () => {
  // main 은 a, b, c, d 순서다. c 의 CI 는 취소돼 성공 목록에 없고 지금은 d 를 검사한다.
  const order = ["a", "b", "c", "d", "e"];
  const upTo = (head: string) => (sha: string) =>
    order.indexOf(sha) <= order.indexOf(head);
  const green = (...shas: string[]) =>
    shas.map((sha) => ({ id: order.indexOf(sha), head_sha: sha }));
  assert.equal(lastGreen(green("a", "b"), "d", upTo("d")), "b");
  // 옛 커밋을 다시 돌리면 자기 자신과 뒤 커밋은 기준이 아니다.
  assert.equal(lastGreen(green("a", "d", "e"), "d", upTo("d")), "a");
  assert.equal(lastGreen(green("e"), "d", upTo("d")), undefined);
  assert.match(greenRunsPath("o/r"), /event=push&branch=main&status=success/);
});

test("main push 의 마이그레이션 검사는 이 기준을 쓰고, unit job 은 실행 목록을 읽을 권한만 더 갖는다", () => {
  const ci = readFileSync(".github/workflows/ci.yml", "utf8");
  const unit = ci.slice(
    ci.indexOf("\n  unit:\n"),
    ci.indexOf("\n  bun-audit:\n"),
  );
  assert.match(
    unit,
    /^ {4}permissions:\n {6}contents: read\n {6}actions: read\n {4}steps:/m,
  );
  assert.match(
    unit,
    /if \[ -n "\$PUSH_BEFORE" \]; then\n +MIGRATION_BASE="\$\(node scripts\/ci\/push-base\.ts "\$PUSH_BEFORE"\)"/,
  );
});
