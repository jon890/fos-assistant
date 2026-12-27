import assert from "node:assert/strict";
import test, { type TestContext } from "node:test";
import { createElement, type ComponentType } from "react";
import {
  answerRequests,
  loadMounted,
  mount,
  pass,
  type Asked,
} from "./mounted-screen.ts";

/**
 * 「외부 서비스 연결」 맨 아래 브라우저 칸이 브라우저의 상태마다 무엇을 보이고 언제 다시 읽는지 실제 부품으로 본다(handoff-screen 스펙 REQ10).
 * 칸을 찾아가는 자리와 스위치, 로그아웃 확인 창은 connections-list.spec.ts 가 본다.
 */

const { BrowserSection } = loadMounted<{
  BrowserSection: ComponentType<{ ready: boolean }>;
}>("src/components/connector/browser-section.tsx");

const STOPPED = {
  enabled: true,
  exists: true,
  status: "STOPPED",
  agentControl: { enabled: false, adminAllowed: true },
};
const LOG_OUT = "모든 사이트에서 로그아웃";

async function open(t: TestContext, answer: (asked: Asked) => unknown) {
  t.mock.timers.enable({ apis: ["setTimeout"] });
  const asked = answerRequests(t, answer);
  const screen = await mount(
    t,
    createElement(BrowserSection, { ready: false }),
  );
  return {
    screen,
    logOut: () => screen.buttons(LOG_OUT)[0]!,
    alerts: () => screen.role("alert").map(({ text }) => text),
    reads: () => asked.filter(({ method }) => method === "GET").length,
  };
}

test("브라우저 기능이 꺼졌으면 칸이 없다", async (t) => {
  const { screen, reads } = await open(t, () => ({ enabled: false }));
  assert.equal(reads(), 1);
  assert.equal(screen.all("browser-section").length, 0);
});

test("브라우저가 없거나 켜고 끄는 중이면 로그아웃을 누를 수 없고 있으면 누를 수 있다", async (t) => {
  for (const [name, view, disabled] of [
    ["없음", { enabled: true, exists: false }, true],
    ["켜는 중", { ...STOPPED, status: "STARTING" }, true],
    ["끄는 중", { ...STOPPED, status: "STOPPING" }, true],
    ["꺼짐", STOPPED, false],
  ] as const)
    await t.test(name, async (t) => {
      const { logOut } = await open(t, () => view);
      assert.equal(logOut().disabled, disabled);
    });
});

test("상태를 읽지 못하면 문장으로 알리고 다시 읽으면 단추가 돌아온다", async (t) => {
  let broken = true;
  const { screen, logOut, alerts } = await open(t, () =>
    broken
      ? Response.json({ code: "INTERNAL", message: "x" }, { status: 500 })
      : STOPPED,
  );
  assert.match(alerts()[0]!, /^브라우저 상태를 읽지 못했어요\./);
  assert.equal(screen.buttons(LOG_OUT).length, 0);
  broken = false;
  await screen.click("다시 읽기");
  assert.deepEqual(alerts(), []);
  assert.equal(logOut().disabled, false);
});

test("로그아웃에 실패하면 확인 창을 닫고 코드가 아닌 문장으로 알린다", async (t) => {
  const { screen, logOut, alerts } = await open(t, ({ method }) =>
    method === "DELETE"
      ? Response.json(
          { code: "BROWSER_BUSY", message: "busy" },
          { status: 409 },
        )
      : STOPPED,
  );
  await logOut().click();
  await screen.role("alertdialog")[0]!.click("로그아웃");
  assert.equal(screen.role("alertdialog").length, 0);
  assert.equal(alerts().length, 1);
  assert.ok(alerts()[0]);
  assert.doesNotMatch(alerts()[0]!, /BROWSER_BUSY|busy/);
  assert.equal(logOut().disabled, false);
});

test("켜는 중에 열면 다 켜질 때까지 상태를 다시 읽고, 켜지면 더 읽지 않는다", async (t) => {
  let view = { ...STOPPED, status: "STARTING" };
  const { logOut, reads } = await open(t, () => view);
  assert.equal(reads(), 1);
  await pass(t, 2_000);
  assert.equal(reads(), 2);
  assert.equal(logOut().disabled, true);
  view = { ...STOPPED, status: "RUNNING" };
  await pass(t, 2_000);
  assert.equal(reads(), 3);
  assert.equal(logOut().disabled, false);
  await pass(t, 10_000);
  assert.equal(reads(), 3);
});
