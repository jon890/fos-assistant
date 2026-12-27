// 합성 페이지에서 로그인 화면 계산, 요소 고르기, 읽기, 누르기가 실제 Chromium 으로 도는지 확인한다.

import { loginScreenSource } from "../service/login/login-screen.ts";
import { pageExpression } from "../service/page/page-read.ts";
import { runModule } from "./probe-docker.ts";
import { runServiceCheck, testSource } from "./probe-image-check.ts";
import { cgroup, inside } from "./probe-inside.ts";
import { emit } from "./probe-output.ts";
import { callService } from "./probe-service-call.ts";
import { SITE_URL } from "./probe-site.ts";
import type { Browser } from "./probe-stage.ts";

/** 로그인 화면 계산을 서비스 없이 Chromium 에서 바로 돌린다. */
export function checkLoginScreen(browser: Browser): void {
  const script = `(${loginScreenSource})(__COMMAND__)`;
  const source = testSource("login-screen.mjs").replace(
    '"__LOGIN_SCRIPT__"',
    () => JSON.stringify(script),
  );
  emit(
    JSON.parse(
      runModule(
        browser.identifier,
        { ...browser.chromiumEnv, PROBE_SITE: SITE_URL },
        source,
      ),
    ),
  );
}

/** 고른 화면을 찾는 일과, 격리된 선택자 엔진이 기존 CDP 연결에서 도는지 본다(설계 "Playwright 로 요소를 다루는 방법" 의 "이미지 PR 이 먼저 확인할 것"). */
export function checkSelection(browser: Browser): void {
  const env = {
    PROBE_PORT: browser.chromiumEnv.PROBE_PORT,
    PROBE_SITE: SITE_URL,
  };
  for (const name of ["selected-page.mjs", "engine-image.mjs"])
    emit(JSON.parse(runModule(browser.identifier, env, testSource(name))));
}

/** 서비스로 로그인 표시와 화면을 읽고, 그 연결이 포트와 내려받기를 바꾸지 않는지 본다. imagePrefix 는 기록에 남으면 안 되는 사진의 앞부분이다. */
export function checkReading(
  browser: Browser,
  key: string,
): { problems: string[]; imagePrefix: string } {
  const problems: string[] = [];
  const listening = inside(browser, "listeners");
  const siteDisplay = runServiceCheck(browser, key, [
    "login-site-display-image.mjs",
  ]);
  if (siteDisplay.login_site_display !== true)
    problems.push("login site display did not run");
  emit(siteDisplay);
  // 읽기 식은 리눅스의 인자 하나 상한(128KiB)을 넘어 환경 변수로 넘기지 못한다
  const reference = pageExpression({ op: "read", fieldValues: true });
  const reading = runServiceCheck(browser, key, ["reading-image.mjs"], {
    before: `const reference = ${JSON.stringify(reference)};\n`,
  });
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
    JSON.stringify(inside(browser, "listeners")) !== JSON.stringify(listening)
  )
    problems.push("연결 뒤 대기 포트가 달라졌다");
  if (!inside(browser, "downloads"))
    problems.push("연결 전후 내려받은 파일의 위치나 내용이 달라졌다");
  return { problems, imagePrefix: reading.image_prefix };
}

/** backend 자리에서 창 목록에 연결해 화면을 읽고 사진을 찍는다. 하나라도 실패하면 오류로 멈춘다. */
export function checkBackendCalls(browser: Browser, key: string): void {
  const attached = callService(browser, "screen.tabs", "POST", "signed", key, {
    pluginTabs: [],
  });
  if (!attached.verified || !attached.body?.result?.currentTabId)
    throw new Error("창 목록 연결 실패: " + attached.body?.code);
  emit({
    service_after_attach: inside(browser, "service"),
    processes_after_attach: inside(browser, "processes"),
    attached: cgroup(browser),
  });
  const rules = {
    pluginTabs: [],
    ownedSites: [],
    excludedTabIds: [],
    busyRootTabIds: { relay: [], login: [] },
  };
  const current = callService(
    browser,
    "screen.read",
    "POST",
    "signed",
    key,
    rules,
  );
  if (!current.verified || !current.body?.result?.page?.url)
    throw new Error("화면 읽기 실패: " + current.body?.code);
  const shot = callService(
    browser,
    "screen.screenshot",
    "POST",
    "signed",
    key,
    rules,
  );
  if (!shot.verified || !shot.body?.result?.imageBase64)
    throw new Error("화면 사진 실패: " + shot.body?.code);
  emit({
    read_site: new URL(current.body.result.documentUrl).hostname,
    screenshot_bytes: Buffer.from(shot.body.result.imageBase64, "base64")
      .length,
  });
}

export function checkActing(browser: Browser, key: string): void {
  // 주소로 가기, 누르기, 묶음 조작, 멈춤을 합성 페이지에서 본다(스펙 REQ3). 동작마다 10번 잰 중앙값도 낸다.
  emit(runServiceCheck(browser, key, ["acting-image.mjs"]));
  // 간편인증 여는 항목 누르기를 합성 페이지에서 본다. 확인한 요소만 누르고, 승인 주소와 다른 사이트로 가는 이동과 새 창을 끊는다.
  emit(runServiceCheck(browser, key, ["entry-image.mjs"]));
  emit({
    service_after_acts: inside(browser, "service"),
    processes_after_acts: inside(browser, "processes"),
    after_acts: cgroup(browser),
  });
}

/** 켠 직후의 첫 주소로 가기와 읽기가 성공하고(설계 DECISION23), 멎은 탭에서 되살아나는지 본다. 아직 화면 동작을 받은 적이 없는 서비스에 부른다. */
export function checkFirstCalls(browser: Browser, key: string): void {
  emit(runServiceCheck(browser, key, ["startup-image.mjs"]));
  emit(runServiceCheck(browser, key, ["crash-image.mjs"]));
}
