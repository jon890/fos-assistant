// hosted Ubuntu 합성 검사 전용이다. 호스트의 기본 Docker context 또는 로그인 설정을 읽지 않는다.
import { spawnSync } from "node:child_process";
import {
  mkdirSync,
  lstatSync,
  mkdtempSync,
  readFileSync,
  realpathSync,
  statfsSync,
} from "node:fs";
import { join } from "node:path";
import type { Container, Inventory, Network, Volume } from "./topology.ts";

// Moby HostConfig.Mounts 는 빈 배열이면 생략된다(json omitempty). ID 는 Go 필드명과 JSON 키도 다르므로
// Docker CLI 의 raw map fallback(missingkey=error) 에서 이 선택적 필드만 index 로 읽는다. 필수 필드는 계속 엄격히 읽는다.
// https://github.com/moby/moby/blob/master/api/types/container/hostconfig.go
// https://github.com/docker/cli/blob/master/cli/command/inspect/inspector.go
const CONTAINER =
  '{"id":{{json .Id}},"name":{{json .Name}},"labels":{{json .Config.Labels}},"networks":{{json .NetworkSettings.Networks}},"mounts":{{json .Mounts}},"ports":{{json .HostConfig.PortBindings}},"running":{{json .State.Running}},"user":{{json .Config.User}},"privileged":{{json .HostConfig.Privileged}},"capDrop":{{json .HostConfig.CapDrop}},"networkMode":{{json .HostConfig.NetworkMode}},"hostMounts":{{json (index .HostConfig "Mounts")}},"securityOpt":{{json .HostConfig.SecurityOpt}}}';
const NETWORK =
  '{"id":{{json .Id}},"name":{{json .Name}},"labels":{{json .Labels}},"internal":{{json .Internal}},"ipv6":{{json .EnableIPv6}},"containers":{{json .Containers}}}';
const VOLUME =
  '{"name":{{json .Name}},"labels":{{json .Labels}},"createdAt":{{json .CreatedAt}},"driver":{{json .Driver}},"scope":{{json .Scope}},"options":{{json .Options}}}';

function rows(text: string): string[] {
  return text.trim().split("\n").filter(Boolean);
}

function jsonRecords<T>(text: string): T[] {
  return rows(text).map((line) => JSON.parse(line) as T);
}

function record(value: unknown): value is Record<string, unknown> {
  return typeof value === "object" && value !== null && !Array.isArray(value);
}
function strings(value: unknown): value is string[] {
  return Array.isArray(value) && value.every((it) => typeof it === "string");
}
function stringMap(value: unknown): value is Record<string, string> {
  return (
    record(value) && Object.values(value).every((it) => typeof it === "string")
  );
}
type InspectGroup =
  | "JSON"
  | "ROSTER"
  | "IDENTITY"
  | "NETWORK"
  | "MOUNTS"
  | "SECURITY";
function inspectSchema(group: InspectGroup): never {
  throw new Error(
    "fixture ownership conflict: container inspect projection:" + group,
  );
}

/** 출력 자체가 잘못된 때도 소유/권한/설정이 비어 있다고 추측하지 않는다. */
function containerProjection(value: unknown): Container {
  if (!record(value)) return inspectSchema("JSON");
  const {
    id,
    name,
    labels,
    networks,
    mounts,
    ports,
    running,
    user,
    privileged,
    capDrop,
    networkMode,
    hostMounts,
    securityOpt,
  } = value;
  if (
    typeof id !== "string" ||
    !id ||
    typeof name !== "string" ||
    !name ||
    (labels !== null && !stringMap(labels)) ||
    typeof running !== "boolean"
  )
    return inspectSchema("IDENTITY");
  if (
    (networks !== null &&
      (!record(networks) ||
        !Object.values(networks).every(
          (it) => record(it) && typeof it.NetworkID === "string",
        ))) ||
    (ports !== null && !record(ports)) ||
    typeof networkMode !== "string" ||
    !networkMode
  )
    return inspectSchema("NETWORK");
  if (
    typeof user !== "string" ||
    typeof privileged !== "boolean" ||
    (capDrop !== null && !strings(capDrop)) ||
    (securityOpt !== null && !strings(securityOpt))
  )
    return inspectSchema("SECURITY");
  if (
    (mounts !== null &&
      (!Array.isArray(mounts) ||
        !mounts.every(
          (it) =>
            record(it) &&
            typeof it.Type === "string" &&
            typeof it.Source === "string" &&
            typeof it.Destination === "string" &&
            typeof it.RW === "boolean" &&
            (!Object.hasOwn(it, "Name") || typeof it.Name === "string"),
        ))) ||
    (hostMounts !== null &&
      (!Array.isArray(hostMounts) ||
        !hostMounts.every(
          (it) =>
            record(it) &&
            typeof it.Type === "string" &&
            typeof it.Source === "string" &&
            typeof it.Target === "string" &&
            (!Object.hasOwn(it, "VolumeOptions") ||
              (record(it.VolumeOptions) &&
                (!Object.hasOwn(it.VolumeOptions, "NoCopy") ||
                  typeof it.VolumeOptions.NoCopy === "boolean"))),
        )))
  )
    return inspectSchema("MOUNTS");
  // projection 의 null 은 API 가 알려 준 빈 목록이다. 필수 키 누락/틀린 타입은 위에서 거절했다.
  return {
    id,
    name: name.replace(/^\//, ""),
    labels: labels ?? {},
    networks: (networks ?? {}) as Container["networks"],
    mounts: (mounts ?? []) as Container["mounts"],
    ports: ports as Container["ports"],
    running,
    user,
    privileged,
    capDrop,
    networkMode,
    hostMounts: hostMounts as Container["hostMounts"],
    securityOpt,
  };
}

/** Docker 오류 원문에는 환경 정보가 있을 수 있다. 디스크·메모리 부족만 코드로 분류한다. */
export function dockerFailureCode(stderr: string, errorCode?: string): string {
  return errorCode === "ENOSPC" ||
    /no space left on device|disk quota exceeded|cannot allocate memory|out of memory|not enough memory/i.test(
      stderr,
    )
    ? "ENV_CAPACITY"
    : "SYNTHETIC_DOCKER_FAILED";
}

/** cap-drop ALL 인 fixture 는 private bind mount 의 호스트 소유자와 같은 신분으로 읽는다. */
export function fixtureUser(
  uid: number | undefined,
  gid: number | undefined,
): string {
  if (
    !Number.isSafeInteger(uid) ||
    !Number.isSafeInteger(gid) ||
    uid! <= 0 ||
    gid! < 0
  )
    throw new Error("synthetic fixture user unavailable");
  return `${uid}:${gid}`;
}

/** mysql 이미지의 초기 임시 서버는 Unix socket 만 열므로 최종 기동 확인은 컨테이너 내부 TCP 로 한다. */
export function mysqlFixtureArgs(id: string, readiness: boolean): string[] {
  return [
    "exec",
    ...(readiness ? [] : ["--interactive"]),
    "--env",
    "MYSQL_PWD",
    id,
    "mysql",
    "--protocol=TCP",
    "-h127.0.0.1",
    "--connect-timeout=2",
    "-uroot",
    "-N",
    ...(readiness ? ["-e", "SELECT 1"] : []),
  ];
}

/** hosted Linux 의 시스템 임시 폴더에서 private anchor 를 새로 만든다. 사용자 HOME 의 권한을 바꾸거나 검사 경계를 완화하지 않는다. */
export function newSyntheticHome(): string {
  const base = realpathSync("/tmp");
  const anchor = lstatSync(base);
  if (
    base !== "/tmp" ||
    !anchor.isDirectory() ||
    (anchor.uid !== 0 && anchor.uid !== process.getuid?.()) ||
    ((anchor.mode & 0o022) !== 0 &&
      !(anchor.uid === 0 && (anchor.mode & 0o1000) !== 0))
  )
    throw new Error("synthetic temp anchor unavailable");
  const home = realpathSync(mkdtempSync(join(base, "disposable-topology-")));
  const stat = lstatSync(home);
  if (
    !stat.isDirectory() ||
    stat.uid !== process.getuid?.() ||
    (stat.mode & 0o077) !== 0
  )
    throw new Error("synthetic temp anchor unavailable");
  return home;
}

/** 실제 작업의 세대 번호로 겹치지 않는 합성 DB 이름만 만든다. 운영 DB 이름과 무관하다. */
export function fixtureDatabaseNames(generation: string) {
  if (
    !/^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/.test(
      generation,
    )
  )
    throw new Error("synthetic generation invalid");
  const suffix = generation.replaceAll("-", "");
  return { app: `fixture_app_${suffix}`, evaluation: `fixture_eval_${suffix}` };
}

/** 정해진 명령 이름과 오류 종류만 공개한다. 경로나 값, Docker 원문은 기록하지 않는다. */
function dockerOperation(args: readonly string[]): string {
  const [first, second] = args;
  if (first === "ps") return "CONTAINER_LIST";
  if (first === "container" && second === "inspect") return "CONTAINER_INSPECT";
  if (first === "network") {
    if (second === "ls") return "NETWORK_LIST";
    if (second === "inspect") return "NETWORK_INSPECT";
    if (second === "create") return "NETWORK_CREATE";
    if (second === "rm") return "NETWORK_REMOVE";
  }
  if (first === "volume") {
    if (second === "ls") return "VOLUME_LIST";
    if (second === "inspect") return "VOLUME_INSPECT";
    if (second === "create") return "VOLUME_CREATE";
    if (second === "rm") return "VOLUME_REMOVE";
  }
  if (first === "image" && second === "inspect") return "IMAGE_INSPECT";
  switch (first) {
    case "create":
      return "CONTAINER_CREATE";
    case "start":
      return "CONTAINER_START";
    case "stop":
      return "CONTAINER_STOP";
    case "rm":
      return "CONTAINER_REMOVE";
    case "exec":
      return "CONTAINER_EXEC";
    case "pull":
      return "IMAGE_PULL";
    case "stats":
      return "STATS";
    case "info":
      return "INFO";
    default:
      return "OTHER";
  }
}

function dockerFailureKind(stderr: string, errorCode?: string): string {
  if (dockerFailureCode(stderr, errorCode) === "ENV_CAPACITY")
    return "ENV_CAPACITY";
  if (errorCode === "ENOBUFS") return "OUTPUT_LIMIT";
  if (
    errorCode === "ETIMEDOUT" ||
    /context deadline exceeded|timed out/i.test(stderr)
  )
    return "TIMEOUT";
  if (errorCode === "ENOENT") return "CLI_MISSING";
  if (
    errorCode === "EACCES" ||
    errorCode === "EPERM" ||
    /permission denied|access denied/i.test(stderr)
  )
    return "ACCESS_REJECTED";
  if (
    /template parsing error|can't evaluate field|executing .* at/i.test(stderr)
  )
    return "INSPECT_SCHEMA";
  if (
    /cannot connect to the docker daemon|error during connect|connection (?:reset|refused)|broken pipe|unexpected eof/i.test(
      stderr,
    )
  )
    return "DAEMON_UNAVAILABLE";
  if (
    /no such (?:container|object|network|volume|image)|not found/i.test(stderr)
  )
    return "RESOURCE_MISSING";
  if (/already exists|already in use|conflict/i.test(stderr))
    return "RESOURCE_EXISTS";
  if (/is not running|container.*stopped/i.test(stderr))
    return "RESOURCE_STOPPED";
  return "COMMAND_REJECTED";
}

class FixtureDockerError extends Error {
  readonly operation: string;
  readonly kind: string;
  constructor(args: readonly string[], stderr: string, errorCode?: string) {
    const kind = dockerFailureKind(stderr, errorCode);
    super(kind === "ENV_CAPACITY" ? kind : "synthetic Docker step failed");
    this.kind = kind;
    this.operation = dockerOperation(args);
  }
}

/** stdout/stderr, 실제·기대값, 파일명은 드러내지 않는다. 이미 알려진 실패 종류만 정해진 값으로 내보낸다. */
export function diagnosticReason(error: unknown): string {
  if (!(error instanceof Error)) return "UNKNOWN";
  if (error instanceof FixtureDockerError)
    return `DOCKER_COMMAND_FAILED:${error.operation}:${error.kind}`;
  if (error.message === "ENV_CAPACITY") return "ENV_CAPACITY";
  if (error.message === "hosted synthetic CI only") return "HOSTED_ONLY";
  if (error.message === "synthetic temp anchor unavailable")
    return "TEMP_ANCHOR_REJECTED";
  const projection =
    /^fixture ownership conflict: container inspect projection:(JSON|ROSTER|IDENTITY|NETWORK|MOUNTS|SECURITY)$/.exec(
      error.message,
    );
  if (projection) return "INSPECT_PROJECTION_REJECTED:" + projection[1];
  // Only fixed proof categories, never IDs, paths, labels or returned data.
  const ownership =
    /^fixture ownership conflict: ((?:mysql|hermes|backend|web|browser|sandbox)(?: mounts| mount policy| isolated user\/caps| network\/ports)?|(?:main|sandbox) (?:network|members)|new network|new database volume|container roster|foreign network use|foreign volume use|previous container stopped|network roster|network identity|network membership|volume roster|database volume identity|database volume missing|exact inspect|missing command output)$/.exec(
      error.message,
    );
  if (ownership)
    return (
      "OWNERSHIP_REJECTED:" +
      ownership[1]!.replace(/[^a-z]/g, "_").toUpperCase()
    );
  if (error.message.startsWith("fixture ownership conflict: "))
    return "OWNERSHIP_REJECTED";
  if (error.message.startsWith("synthetic Docker step failed: "))
    return "DOCKER_COMMAND_FAILED";
  const code = (error as NodeJS.ErrnoException).code;
  if (code === "ERR_ASSERTION") return "PROOF_REJECTED";
  if (code === "EACCES" || code === "EPERM") return "ACCESS_REJECTED";
  if (code === "ENOENT") return "RESOURCE_MISSING";
  if (code === "EEXIST") return "RESOURCE_EXISTS";
  return "UNKNOWN";
}

type DockerResult = {
  status: number | null;
  stdout: string | null;
  stderr: string | null;
  error?: Error;
};
type ExecuteDocker = (
  args: string[],
  input: string | undefined,
  env: NodeJS.ProcessEnv,
) => DockerResult;
const executeDocker: ExecuteDocker = (args, input, env) =>
  spawnSync("docker", ["--host", "unix:///var/run/docker.sock", ...args], {
    input,
    env,
    encoding: "utf8",
    timeout: 180_000,
    maxBuffer: 4 * 1024 * 1024,
  });

export class FixtureDocker {
  private readonly env: NodeJS.ProcessEnv;
  private readonly execute: ExecuteDocker;
  constructor(home: string, execute: ExecuteDocker = executeDocker) {
    this.execute = execute;
    const config = join(home, "docker-config");
    mkdirSync(config, { mode: 0o700 });
    this.env = {
      PATH: process.env.PATH,
      HOME: home,
      DOCKER_CONFIG: config,
      LANG: "C",
    };
  }
  run(
    args: string[],
    input?: string,
    extraEnv: NodeJS.ProcessEnv = {},
  ): string {
    const result = this.execute(args, input, { ...this.env, ...extraEnv });
    if (result.status !== 0)
      throw new FixtureDockerError(
        args,
        result.stderr ?? "",
        (result.error as NodeJS.ErrnoException | undefined)?.code,
      );
    if (typeof result.stdout !== "string")
      throw new Error("fixture ownership conflict: missing command output");
    return result.stdout.trim();
  }
  private containers(ids: string[]): Container[] {
    if (!ids.length) return [];
    const output = this.run([
      "container",
      "inspect",
      "--format",
      CONTAINER,
      ...ids,
    ]);
    let values: unknown[];
    try {
      values = jsonRecords<unknown>(output);
    } catch {
      return inspectSchema("JSON");
    }
    if (values.length !== ids.length) return inspectSchema("ROSTER");
    const projected = values.map(containerProjection);
    if (
      new Set(ids).size !== ids.length ||
      new Set(projected.map((it) => it.id)).size !== ids.length ||
      ids.some((id) => !projected.some((it) => it.id === id))
    )
      return inspectSchema("ROSTER");
    return projected;
  }
  private networks(ids: string[]): Network[] {
    return ids.length
      ? jsonRecords<Network>(
          this.run(["network", "inspect", "--format", NETWORK, ...ids]),
        ).map((it) => ({ ...it, labels: it.labels ?? {} }))
      : [];
  }
  private volumes(names: string[]): Volume[] {
    return names.length
      ? jsonRecords<Volume>(
          this.run(["volume", "inspect", "--format", VOLUME, ...names]),
        ).map((it) => ({ ...it, labels: it.labels ?? {} }))
      : [];
  }
  private exact<T>(values: T[], matches: (value: T) => boolean): T {
    if (values.length !== 1 || !matches(values[0]!))
      throw new Error("fixture ownership conflict: exact inspect");
    return values[0]!;
  }
  /** 전체 충돌 검사 뒤 실제로 시작할 자원은 반환된 번호로 직접 확인한다. */
  container(id: string): Container {
    return this.exact(this.containers([id]), (it) => it.id === id);
  }
  network(id: string): Network {
    return this.exact(this.networks([id]), (it) => it.id === id);
  }
  volume(name: string): Volume {
    return this.exact(this.volumes([name]), (it) => it.name === name);
  }
  containersInventory(): Container[] {
    return this.containers(rows(this.run(["ps", "-aq", "--no-trunc"])));
  }
  inventory(): Inventory {
    const containers = this.containersInventory();
    const networks = rows(this.run(["network", "ls", "-q", "--no-trunc"]));
    const volumes = rows(this.run(["volume", "ls", "-q"]));
    return {
      containers,
      networks: this.networks(networks),
      volumes: this.volumes(volumes),
    };
  }

  /** 이미지·계정 캐시를 공유하지 않고 public 이미지의 실제 digest 로 고정한다. */
  image(tag: string): string {
    this.run(["pull", tag]);
    const digest = this.run([
      "image",
      "inspect",
      "--format",
      "{{index .RepoDigests 0}}",
      tag,
    ]);
    if (!/^[a-z0-9./_-]+@sha256:[0-9a-f]{64}$/.test(digest))
      throw new Error("synthetic image digest missing");
    return digest;
  }

  slotBytes(ids: string[]): number {
    const measured = rows(
      this.run(["stats", "--no-stream", "--format", "{{.MemUsage}}", ...ids]),
    );
    if (measured.length !== ids.length) throw new Error("ENV_CAPACITY");
    const units: Record<string, number> = {
      B: 1,
      KiB: 1024,
      MiB: 1024 ** 2,
      GiB: 1024 ** 3,
      TiB: 1024 ** 4,
    };
    return measured.reduce((total, line) => {
      const match = /^([0-9.]+)(B|KiB|MiB|GiB|TiB)\s*\//.exec(line);
      if (!match) throw new Error("ENV_CAPACITY");
      return total + Number(match[1]) * units[match[2]!]!;
    }, 0);
  }

  capacity(
    home: string,
    minimumGiB: number,
  ): { memoryBytes: number; availableBytes: number; diskBytes: number } {
    const info = this.run([
      "info",
      "--format",
      "{{.MemTotal}}\t{{.DockerRootDir}}",
    ]);
    const [rawMemory, dockerRoot] = info.split("\t");
    const memory = Number(rawMemory);
    let available =
      Number(
        /^MemAvailable:\s+(\d+) kB$/m.exec(
          readFileSync("/proc/meminfo", "utf8"),
        )?.[1],
      ) * 1024;
    let limit = Infinity;
    try {
      const value = readFileSync("/sys/fs/cgroup/memory.max", "utf8").trim();
      if (value !== "max") {
        limit = Number(value);
        available = Math.min(
          available,
          limit -
            Number(
              readFileSync("/sys/fs/cgroup/memory.current", "utf8").trim(),
            ),
        );
      }
    } catch {
      /* Linux cgroup v1 의 Docker 메모리 값으로 확인한다. */
    }
    const fs = (path: string) => {
      const stat = statfsSync(path);
      return stat.bavail * stat.bsize;
    };
    // Docker 내부 디렉터리는 읽지 않는다. 커널이 공개하는 해당 마운트의 여유 공간을 확인한다.
    const mounts = readFileSync("/proc/self/mountinfo", "utf8")
      .split("\n")
      .map((line) => line.split(" ")[4])
      .filter(
        (mount): mount is string =>
          !!mount &&
          (dockerRoot === mount ||
            dockerRoot?.startsWith(mount === "/" ? "/" : mount + "/")),
      )
      .sort((a, b) => b.length - a.length);
    if (!dockerRoot?.startsWith("/") || !mounts[0])
      throw new Error("ENV_CAPACITY");
    const disk = Math.min(fs(home), fs(mounts[0]));
    const memoryBytes = Math.min(memory, limit);
    const measured = {
      memoryBytes,
      availableBytes: available,
      diskBytes: disk,
    };
    console.log(
      JSON.stringify({ kind: "synthetic-capacity", minimumGiB, ...measured }),
    );
    if (
      !Number.isFinite(memoryBytes) ||
      !Number.isFinite(available) ||
      Math.min(memoryBytes, available) < minimumGiB * 1024 ** 3 ||
      !Number.isFinite(disk) ||
      disk < 2 * 1024 ** 3
    )
      throw new Error("ENV_CAPACITY");
    return measured;
  }
}
