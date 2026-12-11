// 컨테이너를 켠 직후 준비 확인이 통과하자마자 주소로 가기와 읽기를 연달아 불러 첫 호출부터 성공하는지 본다.
// 앞에서 아무 화면 동작도 부르지 않은 서비스여야 한다. 켜기(awaitReady)처럼 ready 의 attached 가 참이 될 때까지만 기다린다.
const started = performance.now();
let ready;
for (;;) {
  ready = await call("ready", undefined, "system").catch(() => null);
  if (ready?.result?.chromium && ready.result.attached) break;
  if (performance.now() - started > 15000)
    throw new Error(
      "ready 의 attached 가 참이 되지 않았다: " + JSON.stringify(ready),
    );
  await delay(50);
}
const attachedMs = Math.round(performance.now() - started);
const url = site + "first?q=probe-private-query";
const navigated = await call("screen.navigate", {
  url,
  ownedSites: [],
  pluginTabs: [],
});
assert.equal(navigated.code, undefined, "켠 직후 첫 주소로 가기 실패");
assert.equal(navigated.result.arrivedUrl, url);
assert.equal(navigated.result.beforeUrl, "about:blank");
const read = await call("screen.read", rules);
assert.equal(read.code, undefined, "켠 직후 첫 읽기 실패");
assert.equal(read.result.tabId, navigated.result.tabId);
assert.equal(read.result.documentUrl, url);
console.log(
  JSON.stringify({
    first_calls_after_start: true,
    attached_wait_ms: attachedMs,
    first_navigate_and_read_ms:
      Math.round(performance.now() - started) - attachedMs,
  }),
);
