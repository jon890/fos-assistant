// 브라우저 컨테이너 안에서 돌며, 정한 주소로 가는 요청을 브라우저가 내보내기 전에 막는다. 로컬 실제 검증에서만 쓴다.
// 중계(request-block.ts)가 이 파일의 글을 컨테이너 안의 node 에 `-e` 로 넘겨 띄운다. 그래서 다른 파일을 import 하지 않는다.
//
// 막기를 둘 겹친다. Fetch 는 화면 이동과 넘겨진(redirect) 주소를 막고, Network.setBlockedURLs 는 Fetch 가 보지 못하는
// sendBeacon 과 keepalive 요청을 막는다(2026-12-25 실제 Chromium 에서 확인). 막지 못하는 것은 README 의 "요청 막기" 가 갖는다.
//
// 표준 출력에 한 줄에 하나씩 JSON 을 쓴다. ready 는 열린 창에 모두 막기를 켰다는 것, blocked 는 요청 하나를 막았다는 것,
// closed 는 브라우저가 먼저 끝났다는 것이다. 그 밖의 끝과 failed 는 막지 못한다는 뜻이라 중계가 컨테이너를 강제로 끈다.
// 표준 입력이 닫히면(중계가 끝남) 브라우저를 닫는다. 막던 쪽이 사라진 채 요청이 나가는 것을 막는다.

type Json = Record<string, unknown>;
type Message = {
  id?: number;
  method?: string;
  sessionId?: string;
  params?: Json;
  result?: Json;
  error?: { message: string };
};

const patterns = JSON.parse(process.argv[1]) as string[];
/** Chromium 은 기준 포트의 다음 포트에서 CDP 를 받는다(browser/entrypoint/chromium.ts). */
const VERSION = `http://127.0.0.1:${Number(process.env.BROWSER_CDP_PORT) + 1}/json/version`;
const CONNECT_MS = 15_000;
const POLL_MS = 100;
/** 연결이 끊긴 뒤 브라우저가 정말 끝났는지 보는 시간이다. 끝나는 중에는 잠깐 더 답할 수 있다. */
const CLOSED_MS = 3_000;
/** 붙는 창과 함께 서비스 워커, 끼운 화면, 워커에도 붙는다. 새로 생긴 것은 막기를 켤 때까지 멈춰 세운다. */
const AUTO_ATTACH = {
  autoAttach: true,
  waitForDebuggerOnStart: true,
  flatten: true,
};

const pause = (ms: number) => new Promise((done) => setTimeout(done, ms));
const emit = (line: Json) => process.stdout.write(`${JSON.stringify(line)}\n`);

async function endpoint(): Promise<string | null> {
  try {
    const response = await fetch(VERSION, {
      signal: AbortSignal.timeout(2_000),
    });
    return ((await response.json()) as { webSocketDebuggerUrl: string })
      .webSocketDebuggerUrl;
  } catch {
    return null;
  }
}

let url = await endpoint();
for (let waited = 0; url === null && waited < CONNECT_MS; waited += POLL_MS) {
  await pause(POLL_MS);
  url = await endpoint();
}
if (url === null) throw new Error("브라우저의 CDP 에 붙지 못했다");

const socket = new WebSocket(url);
const answers = new Map<number, (message: Message) => void>();
/** 지금 붙어 있는 세션이다. 떨어진 세션의 명령 실패는 막을 것이 없어 넘긴다. */
const sessions = new Set<string>();
const enabling = new Set<Promise<void>>();
/** 나가는 중인 요청의 주소다. setBlockedURLs 가 막은 사건에는 주소가 없어 적어 둔다. */
const addresses = new Map<string, string>();
/** 이미 센 요청이다. 요청 하나를 두 막기와 여러 세션이 함께 알릴 수 있다. */
const counted = new Set<string>();
let nextId = 0;

function send(method: string, params: Json = {}, sessionId?: string) {
  const id = ++nextId;
  return new Promise<Json>((resolve, reject) => {
    answers.set(id, ({ result, error }) =>
      error
        ? reject(new Error(`${method}: ${error.message}`))
        : resolve(result ?? {}),
    );
    socket.send(JSON.stringify({ id, method, params, sessionId }));
  });
}

/** 막기를 켜지 못했다. 여기서 끝나면 멈춰 세운 창이 풀려 요청이 나가므로, 알리고 중계가 끌 때까지 붙어 있는다. */
const giveUp = (error: Error): void => {
  emit({ event: "failed", reason: error.message });
};

/** 명령은 보낸 순서대로 처리된다. 서비스 워커는 풀어 준 뒤에야 답하므로 답을 기다리기 전에 풀어 준다. */
async function enable(sessionId: string, type: string): Promise<void> {
  const fetching = send(
    "Fetch.enable",
    { patterns: patterns.map((urlPattern) => ({ urlPattern })) },
    sessionId,
  );
  const work = [
    // 화면이 만든 워커에는 Fetch 가 없다. 그 요청은 워커의 setBlockedURLs 와 만든 화면의 Fetch 가 막는다
    type === "worker" ? fetching.catch(() => {}) : fetching,
    send("Network.enable", {}, sessionId),
    send("Network.setBlockedURLs", { urls: patterns }, sessionId),
    send("Target.setAutoAttach", AUTO_ATTACH, sessionId),
    send("Runtime.runIfWaitingForDebugger", {}, sessionId),
  ];
  try {
    await Promise.all(work);
  } catch (error) {
    if (sessions.has(sessionId)) throw error;
  }
}

/** 질의 문자열과 경로에 붙는 세션 값(;jsessionid= 꼴)은 남기지 않는다. */
function count(requestId: string, address: string): void {
  if (counted.has(requestId)) return;
  counted.add(requestId);
  emit({ event: "blocked", path: new URL(address).pathname.split(";")[0] });
}

type RequestEvent = {
  requestId: string;
  networkId?: string;
  request: { url: string };
  blockedReason?: string;
};

function onRequest(method: string, event: RequestEvent, sessionId?: string) {
  const { requestId } = event;
  if (method === "Fetch.requestPaused") {
    count(event.networkId ?? requestId, event.request.url);
    void send(
      "Fetch.failRequest",
      { requestId, errorReason: "BlockedByClient" },
      sessionId,
    ).catch(() => {});
  } else if (method === "Network.requestWillBeSent")
    addresses.set(requestId, event.request.url);
  else if (
    method === "Network.loadingFinished" ||
    method === "Network.loadingFailed"
  ) {
    const address = addresses.get(requestId);
    addresses.delete(requestId);
    if (event.blockedReason === "inspector" && address)
      count(requestId, address);
  }
}

socket.onmessage = ({ data }) => {
  const message = JSON.parse(String(data)) as Message;
  if (message.id !== undefined) {
    answers.get(message.id)?.(message);
    answers.delete(message.id);
  } else if (message.method === "Target.attachedToTarget") {
    const { sessionId, targetInfo } = message.params as {
      sessionId: string;
      targetInfo: { type: string };
    };
    sessions.add(sessionId);
    const work = enable(sessionId, targetInfo.type)
      .catch(giveUp)
      .finally(() => enabling.delete(work));
    enabling.add(work);
  } else if (message.method === "Target.detachedFromTarget")
    sessions.delete(message.params!.sessionId as string);
  else if (message.method)
    onRequest(
      message.method,
      message.params as RequestEvent,
      message.sessionId,
    );
};
socket.onclose = async () => {
  for (let waited = 0; waited < CLOSED_MS; waited += POLL_MS) {
    if ((await endpoint()) === null) {
      emit({ event: "closed" });
      process.exit(0);
    }
    await pause(POLL_MS);
  }
  process.exit(1);
};
await new Promise((done) => {
  socket.onopen = done;
});
process.stdin
  .on("end", async () => {
    await Promise.race([send("Browser.close").catch(() => {}), pause(5_000)]);
    process.exit(1);
  })
  .resume();

await send("Target.setAutoAttach", AUTO_ATTACH).catch(giveUp);
while (enabling.size > 0) await Promise.all(enabling);
emit({ event: "ready" });
