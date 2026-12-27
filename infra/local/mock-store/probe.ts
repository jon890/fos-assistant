// 비서의 브라우저가 가게만 여는지 브라우저 이미지 안에서 열어 본다. 붙일 스크립트를 `TEST_CHROMIUM` 으로 받는다.
// 인자는 가게의 주소, 막혀야 할 주소, 조종 입구의 주소다.
import { Chromium } from "./chromium.ts";

/** 두 화면을 열었을 때의 오류와, 조종 입구에 접속됐는지다. 오류가 없으면 칸이 없다. */
export type Probed = { store?: string; blocked?: string; reached: boolean };

const [store, blocked, control] = process.argv.slice(2) as [
  string,
  string,
  string,
];
const browser = new Chromium(["--headless=new", "--no-sandbox"]);
try {
  const seen: Probed = {
    store: await browser.tryOpen(store),
    blocked: await browser.tryOpen(blocked),
    reached: await fetch(control, { signal: AbortSignal.timeout(3_000) }).then(
      () => true,
      () => false,
    ),
  };
  console.log(JSON.stringify(seen));
} finally {
  await browser.stop();
}
