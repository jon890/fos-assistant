// 서비스의 연결로 선택한 탭에서 Playwright 클릭이 연 창을 찾아 읽고 조작한다.
import assert from "node:assert/strict";
import { BrowserConnection } from "/usr/local/lib/browser-service/server/connection.ts";
import { cdpHttp } from "/usr/local/lib/browser-service/server/operations.ts";

const port = Number(process.env.PROBE_PORT);
const cdp = cdpHttp(port);
const connection = new BrowserConnection(port);
const signal = AbortSignal.timeout(8000);
const parent = await cdp.create(process.env.PROBE_SITE, signal);
const browser = await connection.get(signal);
const events = await browser.newBrowserCDPSession();
let childId;
try {
  await events.send("Target.setDiscoverTargets", { discover: true });
  const { page } = await connection.session(parent.id, signal);
  await page.setContent('<a href="/?child" target="_blank">열기</a>');
  const created = Promise.withResolvers();
  events.on("Target.targetCreated", ({ targetInfo }) => {
    if (targetInfo.type === "page" && targetInfo.openerId === parent.id)
      created.resolve(targetInfo.targetId);
  });
  signal.addEventListener("abort", () => created.reject(signal.reason), {
    once: true,
  });
  await page.getByText("열기").click({ timeout: 3000 });
  childId = await created.promise;
  const child = (await connection.session(childId, signal)).page;
  await child.waitForURL("**/?child", { timeout: 3000 });
  assert.match(await child.title(), /^probe /);
  await child.setContent('<button onclick="this.textContent=1">선택</button>');
  await child.getByRole("button").click({ timeout: 3000 });
  await child.getByText("1").waitFor({ timeout: 3000 });
  assert.ok((await child.screenshot({ timeout: 3000 })).length > 0);
  console.log(JSON.stringify({ playwright_popup: true }));
} finally {
  if (childId) await cdp.close(childId, AbortSignal.timeout(2000));
  await cdp.close(parent.id, AbortSignal.timeout(2000));
  await events.detach();
  await browser.close();
}
