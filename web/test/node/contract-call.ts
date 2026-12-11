import { contractPath } from "../../src/lib/control-plane-contract.ts";

type Fake = (
  path: string,
  init?: { method: string; body?: unknown; headers?: Record<string, string> },
) => Promise<unknown>;

/**
 * 라우트가 부르는 `callContract` 를 계약 경로 틀을 실제 주소로 바꾼 `callControlPlane` 대역 호출로 옮긴다.
 * 본문 없는 GET 은 예전처럼 주소만 넘기고, 그 밖은 메서드와 있으면 본문과 머리글을 넘긴다. 테스트는 그대로 주소, 메서드, 본문을 본다.
 */
export function contractCalls(fake: Fake) {
  return {
    callControlPlane: fake,
    callContract: (
      method: string,
      template: string,
      options?: {
        params?: Record<string, string | number>;
        query?: Record<string, string | undefined>;
        body?: unknown;
        headers?: Record<string, string>;
      },
    ) => {
      const path = contractPath(
        template as Parameters<typeof contractPath>[0],
        options,
      );
      const upper = method.toUpperCase();
      if (
        upper === "GET" &&
        options?.body === undefined &&
        options?.headers === undefined
      )
        return fake(path);
      return fake(path, {
        method: upper,
        ...(options?.body === undefined ? {} : { body: options.body }),
        ...(options?.headers === undefined ? {} : { headers: options.headers }),
      });
    },
  };
}
