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

// probe.ts 가 서버에서 쓰는 원본을 넣는다. 입력 칸 번호를 미리 정해 주지 않고 실제 DOM 에서 계산한다.
async function checkAuthFields(page) {
  const script = "__LOGIN_SCRIPT__";
  const header =
    '<header><form><input type="search" name="search"></form></header>';
  const login =
    '<form id="other"><input name="id"><input type="password" name="password"></form>';
  const fields = '<button>앱</button><input name="name">';
  const secret = '<input type="password" name="secret">';
  const siblings = `<div>${fields}</div><div>${secret}</div>`;
  const cases = [
    [
      "양식 없는 창 밖의 검색과 다른 로그인을 뺀다",
      header + login + `<section>${fields}</section>`,
      ["name"],
    ],
    [
      "창 안의 비밀번호 칸을 포함한다",
      `<section>${fields}${secret}</section>`,
      ["name", "secret"],
    ],
    [
      "공통 조상이 본문이면 같은 본문의 비밀번호 칸을 포함한다",
      fields + secret,
      ["name", "secret"],
    ],
    [
      "쪽 전체 양식보다 안쪽의 고정 팝업을 먼저 본다",
      `<form><input name="search"><div style="position:fixed">${fields}</div></form>`,
      ["name"],
    ],
    [
      "대화 상자의 형제 묶음도 포함한다",
      `<dialog open>${siblings}</dialog>`,
      ["name", "secret"],
    ],
    [
      "다른 양식에 연결된 칸을 뺀다",
      login +
        `<dialog open>${fields}<input form="other" name="outside"></dialog>`,
      ["name"],
    ],
    [
      "절대 위치 팝업의 형제 묶음을 포함한다",
      header + `<div style="position:absolute">${siblings}</div>`,
      ["name", "secret"],
    ],
    [
      "겹침 순서가 있는 레이어의 형제 묶음을 포함한다",
      `<div style="position:relative;z-index:1">${siblings}</div>`,
      ["name", "secret"],
    ],
    [
      "앱과 요청 단추가 양식 밖에 있어도 같은 창의 양식 안에 빠진 칸을 찾는다",
      login +
        `<dialog open><button>앱</button><button>요청</button><form>${secret}</form></dialog>`,
      ["secret"],
    ],
    [
      "본인 정보 칸이 없으면 요청 단추와 앱이 있는 창을 본다",
      header +
        login +
        "<section><button>앱</button><button>요청</button></section>",
      [],
    ],
  ];
  for (const [scenario, html, expected] of cases) {
    const refs = await page.evaluate(`(() => {
      document.body.innerHTML = ${JSON.stringify(html)};
      const items = [...document.querySelectorAll("button, input")];
      const app = items.findIndex(el => el.tagName === "BUTTON");
      return ["e" + (app + 1), "e" + (app + 2)];
    })()`);
    const digest = await page.evaluate(
      script.replace(
        "__COMMAND__",
        JSON.stringify({ op: "digest", refs, authRefs: refs }),
      ),
    );
    assert.deepEqual(
      digest.authFields.map(
        (n) => digest.elements.find((el) => el.n === n).name,
      ),
      expected,
      scenario,
    );
  }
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
  await checkAuthFields(parent);
  console.log(JSON.stringify({ login_screen_isolation: true }));
} finally {
  for (const socket of sockets) socket.close();
  for (const id of created.reverse()) await request("/json/close/" + id);
}
