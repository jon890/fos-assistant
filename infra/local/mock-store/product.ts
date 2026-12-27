// 실행기가 제품의 API 를 사용자 한 명으로 부르는 모양이다.
import { call } from "../shared/api.ts";

/** 제품의 API 를 한 사용자로 부른다. 거절(4XX)은 `ok` 로 알리고, 답이 없으면 던진다. */
export type Product = (
  method: string,
  route: string,
  body?: unknown,
) => Promise<{ ok: boolean; status: number; body: unknown }>;

/** 토큰은 부를 때마다 받는다. 여러 회차를 도는 동안 앞의 토큰이 끝난다. */
export const as =
  (token: () => string): Product =>
  async (method, route, sent) => {
    const answer = await call(token(), method, route, sent);
    const text = await answer.text();
    const { ok, status } = answer;
    return { ok, status, body: text && ok ? JSON.parse(text) : undefined };
  };

export async function read<T>(owner: Product, route: string): Promise<T> {
  const { ok, status, body } = await owner("GET", route);
  if (!ok) throw new Error(`${route} 를 읽지 못했다: HTTP ${status}`);
  return body as T;
}
