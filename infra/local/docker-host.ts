// 로컬 실제 검증 스택이 도는 Docker 의 종류를 구분하고, 종류마다 다른 값(컨테이너 사용자 번호, Docker 소켓, 메모리 상한)을 정한다.
// 맥, 일반 리눅스, rootless 를 구분하는 판단은 이 파일에만 둔다. 다른 파일은 여기서 정한 값만 받는다.
import { spawnSync } from "node:child_process";
import { readFileSync } from "node:fs";
import { join } from "node:path";

/**
 * 호스트 폴더를 컨테이너에 붙였을 때 파일 주인이 보이는 방식이다.
 * - mac: Docker 가 VM 안에서 돌고 맥 폴더를 공유한다. 어느 번호의 사용자로 돌아도 맥 계정의 파일로 읽고 쓴다.
 * - linux: 컨테이너의 번호가 호스트의 번호 그대로다. 폴더를 만든 호스트 계정과 번호가 같아야 읽고 쓴다.
 * - rootless: 호스트 계정이 컨테이너의 0 번이다. 다른 번호는 호스트의 보조 번호로 바뀌어 계정의 파일을 읽지 못한다.
 */
export type HostKind = "mac" | "linux" | "rootless";

type Ids = { uid: number; gid: number };

/** 이 Docker 로는 스택을 띄울 수 없는 까닭이다. 부르는 쪽이 문장만 보이고 멈춘다. */
export class DockerHostError extends Error {}

export type DockerHost = {
  kind: HostKind;
  /** Hermes 가 도는 번호다. 떠 있는 컨테이너에 넣는 명령과 소켓 청소도 이 번호로 한다. */
  hermes: Ids;
  /** Control Plane 이 도는 번호다. */
  backend: Ids;
  /** 브라우저 컨테이너의 사용자 번호다. Control Plane 이 주인만 읽게 만든 프로필 폴더를 쓰므로 그 번호와 같아야 한다. */
  browserUid: number;
  /** docker-proxy 컨테이너에 붙일 Docker 소켓의 자리다. Docker 가 도는 쪽에서 본 경로다. */
  socket: string;
};

/** 브라우저 이미지를 빌드할 때의 사용자 번호다. compose.yml 의 browser 서비스와 같다. */
export const BROWSER_BUILD_UID = 100;
/** Hermes 기동 스크립트가 받는 가장 큰 사용자 번호다. 넘으면 알리지 않고 이미지의 번호로 돈다. */
const HERMES_MAX_UID = 65534;
const SYSTEM_SOCKET = "/var/run/docker.sock";
/** 맥에서 Control Plane 이 써 온 번호다. */
const MAC_BACKEND: Ids = { uid: BROWSER_BUILD_UID, gid: 101 };

/** `docker info` 의 보안 옵션과 호스트 OS 로 종류를 구분한다. 번호를 맞출 수 없는 Docker 면 까닭을 알리고 멈춘다. */
export function hostKind(
  platform: string,
  securityOptions: string[],
): HostKind {
  // 맥의 Docker 도 VM 안의 리눅스라 docker info 만으로는 일반 리눅스와 구분되지 않는다
  if (platform === "darwin") return "mac";
  const names = securityOptions.map(
    (option) => option.match(/(?:^|,)name=([^,]+)/)?.[1],
  );
  if (names.includes("rootless")) return "rootless";
  if (names.includes("userns"))
    throw new DockerHostError(
      "userns-remap 을 켠 Docker 는 컨테이너의 어느 번호도 이 계정과 맞지 않아 로컬 스택을 띄울 수 없다. rootless Docker 나 userns-remap 을 끈 Docker 를 쓴다",
    );
  return "linux";
}

/** 종류와 호스트 계정으로 컨테이너가 쓸 값을 정한다. `endpoint` 는 docker 명령이 부르는 주소다. */
export function dockerHost(
  kind: HostKind,
  account: Ids,
  endpoint: string,
): DockerHost {
  switch (kind) {
    case "mac":
      return {
        kind,
        hermes: account,
        backend: MAC_BACKEND,
        browserUid: BROWSER_BUILD_UID,
        // 맥의 주소는 VM 밖에서만 보이는 소켓이다. 컨테이너에는 VM 안의 자리를 붙인다
        socket: SYSTEM_SOCKET,
      };
    case "linux":
      if (account.uid > HERMES_MAX_UID)
        throw new DockerHostError(
          `이 계정의 사용자 번호 ${account.uid} 로는 Hermes 를 띄울 수 없다. 번호가 ${HERMES_MAX_UID} 이하인 계정이나 rootless Docker 를 쓴다`,
        );
      return {
        kind,
        hermes: account,
        backend: account,
        browserUid: account.uid,
        socket: SYSTEM_SOCKET,
      };
    case "rootless": {
      // 같은 컴퓨터에 시스템 Docker 도 있으면 /var/run/docker.sock 은 그쪽 것이다. 이 계정의 소켓을 붙여야 한다
      const socket = endpoint.match(/^unix:\/\/(\/.+)$/)?.[1];
      if (!socket)
        throw new DockerHostError(
          `rootless Docker 의 소켓 자리를 알 수 없다(${endpoint || "주소 없음"}). DOCKER_HOST 나 docker context 를 이 계정의 unix 소켓으로 맞춘다`,
        );
      const root = { uid: 0, gid: 0 };
      return { kind, hermes: root, backend: root, browserUid: 0, socket };
    }
  }
}

/** `docker run -u` 와 compose 의 `user` 가 받는 꼴이다. */
export function userSpec({ uid, gid }: Ids): string {
  return `${uid}:${gid}`;
}

/**
 * Hermes 기동 스크립트는 0 번을 `HERMES_UID` 로 받지 않고, gateway 도 0 번으로는 뜨지 않는다.
 * 그 번호로 돌아야 하면 참이고, 그때만 이미지를 만들 때 번호와 허용 값을 넣는다(hermes.Dockerfile).
 */
export function hermesNeedsRootImage(host: DockerHost): boolean {
  return host.hermes.uid === 0;
}

type DockerInfo = { SecurityOptions?: string[] | null; MemTotal?: number };

function docker(args: string[]): string {
  const result = spawnSync("docker", args, { encoding: "utf-8" });
  if (result.status !== 0)
    throw new DockerHostError(
      `docker ${args[0]} 실패 (exit ${result.status}). Docker 가 떠 있는지 본다\n${(result.stderr ?? "").trim()}`,
    );
  return result.stdout.trim();
}

let info: DockerInfo | undefined;
function dockerInfo(): DockerInfo {
  info ??= JSON.parse(docker(["info", "--format", "{{json .}}"])) as DockerInfo;
  return info;
}

let current: DockerHost | undefined;
/** 지금 쓰는 Docker 의 값이다. 한 프로세스에서 한 번만 묻는다. */
export function currentDockerHost(): DockerHost {
  if (current) return current;
  const kind = hostKind(process.platform, dockerInfo().SecurityOptions ?? []);
  const endpoint =
    kind === "rootless"
      ? docker(["context", "inspect", "--format", "{{.Endpoints.docker.Host}}"])
      : "";
  current = dockerHost(
    kind,
    { uid: process.getuid?.() ?? 501, gid: process.getgid?.() ?? 20 },
    endpoint,
  );
  return current;
}

// ---------- 메모리 ----------

export type MemoryLimit = { bytes: number; source: string };

const CGROUP_ROOT = "/sys/fs/cgroup";

/** 없거나 읽지 못하는 파일은 undefined 다. */
export type ReadText = (file: string) => string | undefined;

function readText(file: string): string | undefined {
  try {
    return readFileSync(file, "utf-8");
  } catch {
    return undefined;
  }
}

/**
 * 계정에 걸린 cgroup v2 메모리 상한 가운데 가장 작은 값이다. 상한이 없거나 cgroup v2 가 아니면 undefined 다.
 * 상한은 위 단계에도 걸리므로 이 프로세스의 cgroup 과, systemd 가 계정의 컨테이너를 두는 cgroup 을 뿌리까지 올라가며 본다.
 * 이 명령을 계정의 로그인 세션 밖(예약 작업 등)에서 불러도 계정의 상한을 보게 하려고 둘 다 본다.
 */
export function accountMemoryLimit(
  uid: number,
  read: ReadText = readText,
): number | undefined {
  const own = read("/proc/self/cgroup")?.match(/^0::(\/.*)$/m)?.[1];
  const containers = `/user.slice/user-${uid}.slice/user@${uid}.service/user.slice`;
  const limits: number[] = [];
  for (const start of [own, containers]) {
    const parts = (start ?? "").split("/").filter(Boolean);
    for (; parts.length > 0; parts.pop()) {
      const text = read(join(CGROUP_ROOT, ...parts, "memory.max"))?.trim();
      // 상한이 없으면 max 라고 적혀 있다
      if (text && /^\d+$/.test(text)) limits.push(Number(text));
    }
  }
  return limits.length > 0 ? Math.min(...limits) : undefined;
}

/** 슬롯이 함께 쓸 수 있는 메모리다. Docker 전체 메모리와 계정의 상한 가운데 작은 값이다. */
export function slotMemory(
  dockerTotal: number,
  accountLimit: number | undefined,
): MemoryLimit {
  return accountLimit !== undefined && accountLimit < dockerTotal
    ? { bytes: accountLimit, source: "계정의 메모리 상한" }
    : { bytes: dockerTotal, source: "Docker 전체 메모리" };
}

export function currentSlotMemory(): MemoryLimit {
  const total = dockerInfo().MemTotal ?? 0;
  if (total <= 0)
    throw new DockerHostError("docker info 에서 전체 메모리를 읽지 못했다");
  const uid = process.getuid?.();
  return slotMemory(
    total,
    // 맥의 컨테이너는 VM 안에서 돌아 계정의 상한이 없다
    process.platform === "linux" && uid !== undefined
      ? accountMemoryLimit(uid)
      : undefined,
  );
}
