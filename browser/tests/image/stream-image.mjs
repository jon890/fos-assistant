// 합성 Control Plane 이 실제 이미지의 서명과 양방향 봉인을 거쳐 원격 화면을 연다.
import { WebSocket as StreamSocket } from "/usr/local/lib/browser-service/node_modules/ws/wrapper.mjs";
import { StreamCodec } from "/usr/local/lib/browser-service/stream/stream-codec.ts";
import { STREAM_PATH } from "/usr/local/lib/browser-service/server/protocol.ts";

async function openRemote(framePull) {
  const nonce = randomBytes(16).toString("base64url");
  const parts = {
    method: "GET",
    path: STREAM_PATH,
    caller: "screen",
    time: String(Date.now()),
    deadline: "5000",
    nonce,
    body: "",
  };
  const headers = Object.fromEntries(
    ["time", "deadline", "nonce", "caller"].map((name) => [
      HEADERS[name],
      parts[name],
    ]),
  );
  headers[HEADERS.signature] = signRequest(key, parts);
  const secret = Buffer.from(process.env.PROBE_KEY, "base64");
  const out = new StreamCodec(secret, nonce, "request");
  const incoming = new StreamCodec(secret, nonce, "response");
  const socket = new StreamSocket(
    service.replace("http:", "ws:") + STREAM_PATH,
    { headers },
  );
  const events = [];
  socket.on("message", (bytes) => events.push(incoming.open(bytes)));
  await once(socket, "open", { signal: AbortSignal.timeout(5000) });
  const send = (m) => socket.send(out.seal(m));
  const wait = (type, match = () => true) =>
    until(() => {
      const index = events.findIndex((e) => e.type === type && match(e));
      if (index >= 0) return events.splice(index, 1)[0];
    }, 8000);
  send({ type: "open", deadlineMs: 60000, pluginTabs: [], framePull });
  assert.equal((await wait("accepted")).framePull, framePull);
  const attached = await wait("attached");
  assert.equal(attached.tabId, parentId);
  send({ type: "claim", generation: attached.generation, claimed: false });
  let seq = 0;
  async function input(value, generation = attached.generation) {
    const id = ++seq;
    send({ type: "input", seq: id, generation, input: value });
    return (await wait("ack", (e) => e.seq === id)).result;
  }
  async function close() {
    send({ type: "close", reason: "stopped" });
    await wait("closed");
    socket.close();
  }
  async function disconnected() {
    await once(socket, "close", { signal: AbortSignal.timeout(5000) });
    assert.ok(
      !events.some((e) => e.type === "closed"),
      "서비스가 죽으면 종료 사건 없이 연결이 끊긴다",
    );
  }
  return { wait, input, send, close, attached, disconnected };
}

// probe.ts 가 뒤에 붙이는 reconnect-image.mjs 에서 호출한다.
export async function checkRemote() {
  const remote = await openRemote(1);
  const { input, wait, send, attached } = remote;
  try {
    const frame = await wait("frame");
    assert.ok(frame.data.startsWith("/9j/"));
    assert.deepEqual(
      await parent.evaluate(
        "[Intl.DateTimeFormat().resolvedOptions().timeZone, navigator.languages]",
      ),
      ["Asia/Seoul", ["ko-KR", "ko", "en-US", "en"]],
      "실제 Chromium의 시간대는 한국이고 요청 언어는 한국어 다음 영어다",
    );
    await parent.evaluate(
      `(() => {
        document.body.innerHTML='<input style="position:fixed;inset:0;width:100%;height:100%">';
        const field = document.querySelector('input');
        window.probeKeys = [];
        for (const type of ['keydown', 'keypress', 'keyup'])
          field.addEventListener(type, (event) => {
            if (event.isTrusted) window.probeKeys.push([type, event.key]);
          });
        return true;
      })()`,
    );
    for (const action of ["down", "up"])
      assert.equal(
        await input({ type: "mouse", action, x: 0.5, y: 0.5 }),
        "done",
      );
    assert.equal(
      await input({ type: "text", text: "합성probe-private-text!" }),
      "done",
    );
    assert.equal(await input({ type: "key", key: "Backspace" }), "done");
    for (const text of ["A", "?", "한", "글🙂paste!"])
      assert.equal(await input({ type: "text", text }), "done");
    assert.equal(
      await parent.evaluate("document.querySelector('input').value"),
      "합성probe-private-textA?한글🙂paste!",
      "원격 화면에서 기존 문자를 지우고 한글과 붙여넣기 값을 그대로 넣는다",
    );
    assert.deepEqual(
      await parent.evaluate("window.probeKeys"),
      [
        ["keydown", "Backspace"],
        ["keyup", "Backspace"],
        ...["A", "?"].flatMap((key) =>
          ["keydown", "keypress", "keyup"].map((type) => [type, key]),
        ),
      ],
      "원격 화면에서 영문과 특수문자만 키 사건을 발생시킨다",
    );
    assert.equal(
      await input({ type: "resize", width: 720, height: 640 }),
      "done",
    );
    await until(() => parent.evaluate("innerWidth===720 && innerHeight===640"));
    for (const claimed of [true, false]) {
      send({ type: "claim", generation: attached.generation, claimed });
      await until(() =>
        parent.evaluate(
          claimed
            ? "innerWidth===1920 && innerHeight===1080"
            : "innerWidth===720 && innerHeight===640",
        ),
      );
    }
    for (const kind of ["alert", "confirm", "prompt"]) {
      await parent.evaluate(
        "setTimeout(()=>" + kind + "('probe-private-dialog'),0);true",
      );
      const dialog = await wait("dialog", (e) => e.open);
      assert.equal(dialog.kind, kind);
      assert.equal(dialog.message, "probe-private-dialog");
      assert.equal(await input({ type: "dialog", action: "accept" }), "done");
      await wait("dialog", (e) => !e.open);
    }
    await parent.evaluate("window.open('about:blank'); true");
    const popup = await wait("attached", (e) => e.popup);
    assert.equal(popup.openerTabIds[0], parentId);
    send({ type: "claim", generation: popup.generation, claimed: false });
    send({ type: "nextFrame" });
    const firstPopupFrame = await wait(
      "frame",
      (e) => e.generation === popup.generation,
    );
    assert.deepEqual(
      [firstPopupFrame.width, firstPopupFrame.height],
      [720, 640],
    );
    assert.equal(
      await input({ type: "text", text: "probe-private-secret" }),
      "discarded",
    );
    await fetch(internalCdp + "/json/close/" + popup.tabId);
    const restored = await wait("attached", (e) => e.tabId === parentId);
    send({ type: "claim", generation: restored.generation, claimed: true });
    send({ type: "nextFrame" });
    const agentFrame = await wait(
      "frame",
      (e) => e.generation === restored.generation,
    );
    assert.deepEqual([agentFrame.width, agentFrame.height], [1920, 1080]);
  } finally {
    await remote.close();
  }
}
