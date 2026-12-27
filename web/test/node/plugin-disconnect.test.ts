import assert from "node:assert/strict";
import test from "node:test";
import { createElement, type ComponentType } from "react";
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

const { ConnectorCatalog } = loadMounted<{
  ConnectorCatalog: ComponentType<{ filter: null }>;
}>("src/components/connector/connector-catalog.tsx");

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

test("목록에서 안내한 로그인을 지우면 그 이름을 안내에서 빼고, 모두 지우면 다시 읽기에 실패한 뒤에도 안내를 거둔다", async (t) => {
  // 켜면 끊기는 값을 지운 뒤 실패하고, 목록도 읽지 못한다.
  let broken = false;
  let sites = ["가 사이트", "나 사이트", "다른 사이트"];
  const list = () => ({
    available: true,
    deleted: [],
    items: sites.map((siteName) => ({
      site: siteName,
      siteName,
      username: "",
      savedAt: "2026-12-01T00:00:00Z",
      lastUsedAt: null,
      status: "READY",
      enabled: true,
      history: { recent: [], older: 0 },
      method: null,
    })),
  });
  answerRequests(t, ({ method, path }) => {
    if (path === "/api/connectors")
      return [
        {
          ...CONNECTOR,
          myStatus: "READY",
          available: true,
          bindings: [],
          fields: [],
          tools: [],
        },
      ];
    if (path === "/api/browser") return { enabled: false };
    if (path === "/api/use-cases") return { available: [], connectable: [] };
    if (method === "DELETE" && path === "/api/connections/demo")
      return {
        ...CONNECTION_DEFAULTS,
        connectorId: "demo",
        status: "DISCONNECTED",
        browserLogin: {
          status: "REMAINS",
          siteNames: ["가 사이트", "나 사이트"],
          browserEnabled: true,
        },
      };
    if (method === "DELETE")
      sites = sites.filter(
        (site) => !decodeURIComponent(path).endsWith(`/${site}`),
      );
    if (broken) return Response.json({ code: "INTERNAL" }, { status: 500 });
    return list();
  });
  // 화면은 안내 링크로 왔는지 주소의 해시로 본다. 시험 도구의 window 에는 주소가 없다.
  Object.assign(window, { location: { hash: "" } });
  t.after(() => Reflect.deleteProperty(window, "location"));
  const screen = await mount(
    t,
    createElement(ConnectorCatalog, { filter: null }),
  );
  const remove = async (name: string) => {
    // 줄의 끊기를 누르면 확인 창의 끊기가 하나 더 생긴다. 이름표가 없는 것이 확인 창의 단추다.
    const button = (label: string | null) =>
      screen
        .buttons("끊기")
        .find((found) => found.attr("aria-label") === label)!;
    await button(`${name} 끊기`).click();
    await button(null).click();
    return screen.all("browser-login-remains").map(({ text }) => text);
  };

  assert.match((await remove("메모"))[0]!, /가 사이트, 나 사이트 로그인은/);
  assert.match(
    (await remove("다른 사이트"))[0]!,
    /가 사이트, 나 사이트 로그인은/,
  );
  assert.match((await remove("가 사이트"))[0]!, /저장한 나 사이트 로그인은/);
  // 지운 뒤 실패하고 다시 읽기도 실패하면 모르므로 안내를 둔다. 다시 읽어 없는 것을 알면 거둔다.
  broken = true;
  assert.match((await remove("나 사이트"))[0]!, /저장한 나 사이트 로그인은/);
  broken = false;
  await screen.click("다시 읽기");
  assert.equal(screen.all("browser-login-remains").length, 0);
});
