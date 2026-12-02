import { useCallback, useInsertionEffect, useRef } from "react";

/**
 * 메시지 줄의 `memo` 비교다. 목록이 그릴 때마다 새로 만드는 배열(그 답의 기억, 맡긴 줄)과 객체(버전 자리, turn 복사본)는 한
 * 단계 안의 값이 같으면 같은 것으로 본다. React 요소와 함수는 같은 참조여야 한다.
 */
export function sameRowProps<T extends object>(previous: T, next: T): boolean {
  const left = previous as Record<string, unknown>;
  const right = next as Record<string, unknown>;
  const keys = Object.keys(left);
  if (keys.length !== Object.keys(right).length) return false;
  return keys.every(
    (key) => key in right && sameShallow(left[key], right[key]),
  );
}

function sameShallow(left: unknown, right: unknown): boolean {
  if (Object.is(left, right)) return true;
  if (Array.isArray(left) && Array.isArray(right))
    return (
      left.length === right.length &&
      left.every((item, index) => Object.is(item, right[index]))
    );
  if (!isPlainObject(left) || !isPlainObject(right)) return false;
  const keys = Object.keys(left);
  return (
    keys.length === Object.keys(right).length &&
    keys.every((key) => key in right && Object.is(left[key], right[key]))
  );
}

function isPlainObject(value: unknown): value is Record<string, unknown> {
  // React 요소도 평범한 객체라 `$$typeof` 로 뺀다. 요소는 참조로만 비교한다.
  return (
    typeof value === "object" &&
    value !== null &&
    Object.getPrototypeOf(value) === Object.prototype &&
    !("$$typeof" in value)
  );
}

/**
 * 부모가 그릴 때마다 새로 만드는 처리 함수를 같은 참조로 넘긴다. 부르면 마지막으로 그린 함수가 돈다.
 * 함수가 없으면 `undefined` 를 그대로 넘겨, 단추를 보일지 정하는 자식의 판단은 바뀌지 않는다.
 */
export function useStableHandler<A extends unknown[], R>(
  handler: ((...args: A) => R) | undefined,
): ((...args: A) => R | undefined) | undefined {
  const latest = useRef(handler);
  useInsertionEffect(() => {
    latest.current = handler;
  });
  const stable = useCallback((...args: A) => latest.current?.(...args), []);
  return handler ? stable : undefined;
}
