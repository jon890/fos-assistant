// backend의 고정 IP만 loopback CDP에 연결한다. HTTP와 WS의 내용을 읽지 않는다.
//
// 한 프로세스의 이벤트 루프가 모든 연결을 맡는다. 연결마다 스레드를 띄우지 않아, 연결이 늘어도 컨테이너의 프로세스 수 한도를 쓰지 않는다.
// 스레드는 Node 가 켤 때 만든 몇 개로 고정이다. 한도에 닿아 Chromium 이 새 프로세스를 만들지 못하는 동안에도 중계는 연결을 계속 받는다.
// 연결을 닫은 까닭의 종류만 오류 출력에 남긴다. 주소와 내용은 남기지 않는다.

import { connect, createServer, type Socket } from "node:net";
import { parseArgs } from "node:util";

// 같은 까닭은 이 간격에 한 줄로 묶는다. 한도에 닿으면 연결이 쏟아져 로그가 넘친다
export const CLOSE_LOG_MS = 10_000;
// 컨테이너 안의 Chrome 에 붙지 못했다
export const CHROME_CONNECT_FAILED = "chrome_connect_failed";
// Chrome 에 붙을 때 기다리는 시간이다
const CONNECT_TIMEOUT_MS = 5_000;
// 한쪽이 보내기를 마친 뒤 다른 쪽이 마칠 때까지 기다리는 시간이다. 지나면 두 연결을 닫는다
const DRAIN_TIMEOUT_MS = 5_000;

/** 중계가 연결을 닫은 까닭의 종류를 적는다. 까닭마다 처음 한 번은 바로, 그 뒤는 간격이 지난 다음 연결에서 그 사이 수와 함께 적는다. */
export class CloseLog {
  private readonly last = new Map<string, number>();
  private readonly pending = new Map<string, number>();
  private readonly interval: number;
  private readonly clock: () => number;
  private readonly out: (line: string) => void;

  constructor(
    interval = CLOSE_LOG_MS,
    clock: () => number = () => performance.now(),
    out: (line: string) => void = (line) => console.error(line),
  ) {
    this.interval = interval;
    this.clock = clock;
    this.out = out;
  }

  closed(reason: string, error?: Error): void {
    // 오류의 종류만 적는다. 메시지에는 주소가 들어 있다
    const kind =
      error === undefined
        ? "none"
        : ((error as NodeJS.ErrnoException).code ?? error.name);
    const count = (this.pending.get(reason) ?? 0) + 1;
    const now = this.clock();
    const last = this.last.get(reason);
    if (last !== undefined && now - last < this.interval) {
      this.pending.set(reason, count);
      return;
    }
    this.last.set(reason, now);
    this.pending.set(reason, 0);
    this.out(
      `cdp relay closed connection reason=${reason} kind=${kind} count=${count}`,
    );
  }
}

export const CLOSES = new CloseLog();

/** 받은 연결 하나를 Chrome 의 loopback CDP 로 연결한다. 두 연결이 모두 닫히면 끝난다. */
export function relay(
  client: Socket,
  allowed: string,
  port: number,
  closes: CloseLog = CLOSES,
): Promise<void> {
  return new Promise((resolve) => {
    if (client.remoteAddress !== allowed) {
      client.destroy();
      client.once("close", () => resolve());
      return;
    }
    const upstream = connect({ host: "127.0.0.1", port, allowHalfOpen: true });
    let connected = false;
    let drainTimer: NodeJS.Timeout | undefined;
    const closeBoth = () => {
      clearTimeout(drainTimer);
      client.destroy();
      upstream.destroy();
    };
    let open = 2;
    const onClose = () => {
      open -= 1;
      if (open > 0) return;
      clearTimeout(drainTimer);
      resolve();
    };
    client.once("close", onClose);
    upstream.once("close", onClose);
    upstream.setTimeout(CONNECT_TIMEOUT_MS, () => {
      const error = Object.assign(new Error("connect timeout"), {
        code: "ETIMEDOUT",
      });
      upstream.destroy(error);
    });
    upstream.once("error", (error) => {
      if (!connected) closes.closed(CHROME_CONNECT_FAILED, error);
      closeBoth();
    });
    // 연결 뒤의 오류는 남기지 않는다. 내용을 보지 않는 중계라 어느 쪽이 끊었는지만으로는 할 일이 없다
    client.on("error", closeBoth);
    upstream.once("connect", () => {
      connected = true;
      upstream.setTimeout(0);
      client.pipe(upstream);
      upstream.pipe(client);
      // Chrome 쪽이 보내기를 마치면 손님에게도 끝을 알리고, 손님이 마저 끝내기를 정한 시간만 기다린다
      upstream.once("end", () => {
        drainTimer = setTimeout(closeBoth, DRAIN_TIMEOUT_MS);
      });
    });
  });
}

/** 중계 서버를 띄운다. 허락한 주소가 아닌 연결은 Chrome 에 닿기 전에 닫는다. */
export function serve(allowed: string, port: number): void {
  // 받은 연결은 pipe 를 걸 때까지 읽은 것을 쌓아 두므로 Chrome 에 붙기 전에 온 데이터도 잃지 않는다
  const server = createServer({ allowHalfOpen: true }, (client) => {
    if (client.remoteAddress !== allowed) {
      client.destroy();
      return;
    }
    void relay(client, allowed, port + 1);
  });
  // 받는 소켓을 열지 못하거나 받기가 실패하면 끝난다. 시작 스크립트가 다른 자식도 멈춘다
  server.on("error", (error) => {
    console.error(
      `cdp relay stopped kind=${(error as NodeJS.ErrnoException).code ?? error.name}`,
    );
    process.exit(1);
  });
  server.listen({ host: "0.0.0.0", port, backlog: 32 });
}

if (import.meta.main) {
  let values: { allow?: string; port?: string };
  try {
    ({ values } = parseArgs({
      options: { allow: { type: "string" }, port: { type: "string" } },
    }));
  } catch (error) {
    console.error(
      `usage: cdp-relay.ts --allow <주소> --port <포트> (${(error as Error).message})`,
    );
    process.exit(2);
  }
  const port = Number(values.port);
  if (!values.allow || !Number.isInteger(port)) {
    console.error("usage: cdp-relay.ts --allow <주소> --port <포트>");
    process.exit(2);
  }
  serve(values.allow, port);
}
