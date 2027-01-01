// 합성 회귀 슬롯은 일반 local-stack.ts 나 사용자 계정 설정을 불러오지 않는다.
import { resolve } from "node:path";
import { DisposableClaims } from "./disposable-claims.ts";

try {
  const [command, flag, generation, ...extra] = process.argv.slice(2);
  if (!generation || flag !== "--generation" || extra.length !== 0)
    throw new Error(
      "사용법: disposable-slot.ts claim|inspect --generation <UUID>",
    );
  const claims = new DisposableClaims();
  const result =
    command === "claim"
      ? claims.claim(generation, resolve(import.meta.dirname, "../../.."))
      : command === "inspect"
        ? claims.inspect(generation)
        : undefined;
  // 정확한 시작과 정리의 증거를 갖춘 경로가 들어오기 전에는 이름을 얻어도 실행하거나 지울 수 없다.
  if (!result) throw new Error("합성 스택 기동·시작·정리는 아직 열리지 않았다");
  console.log(JSON.stringify(result));
} catch {
  // 경로나 인증 내용을 출력하지 않는다. 읽지 못한 기록도 새 예약으로 바꾸지 않는다.
  console.error("합성 검증 세대의 요청을 시작하거나 확인하지 못했다");
  process.exitCode = 2;
}
