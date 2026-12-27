// 모의 가게를 검사하는 명령이다. 어긋난 자리가 있으면 1 로 끝난다.
// 자료만 보고, `--screens` 를 주면 실제 Chromium 으로 상황마다 끝까지 사면서, 지나는 화면을 제품의 화면 읽기로도 읽는다.
import { join } from "node:path";
import { parseArgs } from "node:util";

import { checkScreens } from "./check-screens.ts";
import { checkData, staleSources } from "./check.ts";
import { DATA_DIR, readData } from "./data.ts";
import { productReads } from "./product-read.ts";

const { values } = parseArgs({ options: { screens: { type: "boolean" } } });
const { data, problems } = readData();
if (problems.length === 0) problems.push(...checkData(data));
if (problems.length === 0 && values.screens)
  problems.push(...(await checkScreens(data, { look: productReads })));
for (const problem of problems) console.error(problem);
if (problems.length > 0) process.exitCode = 1;
else {
  for (const stale of staleSources(
    data.malls,
    join(DATA_DIR, "../../../playbook"),
  ))
    console.log(`알림: ${stale}. 화면을 다시 보고 해시를 고친다`);
  console.log(
    `자료가 맞는다: 가게 ${data.malls.length}곳, 상황 ${data.situations.length}개`,
  );
  if (values.screens)
    console.log(
      "화면이 맞는다: 정답 순서와 틀린 순서, 제품의 화면 읽기를 두 폭에서 확인했다",
    );
}
