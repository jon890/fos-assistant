// 합성 이미지의 서비스 PID만 신호로 제어한다. 브라우저는 계속 실행한다.
const pid = Number(process.env.PROBE_SERVICE_PID);
const create = async (url) =>
  (
    await (
      await fetch(internalCdp + "/json/new?" + encodeURIComponent(url), {
        method: "PUT",
      })
    ).json()
  ).id;
const targetIds = async () =>
  (await (await fetch(internalCdp + "/json/list")).json())
    .filter((t) => t.type === "page")
    .map((t) => t.id);
const browserPath = new URL(
  (await (await fetch(internalCdp + "/json/version")).json())
    .webSocketDebuggerUrl,
).pathname;
const browser = await cdp(browserPath);
const created = [];
const parentId = await create(site);
created.push(parentId);
const parent = await cdp("/devtools/page/" + parentId);
async function until(work, ms = 4000) {
  const end = performance.now() + ms;
  do {
    const result = await work();
    if (result) return result;
    await delay(20);
  } while (performance.now() < end);
  throw new Error("이미지 검사 조건 대기 마감");
}
async function loaded(id) {
  const child = await cdp("/devtools/page/" + id);
  try {
    await until(() =>
      child.evaluate(
        "document.readyState === 'complete' && document.title.startsWith('probe')",
      ),
    );
  } finally {
    child.close();
  }
}
async function popup(label, script) {
  const start = performance.now();
  const url = site + "?popup=" + label + (script ? "-js" : "-link");
  await parent.send("Page.bringToFront");
  await parent.evaluate(
    "(() => {const a=document.createElement('a');a.target='_blank';a.href=" +
      JSON.stringify(url) +
      ";" +
      (script ? "a.onclick=e=>{e.preventDefault();window.open(a.href)};" : "") +
      "a.style.cssText='position:fixed;inset:0;z-index:1000';document.body.replaceChildren(a);return true})()",
  );
  await parent.send("Input.dispatchMouseEvent", {
    type: "mousePressed",
    x: 20,
    y: 20,
    button: "left",
    clickCount: 1,
  });
  const release = parent.send("Input.dispatchMouseEvent", {
    type: "mouseReleased",
    x: 20,
    y: 20,
    button: "left",
    clickCount: 1,
  });
  void release.catch(() => {});
  const target = await until(async () =>
    (await browser.send("Target.getTargets")).targetInfos.find(
      (t) => t.url === url,
    ),
  );
  await release;
  created.push(target.targetId);
  console.error(label + " 사이트가 연 창 로딩 확인");
  await loaded(target.targetId);
  assert.equal(target.openerId, parentId);
  return Math.round(performance.now() - start);
}
async function windows(label) {
  const link = await popup(label, false);
  const script = await popup(label, true);
  const cdpStart = performance.now();
  const id = await create(site + "?cdp=" + label);
  created.push(id);
  console.error(label + " 검사가 연 창 로딩 확인");
  await loaded(id);
  return {
    link_ms: link,
    script_ms: script,
    cdp_ms: Math.round(performance.now() - cdpStart),
  };
}

async function handoffDialogs() {
  // 원격 화면이 없는 동안 사이트가 창을 띄운다. 창의 결과는 실제 페이지에서 읽는다.
  await parent.send("Page.enable");
  const defaultPrompt = "probe-private-prompt-default";
  let sessions = 0;
  for (const [kind, action, expected] of [
    ["alert", "accept", "closed"],
    ["confirm", "dismiss", false],
    ["confirm", "accept", true],
    ["prompt", "dismiss", null],
    ["prompt", "accept", defaultPrompt],
  ]) {
    const message = `probe-private-dialog-handoff-${kind}-${action}`;
    const opened = once(parent.events, "Page.javascriptDialogOpening", {
      signal: AbortSignal.timeout(4000),
    });
    await parent.evaluate(
      `setTimeout(() => { window.handoffResult = ${kind}(${JSON.stringify(message)}, ${JSON.stringify(defaultPrompt)});
        if (${JSON.stringify(kind)} === 'alert') window.handoffResult = 'closed'; }, 0); true`,
    );
    await opened;

    // 먼저 떠 있던 창을 받고, 화면을 접었다 다시 열어도 그 창을 계속 받을 수 있다.
    for (const reopen of [false, true]) {
      const remote = await openRemote(1);
      try {
        const dialog = await remote.wait("dialog", (e) => e.open);
        assert.equal(dialog.generation, remote.attached.generation);
        assert.equal(dialog.kind, kind);
        assert.equal(dialog.message, message);
        if (reopen) {
          assert.equal(await remote.input({ type: "dialog", action }), "done");
          await remote.wait("dialog", (e) => !e.open);
        }
      } finally {
        await remote.close();
      }
      sessions++;
    }
    assert.equal(await parent.evaluate("window.handoffResult"), expected);
    console.error(`넘기기 전에 뜬 ${kind} 창의 ${action} 확인`);
  }
  return sessions;
}
try {
  console.error("부모 창 로딩 확인");
  await loaded(parentId);
  assert.equal(
    (await call("screen.tabs", { pluginTabs: [] })).result.currentTabId,
    parentId,
  );
  assert.equal((await call("screen.read", rules)).result.tabId, parentId);
  const handoffDialogSessions = await handoffDialogs();
  await checkRemote();
  const interrupted = await openRemote();
  await interrupted.wait("frame");
  const running = await windows("running");
  process.kill(pid, "SIGSTOP");
  let stopped;
  console.error("서비스 정지 중 창 열기");
  try {
    stopped = await windows("stopped");
  } finally {
    process.kill(pid, "SIGCONT");
  }
  const beforeDocument = await targetIds();
  const pending = call(
    "document.read",
    { url: "https://site1.test/delayed", ownedSites: [] },
    "tool",
    10000,
  ).catch(() => undefined);
  const orphan = await until(async () =>
    (await targetIds()).find((id) => !beforeDocument.includes(id)),
  );
  const disconnected = interrupted.disconnected();
  process.kill(pid, "SIGKILL");
  await disconnected;
  await pending;
  console.error("서비스 종료 뒤 창 열기");
  const killed = await windows("killed");
  for (const id of created.splice(1).reverse())
    await fetch(internalCdp + "/json/close/" + id);
  await parent.send("Page.enable");
  console.error("재연결 전에 확인 창 열기");
  const opened = once(parent.events, "Page.javascriptDialogOpening", {
    signal: AbortSignal.timeout(4000),
  });
  await parent.evaluate("setTimeout(() => confirm('probe-dialog'), 0); true");
  await opened;
  const remoteStart = performance.now();
  // 재연결이 끝나기 전에는 바로 시간 초과를 돌려주고, 끝났으면 열린 창 목록을 돌려준다.
  const { remote, remoteMs } = await until(async () => {
    const start = performance.now();
    try {
      const remote = await call(
        "screen.tabs",
        { pluginTabs: [] },
        "screen",
        200,
      );
      return { remote, remoteMs: performance.now() - start };
    } catch (error) {
      // 합성 backend 가 서비스 재시작 중 연결을 받았다가 닫으면 응답 없이 소켓이 끝난다.
      if (
        !["ECONNREFUSED", "ECONNRESET", "UND_ERR_SOCKET"].includes(
          error.cause?.code,
        )
      )
        throw error;
      return false;
    }
  });
  if (remote.ok)
    assert.ok(remote.result.tabs.some((tab) => tab.id === parentId));
  else assert.equal(remote.code, "timeout");
  assert.ok(remoteMs < 200);
  const blocked = await call("screen.read", rules, "tool", 650);
  // 다시 뜬 서비스가 이미 열린 창을 시작 프로세스에서 받는다. 글을 전하지 못하는 요청이라 종류만 온다.
  // Playwright 재연결이 창 때문에 끝나지 않았으면 마감에 시간 초과로 끝난다.
  if (blocked.code === "dialog_open")
    assert.deepEqual(blocked.dialog, { kind: "confirm", message: "" });
  else
    assert.deepEqual(blocked, { ok: false, code: "timeout", kind: "timeout" });
  const resumed = await openRemote();
  await resumed.wait("dialog", (e) => e.open && e.message === "probe-dialog");
  assert.equal(
    await resumed.input({ type: "dialog", action: "accept" }),
    "done",
  );
  await resumed.close();
  const recovered = await call("screen.tabs", { pluginTabs: [] });
  assert.ok(recovered.result.tabs.some((tab) => tab.id === parentId));
  assert.ok(!(await targetIds()).includes(orphan));
  console.log(
    JSON.stringify({
      running,
      stopped,
      killed,
      orphan_cleaned: true,
      dialog_recovered: true,
      handoff_dialog_sessions: handoffDialogSessions,
      screen_stream: true,
      remote_ms: Math.round(remoteMs),
      restart_and_recover_ms: Math.round(performance.now() - remoteStart),
    }),
  );
} finally {
  parent.close();
  browser.close();
  for (const id of created.reverse())
    await fetch(internalCdp + "/json/close/" + id);
}
