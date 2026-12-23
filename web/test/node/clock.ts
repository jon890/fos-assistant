import type { TestContext } from "node:test";

/**
 * 시계를 읽을 때마다 1초씩 넘어가게 한다. 시계를 두 번 읽는 코드는 항상 초 경계를 넘는다.
 * 테스트가 끝나면 원래 `Date` 를 되돌린다.
 */
export function crossSecondOnEveryRead(t: TestContext): void {
  const RealDate = Date;
  let next = Math.floor(RealDate.now() / 1000) * 1000 + 999;
  const read = (): number => {
    const value = next;
    next += 1000;
    return value;
  };
  class SteppingDate extends RealDate {
    constructor(...args: unknown[]) {
      super(...((args.length ? args : [read()]) as [number]));
    }
    static now(): number {
      return read();
    }
  }
  globalThis.Date = SteppingDate as DateConstructor;
  t.after(() => {
    globalThis.Date = RealDate;
  });
}
