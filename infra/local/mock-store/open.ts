// 모의 가게를 띄우고, 그 가게만 열 수 있는 브라우저 창으로 보인다. Ctrl+C 를 누르면 둘 다 꺼진다.
// 사용법: node infra/local/mock-store/open.ts [상황]
import { checkData } from "./check.ts";
import { Chromium } from "./chromium.ts";
import { readData } from "./data.ts";
import { at } from "./screens.ts";
import { MockStore } from "./server.ts";

const { data, problems } = readData();
if (problems.length === 0) problems.push(...checkData(data));
const situation = process.argv[2] ?? "plain";
if (!data.situations.some((one) => one.id === situation))
  problems.push(
    `없는 상황이다: ${situation}. ${data.situations.map((one) => one.id).join(", ")} 가운데 고른다`,
  );
if (problems.length > 0) {
  for (const problem of problems) console.error(problem);
  process.exit(1);
}

let stopping = false;
let browser: Chromium | undefined;
// 터미널을 닫으면 SIGHUP 이 온다. 브라우저가 뜨는 중에 와도 다 뜬 뒤에 끈다
for (const signal of ["SIGINT", "SIGTERM", "SIGHUP"] as const)
  process.on(signal, () => {
    stopping = true;
    void browser?.stop();
  });
const shop = await MockStore.start(data, situation);
try {
  browser = await Chromium.start(shop);
  if (stopping) throw new Error("뜨는 중에 멈췄다");
  await browser.send("Target.createTarget", { url: at("market", "/") });
  console.log(`상황: ${situation}`);
  console.log(`조종 입구: http://127.0.0.1:${shop.controlPort}`);
  console.log("Ctrl+C 를 누르면 끝난다.");
  await browser.closed;
} catch (error) {
  if (!stopping) throw error;
} finally {
  await browser?.stop();
  shop.stop();
}
