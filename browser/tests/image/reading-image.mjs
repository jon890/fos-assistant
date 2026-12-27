import { createHash } from "node:crypto";
const target = await (
  await fetch(
    internalCdp +
      "/json/new?" +
      encodeURIComponent(site + "?q=probe-private-query"),
    { method: "PUT" },
  )
).json();
const page = await cdp("/devtools/page/" + target.id);
const version = await (await fetch(internalCdp + "/json/version")).json();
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
      await fetch(internalCdp + "/json/new?" + encodeURIComponent(site), {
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
      await fetch(internalCdp + "/json/close/" + tab.id);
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
  // 호스트에서 만든 식과 이미지 안에서 사용하는 상한도 같아야 한다.
  assert.ok(reference.includes(JSON.stringify(limits)));
  const expected = await page.evaluate(reference, executionContextId);
  // 끼워진 화면을 합쳐도 되는지 알리는 칸은 서비스가 쓰고 뺀다
  assert.equal(typeof expected.mergeable, "boolean");
  delete expected.mergeable;
  const read = await call("screen.read", rules);
  assert.equal(read.code, undefined);
  assert.equal(read.result.tabId, target.id);
  assert.ok(expected.text.includes("probe-private-screen"));
  // 읽기 번호는 서비스가 읽은 뒤에 붙인다
  assert.match(read.result.page.text_id, /^[0-9a-f]{8}$/);
  delete read.result.page.text_id;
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
    "document.querySelector('input').type='text'; document.querySelector('input').autocomplete='cc-number'; true",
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
  const actual = await (await fetch(internalCdp + "/json/list")).json();
  assert.deepEqual(
    actual
      .filter((t) => t.type === "page")
      .map((t) => t.id)
      .sort(),
    beforeTabs.map((t) => t.id).sort(),
  );
  // 8단계에서 Control Plane 이 중계 대신 부를 동작이다. 카드 그림, 창 목록과 연 창 관계, 닫기를 본다.
  const frame = await call("screen.frame", {
    tabId: target.id,
    ownedSites: [],
  });
  assert.equal(
    frame.result?.mimeType,
    "image/jpeg",
    "카드 그림: " + frame.code,
  );
  assert.equal(frame.result.tabId, target.id);
  const jpeg = Buffer.from(frame.result.imageBase64, "base64");
  // JPEG 의 SOF 표식에서 폭을 읽는다. 카드 그림은 폭 상한을 넘지 않는다
  let frameWidth = 0;
  for (let i = 2; i + 9 < jpeg.length;) {
    const marker = jpeg[i + 1];
    if (marker >= 0xc0 && marker <= 0xc2) {
      frameWidth = jpeg.readUInt16BE(i + 7);
      break;
    }
    i += 2 + jpeg.readUInt16BE(i + 2);
  }
  assert.ok(frameWidth > 0 && frameWidth <= 960, "카드 그림 폭 " + frameWidth);
  // 카드 그림도 사진과 같이 비밀 칸에 값이 있으면 찍지 않는다
  await page.evaluate(
    "(() => { const i = document.createElement('input'); i.id = 'frame-secret'; i.autocomplete = 'cc-csc'; i.value = '123'; document.body.append(i); return true; })()",
  );
  assert.equal(
    (await call("screen.frame", { tabId: target.id, ownedSites: [] })).code,
    "secret_visible",
  );
  await page.evaluate("document.querySelector('#frame-secret').remove(); true");
  assert.equal(
    (await call("screen.frame", { tabId: "missing", ownedSites: [] })).code,
    "page_changed",
  );
  await page.evaluate("window.open(" + JSON.stringify(site) + "); true");
  let child;
  for (const end = Date.now() + 4000; !child;) {
    const windows = (await call("screen.windows", {})).result.tabs;
    assert.equal(windows.find((t) => t.id === target.id)?.openerTabId, "");
    child = windows.find((t) => t.openerTabId === target.id && t.url === site);
    if (!child && Date.now() > end) throw new Error("연 창이 목록에 없다");
    if (!child) await delay(20);
  }
  assert.deepEqual(
    (
      await call("screen.close", {
        tabIds: [child.id, "missing"],
        urlHashes: {
          [child.id]: createHash("sha256").update(child.url).digest("hex"),
        },
      })
    ).result,
    { closed: 1 },
  );
  for (const end = Date.now() + 4000; ;) {
    const windows = (await call("screen.windows", {})).result.tabs;
    if (!windows.some((t) => t.id === child.id)) break;
    if (Date.now() > end) throw new Error("닫은 창이 목록에 남았다");
    await delay(20);
  }
  const tabList = await call("screen.tabs", { pluginTabs: [] }, "screen", 200);
  assert.equal(tabList.result.currentTabId, target.id);
  // 빈 화면 보내기는 지금 화면만 about:blank 로 보낸다. 창을 닫거나 만들지 않는다
  assert.deepEqual((await call("screen.blank", {})).result, {
    tabId: target.id,
  });
  for (const end = Date.now() + 4000; ;) {
    const windows = (await call("screen.windows", {})).result.tabs;
    if (windows.find((t) => t.id === target.id)?.url === "about:blank") break;
    if (Date.now() > end) throw new Error("빈 화면으로 가지 않았다");
    await delay(20);
  }
  assert.equal(
    (await call("screen.frame", { tabId: target.id, ownedSites: [] })).code,
    "blocked_site",
  );
  console.log(
    JSON.stringify({
      large_photo_bytes: photoBytes,
      read_bytes: Buffer.byteLength(JSON.stringify(expected)),
      password_masked: true,
      frame_width: frameWidth,
      windows_closed: true,
      blank_screen: true,
      dialogs: true,
      image_prefix: shot.slice(-64),
      original_id: target.id,
    }),
  );
} finally {
  page.close();
  browser.close();
  await fetch(internalCdp + "/json/close/" + target.id);
}
