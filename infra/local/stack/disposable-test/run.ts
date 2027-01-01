// GitHub Actions 의 새 Ubuntu VM 에서만 합성 A/B topology 를 띄운다. 실제 FOS/모델/사용자 계정을 쓰지 않는다.
import assert from "node:assert/strict";
import { randomBytes, randomUUID } from "node:crypto";
import {
  closeSync,
  cpSync,
  existsSync,
  fsyncSync,
  lstatSync,
  mkdirSync,
  openSync,
  readFileSync,
  realpathSync,
  rmSync,
  writeFileSync,
} from "node:fs";
import { dirname, join, resolve } from "node:path";
import {
  FixtureDocker,
  fixtureUser,
  mysqlFixtureArgs,
  newSyntheticHome,
  fixtureDatabaseNames,
  diagnosticReason,
} from "./docker.ts";
import {
  DisposableClaims,
  type DisposableClaimView,
} from "../disposable-claims.ts";
import {
  cleanupTopology,
  fixtureLabels,
  verifyTopology,
  verifyCreatedNetwork,
  verifyCreatedVolume,
  ownedNetworkSubset,
  hasNoExternalDefaultRoute,
  hasNoNewPrivileges,
  referencesNetwork,
  referencesVolume,
  verifyBeforeCreate,
  verifyContainerRoster,
  verifyFixtureBindMounts,
  sameMountRoster,
  type CleanedReceipt,
  type Container,
  type Inventory,
  type Role,
  type Topology,
} from "./topology.ts";

import {
  productSeed,
  productDatabaseSql,
  productContainer,
  type ProductInputs,
  type ProductSeed,
} from "../disposable-full/product-plan.ts";

export const REPO = resolve(import.meta.dirname, "../../../..");
const ENTRY = "/fixture/infra/local/stack/disposable-test/";
const RECEIPT_ADDRESS = `import { readSyntheticReceiptUrl } from "${ENTRY}fake-receipt-server.ts";const u=readSyntheticReceiptUrl();`;
const ROLES: Role[] = [
  "mysql",
  "hermes",
  "backend",
  "web",
  "browser",
  "sandbox",
];
const GIB = 1024 ** 3;
const sleep = (ms: number) => new Promise((resolve) => setTimeout(resolve, ms));
const rethrowCapacity = (error: unknown) => {
  if (error instanceof Error && error.message === "ENV_CAPACITY") throw error;
};

function syncDir(path: string): void {
  const dir = openSync(path, "r");
  try {
    fsyncSync(dir);
  } finally {
    closeSync(dir);
  }
}

export function durable(path: string, value: unknown): void {
  const fd = openSync(path, "wx", 0o600);
  try {
    writeFileSync(fd, JSON.stringify(value) + "\n");
    fsyncSync(fd);
  } finally {
    closeSync(fd);
  }
  syncDir(dirname(path));
}

function labels(values: Record<string, string>): string[] {
  return Object.entries(values).flatMap(([key, value]) => [
    "--label",
    key + "=" + value,
  ]);
}

function copyCode(dataRoot: string, product = false): string {
  const code = join(dataRoot, "fixture-code");
  const target = join(code, "test/e2e");
  mkdirSync(target, { recursive: true, mode: 0o700 });
  for (const file of ["fake-hermes.ts", "mcp-context.ts", "fake-hermes"])
    cpSync(join(REPO, "test/e2e", file), join(target, file), {
      recursive: true,
    });
  for (const path of [
    "hermes/tests/hermes_contract.py",
    "backend/core/src/testFixtures/resources/hermes",
  ]) {
    mkdirSync(dirname(join(code, path)), { recursive: true, mode: 0o700 });
    cpSync(join(REPO, path), join(code, path), { recursive: true });
  }
  const entry = join(code, "infra/local/stack/disposable-test");
  mkdirSync(entry, { recursive: true, mode: 0o700 });
  for (const file of ["fake-runtime.ts", "fake-receipt-server.ts"])
    cpSync(join(import.meta.dirname, file), join(entry, file));
  if (product) {
    const full = join(code, "infra/local/stack/disposable-full");
    mkdirSync(full, { recursive: true, mode: 0o700 });
    cpSync(
      join(REPO, "infra/local/stack/disposable-full/fake-runtime.ts"),
      join(full, "fake-runtime.ts"),
    );
  }
  return code;
}

export type Fixture = {
  claim: DisposableClaimView;
  project: string;
  receiptDir: string;
  password: string;
  topology: Topology;
  databases: ReturnType<typeof fixtureDatabaseNames>;
  product?: ProductSeed;
};

function unique<T>(values: T[], pred: (value: T) => boolean): T {
  const found = values.filter(pred);
  assert.equal(found.length, 1);
  return found[0]!;
}

async function readyMysql(
  docker: FixtureDocker,
  id: string,
  password: string,
): Promise<void> {
  for (let i = 0; i < 120; i++) {
    try {
      docker.run(mysqlFixtureArgs(id, true), undefined, {
        MYSQL_PWD: password,
      });
      return;
    } catch (error) {
      rethrowCapacity(error);
      await sleep(1000);
    }
  }
  throw new Error("synthetic mysql startup timeout");
}

function sql(docker: FixtureDocker, fixture: Fixture, body: string): string {
  return docker.run(
    mysqlFixtureArgs(fixture.topology.containers.mysql.id, false),
    body,
    { MYSQL_PWD: fixture.password },
  );
}

function absent(
  inventory: Inventory,
  project: string,
  generation: string,
): boolean {
  return (
    !inventory.containers.some(
      (it) =>
        it.name.startsWith(project + "-") ||
        it.labels["fos.regress.generation"] === generation ||
        it.labels["fos.regress.project"] === project ||
        it.labels["com.docker.compose.project"] === project,
    ) &&
    !inventory.networks.some(
      (it) =>
        it.name === project ||
        it.name === project + "-sandbox" ||
        it.labels["fos.regress.generation"] === generation ||
        it.labels["fos.regress.project"] === project,
    ) &&
    !inventory.volumes.some(
      (it) =>
        it.name === project + "-mysql" ||
        it.labels["fos.regress.generation"] === generation ||
        it.labels["fos.regress.project"] === project,
    )
  );
}

export function requireHostedFixture(): void {
  if (
    process.env.GITHUB_ACTIONS !== "true" ||
    process.env.RUNNER_ENVIRONMENT !== "github-hosted" ||
    process.platform !== "linux" ||
    process.argv.slice(2).join(" ") !== "--synthetic-ci"
  )
    throw new Error("hosted synthetic CI only");
}
export async function create(
  docker: FixtureDocker,
  store: DisposableClaims,
  root: string,
  images: { node: string; mysql: string },
  round: "A" | "B",
  productInputs?: ProductInputs,
  generationId?: string,
): Promise<Fixture> {
  requireHostedFixture();
  type Step =
    | "claim"
    | "namespace"
    | "durable-markers"
    | "copy-fixtures"
    | "main-network-create"
    | "main-network-proof"
    | "sandbox-network-create"
    | "sandbox-network-proof"
    | "volume-create"
    | "volume-proof"
    | "fixture-user"
    | "topology-proof"
    | "mysql-ready"
    | "database-sentinels"
    | "hermes-ready"
    | "receipt-ready"
    | "side-sentinels"
    | "route-proof"
    | "ready-proof"
    | `${Role}-${"precreate" | "create" | "proof" | "security-proof" | "mount-proof" | "network-proof" | "start"}`;
  const at = (step: Step) => {
    phase = `create-${round}:${step}`;
  };
  at("claim");
  const claim = store.claim(generationId ?? randomUUID(), REPO);
  const project = "fos-local-" + claim.slot;
  const receiptDir = join(root, "topology", claim.slot);
  at("namespace");
  // 기존 자원 이름이나 데이터가 있을 때는 그 세대를 사용하지 않는다.
  if (
    !absent(docker.inventory(), project, claim.generation) ||
    lstatSync(claim.dataRoot, { throwIfNoEntry: false }) ||
    lstatSync(receiptDir, { throwIfNoEntry: false })
  )
    throw new Error("fixture namespace already in use");
  at("durable-markers");
  mkdirSync(receiptDir, { recursive: true, mode: 0o700 });
  syncDir(root);
  syncDir(dirname(receiptDir));
  durable(join(receiptDir, "STARTING.json"), {
    generation: claim.generation,
    project,
    ownerWorktree: claim.ownerWorktree,
  });
  mkdirSync(claim.dataRoot, { recursive: true, mode: 0o700 });
  durable(join(claim.dataRoot, "generation.json"), {
    generation: claim.generation,
  });
  durable(join(claim.dataRoot, "host-sentinel.json"), {
    generation: claim.generation,
    kind: "host-data",
  });
  at("copy-fixtures");
  const code = copyCode(claim.dataRoot, !!productInputs);
  const product = productInputs
    ? productSeed(productInputs, claim, REPO)
    : undefined;
  const generation = claim.generation;
  const lab = (role: string) =>
    labels(fixtureLabels(generation, project, role));
  at("main-network-create");
  const mainId = docker.run([
    "network",
    "create",
    "--internal",
    "--ipv6=false",
    ...lab("main"),
    project,
  ]);
  at("main-network-proof");
  const main = unique(docker.inventory().networks, (it) => it.id === mainId);
  verifyCreatedNetwork(main, generation, project, "main", mainId);
  at("sandbox-network-create");
  const sandboxId = docker.run([
    "network",
    "create",
    "--internal",
    "--ipv6=false",
    ...lab("sandbox"),
    project + "-sandbox",
  ]);
  at("sandbox-network-proof");
  const sandbox = unique(
    docker.inventory().networks,
    (it) => it.id === sandboxId,
  );
  verifyCreatedNetwork(sandbox, generation, project, "sandbox", sandboxId);
  at("volume-create");
  const volume = docker.run([
    "volume",
    "create",
    ...lab("mysql-data"),
    project + "-mysql",
  ]);
  assert.equal(volume, project + "-mysql");
  at("volume-proof");
  const database = unique(
    docker.inventory().volumes,
    (it) => it.name === volume,
  );
  verifyCreatedVolume(database, generation, project);
  at("fixture-user");
  const user = fixtureUser(process.getuid?.(), process.getgid?.());
  const password = randomBytes(24).toString("hex");
  const ids: Partial<Record<Role, string>> = {};
  const namespace = { generation, project, main, sandbox, database };
  for (const role of ROLES) {
    at(`${role}-precreate`);
    const before = docker.inventory();
    verifyBeforeCreate(namespace, ids, before);
    const network = role === "sandbox" ? sandboxId : mainId;
    const args = [
      "create",
      "--pull",
      "never",
      "--name",
      project + "-" + role,
      "--network",
      network,
      "--security-opt",
      "no-new-privileges",
      ...lab(role),
    ];
    if (role !== "browser" && role !== "sandbox")
      args.push("--label", "com.docker.compose.project=" + project);
    if (role === "browser") args.push("--label", "fos-browser=1");
    if (role === "sandbox")
      args.push("--label", "fos-local-sandbox-slot=" + project + "-sandbox");
    if (role === "mysql") {
      // volume create 는 이미 있는 이름을 돌려줄 수 있다. 쓰기 마운트 직전까지 정확한 새 볼륨인지 읽는다.
      const current = before;
      const actual = unique(current.volumes, (it) => it.name === volume);
      verifyCreatedVolume(actual, generation, project);
      assert.deepEqual(actual, database);
      assert.equal(
        current.containers.some((it) => referencesVolume(it, volume)),
        false,
      );
      args.push(
        "--memory",
        "896m",
        "--env",
        "MYSQL_ROOT_PASSWORD",
        "--mount",
        "type=volume,source=" + volume + ",target=/var/lib/mysql,volume-nocopy",
        images.mysql,
      );
    } else {
      args.push(
        "--cap-drop",
        "ALL",
        "--user",
        user,
        "--env",
        "HOME=/tmp",
        "--env",
        "FIXTURE_GENERATION=" + generation,
      );
      const productRole = product
        ? productContainer(role, product, claim, project, images.node)
        : undefined;
      if (productRole) args.push(...productRole.args);
      else if (role === "backend" || role === "hermes") {
        args.push(
          "--memory",
          "256m",
          "--mount",
          "type=bind,source=" + code + ",target=/fixture,readonly",
          images.node,
          "node",
          ENTRY +
            (role === "hermes" ? "fake-runtime.ts" : "fake-receipt-server.ts"),
        );
      } else
        args.push(
          "--memory",
          "256m",
          images.node,
          "node",
          "-e",
          "setInterval(()=>{},1000)",
        );
    }
    at(`${role}-create`);
    const id = docker.run(
      args,
      undefined,
      role === "mysql"
        ? { MYSQL_ROOT_PASSWORD: password }
        : product
          ? (productContainer(role, product, claim, project, images.node)
              ?.env ?? {})
          : {},
    );
    assert.match(id, /^[0-9a-f]{64}$/);
    ids[role] = id;
    // 시작 전 생성한 컨테이너와 마운트, 네트워크를 확인한다. 외부 자원으로 바뀌었으면 시작하지 않는다.
    at(`${role}-proof`);
    const container = docker.container(id);
    assert.equal(container.name, project + "-" + role);
    assert.equal(container.running, false);
    at(`${role}-security-proof`);
    assert.equal(container.privileged, false);
    assert.equal(hasNoNewPrivileges(container.securityOpt), true);
    assert.deepEqual(Object.keys(container.ports ?? {}), []);
    assert.equal(container.labels["fos.regress.generation"], generation);
    assert.equal(container.labels["fos.regress.project"], project);
    assert.equal(container.labels["fos.regress.role"], role);
    at(`${role}-mount-proof`);
    if (role === "mysql") {
      assert.deepEqual(docker.volume(volume), database);
      assert.equal(container.mounts.length, 1);
      assert.equal(container.mounts[0]?.Type, "volume");
      assert.equal(container.mounts[0]?.Name, volume);
      assert.equal(container.mounts[0]?.Destination, "/var/lib/mysql");
      assert.equal(container.mounts[0]?.RW, true);
      assert.equal(container.hostMounts?.length, 1);
      assert.equal(container.hostMounts?.[0]?.Type, "volume");
      assert.equal(container.hostMounts?.[0]?.Source, volume);
      assert.equal(container.hostMounts?.[0]?.Target, "/var/lib/mysql");
      assert.equal(container.hostMounts?.[0]?.VolumeOptions?.NoCopy, true);
    } else {
      assert.equal(container.user, user);
      assert.deepEqual(container.capDrop, ["ALL"]);
      verifyFixtureBindMounts(
        role,
        container.mounts,
        claim.dataRoot,
        !!product,
      );
    }
    at(`${role}-network-proof`);
    // Docker 는 시작 전 NetworkID 를 아직 쓰지 않을 수 있다. 이름/ID 중 정확한 한 망만 허용한다.
    const expectedNetwork = role === "sandbox" ? sandbox : main;
    assert(
      [expectedNetwork.id, expectedNetwork.name].includes(
        container.networkMode,
      ),
    );
    assert(Object.keys(container.networks).length <= 1);
    for (const [name, network] of Object.entries(container.networks)) {
      assert([expectedNetwork.name, expectedNetwork.id].includes(name));
      assert(["", expectedNetwork.id].includes(network.NetworkID));
    }
    const actualNetwork = docker.network(expectedNetwork.id);
    assert.equal(actualNetwork.name, expectedNetwork.name);
    assert.equal(actualNetwork.internal, true);
    assert.equal(actualNetwork.ipv6, false);
    assert.deepEqual(actualNetwork.labels, expectedNetwork.labels);
    const members = Object.entries(ids)
      .filter(([name]) => (name === "sandbox") === (role === "sandbox"))
      .map(([, value]) => value);
    const connected = Object.keys(actualNetwork.containers ?? {});
    assert(connected.every((value) => members.includes(value)));
    assert(
      members
        .filter((value) => value !== id)
        .every((value) => connected.includes(value)),
    );
    // 다른 이름의 멈춘 컨테이너 참조까지 시작 직전에 다시 읽는다. 읽지 못하면 시작하지 않는다.
    at(`${role}-start`);
    verifyContainerRoster(
      namespace,
      Object.values(ids),
      docker.containersInventory(),
    );
    docker.run(["start", id]);
    if (role === "mysql" && product) {
      await readyMysql(docker, id, password);
      docker.run(
        mysqlFixtureArgs(id, false),
        productDatabaseSql(generation, product),
        { MYSQL_PWD: password },
      );
    }
    if (role === "hermes" && product) {
      for (let i = 0; i < 30; i++) {
        try {
          readProfileById(docker, id);
          break;
        } catch (error) {
          rethrowCapacity(error);
          if (i === 29)
            throw new Error("synthetic product Hermes startup timeout");
          await sleep(1000);
        }
      }
    }
  }
  at("topology-proof");
  const inventory = docker.inventory();
  const topology: Topology = {
    generation,
    project,
    dataRoot: claim.dataRoot,
    ...(product ? { product: true as const } : {}),
    main: unique(inventory.networks, (it) => it.id === mainId),
    sandbox: unique(inventory.networks, (it) => it.id === sandboxId),
    database: unique(inventory.volumes, (it) => it.name === volume),
    containers: Object.fromEntries(
      ROLES.map((role) => [
        role,
        unique(inventory.containers, (it) => it.id === ids[role]),
      ]),
    ) as Record<Role, Container>,
  };
  // 초기 기록도 요청한 정확한 이름/망/마운트와 같아야 한다.
  assert.deepEqual(topology.database, database);
  assert.equal(topology.main.name, project);
  assert.equal(topology.sandbox.name, project + "-sandbox");
  for (const role of ROLES)
    assert.equal(topology.containers[role].name, project + "-" + role);
  verifyTopology(topology, inventory);
  at("mysql-ready");
  await readyMysql(docker, topology.containers.mysql.id, password);
  const databases = fixtureDatabaseNames(generation);
  const fixture = {
    claim,
    project,
    receiptDir,
    password,
    topology,
    databases,
    ...(product ? { product } : {}),
  };
  at("database-sentinels");
  if (!product)
    sql(
      docker,
      fixture,
      `CREATE DATABASE ${databases.app}; CREATE DATABASE ${databases.evaluation}; CREATE TABLE ${databases.app}.sentinel(id CHAR(36)); INSERT INTO ${databases.app}.sentinel VALUES ('${generation}'); CREATE TABLE ${databases.evaluation}.sentinel(id CHAR(36)); INSERT INTO ${databases.evaluation}.sentinel VALUES ('${generation}');`,
    );
  at("hermes-ready");
  for (let i = 0; i < 30; i++) {
    try {
      readProfile(docker, fixture);
      break;
    } catch (error) {
      rethrowCapacity(error);
      if (i === 29) throw new Error("fake Hermes startup timeout");
      await sleep(1000);
    }
  }
  at("receipt-ready");
  if (!product)
    for (let i = 0; i < 30; i++) {
      try {
        docker.run([
          "exec",
          topology.containers.backend.id,
          "node",
          "--input-type=module",
          "-e",
          RECEIPT_ADDRESS +
            "fetch(u+'/receipt/'+process.argv[1]).then(r=>{if(r.status!==404)process.exit(1)})",
          generation,
        ]);
        break;
      } catch (error) {
        rethrowCapacity(error);
        if (i === 29) throw new Error("synthetic receipt startup timeout");
        await sleep(1000);
      }
    }
  at("side-sentinels");
  for (const role of ["browser", "sandbox"] as const)
    docker.run([
      "exec",
      topology.containers[role].id,
      "node",
      "-e",
      "require('node:fs').writeFileSync('/tmp/fixture-sentinel',process.argv[1])",
      generation,
    ]);
  at("route-proof");
  // 신뢰하는 합성 코드에 대해 외부 요청 없이 기본 경로만 읽는다. 내부망 자체가 호스트 게이트웨이 서비스까지 격리한다는 뜻은 아니며,
  // 실제 제품/공급자 권한이나 일반적인 외부 통신 차단을 증명하지 않는다.
  // https://docs.docker.com/reference/cli/docker/network/create/#network-internal-mode---internal
  for (const role of ROLES) {
    const id = topology.containers[role].id;
    const ipv4 = docker.run(["exec", id, "cat", "/proc/net/route"]);
    const ipv6 = docker.run([
      "exec",
      id,
      "sh",
      "-c",
      "if test -r /proc/net/ipv6_route; then cat /proc/net/ipv6_route; fi",
    ]);
    assert.equal(hasNoExternalDefaultRoute(ipv4, ipv6), true);
  }
  at("ready-proof");
  durable(join(receiptDir, "READY.json"), topology);
  return fixture;
}

function readProfile(docker: FixtureDocker, fixture: Fixture): string {
  return readProfileById(docker, fixture.topology.containers.hermes.id);
}
function readProfileById(docker: FixtureDocker, id: string): string {
  return docker.run([
    "exec",
    id,
    "node",
    "-e",
    "const u=require('node:fs').readFileSync('/tmp/fixture-hermes-url','utf8');fetch(u+'/api/profiles',{headers:{Authorization:'Bearer fake-dashboard-token'}}).then(async r=>{if(!r.ok)process.exit(1);console.log(JSON.stringify((await r.json()).profiles))})",
  ]);
}

export function sentinel(docker: FixtureDocker, fixture: Fixture) {
  const current = docker.inventory();
  verifyTopology(fixture.topology, current);
  return {
    db: sql(
      docker,
      fixture,
      `SELECT id FROM ${fixture.databases.app}.sentinel; SELECT id FROM ${fixture.databases.evaluation}.sentinel;`,
    ),
    profile: readProfile(docker, fixture),
    files: ["browser", "sandbox"].map((role) =>
      docker.run([
        "exec",
        fixture.topology.containers[role as Role].id,
        "cat",
        "/tmp/fixture-sentinel",
      ]),
    ),
    owner: readFileSync(
      join(fixture.claim.dataRoot, "generation.json"),
      "utf8",
    ),
    hostFile: readFileSync(
      join(fixture.claim.dataRoot, "host-sentinel.json"),
      "utf8",
    ),
    networks: [fixture.topology.main.id, fixture.topology.sandbox.id].map(
      (id) => unique(current.networks, (it) => it.id === id),
    ),
    volume: unique(
      current.volumes,
      (it) => it.name === fixture.topology.database.name,
    ),
    containers: ROLES.map((role) =>
      unique(
        current.containers,
        (it) => it.id === fixture.topology.containers[role].id,
      ),
    ),
  };
}

export function start(docker: FixtureDocker, fixture: Fixture): void {
  verifyTopology(fixture.topology, docker.inventory());
  durable(join(fixture.receiptDir, "AUTHORIZED.json"), {
    requestId: fixture.claim.generation,
  });
  // 대역은 접수 후 응답을 의도적으로 끊는다. 성공 응답을 새로 얻기 위해 POST 를 다시 하지 않는다.
  try {
    docker.run([
      "exec",
      fixture.topology.containers.backend.id,
      "node",
      "--input-type=module",
      "-e",
      RECEIPT_ADDRESS +
        "fetch(u+'/start',{method:'POST',body:JSON.stringify({requestId:process.argv[1]})}).then(r=>{if(!r.ok)process.exit(2)}).catch(()=>process.exit(1))",
      fixture.claim.generation,
    ]);
  } catch (error) {
    rethrowCapacity(error);
    return;
  }
  throw new Error("synthetic start unexpectedly returned");
}

function receipt(docker: FixtureDocker, fixture: Fixture): unknown {
  try {
    return JSON.parse(
      docker.run([
        "exec",
        fixture.topology.containers.backend.id,
        "node",
        "--input-type=module",
        "-e",
        RECEIPT_ADDRESS +
          "fetch(u+'/receipt/'+process.argv[1]).then(async r=>console.log(r.ok?JSON.stringify(await r.json()):'null'))",
        fixture.claim.generation,
      ]),
    );
  } catch (error) {
    rethrowCapacity(error);
    return undefined;
  }
}

export function cleanup(
  docker: FixtureDocker,
  fixture: Fixture,
  exactReceipt = () => receipt(docker, fixture),
): boolean {
  const topology = JSON.parse(
    readFileSync(join(fixture.receiptDir, "READY.json"), "utf8"),
  ) as Topology;
  assert.deepEqual(topology, fixture.topology);
  assert.equal(
    JSON.parse(
      readFileSync(join(fixture.receiptDir, "AUTHORIZED.json"), "utf8"),
    ).requestId,
    topology.generation,
  );
  if (existsSync(join(fixture.receiptDir, "CLEANING.json")))
    throw new Error("cleanup already attempted");
  const ownedContainer = (id: string) => {
    const expected = unique(
      Object.values(topology.containers),
      (it) => it.id === id,
    );
    const actual = unique(docker.inventory().containers, (it) => it.id === id);
    assert.equal(actual.name, expected.name);
    assert.equal(hasNoNewPrivileges(actual.securityOpt), true);
    assert.deepEqual(actual.labels, expected.labels);
    assert.equal(sameMountRoster(actual.mounts, expected.mounts), true);
    assert.equal(Object.keys(actual.ports ?? {}).length, 0);
    assert.equal(ownedNetworkSubset(actual, expected), true);
  };
  const ownedNetwork = (id: string) => {
    const expected = unique(
      [topology.main, topology.sandbox],
      (it) => it.id === id,
    );
    const actual = unique(docker.inventory().networks, (it) => it.id === id);
    assert.equal(actual.name, expected.name);
    assert.deepEqual(actual.labels, expected.labels);
    assert.equal(actual.internal, true);
    assert.equal(actual.ipv6, false);
    assert.deepEqual(Object.keys(actual.containers ?? {}), []);
    // 멈춘 외부 컨테이너의 설정도 확인한다.
    assert.equal(
      docker
        .inventory()
        .containers.some((it) => referencesNetwork(it, expected)),
      false,
    );
  };
  return cleanupTopology(topology, {
    exactReceipt,
    inventory: () => docker.inventory(),
    begin: (proof) => durable(join(fixture.receiptDir, "CLEANING.json"), proof),
    stop: (id) => {
      ownedContainer(id);
      docker.run(["stop", "--time", "5", id]);
    },
    removeContainer: (id) => {
      ownedContainer(id);
      docker.run(["rm", id]);
    },
    removeNetwork: (id) => {
      ownedNetwork(id);
      docker.run(["network", "rm", id]);
    },
    removeVolume: (expected) => {
      const current = docker.inventory();
      const volume = unique(current.volumes, (it) => it.name === expected.name);
      verifyCreatedVolume(volume, topology.generation, topology.project);
      assert.deepEqual(volume, expected);
      assert.equal(
        current.containers.some((it) => referencesVolume(it, expected.name)),
        false,
      );
      docker.run(["volume", "rm", expected.name]);
    },
    finish: (proof: CleanedReceipt) => {
      assert.equal(
        absent(docker.inventory(), topology.project, topology.generation),
        true,
      );
      const root = fixture.claim.dataRoot;
      assert.equal(realpathSync(root), root);
      assert.equal(lstatSync(root).isDirectory(), true);
      assert.equal(
        JSON.parse(readFileSync(join(root, "generation.json"), "utf8"))
          .generation,
        topology.generation,
      );
      rmSync(root, { recursive: true });
      durable(join(fixture.receiptDir, "CLOSED.json"), proof);
    },
  });
}

export async function complete(
  docker: FixtureDocker,
  fixture: Fixture,
): Promise<void> {
  for (let i = 0; i < 10; i++) {
    if (cleanup(docker, fixture)) return;
    await sleep(500);
  }
  throw new Error("exact synthetic receipt not terminal");
}

let phase = "admission";
async function main() {
  if (
    process.env.GITHUB_ACTIONS !== "true" ||
    process.env.RUNNER_ENVIRONMENT !== "github-hosted" ||
    process.platform !== "linux" ||
    process.argv.slice(2).join(" ") !== "--synthetic-ci"
  )
    throw new Error("hosted synthetic CI only");
  phase = "fixture-home";
  const home = newSyntheticHome();
  const root = join(home, "fixtures");
  const store = new DisposableClaims(root, home);
  const docker = new FixtureDocker(home);
  phase = "capacity";
  assert.equal(
    docker.inventory().containers.length,
    0,
    "synthetic runner must be empty",
  );
  const before = docker.capacity(home, 7);
  phase = "public-images";
  const images = {
    node: docker.image("node:26.15.1-trixie-slim"),
    mysql: docker.image("mysql:8.4"),
  };
  const built = docker.capacity(home, 7);
  phase = "create-A";
  const a = await create(docker, store, root, images, "A");
  phase = "capacity-before-B";
  const aMeasured = docker.slotBytes(
    Object.values(a.topology.containers).map((it) => it.id),
  );
  const beforeB = docker.capacity(home, 4);
  if (beforeB.memoryBytes - Math.max(aMeasured, 3 * GIB) < 4 * GIB)
    throw new Error("ENV_CAPACITY");
  phase = "create-B";
  const b = await create(docker, store, root, images, "B");
  phase = "capacity-A-B";
  const both = docker.capacity(home, 1);
  const measuredA = docker.slotBytes(
    Object.values(a.topology.containers).map((it) => it.id),
  );
  const measuredB = docker.slotBytes(
    Object.values(b.topology.containers).map((it) => it.id),
  );
  if (measuredA > 3 * GIB || measuredB > 3 * GIB)
    throw new Error("ENV_CAPACITY");
  phase = "sentinel-B";
  const bBefore = sentinel(docker, b);
  assert.equal(bBefore.db, b.claim.generation + "\n" + b.claim.generation);
  assert.match(bBefore.profile, new RegExp("fixture-" + b.claim.generation));
  assert.deepEqual(bBefore.files, [b.claim.generation, b.claim.generation]);
  assert.equal(JSON.parse(bBefore.hostFile).generation, b.claim.generation);
  phase = "unknown-A";
  start(docker, a);
  assert.equal(cleanup(docker, a), false);
  assert.equal(existsSync(join(a.receiptDir, "CLEANING.json")), false);
  verifyTopology(a.topology, docker.inventory());
  assert.deepEqual(sentinel(docker, b), bBefore);
  phase = "exact-cleanup-A";
  await complete(docker, a);
  assert.equal(existsSync(join(a.receiptDir, "CLOSED.json")), true);
  assert.deepEqual(sentinel(docker, b), bBefore);
  phase = "exact-cleanup-B";
  start(docker, b);
  assert.equal(cleanup(docker, b), false);
  await complete(docker, b);
  assert.equal(docker.inventory().containers.length, 0);
  // 실패/미확정 세대는 정리하지 않고 남긴다. hosted VM 자체가 작업 뒤 사라진다.
  console.log(
    JSON.stringify({
      result: "SYNTHETIC_TOPOLOGY_PASSED",
      scope: "trusted-synthetic-only",
      networkEvidence:
        "internal-no-external-default-route-not-host-gateway-isolation",
      before,
      built,
      beforeB,
      both,
      aMeasured,
      measuredA,
      measuredB,
      slotReserveBytes: 3 * GIB,
      unknownCleanupWrites: 0,
      foreignSentinelUnchanged: true,
    }),
  );
}

if (import.meta.main)
  main().catch((error: unknown) => {
    const message = error instanceof Error ? error.message : "";
    const code =
      message === "ENV_CAPACITY"
        ? "ENV_CAPACITY"
        : message === "hosted synthetic CI only"
          ? "HOSTED_ONLY"
          : "SYNTHETIC_TOPOLOGY_FAILED";
    console.error(
      code +
        " (" +
        phase +
        "): " +
        diagnosticReason(error) +
        "; unresolved fixture retained",
    );
    process.exitCode = 1;
  });
