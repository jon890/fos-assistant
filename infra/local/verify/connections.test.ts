import assert from "node:assert/strict";
import test from "node:test";

import "../shared/test-slot.ts";
import type { call } from "../shared/api.ts";
import {
  type Connector,
  connectionStates,
  parseWaitArgs,
  waitConnections,
} from "./connections.ts";

const binding = {
  agentCode: "main",
  status: "PENDING" as const,
  restartRequired: false,
  applyFailed: false,
  removed: false,
  installStalled: false,
  preparing: true,
};
const ready = { ...binding, status: "READY" as const, preparing: false };
const connector = (id: string, ...bindings: Connector["bindings"]) => ({
  id,
  myStatus: "READY" as const,
  needsShell: true,
  bindings,
});
const person = {
  name: "관리자",
  email: "admin@example.invalid",
  evaluation: false,
  token: "token",
};

/** 읽을 때마다 다음 답을 주는 서버다. 마지막 답은 되풀이한다. 기다리면 시계가 그만큼 간다. */
function server(rounds: (Connector[] | number)[], attachment: unknown = null) {
  let clock = 0;
  let read = 0;
  const lines: string[] = [];
  const request = (async (_token: string, _method: string, route: string) => {
    if (route !== "/connectors") return Response.json({ attachment });
    const round = rounds[Math.min(read++, rounds.length - 1)];
    return typeof round === "number"
      ? new Response(null, { status: round })
      : Response.json(round);
  }) as unknown as typeof call;
  const run = (minutes = 10, only: string[] = []) =>
    waitConnections({ minutes, only }, (line) => lines.push(line), {
      request,
      people: async () => [person],
      wait: async (ms) => (clock += ms),
      now: () => clock,
    });
  return { run, lines, clock: () => clock };
}

test("연결의 상태를 에이전트마다 준비됨, 기다림, 멈춤으로 가른다", () => {
  const state = (it: Partial<typeof binding>) =>
    connectionStates("관리자", connector("a", { ...binding, ...it }))[0].state;
  assert.equal(state({}), "waiting");
  assert.equal(state({ status: "READY", preparing: false } as never), "ready");
  assert.equal(state({ restartRequired: true }), "waiting");
  assert.equal(state({ applyFailed: true, preparing: false }), "stopped");
  assert.equal(state({ installStalled: true }), "stopped");
  assert.equal(state({ removed: true }), "stopped");
  // 서버가 이어 가지 않는 PENDING 은 기다려도 끝나지 않는다
  assert.equal(state({ preparing: false }), "stopped");
  assert.deepEqual(
    connectionStates("관리자", { ...connector("a"), myStatus: "DISCONNECTED" }),
    [],
  );
});

test("모두 준비될 때까지 기다리고 연결마다 한 줄을 낸다", async () => {
  const it = server([
    [connector("a", ready), connector("b", binding)],
    503,
    [connector("a", ready), connector("b", ready)],
  ]);
  assert.equal(await it.run(), true);
  assert.deepEqual(it.lines, [
    "준비됨  관리자 a → main",
    "준비됨  관리자 b → main",
  ]);
});

test("실패로 멈춘 연결은 바로 한 번 알리고 나머지만 기다린 뒤 실패로 끝난다", async () => {
  const failed = { ...binding, applyFailed: true, preparing: false };
  const it = server([
    [connector("a", failed), connector("b", binding)],
    [connector("a", failed), connector("b", binding)],
    [connector("a", failed), connector("b", ready)],
  ]);
  assert.equal(await it.run(), false);
  assert.deepEqual(it.lines, [
    "멈춤  관리자 a → main: 반영에 실패했다 (나머지는 계속 기다린다)",
    "멈춤  관리자 a → main: 반영에 실패했다",
    "준비됨  관리자 b → main",
  ]);
});

test("멈춘 연결만 남으면 기다리지 않고 끝난다", async () => {
  const it = server([[connector("a")]], {
    status: "FAILED",
    reason: "SOME_CODE",
  });
  assert.equal(await it.run(), false);
  assert.equal(it.clock(), 0);
  assert.match(it.lines[0], /^멈춤 {2}관리자 a: .*SOME_CODE/);
});

test("값 확인이 끝나지 않은 연결은 잠깐 기다리고, 이어지면 멈춘 것으로 본다", async () => {
  const unchecked = { ...connector("a"), myStatus: "PENDING" as const };
  const passed = server([[unchecked], [connector("a", ready)]]);
  assert.equal(await passed.run(), true);
  const stuck = server([[unchecked]]);
  assert.equal(await stuck.run(), false);
  assert.equal(stuck.clock(), 60_000);
  assert.match(stuck.lines.at(-1)!, /^멈춤 {2}관리자 a/);
});

test("떼어 둔 연결은 60초만 기다리고 실패로 세지 않은 채 따로 알린다", async () => {
  const it = server([[connector("a"), connector("b", ready)]]);
  assert.equal(await it.run(), true);
  assert.equal(it.clock(), 60_000);
  assert.deepEqual(it.lines, [
    "붙지 않음  관리자 a: 에이전트에 붙어 있지 않다",
    "준비됨  관리자 b → main",
  ]);
});

test("저절로 붙는 연결이 60초 동안 붙지 않으면 실패이고, 필요한 연결만 이름을 주면 된다", async () => {
  const connectors = [
    { ...connector("a"), needsShell: false },
    connector("b", ready),
    connector("c", ready),
  ];
  const it = server([connectors]);
  assert.equal(await it.run(), false);
  assert.equal(it.clock(), 60_000);
  assert.match(it.lines[0], /^멈춤 {2}관리자 a: .*wait-connections <연결 id>/);
  const named = server([connectors]);
  assert.equal(await named.run(10, ["b", "c"]), true);
  assert.equal(named.clock(), 0);
  assert.equal(named.lines.length, 2);
});

test("붙어 있지 않다가 60초 안에 붙으면 이어서 기다린다", async () => {
  const it = server([
    [connector("a")],
    [connector("a", binding)],
    [connector("a", ready)],
  ]);
  assert.equal(await it.run(), true);
  assert.deepEqual(it.lines, ["준비됨  관리자 a → main"]);
});

test("이름을 준 연결만 보고, 붙어 있지 않거나 없으면 실패로 끝난다", async () => {
  const connectors = [connector("a"), connector("b", ready)];
  const detached = server([connectors]);
  assert.equal(await detached.run(10, ["a"]), false);
  assert.equal(detached.clock(), 60_000);
  assert.deepEqual(detached.lines, [
    "멈춤  관리자 a: 에이전트에 붙어 있지 않다",
  ]);
  const named = server([connectors]);
  assert.equal(await named.run(10, ["b"]), true);
  assert.equal(named.clock(), 0);
  const absent = server([connectors]);
  assert.equal(await absent.run(10, ["b", "c"]), false);
  assert.match(absent.lines.at(-1)!, /^없음 {2}c/);
});

test("시간이 다 되면 준비되지 않은 연결의 상태를 내고 실패로 끝난다", async () => {
  const it = server([[connector("a", ready), connector("b", binding)]]);
  assert.equal(await it.run(1), false);
  assert.equal(it.clock(), 60_000);
  assert.deepEqual(it.lines, [
    "1분 안에 모두 준비되지 않았다",
    "준비됨  관리자 a → main",
    "준비 안 됨  관리자 b → main: 반영하는 중",
  ]);
});

test("권한 오류는 기다리지 않고 멈춘다", async () => {
  const it = server([401]);
  await assert.rejects(it.run(), /HTTP 401/);
  assert.equal(it.clock(), 0);
});

test("연결이 없으면 없다고 알린다", async () => {
  const it = server([[]]);
  assert.equal(await it.run(), true);
  assert.deepEqual(it.lines, ["이 슬롯에 연결이 없다"]);
});

test("기다릴 분은 0 보다 큰 수만 받는다", () => {
  assert.deepEqual(parseWaitArgs([]), { minutes: 10, only: [] });
  assert.deepEqual(parseWaitArgs(["a", "--minutes", "3", "b"]), {
    minutes: 3,
    only: ["a", "b"],
  });
  for (const args of [["--minutes"], ["--minutes", "0"], ["--x"]])
    assert.throws(() => parseWaitArgs(args), /사용법/);
});
