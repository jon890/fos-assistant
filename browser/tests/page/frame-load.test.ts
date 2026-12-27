// 비서가 연 화면에 끼운 프레임이 빠짐없이 열리는지 실제 Chromium 으로 확인한다.

import assert from "node:assert/strict";
import { test } from "node:test";
import { fetchGuard } from "../../service/act/document-guard.ts";
import { BrowserConnection } from "../../service/server/connection.ts";
import { desk } from "../act/dialog-desk.ts";
import { SHOP, until } from "../support/live-browser.ts";

test(
  "실제 Chromium 에서 이동 감시를 끄는 순간에 열리기 시작한 프레임도 모두 사이트에 요청을 보낸다",
  { skip: !process.env.TEST_CHROMIUM, timeout: 60_000 },
  async (t) => {
    const { live, fresh } = await desk(t);
    const connection = new BrowserConnection(live.cdpPort);
    const names = Array.from({ length: 10 }, (_, i) => `/inner-${i}`);
    live.pages.set(
      "/frames",
      names
        .map((name, i) => {
          const site = i % 2 ? "http://a.example.net" : SHOP.slice(0, -1);
          return `<iframe src="${site}${name}"></iframe>`;
        })
        .join(""),
    );
    // 프레임의 요청이 시작하는 때는 그때그때 다르다. 문서가 바뀐 뒤 끄는 때를 조금씩 옮겨 가며 겹치게 한다
    for (let turn = 0; turn < 30; turn++) {
      const tab = await fresh();
      const { page, session } = (await connection.session(tab, t.signal))!;
      const missing = new Set(names);
      for (const name of names)
        void live.requested(name).then(
          () => missing.delete(name),
          () => {},
        );
      const guard = await fetchGuard(
        session,
        async () => async () => 0,
        () => true,
      );
      await page.goto(SHOP + "frames", { waitUntil: "commit" });
      await new Promise((done) => setTimeout(done, (turn % 8) * 2));
      await guard.stop();
      await until(
        async () => missing.size === 0,
        5000,
        () => `${turn}번째 화면의 프레임 요청(${[...missing].join(", ")})`,
      );
    }
    assert.ok(connection.attached());
  },
);
