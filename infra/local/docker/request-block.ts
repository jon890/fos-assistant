// 로컬 실제 검증에서 시나리오가 정한 주소의 요청을 브라우저 밖으로 내보내지 않는 막기다. 제품에는 없다.
// docker-proxy.ts 가 브라우저를 켤 때마다 여기에 맡긴다. 막기가 켜진 동안에는 막지 못하는 브라우저를 켜 두지 않는다.
// 회귀 실행기(scripts/dev/local-regress.ts)가 죽어도 켜진 채 남는다. 서버에서 이어 도는 평가의 요청도 막으려는 것이다.
import { existsSync, readFileSync, rmSync, writeFileSync } from "node:fs";
import { request, type RequestOptions } from "node:http";
import { join } from "node:path";
import type { Duplex } from "node:stream";

/** 컨테이너 안에서 돌릴 스크립트의 글이다. 브라우저 이미지는 제품 것이라 파일을 넣지 않고 글로 넘긴다. */
const GUARD = readFileSync(join(import.meta.dirname, "request-guard.ts"), {
  encoding: "utf-8",
});
/** Control Plane 은 켜기의 답을 30초까지 기다린다(DockerProxyBrowserRuntime). 그 안에 되거나 꺼져야 한다. */
const READY_MS = 22_000;

/** 막기를 켠 쪽이 정하는 값이다. `owner` 는 회귀 실행기의 프로세스 번호다. */
export type BlockRequest = { patterns: string[]; owner: number };
export type BlockReport = {
  /** 막기를 켠 프로세스 번호. 꺼져 있으면 null 이다 */
  owner: number | null;
  /** 막은 요청의 경로와 횟수. 질의 문자열은 없다 */
  blocked: { path: string; count: number }[];
  /** 막기가 끊겨 브라우저를 강제로 끈 까닭. 비어 있어야 모두 막은 것이다 */
  broken: string[];
};

/** 브라우저 하나에 붙은 막기다. `released` 면 멈추라고 시킨 브라우저라, 그 뒤의 끊김을 실패로 보지 않는다. */
type Guard = { ready: Promise<void>; released: boolean };

export class RequestBlock {
  private readonly socketPath: string;
  private readonly network: string;
  /** 중계 컨테이너가 다시 떠도 막기를 이어 가게 하는 파일이다. */
  private readonly stateFile: string;
  private current: BlockRequest | null = null;
  private counts = new Map<string, number>();
  private broken: string[] = [];
  private readonly guards = new Map<string, Guard>();

  constructor(socketPath: string, network: string, stateFile: string) {
    this.socketPath = socketPath;
    this.network = network;
    this.stateFile = stateFile;
    if (!existsSync(stateFile)) return;
    this.current = JSON.parse(readFileSync(stateFile, "utf-8"));
    this.broken.push("브라우저 중계가 다시 떠 그 전에 막은 횟수를 잃었다");
    this.guardRunning().catch((error: Error) => console.error(error.message));
  }

  report(): BlockReport {
    return {
      owner: this.current?.owner ?? null,
      blocked: [...this.counts].map(([path, count]) => ({ path, count })),
      broken: [...this.broken],
    };
  }

  /** 막기를 켠다. 이미 켜진 브라우저에 모두 막기가 붙은 뒤에 끝난다. 하나라도 붙지 못하면 끄고 던진다. */
  async on(wanted: BlockRequest): Promise<void> {
    if (this.current) throw new Error("앞의 요청 막기가 켜져 있다");
    this.current = wanted;
    this.counts.clear();
    this.broken = [];
    writeFileSync(this.stateFile, JSON.stringify(wanted));
    try {
      await this.guardRunning();
    } catch (error) {
      await this.off();
      throw error;
    }
  }

  /** 막기를 끈다. 열린 화면이 막힌 요청을 다시 보낼 수 있어, 막던 브라우저를 먼저 정상 종료한다. */
  async off(): Promise<BlockReport> {
    while (this.guards.size > 0)
      await Promise.all(
        [...this.guards].map(async ([id, guard]) => {
          await guard.ready.catch(() => {});
          if (this.guards.get(id) !== guard) return;
          this.stopping(id);
          const { status } = await this.engine(
            "POST",
            `/containers/${id}/stop?t=10`,
          );
          // 304 는 이미 멈춤, 404 는 이미 지워짐이다
          if (![204, 304, 404].includes(status))
            throw new Error(`막던 브라우저를 멈추지 못했다: ${status}`);
        }),
      );
    const report = this.report();
    this.current = null;
    rmSync(this.stateFile, { force: true });
    return report;
  }

  /** 막기가 켜져 있으면 막 켠 브라우저에 붙는다. 붙지 못하면 그 브라우저를 끄고 던진다. */
  async started(id: string): Promise<void> {
    if (!this.current) return;
    // 새로 켠 브라우저다. 앞서 붙었던 막기가 남아 있어도 다시 붙는다
    this.stopping(id);
    await this.guard(id, this.current.patterns);
  }

  /** 이 브라우저를 멈추거나 지우라고 시켰다. */
  stopping(id: string): void {
    const guard = this.guards.get(id);
    if (!guard) return;
    guard.released = true;
    this.guards.delete(id);
  }

  private async guardRunning(): Promise<void> {
    const filters = JSON.stringify({
      label: ["fos-browser=1"],
      network: [this.network],
      status: ["running"],
    });
    const { status, body } = await this.engine(
      "GET",
      `/containers/json?filters=${encodeURIComponent(filters)}`,
    );
    if (status !== 200)
      throw new Error(`켜진 브라우저의 목록을 읽지 못했다: ${status}`);
    await Promise.all(
      (body as { Id: string }[]).map(({ Id }) =>
        this.guard(Id, this.current!.patterns),
      ),
    );
  }

  private guard(id: string, patterns: string[]): Promise<void> {
    const known = this.guards.get(id);
    if (known) return known.ready;
    const guard: Guard = { ready: Promise.resolve(), released: false };
    this.guards.set(id, guard);
    guard.ready = this.attach(id, patterns, guard).catch(
      async (error: Error) => {
        await this.lost(id, guard, error.message);
        throw error;
      },
    );
    return guard.ready;
  }

  /** 막기가 끊긴 브라우저를 강제로 끈다. 이미 끝난 브라우저는 내보낼 요청이 없어 세지 않는다. */
  private async lost(id: string, guard: Guard, reason: string): Promise<void> {
    if (guard.released) return;
    guard.released = true;
    const { status } = await this.engine(
      "POST",
      `/containers/${id}/kill`,
    ).catch(() => ({ status: 0 }));
    if (status === 204) this.broken.push(reason);
    // 404 는 지워짐, 409 는 돌지 않음이다
    else if (status !== 404 && status !== 409)
      this.broken.push(`${reason}. 브라우저를 끄지도 못했다(${status})`);
    this.forget(id, guard);
  }

  private forget(id: string, guard: Guard): void {
    guard.released = true;
    if (this.guards.get(id) === guard) this.guards.delete(id);
  }

  private async attach(
    id: string,
    patterns: string[],
    guard: Guard,
  ): Promise<void> {
    const created = await this.engine("POST", `/containers/${id}/exec`, {
      AttachStdin: true,
      AttachStdout: true,
      AttachStderr: true,
      Cmd: [
        "node",
        "--v8-pool-size=1",
        "--input-type=module-typescript",
        "-e",
        GUARD,
        JSON.stringify(patterns),
      ],
    });
    if (created.status !== 201)
      throw new Error(`막기를 띄우지 못했다: ${created.status}`);
    const stream = await this.hijack(
      `/exec/${(created.body as { Id: string }).Id}/start`,
    );
    const ready = Promise.withResolvers<void>();
    let isReady = false;
    let closed = false;
    const fail = (reason: string) => {
      if (isReady) void this.lost(id, guard, reason);
      else ready.reject(new Error(reason));
    };
    const timer = setTimeout(
      () => fail("정한 시간 안에 막기를 켜지 못했다"),
      READY_MS,
    );
    ready.promise.then(
      () => clearTimeout(timer),
      () => clearTimeout(timer),
    );
    readLines(stream, (line) => {
      const event = JSON.parse(line) as {
        event: string;
        path: string;
        reason: string;
      };
      if (event.event === "ready") {
        isReady = true;
        ready.resolve();
      } else if (event.event === "blocked")
        this.counts.set(event.path, (this.counts.get(event.path) ?? 0) + 1);
      else if (event.event === "closed") closed = true;
      else fail(`새 창에 막기를 켜지 못했다(${event.reason})`);
    });
    stream.on("error", () => {});
    stream.on("close", () => {
      if (!closed || !isReady) return fail("막기가 중간에 끊겼다");
      this.forget(id, guard);
    });
    await ready.promise;
  }

  private engine(
    method: string,
    path: string,
    body?: unknown,
  ): Promise<{ status: number; body: unknown }> {
    return new Promise((resolve, reject) => {
      const sent = request(this.options(method, path), async (answer) => {
        try {
          const text = (await answer.toArray()).join("");
          resolve({
            status: answer.statusCode ?? 0,
            body: text === "" ? null : JSON.parse(text),
          });
        } catch (error) {
          reject(error as Error);
        }
      });
      sent.on("error", reject);
      sent.end(body === undefined ? undefined : JSON.stringify(body));
    });
  }

  /** exec 의 표준 입출력을 잇는다. 이 연결이 끊기면 컨테이너 안의 표준 입력도 닫힌다. */
  private hijack(path: string): Promise<Duplex> {
    return new Promise((resolve, reject) => {
      const options = this.options("POST", path);
      const sent = request({
        ...options,
        headers: { ...options.headers, connection: "Upgrade", upgrade: "tcp" },
      });
      sent.on("upgrade", (_answer, socket, head) => {
        if (head.length > 0) socket.unshift(head);
        resolve(socket);
      });
      sent.on("response", (answer) => {
        answer.resume();
        reject(new Error(`막기에 붙지 못했다: ${answer.statusCode}`));
      });
      sent.on("error", reject);
      sent.end(JSON.stringify({ Detach: false, Tty: false }));
    });
  }

  private options(method: string, path: string): RequestOptions {
    return {
      socketPath: this.socketPath,
      method,
      path,
      headers: { "content-type": "application/json" },
    };
  }
}

/** Docker 는 표준 출력(1)과 표준 오류(2)를 8바이트 머리(종류, 길이)를 붙여 한 연결로 섞어 보낸다. */
function readLines(stream: Duplex, onLine: (line: string) => void): void {
  let frames = Buffer.alloc(0);
  let text = Buffer.alloc(0);
  stream.on("data", (chunk: Buffer) => {
    frames = Buffer.concat([frames, chunk]);
    while (frames.length >= 8 && frames.length >= 8 + frames.readUInt32BE(4)) {
      const end = 8 + frames.readUInt32BE(4);
      const part = frames.subarray(8, end);
      if (frames[0] === 1) text = Buffer.concat([text, part]);
      else process.stderr.write(part);
      frames = frames.subarray(end);
    }
    for (let at = text.indexOf(10); at >= 0; at = text.indexOf(10)) {
      onLine(text.subarray(0, at).toString("utf-8"));
      text = text.subarray(at + 1);
    }
  });
}
