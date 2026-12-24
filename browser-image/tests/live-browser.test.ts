// 실제 브라우저 테스트의 도우미가 프로세스가 끝난 까닭을 알리는지 확인한다.

import assert from "node:assert/strict";
import { test } from "node:test";
import { connectBrowser } from "../service/stream-cdp.ts";
import { lastWords, LiveBrowser } from "./live-browser.ts";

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
