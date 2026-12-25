// 이미지 검사가 쓰는 합성 망과 빈 프로필, 컨테이너를 만들고 끝나면 모두 지운다.

import { spawnSync } from "node:child_process";
import { randomBytes } from "node:crypto";
import { mkdtempSync, readFileSync, rmdirSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { QUIET, docker, envArgs, sleepMs } from "./probe-docker.ts";
import { probeTls } from "./probe-tls.ts";

export interface StageOptions {
  image: string;
  subnet: string;
  profileDir: string;
  cdpPort: number;
  /** 망 안에서 컨테이너마다 갖는 주소다. backend 만 서비스를 부를 수 있다. */
  addresses: { backend: string; browser: string; peer: string; web: string };
  shmMb?: string;
  memoryMb?: string;
  pidsLimit: number | null;
}

/** 떠 있는 브라우저 컨테이너와 거기 닿는 길이다. */
export interface Browser {
  identifier: string;
  /** 서비스를 부를 수 있는 자리에 있는 컨테이너다. */
  backend: string;
  /** 켜기 시작한 때부터 CDP 가 답할 때까지 걸린 시간이다. */
  readyMs: number;
  /** 합성 검사만 브라우저 안에서 Chromium 을 관찰한다. */
  chromiumEnv: { PROBE_ADDRESS: string; PROBE_PORT: number };
  /** 서명 요청은 허용한 backend 주소를 거쳐 서비스 포트로만 보낸다. */
  serviceEnv: { PROBE_ADDRESS: string; PROBE_PORT: number };
}

export interface Stage extends StageOptions {
  network: string;
  backend: string;
  /** 다른 컨테이너에서 브라우저 컨테이너를 가리키는 환경 변수다. */
  browserEnv: { PROBE_ADDRESS: string; PROBE_PORT: number };
  tlsCredentials: string;
  /** 끝날 때 지울 컨테이너로 적는다. */
  track(identifier: string): void;
  /** 브라우저를 띄우고 CDP 가 답할 때까지 기다린다. when 은 답이 없을 때의 오류에 붙는다. */
  startBrowser(when?: string): Browser;
  stopBrowser(browser: Browser): void;
  /** 새 합성 열쇠를 만들어 프로필 폴더에 쓰고 돌려준다. */
  writeKey(): string;
}

// 이미지 안의 node 로 받는 쪽이 준비됐는지 본다.
const READY =
  "const r = await fetch('http://' + process.env.PROBE_ADDRESS + ':' + process.env.PROBE_PORT + '/json/version', { signal: AbortSignal.timeout(2000) }); if (r.status !== 200) process.exit(1);";

// backend 자리다. 브라우저 안에서 온 연결만 서비스로 잇는다.
const BACKEND = String.raw`
      const net = require("node:net");
      const host = process.env.PROBE_ADDRESS;
      const port = Number(process.env.PROBE_PORT) + 2;
      net.createServer(client => {
        if (client.remoteAddress !== host) return client.destroy();
        const service = net.connect({host,port});
        client.on("error", () => service.destroy()).on("close", () => service.destroy());
        service.on("error", () => client.destroy()).on("close", () => client.destroy());
        client.pipe(service).pipe(client);
      }).listen(port, "0.0.0.0");
    `;

const WRITE_KEY =
  "const fs=require('fs'),p=require('path');const d=p.join(process.argv[1],'.fos-service');" +
  "fs.mkdirSync(d,{recursive:true,mode:0o700});const f=p.join(d,'key');fs.writeFileSync(f,fs.readFileSync(0),{mode:0o600});" +
  "const s=fs.statSync(process.argv[1]);fs.chownSync(d,s.uid,s.gid);fs.chownSync(f,s.uid,s.gid);";

function waitCdp(browser: Browser, started: number): boolean {
  while (performance.now() - started < 30_000) {
    if (
      spawnSync(
        "docker",
        [
          "exec",
          "-i",
          ...envArgs(browser.chromiumEnv),
          browser.identifier,
          "node",
          "--input-type=module",
          "-e",
          READY,
        ],
        { stdio: "ignore" },
      ).status === 0
    )
      return true;
    sleepMs(500);
  }
  return false;
}

function limitArgs({ shmMb, memoryMb, pidsLimit }: StageOptions): string[] {
  const limits: string[] = [];
  if (shmMb) limits.push("--shm-size", `${shmMb}m`);
  if (memoryMb)
    limits.push("--memory", `${memoryMb}m`, "--memory-swap", `${memoryMb}m`);
  if (pidsLimit !== null) limits.push("--pids-limit", String(pidsLimit));
  return limits;
}

/** 망과 프로필, backend 자리를 준비해 run 을 돌리고, 어떻게 끝나든 만든 것을 모두 지운다. */
export function withStage<Result>(
  options: StageOptions,
  run: (stage: Stage) => Result,
): Result {
  const { image, subnet, profileDir, cdpPort, addresses } = options;
  const network = "browser-probe-" + randomBytes(6).toString("hex");
  const containers: string[] = [];
  const directory = mkdtempSync(join(tmpdir(), "browser-probe-"));
  const mount = `${directory}:${profileDir}`;
  const browserEnv = { PROBE_ADDRESS: addresses.browser, PROBE_PORT: cdpPort };
  const limits = limitArgs(options);
  const tls = probeTls();
  docker(["network", "create", "--subnet", subnet, network]);
  try {
    const backend = docker([
      "run",
      "-d",
      ...QUIET,
      "--network",
      network,
      "--ip",
      addresses.backend,
      "--entrypoint",
      "node",
      ...envArgs(browserEnv),
      image,
      "-e",
      BACKEND,
    ]);
    containers.push(backend);
    prepareProfile(image, mount, profileDir);

    return run({
      ...options,
      network,
      backend,
      browserEnv,
      tlsCredentials: tls.credentials,
      track: (identifier) => containers.push(identifier),
      // proxy 가 강제하는 격리(init, capability 없음, no-new-privileges, 재시작 없음)와 같게 띄운다.
      startBrowser: (when = "") => {
        const started = performance.now();
        const identifier = docker([
          "create",
          ...QUIET,
          "--init",
          "--network",
          network,
          "--ip",
          addresses.browser,
          "-e",
          `NODE_OPTIONS=--import=${profileDir}/probe-heap.mjs`,
          "--cap-drop",
          "ALL",
          "--security-opt",
          "no-new-privileges",
          "--restart",
          "no",
          ...limits,
          "-v",
          `${mount}:rw`,
          image,
        ]);
        containers.push(identifier);
        docker([
          "cp",
          tls.policy,
          identifier + ":/etc/chromium/policies/managed/probe-ca.json",
        ]);
        docker(["start", identifier]);
        const browser = {
          identifier,
          backend,
          readyMs: 0,
          chromiumEnv: { PROBE_ADDRESS: "127.0.0.1", PROBE_PORT: cdpPort + 1 },
          serviceEnv: { PROBE_ADDRESS: addresses.backend, PROBE_PORT: cdpPort },
        };
        if (!waitCdp(browser, started))
          throw new Error("CDP did not answer within 30 seconds" + when);
        browser.readyMs = performance.now() - started;
        return browser;
      },
      stopBrowser: ({ identifier }) => {
        docker(["rm", "-f", identifier], { quiet: true });
        containers.splice(containers.indexOf(identifier), 1);
      },
      // 열쇠 파일은 Control Plane 처럼 켜기 전에 프로필 폴더에 쓴다. 주인은 프로필 폴더의 주인(이미지 사용자)이다.
      writeKey: () => {
        const key = randomBytes(32).toString("base64");
        docker(
          [
            "run",
            "--rm",
            "-i",
            ...QUIET,
            "--user",
            "0",
            "--entrypoint",
            "node",
            "-v",
            mount,
            image,
            "-e",
            WRITE_KEY,
            profileDir,
          ],
          { input: key },
        );
        return key;
      },
    });
  } finally {
    tls.cleanup();
    for (const identifier of [...containers])
      docker(["rm", "-f", identifier], { quiet: true });
    returnProfile(image, mount, profileDir);
    try {
      rmdirSync(directory);
    } finally {
      docker(["network", "rm", network]);
    }
  }
}

function prepareProfile(
  image: string,
  mount: string,
  profileDir: string,
): void {
  // 프로필 디렉터리를 이미지의 browser 사용자에게 준다. UID 는 이미지에 들어 있어 여기서 알 필요가 없다.
  docker([
    "run",
    "--rm",
    ...QUIET,
    "--user",
    "0",
    "--entrypoint",
    "chown",
    "-v",
    mount,
    image,
    "browser:browser",
    profileDir,
  ]);
  // 이미지 검사의 서비스만 힙을 잰다. 운영 이미지에는 측정 경로나 포트를 더하지 않는다.
  docker(
    [
      "run",
      "--rm",
      "-i",
      ...QUIET,
      "--entrypoint",
      "node",
      "-v",
      mount,
      image,
      "-e",
      "require('fs').writeFileSync(process.argv[1],require('fs').readFileSync(0))",
      profileDir + "/probe-heap.mjs",
    ],
    {
      input: readFileSync(new URL("probe-heap.mjs", import.meta.url), "utf8"),
    },
  );
}

// 이미지 사용자 소유로 남은 프로필 파일은 호스트 사용자가 지우지 못할 수 있어 컨테이너 안에서 지운다.
// 폴더 자체도 호스트 사용자에게 돌려준다. Linux 의 /tmp 는 sticky 라 주인만 폴더를 지울 수 있다.
function returnProfile(image: string, mount: string, profileDir: string): void {
  const mountBack = ["run", "--rm", ...QUIET, "--user", "0", "-v", mount];
  spawnSync(
    "docker",
    [
      ...mountBack,
      "--entrypoint",
      "find",
      image,
      profileDir,
      "-mindepth",
      "1",
      "-delete",
    ],
    { stdio: "inherit" },
  );
  spawnSync(
    "docker",
    [
      ...mountBack,
      "--entrypoint",
      "chown",
      image,
      `${process.getuid!()}:${process.getgid!()}`,
      profileDir,
    ],
    { stdio: "inherit" },
  );
}
