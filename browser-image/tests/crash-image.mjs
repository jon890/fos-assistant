// 서비스가 첫 브라우저 연결을 열기 전에 죽은 탭도 읽기와 복구가 알아본다.
const dead = await (await fetch(relay + "/json/new?" + encodeURIComponent(site), { method: "PUT" })).json();
const inspector = await cdp("/devtools/page/" + dead.id);
try {
  const until = Date.now() + 4000;
  while (!(await inspector.evaluate("document.title.startsWith('probe')"))) {
    if (Date.now() > until) throw new Error("종료 테스트용 창이 열리지 않았다");
    await delay(20);
  }
  const crashed = once(inspector.events, "Inspector.targetCrashed", { signal: AbortSignal.timeout(4000) });
  await inspector.send("Inspector.enable");
  void inspector.send("Page.crash").catch(() => {});
  await crashed;
  const result = await call("screen.read", rules);
  assert.deepEqual(result, { ok: false, code: "tab_crashed", tabId: dead.id });
  assert.equal((await call("screen.recover", { tabId: dead.id })).ok, true);
  assert.ok(!(await (await fetch(relay + "/json/list")).json()).some(t => t.id === dead.id));
} finally { inspector.close(); }
console.log(JSON.stringify({ recovered_preexisting_crash: true }));
