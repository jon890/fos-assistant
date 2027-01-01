import assert from "node:assert/strict";
import test from "node:test";
import { randomUUID } from "node:crypto";
import { chmodSync, mkdirSync, mkdtempSync, rmSync } from "node:fs";
import { join } from "node:path";
import { DisposableClaims } from "../disposable-claims.ts";
import {
  cleanupTopology,
  fixtureLabels,
  fixtureBindMounts,
  sameMountRoster,
  verifyTopology,
  verifyCreatedNetwork,
  verifyCreatedVolume,
  ownedNetworkSubset,
  hasNoExternalDefaultRoute,
  hasNoNewPrivileges,
  verifyBeforeCreate,
  verifyContainerRoster,
  type CleanupSteps,
  type Container,
  type Inventory,
  type Role,
  type Topology,
} from "./topology.ts";

import {
  dockerFailureCode,
  fixtureUser,
  mysqlFixtureArgs,
  newSyntheticHome,
  fixtureDatabaseNames,
  diagnosticReason,
  FixtureDocker,
} from "./docker.ts";

function fixture(): Topology {
  const generation = randomUUID();
  const project = "fixture-" + generation.slice(0, 8);
  const id = (role: string) => project + "-" + role;
  const networkId = (role: string) =>
    generation.replaceAll("-", "") + role.repeat(32 / role.length).slice(0, 32);
  const labels = (role: string) => fixtureLabels(generation, project, role);
  const main = {
    id: networkId("a"),
    name: project,
    labels: labels("main"),
    internal: true,
    ipv6: false,
    containers: {} as Record<string, unknown>,
  };
  const sandbox = {
    id: networkId("b"),
    name: project + "-sandbox",
    labels: labels("sandbox"),
    internal: true,
    ipv6: false,
    containers: {} as Record<string, unknown>,
  };
  const volume = {
    name: project + "-mysql",
    labels: labels("mysql-data"),
    createdAt: "fixture-time",
    driver: "local",
    scope: "local",
    options: null,
  };
  const dataRoot = "/synthetic/" + project;
  const roles: Role[] = [
    "mysql",
    "hermes",
    "backend",
    "web",
    "browser",
    "sandbox",
  ];
  const containers = Object.fromEntries(
    roles.map((role) => {
      const network = role === "sandbox" ? sandbox : main;
      network.containers[id(role)] = {};
      const mounts =
        role === "mysql"
          ? [
              {
                Type: "volume",
                Name: volume.name,
                Source: "synthetic",
                Destination: "/var/lib/mysql",
                RW: true,
              },
            ]
          : role === "hermes" || role === "backend"
            ? [
                {
                  Type: "bind",
                  Source: dataRoot + "/fixture-code",
                  Destination: "/fixture",
                  RW: false,
                },
              ]
            : [];
      return [
        role,
        {
          id: id(role),
          name: id(role),
          labels: labels(role),
          networks: { [network.name]: { NetworkID: network.id } },
          mounts,
          ports: null,
          running: true,
          user: role === "mysql" ? "" : "1001:1001",
          privileged: false,
          capDrop: role === "mysql" ? null : ["ALL"],
          networkMode: network.id,
          securityOpt: ["no-new-privileges"],
          hostMounts:
            role === "mysql"
              ? [
                  {
                    Type: "volume",
                    Source: volume.name,
                    Target: "/var/lib/mysql",
                    VolumeOptions: { NoCopy: true },
                  },
                ]
              : null,
        },
      ];
    }),
  ) as Record<Role, Container>;
  return {
    generation,
    project,
    main,
    sandbox,
    database: volume,
    dataRoot,
    containers,
  };
}

function inventory(...topologies: Topology[]): Inventory {
  return structuredClone({
    networks: topologies.flatMap((t) => [t.main, t.sandbox]),
    volumes: topologies.map((t) => t.database),
    containers: topologies.flatMap((t) => Object.values(t.containers)),
  });
}

function steps(
  a: Topology,
  b: Topology,
  receipt: unknown,
  calls: string[],
): CleanupSteps {
  return {
    exactReceipt: () => receipt,
    inventory: () => inventory(a, b),
    begin: () => calls.push("begin"),
    stop: (id) => calls.push("stop:" + id),
    removeContainer: (id) => calls.push("rm:" + id),
    removeNetwork: (id) => calls.push("network:" + id),
    removeVolume: (volume) => calls.push("volume:" + volume.name),
    finish: () => calls.push("finish"),
  };
}

test("정확한 접수를 읽지 못하면 정리 쓰기는 한 번도 하지 않는다", () => {
  const a = fixture(),
    b = fixture();
  const clean = {
    requestId: a.generation,
    runId: randomUUID(),
    status: "FINISHED",
    cleaned: true,
  };
  for (const receipt of [
    undefined,
    null,
    true,
    { ...clean, requestId: b.generation },
    { ...clean, cleaned: false },
    { ...clean, status: "ACTIVE" },
    { ...clean, runId: "?" },
  ]) {
    const calls: string[] = [];
    assert.equal(cleanupTopology(a, steps(a, b, receipt, calls)), false);
    assert.deepEqual(calls, []);
  }
});

test("다른 세대의 망·부속·볼륨·추가 마운트가 섞였으면 정리 전 거절한다", () => {
  const a = fixture(),
    b = fixture();
  const variants: ((value: Inventory) => void)[] = [
    (inv) => (inv.networks.find((it) => it.id === a.main.id)!.internal = false),
    (inv) => (inv.networks.find((it) => it.id === a.main.id)!.ipv6 = true),
    (inv) =>
      (inv.containers.find(
        (it) => it.id === a.containers.mysql.id,
      )!.hostMounts![0]!.VolumeOptions!.NoCopy = false),
    (inv) =>
      (inv.volumes.find((it) => it.name === a.database.name)!.options = {
        type: "none",
        o: "bind",
        device: "/other",
      }),
    (inv) =>
      inv.containers.push({
        ...structuredClone(b.containers.browser),
        id: "foreign",
        name: a.project + "-foreign",
        labels: {},
        networks: {},
        mounts: [],
        running: false,
      }),
    (inv) =>
      (inv.containers.find((it) => it.id === a.containers.backend.id)!.user =
        "0:0"),
    (inv) =>
      (inv.containers.find(
        (it) => it.id === a.containers.backend.id,
      )!.privileged = true),
    (inv) =>
      (inv.volumes.find((it) => it.name === a.database.name)!.createdAt =
        "changed"),
    (inv) =>
      (inv.containers.find((it) => it.id === a.containers.browser.id)!.labels =
        {}),
    (inv) =>
      (inv.containers.find((it) => it.id === b.containers.browser.id)!.networks[
        a.main.name
      ] = {
        NetworkID: a.main.id,
      }),
    (inv) =>
      inv.containers
        .find((it) => it.id === b.containers.mysql.id)!
        .mounts.push({
          Type: "volume",
          Name: a.database.name,
          Source: "x",
          Destination: "/x",
          RW: true,
        }),
    (inv) =>
      (inv.containers.find((it) => it.id === a.containers.backend.id)!.ports = {
        "80/tcp": [],
      }),
    (inv) =>
      inv.containers
        .find((it) => it.id === a.containers.backend.id)!
        .mounts.push({
          Type: "bind",
          Source: "/other",
          Destination: "/x",
          RW: true,
        }),
  ];
  for (const change of variants) {
    const inv = inventory(a, b);
    change(inv);
    const calls: string[] = [];
    const s = steps(
      a,
      b,
      {
        requestId: a.generation,
        runId: randomUUID(),
        status: "FINISHED",
        cleaned: true,
      },
      calls,
    );
    s.inventory = () => inv;
    assert.throws(() => cleanupTopology(a, s), /ownership conflict/);
    assert.deepEqual(calls, []);
  }
  assert.doesNotThrow(() => verifyTopology(a, inventory(a, b)));
});

test("생산자, 부속, 본체 순서로 정확한 A 자원만 정리한다", () => {
  const a = fixture(),
    b = fixture(),
    calls: string[] = [];
  const receipt = {
    requestId: a.generation,
    runId: randomUUID(),
    status: "FINISHED",
    cleaned: true,
  };
  assert.equal(cleanupTopology(a, steps(a, b, receipt, calls)), true);
  assert.deepEqual(calls, [
    "begin",
    ...["web", "backend", "hermes"].map(
      (role) => "stop:" + a.containers[role as Role].id,
    ),
    "stop:" + a.containers.browser.id,
    "rm:" + a.containers.browser.id,
    "stop:" + a.containers.sandbox.id,
    "rm:" + a.containers.sandbox.id,
    "network:" + a.sandbox.id,
    "stop:" + a.containers.mysql.id,
    ...["web", "backend", "hermes", "mysql"].map(
      (role) => "rm:" + a.containers[role as Role].id,
    ),
    "network:" + a.main.id,
    "volume:" + a.database.name,
    "finish",
  ]);
  assert.equal(
    calls.some((it) => it.includes(b.project)),
    false,
  );
});

test("새 볼륨과 망은 사용 전에 정확한 이름, 라벨, 내부망, 옵션을 확인한다", () => {
  const a = fixture(),
    b = fixture();
  const main = { ...a.main, containers: {} };
  assert.doesNotThrow(() =>
    verifyCreatedNetwork(main, a.generation, a.project, "main", main.id),
  );
  for (const bad of [
    { ...main, ipv6: true },
    { ...main, labels: b.main.labels },
    { ...main, containers: { foreign: {} } },
    { ...main, id: b.main.id },
  ])
    assert.throws(() =>
      verifyCreatedNetwork(bad, a.generation, a.project, "main", main.id),
    );
  assert.doesNotThrow(() =>
    verifyCreatedVolume(a.database, a.generation, a.project),
  );
  for (const bad of [
    { ...a.database, labels: b.database.labels },
    { ...a.database, options: { type: "none", o: "bind", device: "/foreign" } },
    { ...a.database, scope: "global" },
    { ...a.database, createdAt: "" },
  ])
    assert.throws(() => verifyCreatedVolume(bad, a.generation, a.project));
});

test("정리 도중 같은 망 이름이어도 다른 실제 번호는 거절한다", () => {
  const a = fixture(),
    b = fixture(),
    expected = a.containers.backend;
  assert(ownedNetworkSubset(expected, expected));
  assert(ownedNetworkSubset({ ...expected, networks: {} }, expected));
  assert(
    !ownedNetworkSubset(
      { ...expected, networks: { [a.main.name]: { NetworkID: b.main.id } } },
      expected,
    ),
  );
});

test("가짜 컨테이너는 호스트 소유자와 같은 비관리자 계정, 외부 기본 경로 없음", () => {
  assert.equal(fixtureUser(1001, 1001), "1001:1001");
  assert.throws(() => fixtureUser(0, 0));
  assert.throws(() => fixtureUser(undefined, 1001));
  const header =
    "Iface Destination Gateway Flags RefCnt Use Metric Mask MTU Window IRTT";
  const loopback =
    "0".repeat(32) +
    " 00 " +
    "0".repeat(32) +
    " 00 " +
    "0".repeat(32) +
    " ffffffff 00000001 00000000 00200200 lo";
  assert(
    hasNoExternalDefaultRoute(
      header + "\neth0 0000FE0A 00000000 0001",
      loopback,
    ),
  );
  assert(
    !hasNoExternalDefaultRoute(
      header + "\neth0 00000000 0100000A 0003",
      loopback,
    ),
  );
  assert(!hasNoExternalDefaultRoute(header, loopback.replace(/lo$/, "eth0")));
  assert(!hasNoExternalDefaultRoute("unreadable", ""));
});

test("용량 오류는 원문이나 환경 정보 없이 정해진 코드만 돌린다", () => {
  assert.equal(
    dockerFailureCode("path secret: no space left on device"),
    "ENV_CAPACITY",
  );
  assert.equal(dockerFailureCode("", "ENOSPC"), "ENV_CAPACITY");
  assert.equal(dockerFailureCode("secret: failed"), "SYNTHETIC_DOCKER_FAILED");
});

test("MySQL 임시 socket 서버가 아니라 컨테이너 내부 TCP 최종 서버만 준비 완료로 본다", () => {
  const same = [
    "--env",
    "MYSQL_PWD",
    "fixture-db",
    "mysql",
    "--protocol=TCP",
    "-h127.0.0.1",
    "--connect-timeout=2",
    "-uroot",
    "-N",
  ];
  assert.deepEqual(mysqlFixtureArgs("fixture-db", true), [
    "exec",
    ...same,
    "-e",
    "SELECT 1",
  ]);
  assert.deepEqual(mysqlFixtureArgs("fixture-db", false), [
    "exec",
    "--interactive",
    ...same,
  ]);
});

test("실제 Docker no-new-privileges 읽기 결과가 참일 때만 허용한다", () => {
  for (const options of [
    ["no-new-privileges"],
    ["no-new-privileges:true"],
    ["no-new-privileges=true"],
  ])
    assert(hasNoNewPrivileges(options));
  for (const options of [
    null,
    [],
    ["no-new-privileges=false"],
    ["no-new-privileges", "no-new-privileges:false"],
  ])
    assert(!hasNoNewPrivileges(options));
  const a = fixture(),
    b = fixture(),
    current = inventory(a, b);
  current.containers.find(
    (it) => it.id === a.containers.backend.id,
  )!.securityOpt = [];
  assert.throws(() => verifyTopology(a, current), /ownership conflict/);
});

test("시작 전의 외부 컨테이너 설정에만 남은 망이나 볼륨 참조도 삭제 전에 멈춘다", () => {
  const a = fixture(),
    b = fixture();
  for (const mode of [a.main.name, a.main.id, a.sandbox.name, a.sandbox.id]) {
    const current = inventory(a, b),
      foreign = current.containers.find(
        (it) => it.id === b.containers.browser.id,
      )!;
    foreign.running = false;
    foreign.networks = {};
    foreign.networkMode = mode;
    const calls: string[] = [];
    const s = steps(
      a,
      b,
      {
        requestId: a.generation,
        runId: randomUUID(),
        status: "FINISHED",
        cleaned: true,
      },
      calls,
    );
    s.inventory = () => current;
    assert.throws(() => cleanupTopology(a, s), /foreign network use/);
    assert.deepEqual(calls, []);
  }
  const current = inventory(a, b),
    foreign = current.containers.find(
      (it) => it.id === b.containers.browser.id,
    )!;
  foreign.running = false;
  foreign.mounts = [];
  foreign.hostMounts = [
    { Type: "volume", Source: a.database.name, Target: "/other" },
  ];
  const calls: string[] = [];
  const s = steps(
    a,
    b,
    {
      requestId: a.generation,
      runId: randomUUID(),
      status: "FINISHED",
      cleaned: true,
    },
    calls,
  );
  s.inventory = () => current;
  assert.throws(() => cleanupTopology(a, s), /foreign volume use/);
  assert.deepEqual(calls, []);
});

test("공동 쓰기 가능한 사용자 HOME 아래 새 소유표는 거절하고 시스템 임시 anchor 는 그대로 보호한다", () => {
  const home = newSyntheticHome();
  try {
    const shared = join(home, "shared");
    mkdirSync(shared);
    chmodSync(shared, 0o777);
    const previousHome = mkdtempSync(join(shared, "fixture-"));
    assert.throws(() =>
      new DisposableClaims(join(previousHome, "fixtures"), previousHome).claim(
        randomUUID(),
        home,
      ),
    );
    const second = newSyntheticHome();
    try {
      const generation = randomUUID();
      const store = new DisposableClaims(join(second, "fixtures"), second);
      assert.equal(store.claim(generation, home).generation, generation);
      assert.equal(store.inspect(generation).generation, generation);
    } finally {
      rmSync(second, { recursive: true, force: true });
    }
  } finally {
    rmSync(home, { recursive: true, force: true });
  }
});

test("합성 DB 이름은 세대마다 새로 만들고 운영 이름을 입력받지 않는다", () => {
  const id = randomUUID(),
    names = fixtureDatabaseNames(id);
  assert.match(names.app, /^fixture_app_[0-9a-f]{32}$/);
  assert.match(names.evaluation, /^fixture_eval_[0-9a-f]{32}$/);
  assert.deepEqual(fixtureDatabaseNames(id), names);
  assert.notDeepEqual(fixtureDatabaseNames(randomUUID()), names);
  assert.throws(() => fixtureDatabaseNames("invalid"));
});

test("합성 실패 원문을 내지 않고 고정 이유만 고른다", () => {
  assert.equal(
    diagnosticReason(new Error("unknown private detail")),
    "UNKNOWN",
  );
  assert.equal(
    diagnosticReason(new Error("fixture ownership conflict: RAW")),
    "OWNERSHIP_REJECTED",
  );
  assert.equal(
    diagnosticReason(new Error("synthetic Docker step failed: raw")),
    "DOCKER_COMMAND_FAILED",
  );
  assert.equal(
    diagnosticReason(Object.assign(new Error("raw"), { code: "EACCES" })),
    "ACCESS_REJECTED",
  );
  assert.equal(
    diagnosticReason(
      Object.assign(new Error("raw"), { code: "ERR_ASSERTION" }),
    ),
    "PROOF_REJECTED",
  );
});

test("전체 충돌 확인 후 새 컨테이너와 망은 정확한 번호만 직접 읽고 관계없는 목록 실패는 구분한다", () => {
  const a = fixture(),
    home = newSyntheticHome(),
    calls: string[][] = [];
  const own = a.containers.web;
  const output = (value: unknown) => ({
    status: 0,
    stdout: JSON.stringify(value),
    stderr: "",
  });
  const docker = new FixtureDocker(home, (args) => {
    calls.push([...args]);
    if (args[0] === "ps") return { status: 0, stdout: own.id, stderr: "" };
    if (args[0] === "container" && args[1] === "inspect") return output(own);
    if (args[0] === "network" && args[1] === "inspect") return output(a.main);
    if (args[0] === "network" && args[1] === "ls")
      return { status: 0, stdout: a.main.id, stderr: "" };
    return {
      status: 1,
      stdout: "",
      stderr: "No such volume: private fixture value",
    };
  });
  try {
    assert.throws(
      () => docker.inventory(),
      (error) =>
        diagnosticReason(error) ===
        "DOCKER_COMMAND_FAILED:VOLUME_LIST:RESOURCE_MISSING",
    );
    calls.length = 0;
    assert.deepEqual(docker.container(own.id), own);
    assert.deepEqual(docker.network(a.main.id), a.main);
    assert.doesNotThrow(() =>
      verifyContainerRoster(a, [own.id], docker.containersInventory()),
    );
    assert.deepEqual(
      calls.map((args) => args.slice(0, 2)),
      [
        ["container", "inspect"],
        ["network", "inspect"],
        ["ps", "-aq"],
        ["container", "inspect"],
      ],
    );
    assert.equal(calls[0]!.at(-1), own.id);
    assert.equal(calls[1]!.at(-1), a.main.id);
    // 필수 전체 검사가 실패했으면 새 create 는 허용하지 않는다. 직접 조회가 이를 대신하지 않는다.
    assert.throws(() => docker.inventory());
  } finally {
    rmSync(home, { recursive: true, force: true });
  }
});

test("create 직전 전체 소유표가 바뀌거나 외부 볼륨/망 참조가 생기면 시작하거나 장착하지 않는다", () => {
  const a = fixture(),
    b = fixture();
  const partial = inventory(a, b),
    previous = { mysql: a.containers.mysql.id };
  partial.containers = partial.containers.filter(
    (it) =>
      it.id === previous.mysql ||
      !Object.values(a.containers).some((v) => v.id === it.id),
  );
  partial.networks.find((it) => it.id === a.main.id)!.containers = {
    [previous.mysql]: {},
  };
  partial.networks.find((it) => it.id === a.sandbox.id)!.containers = {};
  assert.doesNotThrow(() => verifyBeforeCreate(a, previous, partial));
  const collided = structuredClone(partial);
  const foreign = collided.containers.find(
    (it) => it.id === b.containers.browser.id,
  )!;
  foreign.hostMounts = [
    { Type: "volume", Source: a.database.name, Target: "/other" },
  ];
  assert.throws(
    () => verifyBeforeCreate(a, previous, collided),
    /foreign volume use/,
  );
  const networkRef = structuredClone(partial);
  const stopped = networkRef.containers.find(
    (it) => it.id === b.containers.browser.id,
  )!;
  stopped.networks = {};
  stopped.networkMode = a.main.id;
  stopped.running = false;
  assert.throws(
    () => verifyBeforeCreate(a, previous, networkRef),
    /foreign network use/,
  );
  assert.throws(
    () => verifyContainerRoster(a, [previous.mysql], networkRef.containers),
    /foreign network use/,
  );
});

test("실패 명령과 종류만 공개하고 실제 오류 값은 포함하지 않는다", () => {
  const home = newSyntheticHome();
  try {
    const scenarios = [
      {
        args: ["container", "inspect", "private-id"],
        message: "template parsing error: raw private value",
        expected: "DOCKER_COMMAND_FAILED:CONTAINER_INSPECT:INSPECT_SCHEMA",
      },
      {
        args: ["network", "inspect", "private-id"],
        message: "Cannot connect to the Docker daemon: raw private value",
        expected: "DOCKER_COMMAND_FAILED:NETWORK_INSPECT:DAEMON_UNAVAILABLE",
      },
      {
        args: ["volume", "inspect", "private-id"],
        message: "No such volume: raw private value",
        expected: "DOCKER_COMMAND_FAILED:VOLUME_INSPECT:RESOURCE_MISSING",
      },
      {
        args: ["private-verb", "private-id"],
        message: "raw private value",
        expected: "DOCKER_COMMAND_FAILED:OTHER:COMMAND_REJECTED",
      },
    ];
    for (const [i, scenario] of scenarios.entries()) {
      const child = join(home, "case-" + i);
      mkdirSync(child);
      const docker = new FixtureDocker(child, () => ({
        status: 1,
        stdout: "raw stdout",
        stderr: scenario.message,
      }));
      assert.throws(
        () => docker.run(scenario.args),
        (error) => diagnosticReason(error) === scenario.expected,
      );
    }
  } finally {
    rmSync(home, { recursive: true, force: true });
  }
});

// 공식 Docker CLI 의 raw map fallback(missingkey=error) 과 Go template index 의 누락 map 키 동작을
// 이 한정된 projection 문법으로 재현한다. 실제 Docker / Go runtime 실행이 아니다.
function rawInspectProjection(
  template: string,
  raw: Record<string, unknown>,
): string {
  const object = (value: unknown): value is Record<string, unknown> =>
    typeof value === "object" && value !== null && !Array.isArray(value);
  const read = (path: string) =>
    path
      .slice(1)
      .split(".")
      .reduce<unknown>((value, key) => {
        if (!object(value) || !Object.hasOwn(value, key))
          throw new Error("missing strict map key");
        return value[key];
      }, raw);
  return template.replace(
    /\{\{json (\.[A-Za-z.]+|\(index \.[A-Za-z.]+ "[A-Za-z]+"\))\}\}/g,
    (_, expr: string) => {
      const index = /^\(index (\.[A-Za-z.]+) "([A-Za-z]+)"\)$/.exec(expr);
      if (!index) return JSON.stringify(read(expr));
      const parent = read(index[1]!);
      if (!object(parent)) throw new Error("invalid parent");
      return JSON.stringify(
        Object.hasOwn(parent, index[2]!) ? parent[index[2]!] : null,
      );
    },
  );
}

function rawContainer(value: Container): Record<string, unknown> {
  return {
    Id: value.id,
    Name: "/" + value.name,
    Config: {
      Labels: value.labels,
      User: value.user,
      Env: ["SYNTHETIC_NOT_PROJECTED"],
    },
    NetworkSettings: { Networks: value.networks },
    Mounts: value.mounts,
    State: { Running: value.running },
    HostConfig: {
      PortBindings: value.ports,
      Privileged: value.privileged,
      CapDrop: value.capDrop,
      NetworkMode: value.networkMode,
      SecurityOpt: value.securityOpt,
      ...(value.hostMounts === null ? {} : { Mounts: value.hostMounts }),
    },
  };
}

test("빈 HostConfig.Mounts 가 생략된 공식 API web 모양도 선택적 projection 만 허용한다", () => {
  const a = fixture(),
    home = newSyntheticHome();
  const web = a.containers.web,
    mysql = a.containers.mysql;
  const raw = rawContainer(web);
  try {
    const docker = new FixtureDocker(home, (args) => {
      assert.deepEqual(args.slice(0, 3), ["container", "inspect", "--format"]);
      const template = args[3]!;
      assert(template.includes('index .HostConfig "Mounts"'));
      // 예전 직접 필드 선택은 omitempty 로 누락된 web 에서 실패한다.
      const old = template.replace(
        '(index .HostConfig "Mounts")',
        ".HostConfig.Mounts",
      );
      assert.throws(
        () => rawInspectProjection(old, raw),
        /missing strict map key/,
      );
      const body = rawInspectProjection(
        template,
        args.at(-1) === web.id ? raw : rawContainer(mysql),
      );
      assert(!body.includes("SYNTHETIC_NOT_PROJECTED"));
      return { status: 0, stdout: body, stderr: "" };
    });
    assert.equal(docker.container(web.id).hostMounts, null);
    assert.equal(
      docker.container(mysql.id).hostMounts?.[0]?.VolumeOptions?.NoCopy,
      true,
    );
  } finally {
    rmSync(home, { recursive: true, force: true });
  }
});

test("필수 identity/권한/망/마운트 projection 누락이나 틀린 타입은 빈 목록으로 간주하지 않는다", () => {
  const a = fixture(),
    home = newSyntheticHome();
  try {
    const valid = a.containers.web;
    const variants: unknown[] = [];
    for (const key of [
      "id",
      "privileged",
      "securityOpt",
      "networkMode",
      "networks",
      "mounts",
      "hostMounts",
      "ports",
      "running",
      "labels",
      "capDrop",
      "user",
    ]) {
      const missing = { ...valid } as Partial<Container>;
      delete (missing as Record<string, unknown>)[key];
      variants.push(missing);
    }
    variants.push(
      { ...valid, privileged: "false" },
      { ...valid, networks: { fixture: {} } },
      { ...valid, hostMounts: [{ Type: "volume", Target: "/fixture" }] },
      {
        ...valid,
        hostMounts: [
          {
            Type: "volume",
            Source: "fixture",
            Target: "/fixture",
            VolumeOptions: { NoCopy: "true" },
          },
        ],
      },
    );
    for (const [i, value] of variants.entries()) {
      const child = join(home, "case-" + i);
      mkdirSync(child);
      const docker = new FixtureDocker(child, () => ({
        status: 0,
        stdout: JSON.stringify(value),
        stderr: "",
      }));
      assert.throws(
        () => docker.container(valid.id),
        /container inspect projection/,
      );
    }
  } finally {
    rmSync(home, { recursive: true, force: true });
  }
});

test("같은 제품의 Docker mount 읽기 순서만 달라져도 동일한 소유 자원이다", () => {
  const a = fixture(),
    b = fixture();
  a.product = true;
  for (const role of ["backend", "hermes"] as const)
    a.containers[role].mounts = fixtureBindMounts(role, a.dataRoot, true).map(
      (m) => ({
        ...m,
        Driver: "",
        Mode: m.RW ? "" : "ro",
        Propagation: "rprivate",
      }),
    );
  const reordered = inventory(a, b);
  for (const role of ["backend", "hermes"] as const)
    reordered.containers
      .find((it) => it.id === a.containers[role].id)!
      .mounts.reverse();
  assert.doesNotThrow(() => verifyTopology(a, reordered));
  assert.equal(
    sameMountRoster(
      reordered.containers.find((it) => it.id === a.containers.backend.id)!
        .mounts,
      a.containers.backend.mounts,
    ),
    true,
  );
  // Unknown receipt still makes no cleanup writes even after unordered mounts are proven.
  const calls: string[] = [];
  assert.equal(
    cleanupTopology(a, {
      ...steps(a, b, undefined, calls),
      inventory: () => reordered,
    }),
    false,
  );
  assert.deepEqual(calls, []);
  const receipt = {
    requestId: a.generation,
    runId: randomUUID(),
    status: "FINISHED",
    cleaned: true,
  };
  const bBefore = structuredClone(b);
  const authorized: string[] = [];
  assert.equal(
    cleanupTopology(a, {
      ...steps(a, b, receipt, authorized),
      inventory: () => reordered,
    }),
    true,
  );
  assert.equal(authorized[0], "begin");
  assert.equal(authorized.at(-1), "finish");
  assert(authorized.every((action) => !action.includes(b.project)));
  assert.deepEqual(b, bBefore);
  const variants: ((m: Container["mounts"]) => void)[] = [
    (m) => {
      m[0]!.Source = "/foreign";
    },
    (m) => {
      m[0]!.RW = !m[0]!.RW;
    },
    (m) => {
      m[0]!.Type = "volume";
    },
    (m) => {
      m[0]!.Name = "foreign";
    },
    (m) => {
      Object.assign(m[0]!, { Propagation: "shared" });
    },
    (m) => {
      m[0]!.Destination = m[1]!.Destination;
    },
    (m) => {
      m.pop();
    },
    (m) => {
      m.push({ ...m[0]! });
    },
  ];
  for (const change of variants) {
    const bad = structuredClone(reordered);
    const mounts = bad.containers.find(
      (it) => it.id === a.containers.backend.id,
    )!.mounts;
    change(mounts);
    assert.equal(sameMountRoster(mounts, a.containers.backend.mounts), false);
    const writes: string[] = [];
    assert.throws(
      () =>
        cleanupTopology(a, {
          ...steps(a, b, receipt, writes),
          inventory: () => bad,
        }),
      (error) =>
        diagnosticReason(error) === "OWNERSHIP_REJECTED:BACKEND_MOUNTS",
    );
    assert.deepEqual(writes, []);
  }
});

test("소유권 오류의 고정 범주만 공개하고 실제 경로나 사용자 값은 내지 않는다", () => {
  assert.equal(
    diagnosticReason(new Error("fixture ownership conflict: backend mounts")),
    "OWNERSHIP_REJECTED:BACKEND_MOUNTS",
  );
  assert.equal(
    diagnosticReason(
      new Error("fixture ownership conflict: hermes network/ports"),
    ),
    "OWNERSHIP_REJECTED:HERMES_NETWORK_PORTS",
  );
  assert.equal(
    diagnosticReason(
      new Error("fixture ownership conflict: foreign volume use"),
    ),
    "OWNERSHIP_REJECTED:FOREIGN_VOLUME_USE",
  );
  assert.equal(
    diagnosticReason(
      new Error("fixture ownership conflict: backend mounts /private/value"),
    ),
    "OWNERSHIP_REJECTED",
  );
});
