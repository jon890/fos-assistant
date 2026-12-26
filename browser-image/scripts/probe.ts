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
// 여기에는 받는 값과 확인의 순서만 둔다. 확인마다 무엇을 보고 언제 실패인지는 주제별 probe-*.ts 가 갖고, 문제를 글로 돌려준다.
// 더 돌 수 없는 실패는 오류로 던져 바로 멈춘다.
//
// 출력은 JSON 줄이다. 확인이 실패하면 종료 코드 1 이다. 열어 본 화면의 글자는 내지 않고 제목과 상태 코드만 낸다.

import { parseArgs } from "node:util";
import { checkActionLog, checkLogKept } from "./probe-action-log.ts";
import {
  checkAuth,
  checkAuthAfterRestart,
  checkWithoutKey,
} from "./probe-auth.ts";
import { checkChromium } from "./probe-chromium.ts";
import { checkExposure } from "./probe-exposure.ts";
import { cgroup } from "./probe-inside.ts";
import {
  checkRendererLimit,
  checkSiteTabs,
  checkStartLoad,
} from "./probe-load.ts";
import { inSubnet, ipv4ToNumber, numberToIpv4 } from "./probe-network.ts";
import { emit } from "./probe-output.ts";
import {
  checkActing,
  checkBackendCalls,
  checkFirstCalls,
  checkLoginScreen,
  checkReading,
  checkSelection,
} from "./probe-pages.ts";
import { checkHealth, checkServiceRestart } from "./probe-restart.ts";
import { startSite } from "./probe-site.ts";
import { withStage } from "./probe-stage.ts";
import type { Stage, StageOptions } from "./probe-stage.ts";

export { logLineProblems } from "./probe-action-log.ts";
export { leaksKey } from "./probe-auth.ts";
export { HEAP_GROWTH_MB, heapProblems } from "./probe-load.ts";
export { inSubnet } from "./probe-network.ts";
export { tabsKept } from "./probe-restart.ts";
export { siteHosts, siteUrls } from "./probe-site.ts";

interface ProbeOptions extends StageOptions {
  urls: string[];
  settle: number;
  idle: number;
  rendererLimit: number | null;
}

/** 명령줄 인자를 읽는다. 쓸 수 없으면 까닭을 글로 돌려준다. */
function readOptions(): ProbeOptions | string {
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
  const backend = values["backend-address"];
  const profileDir = values["profile-dir"];
  const cdpPort = Number(values["cdp-port"]);
  if (
    !image ||
    !subnet ||
    !backend ||
    !profileDir ||
    !Number.isInteger(cdpPort)
  )
    return "--image, --subnet, --backend-address, --cdp-port, --profile-dir 이 필요하다";
  const after = (step: number) => numberToIpv4(ipv4ToNumber(backend) + step);
  const addresses = {
    backend,
    browser: after(1),
    peer: after(2),
    web: after(3),
  };
  if (!inSubnet(addresses.web, subnet))
    return "backend address must leave three addresses in the subnet";
  return {
    image,
    subnet,
    profileDir,
    cdpPort,
    addresses,
    shmMb: values["shm-mb"],
    memoryMb: values["memory-mb"],
    pidsLimit: values["pids-limit"] ? Number(values["pids-limit"]) : null,
    rendererLimit: values["renderer-limit"]
      ? Number(values["renderer-limit"])
      : null,
    urls: values.url,
    settle: Number(values.settle),
    idle: Number(values.idle),
  };
}

/** 열쇠 파일이 없을 때다. 서비스는 요청을 거절한다. */
function probeWithoutKey(stage: Stage, options: ProbeOptions): string[] {
  const { rendererLimit } = options;
  const browser = stage.startBrowser();
  emit({ ready_seconds: Math.round(browser.readyMs / 10) / 100 });
  emit({ after_start: cgroup(browser) });
  const problems = checkChromium(browser, options);
  checkExposure(stage);
  problems.push(...checkWithoutKey(browser));
  if (rendererLimit !== null)
    problems.push(...checkRendererLimit(browser, rendererLimit));
  stage.stopBrowser(browser);
  return problems;
}

/** 열쇠 파일을 두고 띄운다(REQ9, REQ10, REQ11, REQ15). lines 는 이 컨테이너가 남긴 동작 기록이다. */
function probeWithKey(
  stage: Stage,
  { rendererLimit, settle, pidsLimit }: ProbeOptions,
): { problems: string[]; lines: string[] } {
  const count = rendererLimit ?? 8;
  startSite(stage, count);
  const key = stage.writeKey();
  const browser = stage.startBrowser(" with key");
  const problems = checkAuth(browser, stage.image, key);
  const start = checkStartLoad(browser);
  problems.push(...start.problems);
  checkLoginScreen(browser);
  problems.push(...checkSiteTabs(browser, { count, settle, pidsLimit }));
  checkSelection(browser);
  problems.push(...checkHealth(browser));
  const reading = checkReading(browser, key);
  problems.push(...reading.problems);
  checkBackendCalls(browser, key);
  checkActing(browser, key);
  const restart = checkServiceRestart(browser, key, start.heapStart);
  problems.push(...restart.problems);
  const log = checkActionLog(browser, {
    imagePrefix: reading.imagePrefix,
    handoffDialogSessions: restart.handoffDialogSessions,
  });
  problems.push(...log.problems);
  stage.stopBrowser(browser);
  return { problems, lines: log.lines };
}

/** 같은 프로필로 다시 띄워도 앞 기록이 남는다(REQ11). */
function probeSameProfile(stage: Stage, lines: string[]): string[] {
  const key = stage.writeKey();
  const browser = stage.startBrowser(" after restart");
  const problems = checkAuthAfterRestart(browser, key);
  checkFirstCalls(browser, key);
  problems.push(...checkLogKept(browser, lines));
  return problems;
}

function main(): number {
  const options = readOptions();
  if (typeof options === "string") {
    console.error(options);
    return 2;
  }
  return withStage(options, (stage) => {
    const problems = probeWithoutKey(stage, options);
    const withKey = probeWithKey(stage, options);
    problems.push(
      ...withKey.problems,
      ...probeSameProfile(stage, withKey.lines),
    );
    if (problems.length) {
      emit({ problems });
      return 1;
    }
    return 0;
  });
}

if (import.meta.main) process.exitCode = main();
