// 실제 브라우저 테스트의 도우미가 프로세스가 끝난 까닭을 알리고, 창에 답한 뒤에만 탭을 닫는지 확인한다.

import assert from "node:assert/strict";
import { test } from "node:test";
import { ScreenCdp, connectBrowser } from "../../service/stream/stream-cdp.ts";
import { lastWords, LiveBrowser, SHOP, until } from "./live-browser.ts";

test("종료 까닭의 오류 출력에는 주소의 계정과 쿼리, 조각을 담지 않는다", () => {
  assert.equal(
    lastWords(
      "앞 줄\nfailed http://me:pw@shop.example.org/pay?token=secret#part next\nws://127.0.0.1:1/devtools?key=secret\n",
    ),
    "앞 줄\nfailed http://shop.example.org/pay next\nws://127.0.0.1:1/devtools",
  );
});

test(
  "테스트 도중 Chromium 이 끝나면 연결 오류 대신 종료 코드와 신호를 실패 글에 보인다",
  { skip: !process.env.TEST_CHROMIUM, timeout: 60_000 },
  async (t) => {
    const live = await LiveBrowser.start();
    t.after(() => live.stop());
    const browser = await connectBrowser(live.cdpPort, t.signal);
    void browser.send("Browser.crash").catch(() => {});
    await assert.rejects(async () => {
      // 끊기기 전의 요청은 답을 받을 수 있다
      for (;;) await live.tabs();
    }, /Chromium 프로세스가 테스트 도중 끝났다\. 종료 코드 \S+, 신호 \S+, 마지막 오류 출력:/);
  },
);

test(
  "창에 답한 결과가 늦게 와도 창이 닫힌 뒤에만 탭을 닫아 Chromium 이 죽지 않는다",
  { skip: !process.env.TEST_CHROMIUM, timeout: 60_000 },
  async (t) => {
    const connect = ScreenCdp.connect;
    const events: string[] = [];
    t.mock.method(
      ScreenCdp,
      "connect",
      async (...args: Parameters<typeof connect>) => {
        const page = await connect.apply(ScreenCdp, args);
        const send = page.send;
        page.send = async (method, params) => {
          if (method !== "Page.handleJavaScriptDialog")
            return send(method, params);
          await new Promise((done) => setTimeout(done, 300));
          const answer = await send(method, params);
          events.push("창이 닫혔다");
          return answer;
        };
        return page;
      },
    );
    const live = await LiveBrowser.start();
    t.after(() => live.stop());
    live.pages.set("/frame", "<iframe></iframe>");
    const tab = await live.create(SHOP + "frame");
    await live.create("about:blank");
    await until(
      () =>
        live.evaluate(
          tab,
          "location.pathname === '/frame' && document.readyState === 'complete' && frames.length === 1",
        ) as Promise<boolean>,
      10_000,
      "끼운 화면까지 열림",
    );
    await live.inject(tab, "setTimeout(()=>frames[0].alert('x'),0)");
    await live.shown(tab);
    await live.close(tab);
    events.push("탭을 닫았다");
    assert.deepEqual(events, ["창이 닫혔다", "탭을 닫았다"]);
    assert.ok((await live.tabs()).length > 0);
  },
);
