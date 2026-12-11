// Control Plane 이 탭에서 돌리는 읽기 식 리소스를 이미지의 원본에서 만든다.
// 원본은 browser-image/service/page-read.ts(식)와 read-values.ts(상한과 금융 도메인)다. 화면 조작(BrowserPageActs)은 아직
// Control Plane 이 이 식으로 요소 하나를 다루므로, 같은 식을 backend 리소스로 둔다. 요소 명령 자리는 __COMMAND__ 로, 금융 도메인 자리는
// __FINANCIAL_DOMAINS__ 로 남긴다. 사이트 이름은 backend 의 financial-domains.json 한 곳에만 두기 때문이다(docs/code-rules/rule-65.md).
// 인자 없이 돌리면 리소스를 다시 쓰고, test/repo/browser-read-values.test.ts 가 커밋된 리소스와 바이트로 대조한다.
//
// cwd: 저장소 root
//   node scripts/dev/generate-page-read.ts
import { writeFileSync } from "node:fs";
import { pageExpression } from "../../browser-image/service/page-read.ts";
import { financialDomains } from "../../browser-image/service/read-values.ts";

export const RESOURCE = new URL(
  "../../backend/core/src/main/resources/browser/page-read.js",
  import.meta.url,
);
const MARK = { __fos_command: "__COMMAND__" };
const HEADER = [
  "// 이 파일은 browser-image/service/page-read.ts 에서 만든다. 직접 고치지 않는다.",
  "// 다시 만들기: node scripts/dev/generate-page-read.ts",
  "// 명령 자리에 null(읽기)이나 요소 하나를 다루는 명령(JSON)을, 금융 도메인 자리에 financial-domains.json 을 넣어 식으로 쓴다.",
].join("\n");

/** 리소스 파일의 내용이다. */
export function render(): string {
  const marked = JSON.stringify(MARK);
  const expression = pageExpression(MARK);
  const text =
    HEADER +
    "\n" +
    expression
      .replace(marked, "__COMMAND__")
      .replace(JSON.stringify(financialDomains), "__FINANCIAL_DOMAINS__") +
    "\n";
  // 쓰는 쪽이 첫 자리만 바꾸기도 하므로 자리는 하나씩이어야 한다
  for (const slot of ["__COMMAND__", "__FINANCIAL_DOMAINS__"]) {
    if (text.split(slot).length !== 2)
      throw new Error("읽기 식에 " + slot + " 자리가 한 번만 있어야 한다");
  }
  return text;
}

if (import.meta.main) writeFileSync(RESOURCE, render());
