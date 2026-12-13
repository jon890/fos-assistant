const target = await (
  await fetch(
    relay + "/json/new?" + encodeURIComponent(site + "?q=probe-private-query"),
    { method: "PUT" },
  )
).json();
const page = await cdp("/devtools/page/" + target.id);
const version = await (await fetch(relay + "/json/version")).json();
const browser = await cdp(new URL(version.webSocketDebuggerUrl).pathname);
try {
  const until = Date.now() + 5000;
  while (
    !(await page.evaluate(
      "document.readyState === 'complete' && location.search.includes('probe-private-query')",
    ))
  ) {
    if (Date.now() >= until) throw new Error("합성 문서 탐색 마감");
    await delay(20);
  }
  const identity =
    "JSON.stringify([navigator.webdriver,navigator.userAgent,outerWidth,outerHeight,innerWidth,innerHeight])";
  const localBase = "http://127.0.0.1:";
  const serviceUrl = localBase + (port + 2) + "/v1/ready";
  assert.equal(
    await page.evaluate(
      "fetch(" +
        JSON.stringify(serviceUrl) +
        ",{mode:'no-cors',signal:AbortSignal.timeout(1500)}).then(()=>true,()=>false)",
    ),
    false,
  );
  const localSocket = new URL(version.webSocketDebuggerUrl);
  localSocket.host = "127.0.0.1:" + (port + 1);
  assert.equal(
    await page.evaluate(
      "new Promise(resolve=>{const ws=new WebSocket(" +
        JSON.stringify(localSocket.href) +
        ");ws.onopen=()=>{ws.close();resolve(true)};ws.onerror=()=>resolve(false)})",
    ),
    false,
  );
  const before = await page.evaluate(identity);
  const download = async (filename) => {
    const tab = await (
      await fetch(relay + "/json/new?" + encodeURIComponent(site), {
        method: "PUT",
      })
    ).json();
    const client = await cdp("/devtools/page/" + tab.id);
    try {
      const end = Date.now() + 4000;
      while (!(await client.evaluate("document.title.startsWith('probe')"))) {
        if (Date.now() > end) throw new Error("내려받기용 창 열기 마감");
        await delay(20);
      }
      await client.send("Page.enable");
      const started = once(client.events, "Page.downloadWillBegin", {
        signal: AbortSignal.timeout(4000),
      });
      await client.evaluate(
        "(()=>{const a=document.createElement('a');a.href=" +
          JSON.stringify("/" + filename) +
          ";a.click();return true})()",
      );
      await started;
    } finally {
      client.close();
      await fetch(relay + "/json/close/" + tab.id);
      // 닫기 요청이 돌아와도 목록에는 잠시 남을 수 있다. 다음 읽기가 내려받기 창을 고르지 않게 한다.
      const deadline = Date.now() + 4000;
      while (
        (await browser.send("Target.getTargets")).targetInfos.some(
          (t) => t.targetId === tab.id,
        )
      ) {
        if (Date.now() >= deadline) throw new Error("내려받기 창 닫기 마감");
        await delay(20);
      }
    }
  };
  await download("probe-before.txt");
  await page.evaluate(
    "document.body.innerHTML='<p>probe-private-screen</p><button>작업</button><input type=password>'; true",
  );
  const { frameTree } = await page.send("Page.getFrameTree");
  const { executionContextId } = await page.send("Page.createIsolatedWorld", {
    frameId: frameTree.frame.id,
    worldName: "probe-reference",
  });
  let legacy = process.env.PROBE_LEGACY.replace(
    "__FINANCIAL_DOMAINS__",
    JSON.stringify(financialDomains),
  ).replace("__COMMAND__", "null");
  for (const [name, value] of Object.entries(limits))
    legacy = legacy.replace("__" + name + "__", String(value));
  const expected = await page.evaluate(legacy, executionContextId);
  const read = await call("screen.read", rules);
  assert.equal(read.code, undefined);
  assert.equal(read.result.tabId, target.id);
  assert.ok(expected.text.includes("probe-private-screen"));
  assert.ok(
    Buffer.from(JSON.stringify(expected)).equals(
      Buffer.from(JSON.stringify(read.result.page)),
    ),
    "읽기 원값 불일치",
  );
  assert.equal(await page.evaluate(identity), before);
  await download("probe-after.txt");
  assert.equal(
    (await call("screen.read", { ...rules, excludedTabIds: [target.id] })).code,
    "tab_in_use",
  );
  await page.evaluate("document.querySelector('input').value='ABC123'; true");
  const shot = (await call("screen.screenshot", rules)).result.imageBase64;
  await page.evaluate("document.querySelector('input').value='XYZ987'; true");
  assert.ok(
    shot === (await call("screen.screenshot", rules)).result.imageBase64,
    "같은 길이 비밀번호의 사진이 달라졌다",
  );
  await page.evaluate(
    "document.querySelector('input').type='text'; document.querySelector('input').autocomplete='one-time-code'; true",
  );
  assert.equal((await call("screen.screenshot", rules)).code, "secret_visible");
  await page.evaluate("document.querySelector('input').remove(); true");
  const otherSite = new URL(site);
  otherSite.hostname = "site2.test";
  await page.evaluate(
    "new Promise(resolve=>{const f=document.createElement('iframe');f.onload=()=>resolve(true);f.src=" +
      JSON.stringify(otherSite.href) +
      ";document.body.append(f)})",
  );
  assert.equal(
    (
      await call("screen.screenshot", {
        ...rules,
        ownedSites: [{ host: otherSite.hostname, connectorId: "probe" }],
      })
    ).code,
    "secret_visible",
  );
  await page.evaluate("document.querySelector('iframe').remove(); true");
  await page.send("Page.enable");
  for (const fn of ["alert", "confirm", "prompt"]) {
    const opened = once(page.events, "Page.javascriptDialogOpening", {
      signal: AbortSignal.timeout(3000),
    });
    await page.evaluate(
      "setTimeout(() => " + fn + "('probe-dialog'), 0); true",
    );
    await opened;
    const closed = once(page.events, "Page.javascriptDialogClosed", {
      signal: AbortSignal.timeout(3000),
    });
    await page.send("Page.handleJavaScriptDialog", { accept: true });
    await closed;
  }
  // 화면 크기는 그대로 두고 압축하기 어려운 합성 픽셀로 큰 사진을 읽는다.
  await page.evaluate(`(() => {
    const canvas = document.createElement("canvas");
    canvas.style.cssText = "position:fixed;inset:0;z-index:999";
    canvas.width = innerWidth; canvas.height = innerHeight;
    const ctx = canvas.getContext("2d");
    const pixels = ctx.createImageData(canvas.width, canvas.height);
    let seed = 31;
    for (let i = 0; i < pixels.data.length; i++) {
      seed = (Math.imul(seed, 1664525) + 1013904223) >>> 0;
      pixels.data[i] = i % 4 === 3 ? 255 : seed >>> 24;
    }
    ctx.putImageData(pixels, 0, 0); document.body.append(canvas);
    return new Promise(resolve => requestAnimationFrame(() => requestAnimationFrame(() => resolve(true))));
  })()`);
  const largePhoto = await call("screen.screenshot", rules);
  const photoBytes = Buffer.from(
    largePhoto.result.imageBase64,
    "base64",
  ).length;
  assert.ok(photoBytes > 500_000);
  await page.evaluate("document.querySelector('canvas').remove(); true");
  const documentRules = { ownedSites: [] };
  const ref = "https://site1.test";
  const beforeTabs = (await call("screen.tabs", { pluginTabs: [] })).result
    .tabs;
  const doc = await call("document.read", {
    ...documentRules,
    url: ref + "/redirect",
  });
  assert.equal(doc.result?.status, 302, "첫 리다이렉트 응답: " + doc.code);
  assert.equal(doc.result.location, "/followed");
  const html = await call("document.read", {
    ...documentRules,
    url: ref + "/html",
  });
  assert.equal(
    Buffer.from(html.result.htmlBase64, "base64").toString(),
    "probe-private-html:0",
  );
  assert.equal(
    (await call("document.read", { ...documentRules, url: ref + "/oversize" }))
      .code,
    "too_large",
  );
  assert.equal(
    (
      await call(
        "document.read",
        { ...documentRules, url: ref + "/delayed" },
        "tool",
        600,
      )
    ).code,
    "timeout",
  );
  const largest = await call("document.read", {
    ...documentRules,
    url: ref + "/largest",
  });
  assert.equal(
    Buffer.from(largest.result.htmlBase64, "base64").length,
    2_000_000,
  );
  const afterTabs = (await call("screen.tabs", { pluginTabs: [] })).result.tabs;
  assert.deepEqual(
    afterTabs.map((t) => t.id).sort(),
    beforeTabs.map((t) => t.id).sort(),
  );
  const actual = await (await fetch(relay + "/json/list")).json();
  assert.deepEqual(
    actual
      .filter((t) => t.type === "page")
      .map((t) => t.id)
      .sort(),
    beforeTabs.map((t) => t.id).sort(),
  );
  const tabList = await call("screen.tabs", { pluginTabs: [] }, "screen", 200);
  assert.equal(tabList.result.currentTabId, target.id);
  console.log(
    JSON.stringify({
      large_photo_bytes: photoBytes,
      read_bytes: Buffer.byteLength(JSON.stringify(expected)),
      password_masked: true,
      dialogs: true,
      image_prefix: shot.slice(-64),
      original_id: target.id,
    }),
  );
} finally {
  page.close();
  browser.close();
  await fetch(relay + "/json/close/" + target.id);
}
