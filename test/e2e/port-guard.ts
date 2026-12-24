import { spawnSync } from "node:child_process";
import { createServer } from "node:net";
import { pickPort } from "../support/pick-port.ts";

const APP_PORT_ENV = "E2E_APP_PORT";

export async function pickAppPort(defaultPort: number): Promise<number> {
  const explicitPort = process.env[APP_PORT_ENV];
  const port = explicitPort ? Number(explicitPort) : defaultPort;
  const conflict = await portConflict(port);
  if (conflict === undefined) return pickPort(APP_PORT_ENV, port);
  if (explicitPort) {
    throw new Error(`${conflict} 확인한 뒤 끝내고 다시 돌리세요.`);
  }

  // pickPort의 바인딩 검사도 Java의 IPv6 수신 소켓을 놓칠 수 있으므로 바로 빈 포트를 받는다.
  const fallback = pickPort(APP_PORT_ENV, 0);
  console.warn(
    `경고: ${conflict.replace(/[\r\n]+/g, " ")} 빈 포트 ${fallback}에서 계속합니다.`,
  );
  return fallback;
}

function listenOwners(port: number) {
  return spawnSync("lsof", ["-nP", "-t", `-iTCP:${port}`, "-sTCP:LISTEN"], {
    encoding: "utf8",
    timeout: 5_000,
  });
}

/** 수신 프로세스를 찾는다. 조회가 제한 시간 안에 끝나지 않으면 한 번 더 실행한다. 끝나지 않은 조회는 출력이 없어 수신이 없는 것과 구분되지 않는다. */
function ownerPids(port: number): Set<string> {
  const read = () => {
    const owners = listenOwners(port);
    return {
      pids: new Set(owners.stdout?.match(/^\d+$/gm)),
      incomplete: owners.error != null || owners.status == null,
    };
  };
  const first = read();
  if (first.pids.size > 0 || !first.incomplete) return first.pids;
  return read().pids;
}

/** 그 주소에 포트를 열 수 있으면 free, 이미 쓰면 busy, IPv6를 쓸 수 없으면 unsupported. */
function probeHost(
  port: number,
  host: string,
): Promise<"free" | "busy" | "unsupported"> {
  return new Promise((resolve, reject) => {
    const probe = createServer();
    probe.once("error", (error: NodeJS.ErrnoException) => {
      if (error.code === "EADDRINUSE") resolve("busy");
      else if (
        host === "::" &&
        (error.code === "EAFNOSUPPORT" || error.code === "EADDRNOTAVAIL")
      ) {
        resolve("unsupported");
      } else reject(error);
    });
    probe.listen(port, host, () => {
      probe.close((error) => (error ? reject(error) : resolve("free")));
    });
  });
}

/** IPv4와 IPv6를 각각 연다. 한쪽만 수신 중이면 다른 쪽 바인딩은 성공할 수 있다. */
async function addressInUse(port: number): Promise<boolean> {
  for (const host of ["127.0.0.1", "::"]) {
    if ((await probeHost(port, host)) === "busy") return true;
  }
  return false;
}

async function portConflict(port: number): Promise<string | undefined> {
  // macOS에서는 Java의 IPv6 소켓이 IPv4 요청도 받는 상태에서 IPv4 바인딩이 성공할 수 있다.
  const pids = ownerPids(port);
  if (pids.size === 0 && !(await addressInUse(port))) return undefined;

  const details = [...pids].map((pid) => {
    const command = spawnSync("ps", ["-ww", "-p", pid, "-o", "command="], {
      encoding: "utf8",
      timeout: 5_000,
    }).stdout?.trim();
    return `PID ${pid} (${command || "명령 줄 확인 불가"})`;
  });
  return (
    `TCP 포트 ${port} 사용 중. ${details.join(", ") || "PID와 명령 줄을 확인하지 못했습니다."} ` +
    "앞 e2e 실행이 남긴 프로세스일 수 있습니다."
  );
}
