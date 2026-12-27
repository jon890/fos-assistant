// tests/ 의 이미지 검사 파일을 브라우저 컨테이너 안에서 돌린다.

import { readFileSync } from "node:fs";
import { runModule } from "./probe-docker.ts";
import { SITE_URL } from "./probe-site.ts";
import type { Browser } from "./probe-stage.ts";

export function testSource(name: string): string {
  return readFileSync(
    new URL(`../tests/image/${name}`, import.meta.url),
    "utf8",
  );
}

/** 서비스를 부르는 검사 파일들을 손님(image-client.mjs) 뒤에 이어 한 모듈로 돌리고 그 출력을 돌려준다. */
export function runServiceCheck(
  browser: Browser,
  key: string,
  names: string[],
  {
    before = "",
    env = {},
  }: { before?: string; env?: { PROBE_SERVICE_PID?: number } } = {},
) {
  return JSON.parse(
    runModule(
      browser.identifier,
      {
        ...browser.serviceEnv,
        ...env,
        PROBE_KEY: key,
        PROBE_SITE: SITE_URL,
      },
      before + ["image-client.mjs", ...names].map(testSource).join(""),
    ),
  );
}
