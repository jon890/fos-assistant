#!/usr/bin/env node
// PR 본문에 「머지 보류:」 줄이 있으면 실패하는 검사다. 워크플로 merge-hold.yml 이 부르고,
// 브랜치 보호의 필수 검사로 걸어 GitHub 머지 버튼으로도 머지되지 않게 한다.
// 줄의 꼴은 orch 머지 큐의 HOLD_LINE 과 같다. 목록 기호와 굵은 글씨를 허용한다.
// 본문은 환경 변수 PR_BODY 로 받는다. 셸에 본문을 끼우지 않으려는 것이다.
import { pathToFileURL } from "node:url";

export const HOLD_LINE = /^\s*(?:[-*]\s+)?(?:\*\*)?머지 보류(?:\*\*)?:(?:\*\*)?\s*(.*)$/m;

// 보류 줄이 있으면 그 이유(빈 문자열일 수 있다)를, 없으면 null 을 돌려준다.
export function findHold(body) {
  const match = HOLD_LINE.exec(body ?? "");
  return match ? match[1].trim() : null;
}

if (import.meta.url === pathToFileURL(process.argv[1] ?? "").href) {
  const reason = findHold(process.env.PR_BODY);
  if (reason === null) {
    console.log("머지 보류 줄이 없다. 통과한다.");
  } else {
    console.log(`::error title=머지 보류::${reason || "(이유 없음)"}`);
    console.log("PR 본문의 「머지 보류:」 줄을 지우면 이 검사가 다시 돌아 통과한다.");
    process.exitCode = 1;
  }
}
