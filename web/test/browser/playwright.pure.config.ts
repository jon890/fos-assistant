import { join } from "node:path";
import { tmpdir } from "node:os";
import playwright from "../../node_modules/@playwright/test/index.js";
import { BOTH_WIDTHS } from "./shard-files.ts";

const { defineConfig } = playwright;

/**
 * 서버를 부르지 않는 spec 만 웹 빌드와 Control Plane 없이 돌린다(`pnpm test:browser:pure`).
 * PR CI 의 `browser-pure` job 이 이 설정을 쓴다. 목록에 넣는 기준은 test/browser/README.md 의 「서버 없는 spec」 이 갖는다.
 * baseURL 과 webServer 를 두지 않아, 목록의 spec 이 상대 주소로 이동하거나 `page.request` 를 부르면 실패한다.
 * 같은 spec 은 전체 설정(playwright.config.ts)의 shard 에서도 돈다.
 */
export const PURE_SPECS = [
  "page-read-script.spec.ts",
  "payment-keypad.spec.ts",
  "login-form-script.spec.ts",
  "login-keep-dialog.spec.ts",
  "login-keep-script.spec.ts",
  "login-screen-script.spec.ts",
  "provider-targets.spec.ts",
];

export default defineConfig({
  testDir: ".",
  testMatch: PURE_SPECS,
  // 공유 서버 상태가 없어 나란히 돌려도 된다.
  fullyParallel: true,
  retries: 0,
  forbidOnly: Boolean(process.env.CI),
  reporter: "list",
  outputDir: join(
    tmpdir(),
    `fos-assistant-playwright-pure-results-${process.pid}`,
  ),
  use: {
    trace: "retain-on-failure",
    reducedMotion: "reduce",
    timezoneId: "Asia/Seoul",
  },
  projects: [
    {
      // 전체 설정과 같이 `@both` 를 단 테스트만 휴대폰 폭에서도 돈다.
      name: "mobile",
      grep: BOTH_WIDTHS,
      use: { viewport: { width: 390, height: 844 } },
    },
    {
      name: "desktop",
      use: { viewport: { width: 1280, height: 900 } },
    },
  ],
});
