/** 사용 사례 탭의 두 묶음을 읽는다. 응답을 읽고 실패를 다루는 일은 부르는 쪽이 맡는다. */
export function fetchUseCases(): Promise<Response> {
  return fetch("/api/use-cases", { cache: "no-store" });
}
