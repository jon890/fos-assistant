// 브라우저 이미지를 합성 망과 빈 프로필로 띄워 CDP 와 화면, 접속 제한, 자원 사용량, 브라우저 서비스를 확인하고 모두 지운다.
//
// 컨테이너를 세 번 띄운다. 열쇠 파일 없이 한 번(지금 검사와 앞 Control Plane 의 쓰임), 합성 열쇠 파일을 두고 한 번
// (서명, 열쇠 파일 지우기, 서비스만 다시 띄우기, 기록, 프로세스 수와 서비스 메모리), 같은 프로필로 다시 한 번(앞 기록이 남는지)이다.
//
// CI 의 이미지 검사와 사람이 하는 로컬 측정이 함께 쓴다. 우리 환경의 값은 받지 않는다.
// 이미지는 --backend-address, --cdp-port, --profile-dir 을 빌드 인자로 넣어 만든 것이어야 한다.
//
//   node browser-image/scripts/probe.ts --image <태그> --subnet <망> --backend-address <망 안 주소> --cdp-port <포트> \
//       --profile-dir <컨테이너 안 프로필 경로> \
//       [--url <주소> ...] [--settle 초] [--idle 초] [--shm-mb MB] [--memory-mb MB] [--pids-limit 수] [--renderer-limit 수]
//
// 출력은 JSON 줄이다. 확인이 실패하면 종료 코드 1 이다. 열어 본 화면의 글자는 내지 않고 제목과 상태 코드만 낸다.

import { spawnSync } from "node:child_process";
import { randomBytes } from "node:crypto";
import { mkdtempSync, readFileSync, rmdirSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { parseArgs } from "node:util";
import { SERVICE_HEAP_MB } from "../entrypoint.ts";
import { FIELDS } from "../service/action-log.ts";
import { loginScreenSource } from "../service/login-screen.ts";
import { pageExpression } from "../service/page-read.ts";
import { OPERATIONS } from "../service/protocol.ts";
import { logLineProblems } from "./probe-action-log.ts";
import { leaksKey } from "./probe-auth.ts";
import { CLIENT } from "./probe-chromium.ts";
import { QUIET, containerExited, docker, sleepMs } from "./probe-docker.ts";
import { DENIED } from "./probe-exposure.ts";
import { INSIDE, TABS, cgroup } from "./probe-inside.ts";
import type { InsideResults, TabsResults } from "./probe-inside.ts";
import { heapProblems } from "./probe-load.ts";
import { inSubnet, ipv4ToNumber, numberToIpv4 } from "./probe-network.ts";
import { emit } from "./probe-output.ts";
import { tabsKept } from "./probe-restart.ts";
import { SERVICE_CALL } from "./probe-service-call.ts";
import type { ServiceAnswer, ServiceResults } from "./probe-service-call.ts";
import { SECURE_WEB, WEB, siteHosts, siteUrls } from "./probe-site.ts";
import { probeTls } from "./probe-tls.ts";

export { logLineProblems } from "./probe-action-log.ts";
export { leaksKey } from "./probe-auth.ts";
export { HEAP_GROWTH_MB, heapProblems } from "./probe-load.ts";
export { inSubnet } from "./probe-network.ts";
export { tabsKept } from "./probe-restart.ts";
export { siteHosts, siteUrls } from "./probe-site.ts";

// 이미지 안의 node 로 받는 쪽이 준비됐는지 본다.
const READY =
  "const r = await fetch('http://' + process.env.PROBE_ADDRESS + ':' + process.env.PROBE_PORT + '/json/version', { signal: AbortSignal.timeout(2000) }); if (r.status !== 200) process.exit(1);";

function main(): number {
  const { values } = parseArgs({
    options: {
      image: { type: "string" },
      subnet: { type: "string" },
      "backend-address": { type: "string" },
      "cdp-port": { type: "string" },
      "profile-dir": { type: "string" },
      url: { type: "string", multiple: true, default: [] },
      // 주소마다 열고 기다리는 초
      settle: { type: "string", default: "8" },
      // 다 연 뒤 CPU 사용률을 재는 초
      idle: { type: "string", default: "10" },
      "shm-mb": { type: "string" },
      "memory-mb": { type: "string" },
      // 컨테이너의 프로세스(스레드 포함) 수 한도다. 주면 컨테이너에 걸고, 렌더러 상한만큼 탭을 연 뒤 그보다 작은지 본다
      "pids-limit": { type: "string" },
      // 이미지가 Chromium 에 주어야 하는 렌더러 상한이다. 주면 실제 인자와 같은지 보고 그만큼 다른 사이트의 탭을 연다
      "renderer-limit": { type: "string" },
    },
  });
  const { image, subnet } = values;
  const backendAddress = values["backend-address"];
  const profileDir = values["profile-dir"];
  const cdpPort = Number(values["cdp-port"]);
  if (
    !image ||
    !subnet ||
    !backendAddress ||
    !profileDir ||
    !Number.isInteger(cdpPort)
  ) {
    console.error(
      "--image, --subnet, --backend-address, --cdp-port, --profile-dir 이 필요하다",
    );
    return 2;
  }
  const settle = Number(values.settle);
  const idle = Number(values.idle);
  const pidsLimit = values["pids-limit"] ? Number(values["pids-limit"]) : null;
  const rendererLimit = values["renderer-limit"]
    ? Number(values["renderer-limit"])
    : null;
  const browserAddress = numberToIpv4(ipv4ToNumber(backendAddress) + 1);
  const peerAddress = numberToIpv4(ipv4ToNumber(backendAddress) + 2);
  const webAddress = numberToIpv4(ipv4ToNumber(backendAddress) + 3);
  if (!inSubnet(webAddress, subnet)) {
    console.error("backend address must leave three addresses in the subnet");
    return 2;
  }
  const network = "browser-probe-" + randomBytes(6).toString("hex");
  const containers: string[] = [];
  const problems: string[] = [];
  const directory = mkdtempSync(join(tmpdir(), "browser-probe-"));
  const mount = `${directory}:${profileDir}`;
  const clientEnv = [
    "-e",
    `PROBE_ADDRESS=${browserAddress}`,
    "-e",
    `PROBE_PORT=${cdpPort}`,
  ];
  // 합성 검사만 브라우저 안에서 Chromium 을 관찰한다. 서명 요청은 허용한 backend 주소를 거쳐 서비스 포트로만 보낸다.
  const internal = [
    "exec",
    "-i",
    "-e",
    "PROBE_ADDRESS=127.0.0.1",
    "-e",
    `PROBE_PORT=${cdpPort + 1}`,
  ];
  const mixed = [
    "exec",
    "-i",
    "-e",
    `PROBE_ADDRESS=${backendAddress}`,
    "-e",
    `PROBE_PORT=${cdpPort}`,
  ];
  let backend: string;
  let identifier: string;
  const limits: string[] = [];
  if (values["shm-mb"]) limits.push("--shm-size", `${values["shm-mb"]}m`);
  if (values["memory-mb"])
    limits.push(
      "--memory",
      `${values["memory-mb"]}m`,
      "--memory-swap",
      `${values["memory-mb"]}m`,
    );
  if (pidsLimit !== null) limits.push("--pids-limit", String(pidsLimit));

  // proxy 가 강제하는 격리(init, capability 없음, no-new-privileges, 재시작 없음)와 같게 띄운다.
  const tls = probeTls();
  const startBrowser = (): string => {
    const identifier = docker([
      "create",
      ...QUIET,
      "--init",
      "--network",
      network,
      "--ip",
      browserAddress,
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
    return identifier;
  };
  const stopBrowser = (identifier: string): void => {
    docker(["rm", "-f", identifier], { quiet: true });
    containers.splice(containers.indexOf(identifier), 1);
  };
  const waitCdp = (started: number): boolean => {
    while (performance.now() - started < 30_000) {
      if (
        spawnSync(
          "docker",
          [...internal, identifier, "node", "--input-type=module", "-e", READY],
          { stdio: "ignore" },
        ).status === 0
      )
        return true;
      sleepMs(500);
    }
    return false;
  };
  const inside = <Action extends keyof InsideResults>(
    identifier: string,
    action: Action,
    extra: string[] = [],
  ): InsideResults[Action] =>
    JSON.parse(
      docker([
        "exec",
        "-e",
        `PROBE_ACTION=${action}`,
        ...extra,
        identifier,
        "node",
        "-e",
        INSIDE,
      ]),
    );
  const tabs = <Action extends keyof TabsResults>(
    action: Action,
    extra: string[] = [],
  ): TabsResults[Action] =>
    JSON.parse(
      docker(
        [
          ...internal,
          "-e",
          `PROBE_ACTION=${action}`,
          ...extra,
          identifier,
          "node",
          "--input-type=module",
          "-",
        ],
        { input: TABS },
      ),
    );
  const callService = <Op extends keyof ServiceResults>(
    op: Op,
    method: string,
    mode: string,
    key: string,
    body = {},
  ): ServiceAnswer<ServiceResults[Op]> =>
    JSON.parse(
      docker(
        [
          "exec",
          "-i",
          "-e",
          `PROBE_OP=${op}`,
          "-e",
          `PROBE_METHOD=${method}`,
          "-e",
          `PROBE_MODE=${mode}`,
          "-e",
          `PROBE_KEY=${key}`,
          "-e",
          `PROBE_BODY=${JSON.stringify(body)}`,
          backend,
          "node",
          "--input-type=module",
          "-",
        ],
        { input: SERVICE_CALL },
      ),
    );
  const waitService = (
    key: string,
    ms: number,
  ): ServiceAnswer<ServiceResults["ready"]> | null => {
    const started = performance.now();
    let answer: ServiceAnswer<ServiceResults["ready"]> | null = null;
    while (performance.now() - started < ms) {
      answer = callService("ready", "GET", "signed", key);
      if (answer.status === 200 && answer.verified) return answer;
      sleepMs(500);
    }
    return answer;
  };
  // 열쇠 파일은 Control Plane 처럼 켜기 전에 프로필 폴더에 쓴다. 주인은 프로필 폴더의 주인(이미지 사용자)이다.
  const writeKey = (key: string): void => {
    const script =
      "const fs=require('fs'),p=require('path');const d=p.join(process.argv[1],'.fos-service');" +
      "fs.mkdirSync(d,{recursive:true,mode:0o700});const f=p.join(d,'key');fs.writeFileSync(f,fs.readFileSync(0),{mode:0o600});" +
      "const s=fs.statSync(process.argv[1]);fs.chownSync(d,s.uid,s.gid);fs.chownSync(f,s.uid,s.gid);";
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
        script,
        profileDir,
      ],
      { input: key },
    );
  };

  docker(["network", "create", "--subnet", subnet, network]);
  try {
    backend = docker([
      "run",
      "-d",
      ...QUIET,
      "--network",
      network,
      "--ip",
      backendAddress,
      "--entrypoint",
      "node",
      ...clientEnv,
      image,
      "-e",
      String.raw`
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
    `,
    ]);
    containers.push(backend);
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

    // 1. 열쇠 파일이 없을 때 서비스가 요청을 거절하는지 본다.
    let started = performance.now();
    identifier = startBrowser();
    if (!waitCdp(started))
      throw new Error("CDP did not answer within 30 seconds");
    emit({
      ready_seconds: Math.round((performance.now() - started) / 10) / 100,
    });
    emit({ after_start: cgroup(identifier) });
    const result = JSON.parse(
      docker(
        [
          ...internal,
          "-e",
          `PROBE_URLS=${JSON.stringify(values.url)}`,
          "-e",
          `PROBE_SETTLE=${settle}`,
          identifier,
          "node",
          "--input-type=module",
          "-",
        ],
        { input: CLIENT },
      ),
    );
    emit(result);
    const before = cgroup(identifier);
    sleepMs(idle * 1000);
    const after = cgroup(identifier);
    emit({
      after_pages: after,
      idle_cpu_percent:
        Math.round(
          ((after.cpu_usec - before.cpu_usec) / (idle * 10 ** 4)) * 10,
        ) / 10,
    });
    emit({
      backend_rejections: docker(
        [
          "exec",
          "-i",
          "-e",
          "PROBE_BACKEND=1",
          backend,
          "node",
          "--input-type=module",
          "-",
        ],
        { input: DENIED },
      ),
    });
    emit({
      rejections: docker(
        [
          "run",
          "--rm",
          "-i",
          ...QUIET,
          "--network",
          network,
          "--ip",
          peerAddress,
          "--cap-drop",
          "ALL",
          "--security-opt",
          "no-new-privileges",
          "--entrypoint",
          "node",
          ...clientEnv,
          image,
          "--input-type=module",
          "-",
        ],
        { input: DENIED },
      ).split("\n"),
    });
    const identity = result.identity;
    const brands: string[] = [
      ...identity.brands,
      ...result.pages.flatMap(
        (item: { brands: string[] | null }) => item.brands ?? [],
      ),
    ];
    if (
      identity.userAgent.includes("Headless") ||
      brands.some((brand) => brand.includes("Headless"))
    )
      problems.push("headless marker in user agent");
    if (identity.webdriver !== false)
      problems.push("navigator.webdriver is not false");
    if (!result.screenshot_bytes) problems.push("empty screenshot");
    if (!result.screencast) problems.push("no screencast frame");
    if (!result.dialog_seen) problems.push("dialog was not seen in Chromium");
    const keyless = callService(
      "ready",
      "GET",
      "signed",
      randomBytes(32).toString("base64"),
    );
    emit({ keyless_service: keyless });
    if (
      keyless.status !== 503 ||
      keyless.body?.code !== "no_key" ||
      keyless.signed
    )
      problems.push("service without key did not answer no_key");
    if (rendererLimit !== null) {
      const actual = inside(identifier, "renderer_limit");
      emit({ renderer_process_limit: actual });
      if (Number(actual) !== rendererLimit)
        problems.push(
          `renderer process limit is ${actual}, expected ${rendererLimit}`,
        );
    }
    stopBrowser(identifier);

    // 2. 열쇠 파일을 두고 띄운다(REQ9, REQ10, REQ11, REQ15).
    const cookie = randomBytes(8).toString("hex");
    const tabCount = rendererLimit ?? 8;
    const web = docker([
      "run",
      "-d",
      ...QUIET,
      "--network",
      network,
      "--ip",
      webAddress,
      ...siteHosts(tabCount).flatMap((host) => ["--network-alias", host]),
      "-e",
      `PROBE_COOKIE=${cookie}`,
      "--cap-drop",
      "ALL",
      "--security-opt",
      "no-new-privileges",
      "--entrypoint",
      "node",
      image,
      "-e",
      WEB,
    ]);
    containers.push(web);
    docker(
      [
        "exec",
        "-i",
        web,
        "node",
        "-e",
        "require('fs').writeFileSync('/tmp/probe-server.json',require('fs').readFileSync(0),{mode:0o600})",
      ],
      { input: tls.credentials },
    );
    docker(["exec", "-d", web, "node", "-e", SECURE_WEB]);
    const key = randomBytes(32).toString("base64");
    writeKey(key);
    started = performance.now();
    identifier = startBrowser();
    if (!waitCdp(started))
      throw new Error("CDP did not answer within 30 seconds with key");
    const readyAnswer = waitService(key, 15_000);
    emit({ service_ready: readyAnswer });
    if (
      readyAnswer?.status !== 200 ||
      !readyAnswer.verified ||
      readyAnswer.body?.result?.chromium !== true
    )
      problems.push("signed ready did not succeed");
    else if (
      JSON.stringify(readyAnswer.body.result.operations) !==
      JSON.stringify(Object.keys(OPERATIONS))
    )
      problems.push("ready operations differ from the source");
    const keyPresent = inside(identifier, "key_present");
    emit({ key_file_after_start: keyPresent });
    if (keyPresent !== false) problems.push("key file remains in the profile");
    const config = [
      docker(["inspect", identifier], { quiet: true }),
      docker(["image", "inspect", image], { quiet: true }),
      docker(["history", "--no-trunc", image], { quiet: true }),
    ].join("\n");
    if (leaksKey(config, Buffer.from(key, "base64")))
      problems.push("key appears in container or image metadata");
    const unsigned = callService("ready", "GET", "unsigned", key);
    const wrong = callService("startup.trim", "POST", "wrong_key", key);
    emit({ unsigned, wrong_key: wrong });
    if (
      unsigned.status !== 401 ||
      unsigned.body?.code !== "bad_auth" ||
      unsigned.signed
    )
      problems.push("unsigned request was not rejected");
    if (wrong.status !== 401 || wrong.body?.code !== "bad_auth" || wrong.signed)
      problems.push("wrong key request was not rejected");
    const trim = callService("startup.trim", "POST", "signed", key);
    emit({ startup_trim: trim });
    if (
      trim.status !== 200 ||
      !trim.verified ||
      typeof trim.body?.result?.closed !== "number"
    )
      problems.push("signed startup.trim did not succeed");
    const heapStart: number = inside(identifier, "heap_settled");
    const serviceAtStart = inside(identifier, "service");
    emit({
      service_after_start: serviceAtStart,
      processes_after_start: inside(identifier, "processes"),
      after_start_with_service: cgroup(identifier),
    });
    if (serviceAtStart === null)
      problems.push("service process was not found after start");

    const loginScript = `(${loginScreenSource})(__COMMAND__)`;
    const loginProbe = readFileSync(
      new URL("../tests/login-screen.mjs", import.meta.url),
      "utf8",
    ).replace('"__LOGIN_SCRIPT__"', () => JSON.stringify(loginScript));
    emit(
      JSON.parse(
        docker(
          [
            ...internal,
            "-e",
            `PROBE_SITE=${new URL("/", siteUrls(1)[0]).href}`,
            identifier,
            "node",
            "--input-type=module",
            "-",
          ],
          { input: loginProbe },
        ),
      ),
    );

    // 서로 다른 사이트의 탭을 렌더러 상한만큼 열고 프로세스 수와 서비스 메모리를 잰다(REQ15).
    tabs("open", ["-e", `PROBE_URLS=${JSON.stringify(siteUrls(tabCount))}`]);
    sleepMs(settle * 1000);
    const loaded = cgroup(identifier);
    const serviceLoaded = inside(identifier, "service");
    emit({
      after_site_tabs: loaded,
      processes: inside(identifier, "processes"),
      service_after_tabs: serviceLoaded,
    });
    if (serviceLoaded === null)
      problems.push("service process was not found after opening tabs");
    if (pidsLimit !== null && loaded.pids_current >= pidsLimit)
      problems.push(`pids ${loaded.pids_current} reached limit ${pidsLimit}`);

    const selectedProbe = readFileSync(
      new URL("../tests/selected-page.mjs", import.meta.url),
      "utf8",
    );
    emit(
      JSON.parse(
        docker(
          [
            "exec",
            "-i",
            "-e",
            `PROBE_PORT=${cdpPort + 1}`,
            "-e",
            `PROBE_SITE=${new URL("/", siteUrls(1)[0]).href}`,
            identifier,
            "node",
            "--input-type=module",
            "-",
          ],
          { input: selectedProbe },
        ),
      ),
    );
    // 격리된 선택자 엔진이 기존 CDP 연결에서 도는지 본다(설계 "Playwright 로 요소를 다루는 방법" 의 "이미지 PR 이 먼저 확인할 것").
    const engineProbe = readFileSync(
      new URL("../tests/engine-image.mjs", import.meta.url),
      "utf8",
    );
    emit(
      JSON.parse(
        docker(
          [
            "exec",
            "-i",
            "-e",
            `PROBE_PORT=${cdpPort + 1}`,
            "-e",
            `PROBE_SITE=${new URL("/", siteUrls(1)[0]).href}`,
            identifier,
            "node",
            "--input-type=module",
            "-",
          ],
          { input: engineProbe },
        ),
      ),
    );
    const health = docker([
      "inspect",
      "-f",
      "{{.State.Health.Status}}",
      identifier,
    ]);
    emit({ service_health: health });
    if (health !== "healthy")
      problems.push("browser service health check failed");
    const listening = inside(identifier, "listeners");
    const client = readFileSync(
      new URL("../tests/image-client.mjs", import.meta.url),
      "utf8",
    );
    const siteDisplayProbe =
      client +
      readFileSync(
        new URL("../tests/login-site-display-image.mjs", import.meta.url),
        "utf8",
      );
    const siteDisplay = JSON.parse(
      docker(
        [
          ...mixed,
          "-e",
          `PROBE_KEY=${key}`,
          identifier,
          "node",
          "--input-type=module",
          "-",
        ],
        { input: siteDisplayProbe },
      ),
    );
    if (siteDisplay.login_site_display !== true)
      problems.push("login site display did not run");
    emit(siteDisplay);
    // 읽기 식은 리눅스의 인자 하나 상한(128KiB)을 넘어 환경 변수로 넘기지 못한다
    const readingProbe =
      `const reference = ${JSON.stringify(pageExpression({ op: "read", fieldValues: true }))};\n` +
      client +
      readFileSync(
        new URL("../tests/reading-image.mjs", import.meta.url),
        "utf8",
      );
    const reading = JSON.parse(
      docker(
        [
          ...mixed,
          "-e",
          `PROBE_KEY=${key}`,
          "-e",
          `PROBE_SITE=${new URL("/", siteUrls(1)[0]).href}`,
          identifier,
          "node",
          "--input-type=module",
          "-",
        ],
        { input: readingProbe },
      ),
    );
    emit({
      large_photo_bytes: reading.large_photo_bytes,
      read_bytes: reading.read_bytes,
      password_masked: reading.password_masked,
      dialogs: reading.dialogs,
      frame_width: reading.frame_width,
      windows_closed: reading.windows_closed,
      blank_screen: reading.blank_screen,
    });
    if (
      JSON.stringify(inside(identifier, "listeners")) !==
      JSON.stringify(listening)
    )
      problems.push("연결 뒤 대기 포트가 달라졌다");
    if (!inside(identifier, "downloads"))
      problems.push("연결 전후 내려받은 파일의 위치나 내용이 달라졌다");
    const attached = callService("screen.tabs", "POST", "signed", key, {
      pluginTabs: [],
    });
    if (!attached.verified || !attached.body?.result?.currentTabId)
      throw new Error("창 목록 연결 실패: " + attached.body?.code);
    const afterAttach = inside(identifier, "service");
    emit({
      service_after_attach: afterAttach,
      processes_after_attach: inside(identifier, "processes"),
      attached: cgroup(identifier),
    });
    const rules = {
      pluginTabs: [],
      ownedSites: [],
      excludedTabIds: [],
      busyRootTabIds: { relay: [], login: [] },
    };
    const current = callService("screen.read", "POST", "signed", key, rules);
    if (!current.verified || !current.body?.result?.page?.url)
      throw new Error("화면 읽기 실패: " + current.body?.code);
    const shot = callService("screen.screenshot", "POST", "signed", key, rules);
    if (!shot.verified || !shot.body?.result?.imageBase64)
      throw new Error("화면 사진 실패: " + shot.body?.code);
    emit({
      read_site: new URL(current.body.result.documentUrl).hostname,
      screenshot_bytes: Buffer.from(shot.body.result.imageBase64, "base64")
        .length,
    });

    // 주소로 가기, 누르기, 묶음 조작, 멈춤을 합성 페이지에서 본다(스펙 REQ3). 동작마다 10번 잰 중앙값도 낸다.
    const actingProbe =
      client +
      readFileSync(
        new URL("../tests/acting-image.mjs", import.meta.url),
        "utf8",
      );
    emit(
      JSON.parse(
        docker(
          [
            ...mixed,
            "-e",
            `PROBE_KEY=${key}`,
            "-e",
            `PROBE_SITE=${new URL("/", siteUrls(1)[0]).href}`,
            identifier,
            "node",
            "--input-type=module",
            "-",
          ],
          { input: actingProbe },
        ),
      ),
    );
    // 간편인증 여는 항목 누르기를 합성 페이지에서 본다. 확인한 요소만 누르고, 승인 주소와 다른 사이트로 가는 이동과 새 창을 끊는다.
    const entryProbe =
      client +
      readFileSync(
        new URL("../tests/entry-image.mjs", import.meta.url),
        "utf8",
      );
    emit(
      JSON.parse(
        docker(
          [
            ...mixed,
            "-e",
            `PROBE_KEY=${key}`,
            "-e",
            `PROBE_SITE=${new URL("/", siteUrls(1)[0]).href}`,
            identifier,
            "node",
            "--input-type=module",
            "-",
          ],
          { input: entryProbe },
        ),
      ),
    );
    emit({
      service_after_acts: inside(identifier, "service"),
      processes_after_acts: inside(identifier, "processes"),
      after_acts: cgroup(identifier),
    });

    const tabsBefore = tabs("list");
    const cookiesBefore = tabs("cookies");
    const killed = inside(identifier, "service")!.pid;
    const reconnect =
      client +
      readFileSync(
        new URL("../tests/stream-image.mjs", import.meta.url),
        "utf8",
      ) +
      readFileSync(
        new URL("../tests/reconnect-image.mjs", import.meta.url),
        "utf8",
      );
    // 이 검사에서 만든 서비스에만 신호를 보낸다. 브라우저는 계속 실행한다.
    const reconnected = JSON.parse(
      docker(
        [
          ...mixed,
          "-e",
          `PROBE_SERVICE_PID=${killed}`,
          "-e",
          `PROBE_KEY=${key}`,
          "-e",
          `PROBE_SITE=${new URL("/", siteUrls(1)[0]).href}`,
          identifier,
          "node",
          "--input-type=module",
          "-",
        ],
        { input: reconnect },
      ),
    );
    emit(reconnected);
    const heap = inside(identifier, "heap", [
      "-e",
      `PROBE_SERVICE_PID=${killed}`,
    ]);
    emit({
      heap_live_peak_bytes: heap.live,
      heap_used_peak_bytes: heap.used,
      heap_start_bytes: heapStart,
      heap_limit_mib: SERVICE_HEAP_MB,
    });
    problems.push(...heapProblems(heap.live, heapStart));
    const restarted = waitService(key, 15_000);
    const serviceAfter = inside(identifier, "service");
    const tabsAfter = tabs("list");
    const cookiesAfter = tabs("cookies");
    emit({
      service_restart: {
        killed: killed !== null,
        answered: restarted?.status === 200,
        new_pid: serviceAfter?.pid !== killed,
      },
      tabs_before: tabsBefore.length,
      tabs_after: tabsAfter.length,
      cookies: cookiesBefore.length,
    });
    if (killed === null) problems.push("service process was not found to kill");
    if (serviceAfter === null || serviceAfter.pid === killed)
      problems.push("service did not restart as a new process");
    if (restarted?.status !== 200 || !restarted.verified)
      problems.push("service did not come back after it was killed");
    if (!tabsKept(tabsBefore, tabsAfter))
      problems.push("tabs changed after the service restarted");
    if (
      cookiesBefore.length === 0 ||
      JSON.stringify(cookiesBefore) !== JSON.stringify(cookiesAfter)
    )
      problems.push("synthetic cookie changed after the service restarted");
    if (containerExited(identifier))
      problems.push("browser container exited while the service restarted");

    // 기록에는 정한 칸만 있다(REQ11).
    const linesBefore: string[] = inside(identifier, "log");
    if (inside(identifier, "stream_leak"))
      problems.push("서비스 출력에 입력이나 확인 창 본문이 남았다");
    emit({ log_lines: linesBefore.length });
    for (const marker of [
      "probe-private-screen",
      "probe-private-query",
      "probe-private-html",
      "probe-private-text",
      "probe-private-secret",
      "probe-private-dialog",
      "probe-private-prompt-default",
      "probe-display-name",
      "probe-display-title",
      "probe-display-child",
      "probe-dialog",
      "Backspace",
      reading.image_prefix,
    ]) {
      if (linesBefore.some((line) => line.includes(marker)))
        problems.push("동작 기록에 문서 내용이 남았다");
    }
    const records = linesBefore.map((line) => JSON.parse(line));
    const handoffDialogSessions = reconnected.handoff_dialog_sessions;
    if (
      !Number.isSafeInteger(handoffDialogSessions) ||
      handoffDialogSessions < 1 ||
      records
        .filter((row) => row.op === "screen.stream")
        .map((row) => row.kind)
        .join(",") !==
        "open,stopped,".repeat(handoffDialogSessions) +
          "open,stopped,open,open,stopped"
    )
      problems.push("원격 화면의 열기와 닫기 기록이 다르다");
    if (
      !records.some(
        (row) =>
          row.op === "screen.read" &&
          row.site === new URL(siteUrls(1)[0]).hostname,
      )
    )
      problems.push("화면 읽기 기록에 사이트가 없다");
    for (const code of ["secret_visible", "too_large"]) {
      if (
        !records.some(
          (row) =>
            row.code === code && row.site === new URL(siteUrls(1)[0]).hostname,
        )
      )
        problems.push("실패 기록에 사이트가 없다: " + code);
    }
    if (
      records.some((row) => row.op === "screen.tabs" && row.caller === "screen")
    )
      problems.push("원격 화면 목록이 기록에 남았다");
    if (
      !records.some(
        (row) =>
          row.op === "screen.act" &&
          row.steps === 5 &&
          row.site === new URL(siteUrls(1)[0]).hostname,
      )
    )
      problems.push("조작 기록에 단계 수와 사이트가 없다");
    if (
      !records.some(
        (row) =>
          row.op === "screen.entry" &&
          row.steps === 1 &&
          row.site === new URL(siteUrls(1)[0]).hostname,
      ) ||
      !records.some((row) => row.op === "screen.entry" && row.steps === 0)
    )
      problems.push("여는 항목 기록에 누른 수와 사이트가 없다");
    if (
      !records.some(
        (row) =>
          row.op === "screen.navigate" &&
          ["page_unreachable", "navigation_retryable"].includes(row.code ?? ""),
      )
    )
      problems.push("닿지 못한 주소로 가기의 기록이 없다");
    problems.push(...logLineProblems(linesBefore, FIELDS));
    if (!linesBefore.some((line) => line.includes('"op":"startup.trim"')))
      problems.push("startup.trim was not logged");
    stopBrowser(identifier);

    // 3. 같은 프로필로 다시 띄워도 앞 기록이 남는다(REQ11).
    const nextKey = randomBytes(32).toString("base64");
    writeKey(nextKey);
    started = performance.now();
    identifier = startBrowser();
    if (!waitCdp(started))
      throw new Error("CDP did not answer within 30 seconds after restart");
    if (waitService(nextKey, 15_000)?.status !== 200)
      problems.push("signed ready did not succeed after container restart");
    // 켠 직후의 첫 주소로 가기와 읽기가 성공하는지 본다. 이 서비스는 아직 화면 동작을 받은 적이 없다(설계 DECISION23).
    const startupProbe =
      client +
      readFileSync(
        new URL("../tests/startup-image.mjs", import.meta.url),
        "utf8",
      );
    emit(
      JSON.parse(
        docker(
          [
            ...mixed,
            "-e",
            `PROBE_KEY=${nextKey}`,
            "-e",
            `PROBE_SITE=${new URL("/", siteUrls(1)[0]).href}`,
            identifier,
            "node",
            "--input-type=module",
            "-",
          ],
          { input: startupProbe },
        ),
      ),
    );
    const crashProbe =
      client +
      readFileSync(
        new URL("../tests/crash-image.mjs", import.meta.url),
        "utf8",
      );
    emit(
      JSON.parse(
        docker(
          [
            ...mixed,
            "-e",
            `PROBE_KEY=${nextKey}`,
            "-e",
            `PROBE_SITE=${new URL("/", siteUrls(1)[0]).href}`,
            identifier,
            "node",
            "--input-type=module",
            "-",
          ],
          { input: crashProbe },
        ),
      ),
    );
    const linesAfter: string[] = inside(identifier, "log");
    emit({ log_lines_after_restart: linesAfter.length });
    if (
      !linesBefore.every((line) => linesAfter.includes(line)) ||
      linesAfter.length <= linesBefore.length
    )
      problems.push("log lines were lost across container restart");

    if (problems.length) {
      emit({ problems });
      return 1;
    }
    return 0;
  } finally {
    tls.cleanup();
    for (const identifier of [...containers])
      docker(["rm", "-f", identifier], { quiet: true });
    // 이미지 사용자 소유로 남은 프로필 파일은 호스트 사용자가 지우지 못할 수 있어 컨테이너 안에서 지운다.
    // 폴더 자체도 호스트 사용자에게 돌려준다. Linux 의 /tmp 는 sticky 라 주인만 폴더를 지울 수 있다.
    const mountBack = [
      "run",
      "--rm",
      ...QUIET,
      "--user",
      "0",
      "-v",
      `${directory}:${profileDir}`,
    ];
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
    try {
      rmdirSync(directory);
    } finally {
      docker(["network", "rm", network]);
    }
  }
}

if (import.meta.main) process.exitCode = main();
