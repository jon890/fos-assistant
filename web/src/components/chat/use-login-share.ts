import { useCallback, useLayoutEffect, useMemo, useRef, useState } from "react";
import type { LoginCardState } from "@/lib/handoff-login";

/**
 * 카드가 다시 그려져도 이어받을 상태다. 넘기기 번호마다 위쪽이 들고, 제출 요청이 도는 중에 카드가 지워졌다 새로 그려져도
 * 마지막 상태와 제출 응답을 이어받는다.
 */
export type LoginShare = {
  state: LoginCardState | null;
  sending: boolean;
  openingScreen: boolean;
  screenFailure: {
    message: string;
    step: LoginCardState["step"] | undefined;
  } | null;
};
export const EMPTY_SHARE: LoginShare = {
  state: null,
  sending: false,
  openingScreen: false,
  screenFailure: null,
};

export type LoginSharePatch =
  | Partial<LoginShare>
  | ((previous: LoginShare) => Partial<LoginShare>);

/** 위쪽 저장소와 카드 안 저장소가 같이 쓰는 갱신이다. */
export function mergeShare(
  previous: LoginShare,
  patch: LoginSharePatch,
): LoginShare {
  return {
    ...previous,
    ...(typeof patch === "function" ? patch(previous) : patch),
  };
}

/**
 * 넘기기 번호마다 제출 요청의 시작과 끝에 오르는 번호다. 그 앞에 시작한 읽기의 응답이 새 카드에 늦게 와도 버리게 한다(rule-68).
 * 화면 상태에 두면 새 카드가 다시 그려지기 전에 도착한 읽기 응답이 옛 번호와 맞아 제출 응답을 덮으므로, 그리기를 기다리지 않고 바로 읽도록 모듈에 둔다.
 */
const submitRevs = new Map<string, number>();
type ScreenRequests = Map<
  string,
  { cancelled: boolean; retryAllowed?: boolean }
>;

/** 준비 요청의 중복 방지와 응답을 받는 저장소의 수명을 맞춘다. 저장소가 사라지면 늦게 온 응답을 버린다. */
export function useLoginScreenRequests() {
  const [requests] = useState<ScreenRequests>(() => new Map());
  useLayoutEffect(() => () => requests.clear(), [requests]);
  return requests;
}
export type LoginShared = {
  value: LoginShare;
  patch: (patch: LoginSharePatch) => void;
  screenRequests: ScreenRequests;
};

/**
 * 카드 상태와 보내는 중 표시를 위쪽이 준 저장소(`shared`)에 두고, 없으면 이 카드 안에 둔다. 카드가 지워진 뒤에 늦게 오는 응답도 위쪽에 남기려고
 * 마지막 `patch` 를 ref 로 부른다.
 */
export function useLoginShare(handoffId: string, shared?: LoginShared) {
  const [local, setLocal] = useState<LoginShare>(EMPTY_SHARE);
  const localRequests = useLoginScreenRequests();
  // 같은 저장소 안에서 카드가 다시 그려져도 준비 요청은 한 번만 보낸다.
  const screenRequests = shared?.screenRequests ?? localRequests;
  const { state, sending, openingScreen, screenFailure } =
    shared?.value ?? local;
  const patchRef = useRef<(patch: LoginSharePatch) => void>(() => {});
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
  const startOpeningScreen = useCallback(() => {
    const request = screenRequests.get(handoffId);
    if (request) {
      if (!request.retryAllowed) return false;
      // 그만두기가 거절된 뒤 사람이 다시 눌렀다. 아직 준비 중인 응답을 그대로 쓴다.
      request.cancelled = false;
      request.retryAllowed = false;
      return "resumed";
    }
    screenRequests.set(handoffId, { cancelled: false });
    patchRef.current({ openingScreen: true, screenFailure: null });
    return "started";
  }, [handoffId, screenRequests]);
  const finishOpeningScreen = useCallback(
    (message: string | null) => {
      const request = screenRequests.get(handoffId);
      if (!request) return false;
      screenRequests.delete(handoffId);
      // 준비 중 상태를 읽어 단계가 바뀌었을 수 있다. 응답을 받는 저장소의 현재 단계에 오류를 붙인다.
      patchRef.current((previous) => ({
        openingScreen: false,
        screenFailure:
          request.cancelled || message === null
            ? null
            : { message, step: previous.state?.step },
      }));
      return !request.cancelled;
    },
    [handoffId, screenRequests],
  );
  const cancelOpeningScreen = useCallback(() => {
    const request = screenRequests.get(handoffId);
    if (!request) return;
    request.cancelled = true;
    request.retryAllowed = false;
    return () => {
      if (screenRequests.get(handoffId) === request && request.cancelled)
        request.retryAllowed = true;
    };
  }, [handoffId, screenRequests]);
  const clearScreenFailure = useCallback(
    () => patchRef.current({ screenFailure: null }),
    [],
  );
  return {
    state,
    sending,
    setState,
    setSending,
    sharedRev,
    openingScreen,
    startOpeningScreen,
    finishOpeningScreen,
    cancelOpeningScreen,
    clearScreenFailure,
    screenFailure,
  };
}
