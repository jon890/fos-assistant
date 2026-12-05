import { useCallback, useLayoutEffect, useMemo, useRef, useState } from "react";
import type { LoginCardState } from "@/lib/handoff-login";

/**
 * 카드가 다시 그려져도 이어받을 상태다. 넘기기 번호마다 위쪽이 들고, 제출 요청이 도는 중에 카드가 지워졌다 새로 그려져도
 * 마지막 상태와 제출 응답을 이어받는다.
 */
export type LoginShare = {
  state: LoginCardState | null;
  sending: boolean;
};
export const EMPTY_SHARE: LoginShare = { state: null, sending: false };

/** 위쪽 저장소와 카드 안 저장소가 같이 쓰는 갱신이다. */
export function mergeShare(
  previous: LoginShare,
  patch: Partial<LoginShare>,
): LoginShare {
  return { ...previous, ...patch };
}

/**
 * 넘기기 번호마다 제출 요청의 시작과 끝에 오르는 번호다. 그 앞에 시작한 읽기의 응답이 새 카드에 늦게 와도 버리게 한다(rule-68).
 * 화면 상태에 두면 새 카드가 다시 그려지기 전에 도착한 읽기 응답이 옛 번호와 맞아 제출 응답을 덮으므로, 그리기를 기다리지 않고 바로 읽도록 모듈에 둔다.
 */
const submitRevs = new Map<string, number>();
export type LoginShared = {
  value: LoginShare;
  patch: (patch: Partial<LoginShare>) => void;
};

/**
 * 카드 상태와 보내는 중 표시를 위쪽이 준 저장소(`shared`)에 두고, 없으면 이 카드 안에 둔다. 카드가 지워진 뒤에 늦게 오는 응답도 위쪽에 남기려고
 * 마지막 `patch` 를 ref 로 부른다.
 */
export function useLoginShare(handoffId: string, shared?: LoginShared) {
  const [local, setLocal] = useState<LoginShare>(EMPTY_SHARE);
  const { state, sending } = shared?.value ?? local;
  const patchRef = useRef<(patch: Partial<LoginShare>) => void>(() => {});
  useLayoutEffect(() => {
    patchRef.current =
      shared?.patch ?? ((patch) => setLocal((c) => mergeShare(c, patch)));
  });
  const setState = useCallback(
    (next: LoginCardState) => patchRef.current({ state: next }),
    [],
  );
  const setSending = useCallback(
    (next: boolean) => {
      submitRevs.set(handoffId, (submitRevs.get(handoffId) ?? 0) + 1);
      patchRef.current({ sending: next });
    },
    [handoffId],
  );
  const sharedRev = useMemo(
    () => ({
      get current() {
        return submitRevs.get(handoffId) ?? 0;
      },
    }),
    [handoffId],
  );
  return { state, sending, setState, setSending, sharedRev };
}
