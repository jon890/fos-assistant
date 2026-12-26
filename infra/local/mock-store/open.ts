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

const shop = await MockStore.start(data, situation);
let browser: Chromium | undefined;
const stop = async () => {
  await browser?.stop();
  shop.stop();
};
for (const signal of ["SIGINT", "SIGTERM"] as const)
  process.once(signal, () => void stop());
try {
  browser = await Chromium.start(shop);
  await browser.send("Target.createTarget", { url: at("market", "/") });
  console.log(`상황: ${situation}`);
  console.log(`조종 입구: http://127.0.0.1:${shop.controlPort}`);
  console.log("Ctrl+C 를 누르면 끝난다.");
  await browser.closed;
} finally {
  await stop();
}
