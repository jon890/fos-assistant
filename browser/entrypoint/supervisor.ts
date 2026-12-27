// 브라우저 서비스의 실행 명령과 감시, 다시 띄우기를 맡는다.

import type { Dialogs } from "../service/act/dialogs.ts";
import { type Child, stopChildren } from "./child.ts";
import type { EntrypointHost } from "./host.ts";

// 브라우저 서비스의 이미지 안 경로다. Dockerfile 이 service/ 폴더를 이 자리에 둔다.
const SERVICE_SCRIPT = "/usr/local/lib/browser-service/server/server.ts";

// 서비스가 끝나면 다시 띄우기 전에 기다리는 시간이다. 10분 안에 죽은 수가 하나면 첫 값, 둘이면 둘째 값이다.
// 셋이면 다시 띄우지 않고 SERVICE_FAILED 로 끝난다.
export const SERVICE_RESTART_DELAYS_MS = [500, 1_000];
// 살아 있음 확인의 간격, 기다리는 시간, 강제로 끝내기까지 연달아 답이 없는 횟수다.
export const SERVICE_HEALTH_INTERVAL_MS = 2_000;
export const SERVICE_HEALTH_TIMEOUT_MS = 2_000;
export const SERVICE_HEALTH_MISSES = 3;
// 이 시간 안에 이만큼 죽으면 다시 띄우기를 멈춘다. 답이 없어 강제로 끝낸 것도 센다.
export const SERVICE_DEATH_WINDOW_MS = 10 * 60 * 1000;
export const SERVICE_DEATH_LIMIT = 3;
// 서비스의 힙 상한(MB)이다. 새는 메모리가 컨테이너 한도를 채워 렌더러를 죽이기 전에 서비스가 먼저 끝나 다시 뜨게 한다.
// 2026-12-22 에 치우지 않은 쓰레기까지 든 최대 사용 힙(49.6MiB)의 두 배를 16MiB 단위로 올려 정했다. GC 뒤에 남는 힙은 최대 약 35MiB 다(2026-12-24).
// 이미지 검사가 GC 뒤에 남은 최대 힙의 두 배가 이 상한 안인지 매번 확인한다.
export const SERVICE_HEAP_MB = 112;
// node 가 켤 때 만드는 V8 작업 스레드를 하나로 줄인다. 기본값이면 node 하나가 스레드 7개, 이 값이면 4개다(2026-12-08 이미지에서 측정).
// 스레드도 컨테이너의 프로세스 수 한도를 쓴다. Dockerfile 의 ENTRYPOINT 와 HEALTHCHECK 도 같은 값을 준다.
export const NODE_FLAGS = ["--v8-pool-size=1"];

/** 브라우저 서비스의 실행 명령이다. 열쇠는 인자와 환경 변수에 넣지 않고 fd 3 의 파이프로 넘긴다. */
export function serviceCommand(
  profile: string,
  port: number,
  allowed: string,
): string[] {
  return [
    process.execPath,
    ...NODE_FLAGS,
    `--max-old-space-size=${SERVICE_HEAP_MB}`,
    SERVICE_SCRIPT,
    "--port",
    String(port + 2),
    "--cdp-port",
    String(port + 1),
    "--allow",
    allowed,
    "--profile",
    profile,
  ];
}

/** 서비스의 환경 변수다. 파일 작업에 쓰는 libuv 스레드를 하나로 줄인다. */
export function serviceEnv(env: NodeJS.ProcessEnv): NodeJS.ProcessEnv {
  return { ...env, UV_THREADPOOL_SIZE: "1" };
}

/** 브라우저 서비스를 띄우고, 끝나거나 답하지 않으면 다시 띄운다. 거듭 죽으면 failed 가 끝난다. */
export class ServiceSupervisor {
  private readonly dialogs?: Dialogs;
  private readonly host: EntrypointHost;
  private readonly command: string[];
  private readonly key: string | null;
  private readonly port: number;
  private child: Child | null = null;
  private stopped = false;
  private deaths: number[] = [];
  /** 10분 안에 3번 죽어 다시 띄우기를 멈추면 끝난다. 끄면 끝나지 않는다. */
  readonly failed: Promise<void>;

  constructor(
    host: EntrypointHost,
    command: string[],
    key: string | null,
    servicePort: number,
  ) {
    this.host = host;
    this.command = command;
    this.key = key;
    this.port = servicePort;
    this.dialogs = host.startDialogs?.(key, servicePort - 1);
    this.failed = this.loop();
  }

  private async loop(): Promise<void> {
    for (let restarted = false; !this.stopped; restarted = true) {
      const child = this.host.spawnService(
        // 다시 뜬 서비스는 앞 서비스가 받은 값을 모른다(service/page/typed-codes.ts)
        restarted ? [...this.command, "--restarted"] : this.command,
        { env: serviceEnv(this.host.env), dialogs: this.dialogs },
        this.key,
      );
      this.child = child;
      void this.watch(child);
      const code = await child.exited;
      if (this.stopped) break;
      console.error(`browser child exited: browser-service code=${code}`);
      const now = this.host.now();
      this.deaths = [...this.deaths, now].filter(
        (at) => now - at < SERVICE_DEATH_WINDOW_MS,
      );
      if (this.deaths.length >= SERVICE_DEATH_LIMIT) {
        console.error(
          `browser service failed repeatedly count=${this.deaths.length}`,
        );
        return;
      }
      await this.host.sleep(
        SERVICE_RESTART_DELAYS_MS[
          Math.min(this.deaths.length, SERVICE_RESTART_DELAYS_MS.length) - 1
        ],
      );
    }
    // 끈 경우에는 끝나지 않는다
    await new Promise(() => {});
  }

  /** 살아 있음 확인이 연달아 답하지 않으면 강제로 끝낸다. 그 종료도 죽은 것으로 센다. */
  private async watch(child: Child): Promise<void> {
    let misses = 0;
    while (!this.stopped && child.exitCode === null) {
      await this.host.sleep(SERVICE_HEALTH_INTERVAL_MS);
      if (this.stopped || child.exitCode !== null) return;
      misses = (await this.host.serviceHealthy(
        this.port,
        SERVICE_HEALTH_TIMEOUT_MS,
      ))
        ? 0
        : misses + 1;
      if (
        misses >= SERVICE_HEALTH_MISSES &&
        child.exitCode === null &&
        !this.stopped
      ) {
        console.error(`browser service unresponsive misses=${misses}`);
        child.kill();
        return;
      }
    }
  }

  /** 다시 띄우기를 멈추고 지금 서비스를 끈다. */
  async stop(): Promise<void> {
    this.dialogs?.close();
    this.stopped = true;
    if (this.child !== null)
      await stopChildren([["browser-service", this.child]]);
  }
}
