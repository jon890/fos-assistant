import assert from "node:assert/strict";
import { mkdtempSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { test, type TestContext } from "node:test";

import {
  currentHealth,
  parseUpArgs,
  pyYamlProblem,
  readSlotOwner,
  slotOwnerProblem,
  startClaimed,
  tearDown,
  type TearDownSteps,
} from "./local-stack.ts";

function folder(t: TestContext): string {
  const dir = mkdtempSync(join(tmpdir(), "local-stack-owner-"));
  t.after(() => rmSync(dir, { recursive: true, force: true }));
  return dir;
}

function steps(calls: string[], left?: string[]): TearDownSteps {
  return {
    stopCreators: () => calls.push("stop"),
    removeBrowsers: () => calls.push("browsers"),
    removeSandboxes: () => calls.push("sandboxes"),
    composeDown: () => calls.push("compose-down"),
    leftoverNetwork: () => left,
  };
}

const owner = { branch: "feat/a", since: "2026-12-23T01:00:00.000Z" };

test("슬롯을 내릴 때 브라우저와 실행 공간을 지운 뒤에 compose 를 내린다", () => {
  const calls: string[] = [];
  tearDown("fos-local-x", steps(calls));
  assert.deepEqual(calls, ["stop", "browsers", "sandboxes", "compose-down"]);
});

test("내린 뒤에도 슬롯의 망이 남으면 붙어 있는 컨테이너 이름을 알리고 실패한다", () => {
  assert.throws(
    () => tearDown("fos-local-x", steps([], ["fos-browser-1"])),
    /fos-local-x 이 남았다.*fos-browser-1/,
  );
});

test("다른 워크트리가 돌리고 있는 슬롯은 누가 쓰는지와 전용 슬롯 방법을 알리고 막는다", (t) => {
  const other = folder(t);
  const problem = slotOwnerProblem(
    { ...owner, worktree: other },
    { worktree: folder(t), running: true, slot: "default" },
  );
  assert.ok(problem);
  assert.ok(problem.includes(other));
  assert.match(problem, /feat\/a.*2026-12-23 10:00:00 KST/);
  assert.match(problem, /--slot <이름>/);
  assert.match(problem, /--take-over/);
});

test("같은 워크트리, 내려간 슬롯, 지운 워크트리, 표시 없는 슬롯은 막지 않는다", (t) => {
  const mine = folder(t);
  const other = folder(t);
  const up = { worktree: mine, running: true, slot: "a" };
  assert.equal(slotOwnerProblem({ ...owner, worktree: mine }, up), undefined);
  assert.equal(
    slotOwnerProblem({ ...owner, worktree: other }, { ...up, running: false }),
    undefined,
  );
  assert.equal(
    slotOwnerProblem({ ...owner, worktree: join(other, "gone") }, up),
    undefined,
  );
  assert.equal(slotOwnerProblem(undefined, up), undefined);
});

test("슬롯 소유 표시가 없거나 깨졌으면 없는 것으로 읽는다", (t) => {
  const file = join(folder(t), "owner.json");
  assert.equal(readSlotOwner(file), undefined);
  writeFileSync(file, "{broken");
  assert.equal(readSlotOwner(file), undefined);
  writeFileSync(file, '{"worktree":"/w"}');
  assert.equal(readSlotOwner(file), undefined);
});

test("up 의 --take-over 는 서비스 이름과 섞여도 옵션으로 읽는다", () => {
  assert.deepEqual(parseUpArgs(["--take-over", "backend", "--no-deps"]), {
    services: ["backend"],
    noDeps: true,
    takeOver: true,
  });
  assert.equal(parseUpArgs([]).takeOver, undefined);
});

test("PyYAML 이 없으면 설치 방법을 알리고, 있으면 그냥 지나간다", () => {
  assert.match(pyYamlProblem(() => false) ?? "", /PyYAML.*pip install/);
  assert.equal(
    pyYamlProblem(() => true),
    undefined,
  );
});

test("소유 검사가 멈추면 슬롯 상태를 바꾸지 않고, 내려간 슬롯은 검사부터 잠금 안에서 한다", () => {
  const calls: string[] = [];
  const steps = (running: boolean, claim: () => void) => ({
    running,
    locked: (run: () => void) => {
      calls.push("lock");
      run();
      calls.push("unlock");
    },
    claim,
    work: () => calls.push("work"),
  });
  startClaimed(steps(false, () => calls.push("claim")));
  assert.deepEqual(calls.splice(0), ["lock", "claim", "work", "unlock"]);
  startClaimed(steps(true, () => calls.push("claim")));
  assert.deepEqual(calls.splice(0), ["claim", "work"]);
  assert.throws(
    () =>
      startClaimed(
        steps(true, () => {
          throw new Error("다른 워크트리");
        }),
      ),
    /다른 워크트리/,
  );
  assert.deepEqual(calls, []);
});

test("저장된 상태가 healthy 여도 지금 세 번 이어서 답하지 않으면 unhealthy 로 본다", () => {
  const answers = (list: boolean[]) => {
    let pauses = 0;
    const health = currentHealth(
      "healthy",
      () => list.shift() ?? assert.fail("검사를 더 불렀다"),
      () => pauses++,
    );
    return { health, pauses };
  };
  assert.deepEqual(answers([true]), { health: "healthy", pauses: 0 });
  assert.deepEqual(answers([false, false, true]), {
    health: "healthy",
    pauses: 2,
  });
  assert.deepEqual(answers([false, false, false]), {
    health: "unhealthy",
    pauses: 2,
  });
});

test("저장된 상태가 healthy 가 아니면 다시 검사하지 않고 그대로 쓴다", () => {
  for (const saved of ["starting", "unhealthy", ""])
    assert.equal(
      currentHealth(
        saved,
        () => assert.fail("검사를 불렀다"),
        () => assert.fail("기다렸다"),
      ),
      saved,
    );
});
