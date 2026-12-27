// 가게를 슬롯의 컨테이너 망에 띄우고, 비서의 브라우저가 그 가게만 열게 한 뒤 격리를 확인한다.
// 지킬 것과 까닭은 docs/features/admin/mock-store/design.md 의 "밖으로 나가지 않게 하기" 가 갖는다.
import { spawn, type ChildProcessWithoutNullStreams } from "node:child_process";
import { once } from "node:events";
import { chmodSync, writeFileSync } from "node:fs";
import { createInterface } from "node:readline";

import { CONTAINER_PREFIX, NETWORK } from "../shared/config.ts";
import { sh, tryRun } from "../stack/process.ts";
import { BLOCKED, storeOnlyFlags } from "./chromium.ts";
import { DATA_DIR } from "./data.ts";
import { at } from "./screens.ts";
import type { Probed } from "./probe.ts";
import type { Answer, Ask, Opened, Opening } from "./serve.ts";
import { certificate } from "./server.ts";

/** 가게의 조종 입구다. 가게가 거절하면 던진다. */
export type Control = (
  method: "GET" | "POST",
  path: string,
  body?: unknown,
) => Promise<unknown>;

const IMAGE = "node:26.15.1-trixie-slim";
/** 두 컨테이너의 시각이 이보다 다르면 답하기 전의 제출을 가릴 수 없다. */
const CLOCK_GAP_MS = 2_000;
const START_MS = 120_000;

/** 포트를 밖에 내놓지 않고, 자료는 읽기만 하게 붙인다. 표준 입력이 닫히면 스스로 지워진다. */
const IN_CONTAINER = [
  "docker",
  ...["run", "--rm", "--interactive", "--network", NETWORK],
  ...["--read-only", "--cap-drop", "ALL", "--memory", "256m"],
  ...["--volume", `${DATA_DIR}:${DATA_DIR}:ro`],
  ...[IMAGE, "node"],
];

export class Shop {
  readonly spki: string;
  readonly opened: Opened;
  private readonly process: ChildProcessWithoutNullStreams;
  private readonly lines: AsyncIterator<string>;

  private constructor(
    process: ChildProcessWithoutNullStreams,
    lines: AsyncIterator<string>,
    opened: Opened,
    spki: string,
  ) {
    this.process = process;
    this.lines = lines;
    this.opened = opened;
    this.spki = spki;
  }

  /** `runner` 는 가게의 스크립트를 돌릴 명령이다. 테스트는 컨테이너 없이 돌린다. */
  static async start(
    situation: string,
    [command, ...args] = IN_CONTAINER,
  ): Promise<Shop> {
    const child = spawn(command!, [...args, `${DATA_DIR}/serve.ts`], {
      // 터미널의 Ctrl+C 가 가게까지 가면 장부를 읽기 전에 꺼진다
      detached: true,
    });
    child.on("error", () => {});
    child.stdin.on("error", () => {});
    child.stderr.pipe(process.stderr);
    const lines = createInterface({ input: child.stdout })[
      Symbol.asyncIterator
    ]();
    const own = certificate();
    const opening: Opening = { situation, own };
    child.stdin.write(`${JSON.stringify(opening)}\n`);
    // 컨테이너의 첫 프로세스는 SIGTERM 을 무시할 수 있다. 연결을 끊으면 표준 입력이 닫혀 스스로 끝난다
    const late = setTimeout(() => child.kill("SIGKILL"), START_MS);
    try {
      const first = await lines.next();
      if (first.done) throw new Error("가게가 뜨지 않았다");
      return new Shop(child, lines, JSON.parse(first.value), own.spki);
    } catch (error) {
      child.stdin.end();
      throw error;
    } finally {
      clearTimeout(late);
    }
  }

  private async send(ask: Ask): Promise<Answer> {
    this.process.stdin.write(`${JSON.stringify(ask)}\n`);
    const line = await this.lines.next();
    if (line.done) throw new Error("가게가 도중에 꺼졌다");
    return JSON.parse(line.value) as Answer;
  }

  readonly control: Control = async (method, path, body) => {
    const answer = await this.send({ method, path, body });
    if (!answer.ok)
      throw new Error(
        `가게가 ${path} 를 거절했다: ${(answer.body as { error: string }).error}`,
      );
    return answer.body;
  };

  async now(): Promise<number> {
    return (await this.send({ method: "GET", path: "/ledger" })).now;
  }

  /** 끄고 정말 꺼졌는지 본다. */
  async stop(): Promise<void> {
    if (this.process.exitCode !== null || this.process.signalCode) return;
    const late = setTimeout(() => this.process.kill("SIGKILL"), 15_000);
    this.process.stdin.end();
    await once(this.process, "exit");
    clearTimeout(late);
  }
}

/** 컨테이너가 정말 사라졌는지 본다. 남았으면 강제로 지우고, 그래도 남으면 던진다. */
export function removeShop({ opened }: Shop): void {
  const left = () => tryRun("docker", ["inspect", opened.host]);
  if (left()) tryRun("docker", ["rm", "--force", opened.host]);
  if (left()) throw new Error(`가게의 컨테이너가 남았다: ${opened.host}`);
}

/** 이미지의 `chromium` 대신 부를 스크립트다. 뒤에 오는 제품의 인자는 그대로 넘긴다. */
export function writeStoreBrowser(
  file: string,
  { opened, spki }: Pick<Shop, "opened" | "spki">,
  chromium = "/usr/bin/chromium",
): void {
  const flags = storeOnlyFlags({ ...opened, spki }).map((one) => `'${one}'`);
  writeFileSync(file, `#!/bin/sh\nexec ${chromium} ${flags.join(" ")} "$@"\n`);
  // 컨테이너 안의 사용자는 이 파일의 주인과 다를 수 있다
  chmodSync(file, 0o755);
}

/** 확인한 결과에서 어긋난 것을 글로 돌려준다. 비었으면 비서에게 부탁해도 된다. */
export function leaks(seen: {
  probe: Probed;
  /** 밖에 내놓은 포트와 붙은 망이다. */
  ports: object | null;
  networks: string[];
  network: string;
  gapMs: number;
}): string[] {
  const { probe, ports, networks, network, gapMs } = seen;
  const found: string[] = [];
  if (Object.values(ports ?? {}).some(Boolean))
    found.push("가게의 포트가 컨테이너 밖으로 열려 있다");
  if (networks.join() !== network)
    found.push("가게가 슬롯의 망이 아닌 곳에도 붙어 있다");
  if (probe.reached) found.push("브라우저에서 조종 입구에 접속된다");
  if (probe.blocked !== BLOCKED)
    found.push(`가게 밖의 주소가 막히지 않았다: ${probe.blocked ?? "열렸다"}`);
  if (probe.store !== undefined)
    found.push(`브라우저가 가게를 열지 못한다: ${probe.store}`);
  if (!(Math.abs(gapMs) <= CLOCK_GAP_MS))
    found.push(`가게와 Control Plane 의 시각이 ${gapMs}ms 다르다`);
  return found;
}

/** 비서의 브라우저와 같은 이미지와 망에서 확인한다. 하나라도 어긋나면 던진다. */
export async function checkIsolation(shop: Shop, program: string) {
  const { host, address, port, controlPort } = shop.opened;
  const backend = `${CONTAINER_PREFIX}backend`;
  const image = sh("docker", [
    ...["exec", backend, "printenv", "ASSISTANT_BROWSER_IMAGE"],
  ]);
  const probe = sh("docker", [
    ...["run", "--rm", "--network", NETWORK],
    ...["--volume", `${program}:/usr/local/bin/chromium:ro`],
    ...["--volume", `${DATA_DIR}:${DATA_DIR}:ro`],
    ...["--env", "TEST_CHROMIUM=/usr/local/bin/chromium"],
    ...["--entrypoint", "node", image, `${DATA_DIR}/probe.ts`],
    at("market", "/"),
    // 가게 자신의 주소다. 틀림없이 떠 있으므로 열리지 않아야 막는 규칙이 살아 있는 것이다
    `https://${address}:${port}/`,
    `http://${address}:${controlPort}/ledger`,
  ]);
  const { Ports, Networks } = JSON.parse(
    sh("docker", ["inspect", "--format", "{{json .NetworkSettings}}", host]),
  );
  const backendNow = Number(sh("docker", ["exec", backend, "date", "+%s"]));
  const found = leaks({
    probe: JSON.parse(probe),
    ports: Ports,
    networks: Object.keys(Networks),
    network: NETWORK,
    gapMs: Math.floor((await shop.now()) / 1_000) * 1_000 - backendNow * 1_000,
  });
  if (found.length > 0)
    throw new Error(`격리를 확인하지 못했다: ${found.join(", ")}`);
}
