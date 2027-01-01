// 합성 topology 검사 전용 계약. 제품 스택이나 실제 평가 실행을 여는 코드가 아니다.
import { isDeepStrictEqual } from "node:util";
export const GENERATION_LABEL = "fos.regress.generation";
export const PROJECT_LABEL = "fos.regress.project";
export const ROLE_LABEL = "fos.regress.role";

export type Role =
  | "mysql"
  | "hermes"
  | "backend"
  | "web"
  | "browser"
  | "sandbox";
export type Labels = Record<string, string>;
export type Mount = {
  Type: string;
  Name?: string;
  Source: string;
  Destination: string;
  RW: boolean;
};
export type Network = {
  id: string;
  name: string;
  labels: Labels;
  internal: boolean;
  ipv6: boolean;
  containers: Record<string, unknown> | null;
};
export type Container = {
  id: string;
  name: string;
  labels: Labels;
  networks: Record<string, { NetworkID: string }>;
  mounts: Mount[];
  ports: Record<string, unknown> | null;
  running: boolean;
  user: string;
  privileged: boolean;
  capDrop: string[] | null;
  networkMode: string;
  securityOpt: string[] | null;
  hostMounts:
    | {
        Type: string;
        Source: string;
        Target: string;
        VolumeOptions?: { NoCopy?: boolean };
      }[]
    | null;
};
export type Volume = {
  name: string;
  labels: Labels;
  createdAt: string;
  driver: string;
  scope: string;
  options: Record<string, string> | null;
};

export type Topology = {
  generation: string;
  project: string;
  dataRoot: string;
  /** 실제 제품 부트 JAR/web 합성 설치는 정해진 별도 마운트만 받는다. */
  product?: true;
  main: Network;
  sandbox: Network;
  database: Volume;
  containers: Record<Role, Container>;
};

export type Inventory = {
  networks: Network[];
  volumes: Volume[];
  containers: Container[];
};

/** 실제로 끝난 합성 실행의 정확한 읽기 증거다. 호출자가 넘긴 참·거짓 값은 쓰지 않는다. */
export type CleanedReceipt = {
  requestId: string;
  runId: string;
  status: "FINISHED";
  cleaned: true;
};

export function cleanedReceipt(
  value: unknown,
  generation: string,
): CleanedReceipt | undefined {
  if (typeof value !== "object" || value === null) return undefined;
  const receipt = value as Partial<CleanedReceipt>;
  if (
    receipt.requestId !== generation ||
    receipt.status !== "FINISHED" ||
    receipt.cleaned !== true ||
    typeof receipt.runId !== "string" ||
    !/^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/.test(
      receipt.runId,
    )
  )
    return undefined;
  return receipt as CleanedReceipt;
}

export function fixtureLabels(
  generation: string,
  project: string,
  role: string,
): Labels {
  return {
    [GENERATION_LABEL]: generation,
    [PROJECT_LABEL]: project,
    [ROLE_LABEL]: role,
  };
}

function hasLabels(actual: Labels, expected: Labels): boolean {
  return Object.entries(expected).every(
    ([key, value]) => actual[key] === value,
  );
}

function exactLabels(actual: Labels, expected: Labels): boolean {
  return (
    hasLabels(actual, expected) &&
    Object.keys(actual).length === Object.keys(expected).length
  );
}

function sameSet(left: string[], right: string[]): boolean {
  return (
    new Set(left).size === left.length &&
    new Set(right).size === right.length &&
    left.length === right.length &&
    left.every((value) => right.includes(value))
  );
}

function requireCondition(ok: boolean, what: string): asserts ok {
  if (!ok) throw new Error("fixture ownership conflict: " + what);
}

/** 이름을 돌려준 Docker 명령만으로 소유를 인정하지 않는다. 사용하기 전에 실제 자원을 대조한다. */
export function verifyCreatedNetwork(
  network: Network,
  generation: string,
  project: string,
  role: "main" | "sandbox",
  id: string,
): void {
  const name = role === "main" ? project : project + "-sandbox";
  requireCondition(
    network.id === id &&
      /^[0-9a-f]{64}$/.test(id) &&
      network.name === name &&
      network.internal &&
      network.ipv6 === false &&
      exactLabels(network.labels, fixtureLabels(generation, project, role)) &&
      Object.keys(network.containers ?? {}).length === 0,
    "new network",
  );
}

export function verifyCreatedVolume(
  volume: Volume,
  generation: string,
  project: string,
): void {
  requireCondition(
    volume.name === project + "-mysql" &&
      volume.driver === "local" &&
      volume.scope === "local" &&
      typeof volume.createdAt === "string" &&
      !!volume.createdAt &&
      (volume.options === null ||
        (typeof volume.options === "object" &&
          !Array.isArray(volume.options) &&
          Object.keys(volume.options).length === 0)) &&
      exactLabels(
        volume.labels,
        fixtureLabels(generation, project, "mysql-data"),
      ),
    "new database volume",
  );
}

/** Docker 는 입력과 정규화된 두 가지 형태로 같은 보호 옵션을 돌려줄 수 있다. 거짓/충돌은 허용하지 않는다. */
export function hasNoNewPrivileges(options: string[] | null): boolean {
  const exact = (options ?? []).filter((option) =>
    /^no-new-privileges(?:[=:]|$)/.test(option),
  );
  return (
    exact.length === 1 && /^no-new-privileges(?:[=:]true)?$/.test(exact[0]!)
  );
}

/** 사용 중에는 한 개의 정확한 내부망만, 정리 중에는 이미 끊어진 상태도 인정한다. 다른 망 번호는 거절한다. */
export function ownedNetworkSubset(
  actual: Container,
  expected: Container,
): boolean {
  return (
    actual.networkMode === expected.networkMode &&
    Object.entries(actual.networks).every(
      ([name, network]) =>
        expected.networks[name]?.NetworkID === network.NetworkID &&
        !!network.NetworkID,
    )
  );
}

/** 생성만 하고 멈춘 컨테이너는 runtime 망 목록이 비어도 설정에 참조가 남을 수 있다. */
export function referencesNetwork(
  container: Container,
  network: Network,
): boolean {
  return (
    container.networkMode === network.name ||
    container.networkMode === network.id ||
    Object.entries(container.networks).some(
      ([name, net]) =>
        name === network.name ||
        name === network.id ||
        net.NetworkID === network.id,
    )
  );
}

export function referencesVolume(container: Container, name: string): boolean {
  return (
    container.mounts.some((mount) => mount.Name === name) ||
    (container.hostMounts ?? []).some(
      (mount) => mount.Type === "volume" && mount.Source === name,
    )
  );
}

/** 컨테이너의 기본 경로를 읽기만 한다. IPv6 의 loopback unreachable 기본 항목은 외부 경로가 아니다. */
export function hasNoExternalDefaultRoute(ipv4: string, ipv6: string): boolean {
  const v4 = ipv4.trim().split("\n");
  if (!/^Iface\s+Destination\b/.test(v4[0] ?? "")) return false;
  if (v4.slice(1).some((line) => line.trim().split(/\s+/)[1] === "00000000"))
    return false;
  return !ipv6
    .trim()
    .split("\n")
    .filter(Boolean)
    .some((line) => {
      const fields = line.trim().split(/\s+/);
      return (
        fields[0] === "0".repeat(32) &&
        fields[1] === "00" &&
        fields.at(-1) !== "lo"
      );
    });
}

type Namespace = Pick<
  Topology,
  "generation" | "project" | "main" | "sandbox" | "database"
>;

/** 모든 컨테이너의 이름/소유표와 멈춘 설정까지 확인한다. 새 자원을 시작하기 전에도 같은 경계다. */
export function verifyContainerRoster(
  expected: Namespace,
  expectedIds: readonly string[],
  containers: Container[],
): void {
  const owned = containers.filter(
    (it) =>
      it.name.startsWith(expected.project + "-") ||
      it.labels[GENERATION_LABEL] === expected.generation ||
      it.labels[PROJECT_LABEL] === expected.project ||
      it.labels["com.docker.compose.project"] === expected.project,
  );
  requireCondition(
    sameSet(
      owned.map((it) => it.id),
      [...expectedIds],
    ),
    "container roster",
  );
  for (const foreign of containers.filter(
    (it) => !expectedIds.includes(it.id),
  )) {
    requireCondition(
      !referencesNetwork(foreign, expected.main) &&
        !referencesNetwork(foreign, expected.sandbox),
      "foreign network use",
    );
    requireCondition(
      !referencesVolume(foreign, expected.database.name),
      "foreign volume use",
    );
  }
}

/** 새 create 직전 전체 목록을 대조한다. 뒤의 직접 inspect 는 이 검사를 대체하지 않는다. */
export function verifyBeforeCreate(
  expected: Namespace,
  previous: Partial<Record<Role, string>>,
  current: Inventory,
): void {
  const ids = Object.values(previous);
  verifyContainerRoster(expected, ids, current.containers);
  requireCondition(
    current.containers
      .filter((it) => ids.includes(it.id))
      .every((it) => it.running),
    "previous container stopped",
  );
  const networks = current.networks.filter(
    (it) =>
      it.name === expected.main.name ||
      it.name === expected.sandbox.name ||
      it.labels[GENERATION_LABEL] === expected.generation ||
      it.labels[PROJECT_LABEL] === expected.project,
  );
  requireCondition(
    sameSet(
      networks.map((it) => it.id),
      [expected.main.id, expected.sandbox.id],
    ),
    "network roster",
  );
  for (const [role, network] of [
    ["main", expected.main],
    ["sandbox", expected.sandbox],
  ] as const) {
    const actual = networks.find((it) => it.id === network.id);
    requireCondition(
      !!actual &&
        actual.name === network.name &&
        actual.internal &&
        actual.ipv6 === false &&
        exactLabels(actual.labels, network.labels),
      "network identity",
    );
    requireCondition(
      sameSet(
        Object.keys(actual.containers ?? {}),
        Object.entries(previous)
          .filter(([name]) => (name === "sandbox") === (role === "sandbox"))
          .map(([, id]) => id),
      ),
      "network membership",
    );
  }
  const volumes = current.volumes.filter(
    (it) =>
      it.name === expected.database.name ||
      it.labels[GENERATION_LABEL] === expected.generation ||
      it.labels[PROJECT_LABEL] === expected.project,
  );
  requireCondition(
    volumes.length === 1 && volumes[0]!.name === expected.database.name,
    "volume roster",
  );
  const volume = volumes[0]!;
  verifyCreatedVolume(volume, expected.generation, expected.project);
  requireCondition(
    volume.createdAt === expected.database.createdAt &&
      JSON.stringify(volume.options ?? {}) ===
        JSON.stringify(expected.database.options ?? {}),
    "database volume identity",
  );
}

/** Docker Linux GetMountPoints emits map iteration order, not identity. Compare the complete mount records after destination ordering. */
export function sameMountRoster(actual: Mount[], expected: Mount[]): boolean {
  if (
    actual.length !== expected.length ||
    new Set(actual.map((it) => it.Destination)).size !== actual.length ||
    new Set(expected.map((it) => it.Destination)).size !== expected.length
  )
    return false;
  const ordered = (mounts: Mount[]) =>
    [...mounts].sort((a, b) => a.Destination.localeCompare(b.Destination));
  return isDeepStrictEqual(ordered(actual), ordered(expected));
}

/** Trusted synthetic product mode has a fixed mount roster, never caller-selected host paths. */
export function fixtureBindMounts(
  role: Role,
  dataRoot: string,
  product = false,
): Mount[] {
  const bind = (source: string, Destination: string, RW: boolean): Mount => ({
    Type: "bind",
    Source: dataRoot + "/" + source,
    Destination,
    RW,
  });
  if (role === "hermes")
    return product
      ? [
          bind("fixture-code", "/fixture", false),
          bind("product-shared", "/data/shared", true),
        ]
      : [bind("fixture-code", "/fixture", false)];
  if (role === "backend")
    return product
      ? [
          bind("product-artifacts", "/product", false),
          bind("product-private", "/data/private", true),
          bind("product-shared", "/data/shared", true),
        ]
      : [bind("fixture-code", "/fixture", false)];
  return [];
}

export function verifyFixtureBindMounts(
  role: Role,
  actual: Mount[],
  dataRoot: string,
  product = false,
): void {
  const normalized = (mounts: Mount[]) =>
    mounts
      .map(({ Type, Source, Destination, RW }) => ({
        Type,
        Source,
        Destination,
        RW,
      }))
      .sort((a, b) => a.Destination.localeCompare(b.Destination));
  requireCondition(
    JSON.stringify(normalized(actual)) ===
      JSON.stringify(normalized(fixtureBindMounts(role, dataRoot, product))),
    role + " mount policy",
  );
}

/** A 의 이름/라벨만 믿지 않고 실제 자원 번호·망·볼륨·마운트를 모두 대조한다. */
export function verifyTopology(expected: Topology, current: Inventory): void {
  const members = Object.values(expected.containers);
  const owned = current.containers.filter(
    (container) =>
      container.name.startsWith(expected.project + "-") ||
      container.labels[GENERATION_LABEL] === expected.generation ||
      container.labels[PROJECT_LABEL] === expected.project ||
      container.labels["com.docker.compose.project"] === expected.project,
  );
  requireCondition(
    sameSet(
      owned.map((it) => it.id),
      members.map((it) => it.id),
    ),
    "container roster",
  );
  const ownedNetworks = current.networks.filter(
    (network) =>
      network.name === expected.main.name ||
      network.name === expected.sandbox.name ||
      network.labels[GENERATION_LABEL] === expected.generation ||
      network.labels[PROJECT_LABEL] === expected.project,
  );
  requireCondition(
    sameSet(
      ownedNetworks.map((it) => it.id),
      [expected.main.id, expected.sandbox.id],
    ),
    "network roster",
  );
  const ownedVolumes = current.volumes.filter(
    (volume) =>
      volume.name === expected.database.name ||
      volume.labels[GENERATION_LABEL] === expected.generation ||
      volume.labels[PROJECT_LABEL] === expected.project,
  );
  requireCondition(
    sameSet(
      ownedVolumes.map((it) => it.name),
      [expected.database.name],
    ),
    "volume roster",
  );

  for (const [label, network] of [
    ["main", expected.main],
    ["sandbox", expected.sandbox],
  ] as const) {
    const actual = current.networks.find((it) => it.id === network.id);
    requireCondition(
      !!actual &&
        actual.name === network.name &&
        actual.internal &&
        actual.ipv6 === false &&
        hasLabels(
          actual.labels,
          fixtureLabels(expected.generation, expected.project, label),
        ) &&
        exactLabels(actual.labels, network.labels),
      label + " network",
    );
    const expectedMembers = Object.entries(expected.containers)
      .filter(([role]) => (role === "sandbox") === (label === "sandbox"))
      .map(([, container]) => container.id);
    requireCondition(
      sameSet(Object.keys(actual.containers ?? {}), expectedMembers),
      label + " members",
    );
  }
  const volume = current.volumes.find(
    (it) => it.name === expected.database.name,
  );
  requireCondition(!!volume, "database volume missing");
  verifyCreatedVolume(volume, expected.generation, expected.project);
  requireCondition(
    volume.createdAt === expected.database.createdAt &&
      JSON.stringify(volume.options ?? {}) ===
        JSON.stringify(expected.database.options ?? {}),
    "database volume identity",
  );

  for (const [role, container] of Object.entries(expected.containers) as [
    Role,
    Container,
  ][]) {
    const actual = current.containers.find((it) => it.id === container.id);
    requireCondition(
      !!actual &&
        actual.name === container.name &&
        actual.running &&
        actual.privileged === false &&
        hasNoNewPrivileges(actual.securityOpt) &&
        hasLabels(
          actual.labels,
          fixtureLabels(expected.generation, expected.project, role),
        ) &&
        exactLabels(actual.labels, container.labels),
      role,
    );
    if (role !== "mysql")
      requireCondition(
        /^\d+:\d+$/.test(actual.user) &&
          !actual.user.startsWith("0:") &&
          actual.user === container.user &&
          sameSet(actual.capDrop ?? [], ["ALL"]),
        role + " isolated user/caps",
      );
    const network = role === "sandbox" ? expected.sandbox : expected.main;
    requireCondition(
      sameSet(Object.keys(actual.networks), [network.name]) &&
        actual.networks[network.name]?.NetworkID === network.id &&
        Object.keys(actual.ports ?? {}).length === 0,
      role + " network/ports",
    );
    requireCondition(
      sameMountRoster(actual.mounts, container.mounts),
      role + " mounts",
    );
    if (role === "mysql") {
      requireCondition(
        actual.mounts.length === 1 &&
          actual.mounts[0]?.Type === "volume" &&
          actual.mounts[0]?.Name === expected.database.name &&
          actual.mounts[0]?.Destination === "/var/lib/mysql" &&
          actual.mounts[0]?.RW === true &&
          actual.hostMounts?.length === 1 &&
          actual.hostMounts[0]?.Type === "volume" &&
          actual.hostMounts[0]?.Source === expected.database.name &&
          actual.hostMounts[0]?.Target === "/var/lib/mysql" &&
          actual.hostMounts[0]?.VolumeOptions?.NoCopy === true,
        "mysql mount policy",
      );
    } else
      verifyFixtureBindMounts(
        role,
        actual.mounts,
        expected.dataRoot,
        expected.product === true,
      );
  }
  // 멈춘 외부 컨테이너도 자기 망이나 볼륨을 가리키면 건드리지 않는다.
  for (const foreign of current.containers.filter(
    (it) => !members.some((member) => member.id === it.id),
  )) {
    requireCondition(
      !referencesNetwork(foreign, expected.main) &&
        !referencesNetwork(foreign, expected.sandbox),
      "foreign network use",
    );
    requireCondition(
      !referencesVolume(foreign, expected.database.name),
      "foreign volume use",
    );
  }
}

export type CleanupSteps = {
  exactReceipt: () => unknown;
  inventory: () => Inventory;
  begin: (receipt: CleanedReceipt) => void;
  stop: (id: string) => void;
  removeContainer: (id: string) => void;
  removeNetwork: (id: string) => void;
  removeVolume: (volume: Volume) => void;
  finish: (receipt: CleanedReceipt) => void;
};

/** 정확한 조회와 자원 대조가 모두 성공해야 첫 삭제가 시작된다. 중간 실패는 다시 자동 실행하지 않는다. */
export function cleanupTopology(
  topology: Topology,
  steps: CleanupSteps,
): boolean {
  verifyTopology(topology, steps.inventory());
  const receipt = cleanedReceipt(steps.exactReceipt(), topology.generation);
  if (!receipt) return false;
  verifyTopology(topology, steps.inventory());
  steps.begin(receipt);
  // 생산자를 먼저 멈추고, compose 밖 부속을 거둔 뒤 본체를 지운다.
  for (const role of ["web", "backend", "hermes"] as const)
    steps.stop(topology.containers[role].id);
  for (const role of ["browser", "sandbox"] as const) {
    steps.stop(topology.containers[role].id);
    steps.removeContainer(topology.containers[role].id);
  }
  steps.removeNetwork(topology.sandbox.id);
  steps.stop(topology.containers.mysql.id);
  for (const role of ["web", "backend", "hermes", "mysql"] as const)
    steps.removeContainer(topology.containers[role].id);
  steps.removeNetwork(topology.main.id);
  steps.removeVolume(topology.database);
  steps.finish(receipt);
  return true;
}
