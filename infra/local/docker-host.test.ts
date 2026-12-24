import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { test } from "node:test";

import "./test-slot.ts";
import {
  BROWSER_BUILD_UID,
  accountMemoryLimit,
  dockerHost,
  hermesNeedsRootImage,
  hostKind,
  slotMemory,
  userSpec,
} from "./docker-host.ts";
import { slotCapacity } from "./local-stack.ts";

const GIB = 1024 ** 3;
const PLAIN = [
  "name=apparmor",
  "name=seccomp,profile=builtin",
  "name=cgroupns",
];
const ROOTLESS = [
  "name=seccomp,profile=builtin",
  "name=rootless",
  "name=cgroupns",
];

/** 경로와 내용의 표를 파일처럼 읽는다. */
const files = (table: Record<string, string>) => (file: string) => table[file];

test("Docker 가 알려 주는 보안 옵션으로 맥, 일반 리눅스, rootless 를 구분한다", () => {
  assert.equal(hostKind("darwin", PLAIN), "mac");
  assert.equal(hostKind("linux", PLAIN), "linux");
  assert.equal(hostKind("linux", ROOTLESS), "rootless");
});

test("이름이 아니라 값에 rootless 가 든 보안 옵션은 rootless 로 보지 않는다", () => {
  assert.equal(
    hostKind("linux", ["name=seccomp,profile=/etc/rootless.json"]),
    "linux",
  );
});

test("userns-remap 을 켠 Docker 는 번호를 맞출 수 없어 까닭을 알리고 멈춘다", () => {
  assert.throws(
    () => hostKind("linux", [...PLAIN, "name=userns"]),
    /userns-remap/,
  );
});

test("맥에서는 Control Plane 과 브라우저가 쓰던 번호와 소켓 자리를 그대로 쓴다", () => {
  const host = dockerHost(
    "mac",
    { uid: 501, gid: 20 },
    "unix:///home/dev/.vm/docker.sock",
  );
  assert.equal(userSpec(host.backend), "100:101");
  assert.equal(userSpec(host.hermes), "501:20");
  assert.equal(host.browserUid, BROWSER_BUILD_UID);
  assert.equal(host.socket, "/var/run/docker.sock");
  assert.equal(hermesNeedsRootImage(host), false);
});

test("일반 리눅스에서는 모든 컨테이너가 폴더를 만든 호스트 계정의 번호로 돈다", () => {
  const host = dockerHost("linux", { uid: 1001, gid: 1002 }, "");
  assert.equal(userSpec(host.backend), "1001:1002");
  assert.equal(userSpec(host.hermes), "1001:1002");
  assert.equal(host.browserUid, 1001);
  assert.equal(host.socket, "/var/run/docker.sock");
  assert.equal(hermesNeedsRootImage(host), false);
});

test("Hermes 가 받지 못하는 큰 사용자 번호는 띄우기 전에 까닭을 알리고 멈춘다", () => {
  assert.throws(
    () => dockerHost("linux", { uid: 70000, gid: 70000 }, ""),
    /사용자 번호 70000/,
  );
});

test("rootless 에서는 호스트 계정이 0 번이라 모두 0 번으로 돌고 그 계정의 소켓을 붙인다", () => {
  const host = dockerHost(
    "rootless",
    { uid: 1001, gid: 1002 },
    "unix:///run/user/1001/docker.sock",
  );
  assert.equal(userSpec(host.backend), "0:0");
  assert.equal(userSpec(host.hermes), "0:0");
  assert.equal(host.browserUid, 0);
  assert.equal(host.socket, "/run/user/1001/docker.sock");
  assert.equal(hermesNeedsRootImage(host), true);
});

test("rootless 인데 unix 소켓이 아니면 시스템 Docker 의 소켓으로 대신하지 않고 멈춘다", () => {
  for (const endpoint of ["", "tcp://docker.example"])
    assert.throws(
      () => dockerHost("rootless", { uid: 1001, gid: 1001 }, endpoint),
      /소켓 자리/,
    );
});

test("브라우저 이미지를 빌드하는 번호는 compose 의 값과 같다", () => {
  const compose = readFileSync(
    new URL("./compose.yml", import.meta.url),
    "utf-8",
  );
  assert.match(compose, new RegExp(`BROWSER_UID: "${BROWSER_BUILD_UID}"`));
});

test("이 값들이 생기기 전에 띄운 맥 슬롯도 내리고 지울 수 있게 compose 가 맥의 값을 기본으로 쓴다", () => {
  const compose = readFileSync(
    new URL("./compose.yml", import.meta.url),
    "utf-8",
  );
  const mac = dockerHost("mac", { uid: 501, gid: 20 }, "");
  for (const [name, value] of [
    ["DOCKER_SOCKET", mac.socket],
    ["BACKEND_USER", userSpec(mac.backend)],
    ["BROWSER_UID", String(mac.backend.uid)],
    ["HERMES_UID", "${HOST_UID:-}"],
    ["HERMES_GID", "${HOST_GID:-}"],
    ["HERMES_RUN_AS_ROOT", ""],
    ["BROWSER_BASE_IMAGE", "${BROWSER_IMAGE}"],
  ]) {
    const uses = compose.split(`\${${name}`).slice(1);
    assert.ok(uses.length > 0, `${name} 을 쓰는 곳이 없다`);
    for (const rest of uses)
      assert.ok(rest.startsWith(`:-${value}}`), `${name} 의 기본값이 다르다`);
  }
});

test("계정의 메모리 상한은 위 단계에 걸린 것까지 보아 가장 작은 값을 쓴다", () => {
  const read = files({
    "/proc/self/cgroup": "0::/user.slice/user-1001.slice/session-3.scope\n",
    "/sys/fs/cgroup/user.slice/user-1001.slice/session-3.scope/memory.max":
      "max\n",
    "/sys/fs/cgroup/user.slice/user-1001.slice/memory.max": `${12 * GIB}\n`,
    "/sys/fs/cgroup/user.slice/memory.max": `${40 * GIB}\n`,
  });
  assert.equal(accountMemoryLimit(1001, read), 12 * GIB);
});

test("로그인 세션 밖에서 불러도 컨테이너가 도는 계정 자리의 상한을 본다", () => {
  const read = files({
    "/proc/self/cgroup": "0::/system.slice/job.service\n",
    "/sys/fs/cgroup/user.slice/user-1001.slice/user@1001.service/memory.max": `${8 * GIB}\n`,
  });
  assert.equal(accountMemoryLimit(1001, read), 8 * GIB);
});

test("상한이 없거나 cgroup v2 가 아니면 계정의 상한을 없는 것으로 본다", () => {
  assert.equal(accountMemoryLimit(1001, files({})), undefined);
  assert.equal(
    accountMemoryLimit(
      1001,
      files({
        "/proc/self/cgroup": "4:memory:/user.slice\n",
        "/sys/fs/cgroup/user.slice/memory.max": "max\n",
      }),
    ),
    undefined,
  );
});

test("슬롯 수는 Docker 전체 메모리와 계정의 상한 가운데 작은 값으로 정한다", () => {
  assert.equal(slotCapacity(slotMemory(32 * GIB, undefined).bytes), 10);
  const capped = slotMemory(32 * GIB, 12 * GIB);
  assert.equal(slotCapacity(capped.bytes), 4);
  assert.match(capped.source, /계정/);
  // 상한이 전체 메모리보다 크면 전체 메모리가 먼저 모자란다
  assert.equal(slotCapacity(slotMemory(8 * GIB, 12 * GIB).bytes), 2);
});
