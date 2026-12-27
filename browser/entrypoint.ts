// 가상 디스플레이에 Chromium 을 headless 없이 띄우고 브라우저 서비스를 띄운다.
//
// 가상 디스플레이나 Chromium 이 끝나면 모두 멈춘다.
// 브라우저 서비스는 이 규칙에서 빼고 따로 다시 띄운다. 10분 안에 3번 죽으면 SERVICE_FAILED 로 끝난다.
// 서비스의 열쇠 파일은 Chromium 을 띄우기 전에 읽고 지운다. 결정과 근거는 docs/features/browser/browser-service/design.md 가 갖는다.
// headless 로 되돌리는 설정은 두지 않는다(ADR-20261207 / browser-image-headful).
// 이미지의 node 가 타입 제거로 바로 실행한다. 그래서 enum 처럼 타입 제거로 지울 수 없는 문법을 쓰지 않는다.
// 이 파일은 시작과 끄기의 순서만 갖는다. 역할마다의 코드는 entrypoint/ 폴더가 갖는다.

import {
  type Child,
  type NamedChild,
  stopChildren,
} from "./entrypoint/child.ts";
import {
  cdpMissing,
  chromiumCommand,
  stopChromium,
} from "./entrypoint/chromium.ts";
import { type EntrypointHost, nodeHost } from "./entrypoint/host.ts";
import {
  clearSingletons,
  preferKorean,
  readServiceKey,
  removeOldLogs,
} from "./entrypoint/profile.ts";
import { serviceCommand, ServiceSupervisor } from "./entrypoint/supervisor.ts";
import { prepareFiles } from "./service/act/files.ts";

// 다른 컨테이너가 이 프로필을 쓰고 있어 시작하지 않았다.
const PROFILE_BUSY = 75;
// 가상 디스플레이가 정한 시간 안에 준비되지 않았다.
const DISPLAY_FAILED = 70;
// 브라우저 서비스가 10분 안에 3번 죽어 다시 띄우기를 멈췄다. Control Plane 이 이 종료 코드를 보고 줄을 FAILED 로 둔다.
const SERVICE_FAILED = 76;
// Chromium 은 떴는데 CDP 포트를 열지 못했다. Control Plane 은 켜는 중에 끝난 컨테이너를 지우고, 다음에 쓸 때 새로 만든다.
const CDP_FAILED = 77;

function requiredEnv(env: NodeJS.ProcessEnv, name: string): string {
  const value = env[name];
  if (value === undefined) throw new Error(`환경 변수 ${name} 이 없다`);
  return value;
}

export async function main(host: EntrypointHost = nodeHost): Promise<number> {
  process.umask(0o077);
  // 프로필 경로는 우리 환경 값이라 이미지가 빌드 인자로 받아 넘긴다
  const profile = requiredEnv(host.env, "BROWSER_PROFILE_DIR");
  if (host.holdProfile(profile) === null) {
    console.error("browser profile is used by another container");
    return PROFILE_BUSY;
  }
  clearSingletons(profile);
  // 새 프로필에도 설정 파일을 만들므로, 언어를 정하는 preferKorean 보다 먼저 부른다
  prepareFiles(profile);
  preferKorean(profile);
  // 열쇠 파일은 Chromium 이 뜨기 전에 지운다. 그 뒤 열쇠는 이 프로세스와 서비스의 메모리에만 있다
  const serviceKey = readServiceKey(profile);
  removeOldLogs(profile);
  // 옮기기 전 Python 의 int() 처럼 빈 값과 숫자가 아닌 값은 거절한다. Number("") 는 0 이라 따로 본다
  const portText = requiredEnv(host.env, "BROWSER_CDP_PORT").trim();
  if (!/^\d+$/.test(portText))
    throw new Error("BROWSER_CDP_PORT 가 정수가 아니다");
  const port = Number(portText);
  const named: NamedChild[] = [];
  let chromium: Child | null = null;
  let supervisor: ServiceSupervisor | null = null;
  let stopping = false;
  let ended = false;
  let stopRequested = () => {};
  const stopSignal = new Promise<void>((resolve) => {
    stopRequested = resolve;
  });
  host.onStopSignal(() => {
    stopping = true;
    stopRequested();
  });
  try {
    const { child: displayChild, display } = await host.startDisplay();
    named.push(["xvfb", displayChild]);
    if (display === null) {
      console.error("virtual display did not start");
      return DISPLAY_FAILED;
    }
    // 가상 디스플레이를 기다리는 동안 끄라는 신호가 왔으면 Chromium 을 띄우지 않는다
    if (stopping) return 0;
    chromium = host.spawn(chromiumCommand(profile, port), {
      env: { ...host.env, DISPLAY: display },
      stdio: ["ignore", "ignore", "ignore"],
    });
    named.push(["chromium", chromium]);
    const backend = requiredEnv(host.env, "BROWSER_BACKEND_ADDRESS");
    supervisor = new ServiceSupervisor(
      host,
      serviceCommand(port, backend),
      serviceKey,
      port + 2,
    );
    let serviceFailed = false;
    let cdpFailed = false;
    await Promise.race([
      stopSignal,
      ...named.map(([, child]) => child.exited),
      supervisor.failed.then(() => {
        serviceFailed = true;
      }),
      // Chromium 은 CDP 포트를 열지 못해도 끝나지 않고 다시 열어 보지도 않는다
      cdpMissing(host, port + 1, () => ended).then(() => {
        cdpFailed = true;
      }),
    ]);
    if (stopping) return 0;
    if (serviceFailed) return SERVICE_FAILED;
    if (cdpFailed) {
      console.error("browser cdp port did not open");
      return CDP_FAILED;
    }
    // 끝난 자식의 이름과 종료 코드만 남긴다. Chrome 출력은 남기지 않는다
    for (const [name, child] of named) {
      if (child.exitCode !== null)
        console.error(`browser child exited: ${name} code=${child.exitCode}`);
    }
    return (
      named
        .map(([, child]) => child.exitCode)
        .find((code) => code !== null && code !== 0) ?? 0
    );
  } finally {
    ended = true;
    // Chromium 을 먼저 끄고, 서비스, 나머지 순서로 끈다
    if (chromium !== null)
      await stopChromium(chromium, () => host.closeChromium(port + 1));
    await supervisor?.stop();
    await stopChildren(named.filter(([name]) => name !== "chromium"));
  }
}

if (import.meta.main) {
  // 옮기기 전 Python 스크립트와 같게, 신호로 끝난 자식의 음수 코드는 하위 8비트로 내보낸다(-9 는 247)
  process.exitCode = (await main()) & 0xff;
}
