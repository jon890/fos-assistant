// 비서의 브라우저가 가게만 여는지 브라우저 이미지 안에서 열어 본다. 붙일 스크립트를 `TEST_CHROMIUM` 으로 받는다.
// 인자는 가게의 주소, 막혀야 할 주소, 조종 입구의 주소, 붙이지 않은 원래 Chromium 이다.
import { once } from "node:events";
import { mkdtempSync, rmSync } from "node:fs";
import { createServer } from "node:http";
import type { AddressInfo } from "node:net";
import { tmpdir } from "node:os";
import { join } from "node:path";

import { Chromium } from "./chromium.ts";

/** 화면들을 열었을 때의 오류와, 조종 입구에 접속됐는지다. 오류가 없으면 칸이 없다. */
export type Probed = {
  store?: string;
  blocked?: string;
  /** 원래 Chromium 으로 연 적이 있는 프로필에서 같은 화면을 다시 연 것이다. */
  used?: string;
  reached: boolean;
};

const HEADLESS = ["--headless=new", "--no-sandbox"];
const [store = "", blocked = "", control = "", plain] = process.argv.slice(2);

async function open(browser: Chromium, ...urls: string[]) {
  try {
    const seen: (string | undefined)[] = [];
    for (const url of urls) seen.push(await browser.tryOpen(url));
    return seen;
  } finally {
    await browser.stop();
  }
}

/** 캐시에 남는 화면을 원래 Chromium 으로 먼저 열고, 같은 프로필을 붙인 스크립트로 다시 연다. 사용자의 프로필은 쓰지 않는다. */
async function reopen(): Promise<string | undefined> {
  const server = createServer((_request, response) =>
    response
      .writeHead(200, {
        "content-type": "text/html",
        "cache-control": "max-age=3600",
      })
      .end("앞서 연 화면"),
  );
  const profile = mkdtempSync(join(tmpdir(), "mock-store-used-"));
  try {
    server.listen(0, "127.0.0.1");
    await once(server, "listening");
    const url = `http://127.0.0.1:${(server.address() as AddressInfo).port}/`;
    const [problem] = await open(
      new Chromium(["--no-proxy-server", ...HEADLESS], {
        program: plain,
        profile,
      }),
      url,
    );
    if (problem) throw new Error(`쓰던 프로필을 만들지 못했다: ${problem}`);
    return (await open(new Chromium(HEADLESS, { profile }), url))[0];
  } finally {
    server.close();
    server.closeAllConnections();
    rmSync(profile, { recursive: true, force: true, maxRetries: 10 });
  }
}

const [opened, stopped] = await open(new Chromium(HEADLESS), store, blocked);
const seen: Probed = {
  store: opened,
  blocked: stopped,
  used: await reopen(),
  reached: await fetch(control, { signal: AbortSignal.timeout(3_000) }).then(
    () => true,
    () => false,
  ),
};
console.log(JSON.stringify(seen));
