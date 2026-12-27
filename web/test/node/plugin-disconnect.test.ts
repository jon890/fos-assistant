import assert from "node:assert/strict";
import test from "node:test";
import { createElement } from "react";
import { answerRequests, loadMounted, mount } from "./mounted-screen.ts";
import {
  CONNECTION_DEFAULTS,
  CONNECTOR_DEFAULTS,
} from "../browser/connector-fixture.ts";

/** 연결 목록의 「끊기」 가 끊은 결과로 남은 로그인을 알리는지 실제 부품으로 본다. 확인 창과 목록 다시 읽기는 connections-list.spec.ts 가 본다. */

const { usePluginDisconnect } = loadMounted<{
  usePluginDisconnect(onChanged: () => void): {
    ask(connector: object): void;
    view: React.ReactNode;
  };
}>("src/components/connector/plugin-disconnect.tsx");

const CONNECTOR = { ...CONNECTOR_DEFAULTS, id: "demo", title: "메모" };

function List() {
  const disconnect = usePluginDisconnect(() => {});
  return createElement(
    "div",
    null,
    createElement(
      "button",
      { onClick: () => disconnect.ask(CONNECTOR) },
      "카드의 끊기",
    ),
    disconnect.view,
  );
}

test("목록에서 끊으면 허락 취소 결과가 없어도 남은 로그인을 알리고, 다시 끊으면 새 결과로 바꾼다", async (t) => {
  const answers = [
    { status: "REMAINS", siteNames: ["메모 사이트"], browserEnabled: true },
    { status: "UNKNOWN", siteNames: [], browserEnabled: true },
    { status: "NONE", siteNames: [], browserEnabled: true },
  ];
  answerRequests(t, () => ({
    ...CONNECTION_DEFAULTS,
    connectorId: "demo",
    status: "DISCONNECTED",
    browserLogin: answers.shift(),
  }));
  const screen = await mount(t, createElement(List));
  const disconnect = async () => {
    await screen.click("카드의 끊기");
    await screen.click("끊기");
    return screen.all("browser-login-remains").map(({ text }) => text);
  };

  assert.match((await disconnect())[0]!, /저장한 메모 사이트 로그인은 남아/);
  assert.equal(screen.all("oauth-revoke").length, 0);
  assert.match((await disconnect())[0]!, /남아 있는지는 알 수 없어요/);
  assert.deepEqual(await disconnect(), []);
});
