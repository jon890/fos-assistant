// 합성 사이트에서 문서가 교체되는지, 다른 창과 프레임이 입력 사건을 받는지 확인한다.
import assert from "node:assert/strict";

const base = new URL(
  `http://${process.env.PROBE_ADDRESS}:${process.env.PROBE_PORT}`,
);
const site = process.env.PROBE_SITE;
const sockets = [];
const created = [];

async function request(path, method = "GET") {
  const response = await fetch(new URL(path, base), {
    method,
    signal: AbortSignal.timeout(5000),
  });
  assert.equal(response.status, 200);
  return response;
}

async function connect(id) {
  const socket = new WebSocket(`ws://${base.host}/devtools/page/${id}`);
  sockets.push(socket);
  await new Promise((resolve, reject) => {
    socket.onopen = resolve;
    socket.onerror = reject;
  });
  let sequence = 0;
  async function send(method, params = {}) {
    const id = ++sequence;
    const { promise, resolve, reject } = Promise.withResolvers();
    const timer = setTimeout(
      () => reject(new Error(method + " 시간 초과")),
      10000,
    );
    socket.onmessage = ({ data }) => {
      const reply = JSON.parse(data);
      if (reply.id !== id) return;
      if (reply.error) reject(new Error(reply.error.message));
      else resolve(reply.result);
    };
    try {
      socket.send(JSON.stringify({ id, method, params }));
      return await promise;
    } finally {
      clearTimeout(timer);
    }
  }
  async function evaluate(expression) {
    const answer = await send("Runtime.evaluate", {
      expression,
      awaitPromise: true,
      returnByValue: true,
      userGesture: true,
    });
    assert.equal(
      answer.exceptionDetails,
      undefined,
      answer.exceptionDetails?.exception?.description,
    );
    return answer.result.value;
  }
  return { send, evaluate };
}

async function ready(page) {
  await page.evaluate(
    "document.readyState === 'complete' || new Promise(r => addEventListener('load', () => r(true), {once:true}))",
  );
  assert.equal(await page.evaluate("location.origin"), new URL(site).origin);
}

async function reload(page) {
  const previous = (await page.send("Page.getFrameTree")).frameTree.frame
    .loaderId;
  await page.send("Page.reload", { ignoreCache: true });
  const deadline = Date.now() + 10000;
  while (
    (await page.send("Page.getFrameTree")).frameTree.frame.loaderId === previous
  ) {
    if (Date.now() >= deadline) throw new Error("새 문서가 열리지 않았다");
  }
  await ready(page);
  assert.equal(await page.evaluate("window.oldDocument"), undefined);
}

async function addFrame(page) {
  await page.evaluate(`new Promise(resolve => {
    const frame = document.createElement("iframe");
    frame.onload = () => resolve(true);
    frame.srcdoc = "<p>합성 프레임</p>";
    document.body.append(frame);
  })`);
}

try {
  const parentTarget = await (
    await request("/json/new?" + encodeURIComponent("about:blank"), "PUT")
  ).json();
  created.push(parentTarget.id);
  const parent = await connect(parentTarget.id);
  await parent.send("Page.navigate", { url: site });
  await ready(parent);
  await addFrame(parent);
  await parent.evaluate("window.oldDocument = frames[0].oldDocument = true");
  const popupUrl = new URL("?login-screen-probe", site).href;
  await parent.evaluate(
    `window.probePopup = open(${JSON.stringify(popupUrl)}); true`,
  );
  const deadline = Date.now() + 10000;
  let target;
  while (!target) {
    target = (await (await request("/json/list")).json()).find(
      (page) => page.url === popupUrl,
    );
    if (!target && Date.now() >= deadline)
      throw new Error("로그인 팝업이 열리지 않았다");
  }
  created.push(target.id);
  const popup = await connect(target.id);
  await ready(popup);
  await popup.evaluate("window.oldDocument = true");
  await reload(parent);
  assert.equal(await parent.evaluate("frames.length"), 0);
  await reload(popup);
  await addFrame(parent);
  await parent.evaluate(`for (const doc of [document, frames[0].document]) {
    doc.counts = {input: 0, keydown: 0};
    for (const name of Object.keys(doc.counts)) doc.addEventListener(name, () => doc.counts[name]++);
  }`);
  await popup.evaluate(`const field = document.createElement("input");
    field.type = "password"; document.body.append(field); field.focus(); true`);
  for (const text of "test-dummy-1234") {
    await popup.send("Input.dispatchKeyEvent", {
      type: "keyDown",
      key: text,
      text,
    });
    await popup.send("Input.dispatchKeyEvent", { type: "keyUp", key: text });
  }
  assert.equal(
    await popup.evaluate("document.activeElement.value.length"),
    "test-dummy-1234".length,
  );
  assert.deepEqual(
    await parent.evaluate("[document.counts, frames[0].document.counts]"),
    [
      { input: 0, keydown: 0 },
      { input: 0, keydown: 0 },
    ],
  );
  await parent.evaluate(`window.popupResult = new Promise(resolve => addEventListener("message", e => {
    if (e.origin === location.origin && e.data === "completed") resolve(true);
  })); true`);
  await popup.evaluate(
    'opener.postMessage("completed", location.origin); true',
  );
  assert.equal(await parent.evaluate("popupResult"), true);
  console.log(JSON.stringify({ login_screen_isolation: true }));
} finally {
  for (const socket of sockets) socket.close();
  for (const id of created.reverse()) await request("/json/close/" + id);
}
