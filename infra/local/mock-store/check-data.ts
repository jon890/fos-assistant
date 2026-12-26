// 모의 가게의 자료를 검사하는 명령이다. 어긋난 자리가 있으면 1 로 끝난다.
import { join } from "node:path";

import { checkData, staleSources } from "./check.ts";
import { DATA_DIR, readData } from "./data.ts";

const { data, problems } = readData();
if (problems.length === 0) problems.push(...checkData(data));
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
}
