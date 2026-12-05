"use client";

import {
  type RefObject,
  useCallback,
  useEffect,
  useLayoutEffect,
  useRef,
  useState,
} from "react";
import {
  callLoginCard,
  callLoginStep,
  type LoginCardState,
  type LoginField,
  type LoginOption,
} from "@/lib/handoff-login";

/** 휴대폰 승인을 기다리는 동안 다시 읽는 간격이다. */
const SETTLED_POLL_MS = 2_000;
/** 승인 카드의 남은 시간을 줄여 보이는 간격이다. */
const TICK_MS = 1_000;
/** 끝난 안내를 보인 뒤 카드를 닫기까지의 틈이다. */
const DONE_DELAY_MS = 1_500;

/** 처음 상태 읽기가 겹침(409)이나 일시 실패로 끝났을 때 다시 읽는 간격과 최대 횟수다. */
const INITIAL_RETRY_MS = 1_500;
const INITIAL_RETRY_MAX = 5;

export type LoginValues = Partial<Record<LoginField, string>>;

/**
 * 카드가 다시 그려져도 이어받을 상태다. 넘기기 번호마다 위쪽이 들고, 제출 요청이 도는 중에 카드가 지워졌다 새로 그려져도
 * 마지막 상태와 제출 응답을 이어받는다.
 */
export type LoginShare = {
  state: LoginCardState | null;
  sending: boolean;
  /** 제출 요청의 시작과 끝마다 오른다. 그 앞에 시작한 읽기의 응답이 새 카드에 늦게 와도 버리게 한다(rule-68) */
  rev: number;
};
export const EMPTY_SHARE: LoginShare = { state: null, sending: false, rev: 0 };

/** 위쪽 저장소와 카드 안 저장소가 같이 쓰는 갱신이다. `sending` 이 바뀌면 `rev` 를 올린다. */
export function mergeShare(
  previous: LoginShare,
  patch: Partial<LoginShare>,
): LoginShare {
  const rev = patch.sending === undefined ? 0 : 1;
  return { ...previous, ...patch, rev: previous.rev + rev };
}
export type LoginShared = {
  value: LoginShare;
  patch: (patch: Partial<LoginShare>) => void;
};

/**
 * 로그인 카드의 상태를 읽고 값을 제출한다. 처음 그릴 때 한 번 읽고, 휴대폰 승인을 기다리는 동안 2초마다 다시 읽는다. 끝이면 안내를 보인 뒤
 * `onFinished` 를 부른다. 승인 화면이면 남은 시간을 1초마다 줄여 보인다. 원격 화면은 어느 단계에서도 저절로 열지 않고 사람이 단추를 누를 때만
 * 연다. 제출 뒤 칸을 알아보지 못해도 카드가 큰 「화면에서 직접 할게요」 를 보일 뿐이다(스펙 DECISION64). 화면을 열 때는 서버가 로그인 탭에 제출
 * 감지를 걸고 그 탭(`screenTab`)을 돌려준다. 화면의 「다 했어요」 는 서버가 받은 값을 저장하거나, 못 받았으면 `reenter` 로 칸을 다시 보인다.
 * 동작은 `docs/features/browser/in-chat-login/design.md` 의 「PR1 카드 API」 단계 표와 「PR2 저장」 이 갖는다.
 */
export function useLoginCard(
  conversationId: string,
  handoffId: string,
  onFinished: () => void,
  onScreen: () => void,
  expanded: boolean,
  shared?: LoginShared,
) {
  const { state, sending, setState, setSending, sharedRev } =
    useLoginShare(shared);
  const [values, setValues] = useState<LoginValues>({});
  const [loadFailure, setLoadFailure] = useState<string | null>(null);
  const [loadTry, setLoadTry] = useState(0);
  const [failure, setFailure] = useState<string | null>(null);
  const [screenTab, setScreenTab] = useState<string | null>(null);
  const clock = useApprovalClock(state);
  const updateClock = clock.update;
  const screenOpening = useRef(false);
  const finished = useRef(false);
  const finishTimer = useRef<number | null>(null);
  // 사람이 보낸 요청의 시작과 끝마다 바꾸는 세대다. 그 앞에 시작한 상태 읽기의 응답이 늦게 오면 새 상태를 덮지 않게 버린다(rule-68)
  const generation = useRef(0);
  // 읽기를 시작한 때의 세대와 제출 번호다. 카드가 다시 그려져도 이어지는 제출 번호까지 같아야 응답을 받는다
  const [token] = useState(
    () => () => `${generation.current}:${sharedRev.current}`,
  );
  const bump = useCallback(() => {
    generation.current += 1;
  }, []);
  // 부모가 그릴 때마다 새로 만드는 함수라 읽기와 되풀이가 다시 시작하지 않게 마지막 함수를 둔다
  const latest = useRef({ onFinished, onScreen });
  useLayoutEffect(() => {
    latest.current = { onFinished, onScreen };
  });

  // 서버가 로그인 탭을 열고 제출 감지를 건 뒤 화면을 연다. 서버가 감지 없이 멈춘 탭을 돌려주면 그 탭으로 열고, 요청이 실패하면 열지 않고
  // 오류를 보여 「화면 보기」 로 다시 요청하게 한다. 감지 없이 연 화면에서 넣은 값은 저장할 기회가 없기 때문이다
  const openScreen = useCallback(() => {
    if (screenOpening.current) return;
    screenOpening.current = true;
    setFailure(null);
    void callLoginStep(conversationId, handoffId, "screen").then((result) => {
      screenOpening.current = false;
      if (!result.ok) {
        setFailure(result.message);
        return;
      }
      if (result.state.tab) setScreenTab(result.state.tab);
      latest.current.onScreen();
    });
  }, [conversationId, handoffId]);

  const accept = useCallback(
    (next: LoginCardState, submitted: boolean) => {
      setState(next);
      updateClock(next, submitted);
    },
    [setState, updateClock],
  );

  // 끝났으면 안내를 보인 뒤 닫는다. 다시 넣어 달라는 끝은 사람이 저장하거나 「저장 안 함」 을 누를 때까지 닫지 않는다.
  // 카드가 새로 그려져 위쪽에서 끝난 상태를 이어받아도 닫는다
  const doneState = state?.step === "DONE" && state.notice !== "reenter";
  useEffect(() => {
    if (!doneState || finished.current) return;
    finished.current = true;
    finishTimer.current = window.setTimeout(
      () => latest.current.onFinished(),
      DONE_DELAY_MS,
    );
  }, [doneState]);

  // 카드가 사라지면 끝난 안내 뒤의 닫기를 보내지 않는다
  useEffect(
    () => () => {
      if (finishTimer.current !== null)
        window.clearTimeout(finishTimer.current);
    },
    [],
  );

  // 처음 읽기가 겹침(`BROWSER_LOGIN_BUSY`)이나 일시 실패면 잠시 뒤 다시 읽고, 몇 번 실패하면 오류와 「다시 읽기」 를 보인다
  useEffect(() => {
    let alive = true;
    let timer: number | null = null;
    const started = token();
    const read = (attempt: number) => {
      void callLoginCard(conversationId, handoffId).then((result) => {
        if (!alive) return;
        if (result.ok) {
          setLoadFailure(null);
          // 읽기를 시작한 뒤 제출 요청이 있었으면 그 응답이 더 새 것이라 이 읽기의 결과로 덮지 않는다
          if (started === token()) accept(result.state, false);
          return;
        }
        if (attempt + 1 < INITIAL_RETRY_MAX) {
          timer = window.setTimeout(() => read(attempt + 1), INITIAL_RETRY_MS);
          return;
        }
        setLoadFailure(result.message);
      });
    };
    read(0);
    return () => {
      alive = false;
      if (timer !== null) window.clearTimeout(timer);
    };
  }, [accept, conversationId, handoffId, loadTry, token]);
  const reload = useCallback(() => {
    setLoadFailure(null);
    setLoadTry((count) => count + 1);
  }, []);

  const settled = state?.step === "SETTLED";
  useStatePolling(
    conversationId,
    handoffId,
    settled,
    state?.notice === "relogging",
    token,
    accept,
  );

  const fields = state?.fields ?? [];
  const ready =
    fields.length > 0 && fields.every((field) => (values[field] ?? "") !== "");

  async function submit() {
    if (!ready || sending) return;
    const body = Object.fromEntries(
      fields.map((field) => [field, values[field] ?? ""]),
    );
    setSending(true);
    setFailure(null);
    bump();
    const result = await callLoginCard(conversationId, handoffId, body);
    bump();
    // 비밀번호와 인증번호는 응답을 받으면 비운다. 아이디는 틀렸을 때 다시 쓰도록 남긴다
    setValues((current) => ({ username: current.username }));
    setSending(false);
    if (result.ok) accept(result.state, true);
    else setFailure(result.message);
  }

  /**
   * 원격 화면의 「다 했어요」 다. 저장할 것이 있거나 다시 넣어 달라면 화면을 닫고 카드에 그 결과를 보이며, 아니면 카드를 닫는다. 요청이
   * 실패하면 받은 값을 잃지 않게 화면과 카드를 두고 오류를 보여 다시 누르게 한다.
   */
  async function finishScreen(closeScreen: () => void) {
    setSending(true);
    setFailure(null);
    bump();
    const result = await callLoginStep(conversationId, handoffId, "done");
    bump();
    setSending(false);
    if (!result.ok) {
      setFailure(result.message);
      return;
    }
    if (result.state.notice !== null) {
      closeScreen();
      accept(result.state, false);
      return;
    }
    latest.current.onFinished();
  }

  const approvalCalls = useApprovalRequests(
    conversationId,
    handoffId,
    sending,
    setSending,
    setFailure,
    accept,
    bump,
  );

  useRememberedMethod(state, approvalCalls.chooseProvider, expanded);

  return {
    ...approvalCalls,
    state,
    values,
    setValues,
    sending,
    failure,
    loadFailure: state === null ? loadFailure : null,
    reload,
    ready,
    settled,
    approval: clock.approval,
    remainingSeconds: clock.remainingSeconds,
    expired: clock.expired,
    submit,
    screenTab,
    openScreen,
    finishScreen,
    reenter: state?.notice === "reenter",
  };
}

/**
 * 카드 상태와 보내는 중 표시를 위쪽이 준 저장소(`shared`)에 두고, 없으면 이 카드 안에 둔다. 카드가 지워진 뒤에 늦게 오는 응답도 위쪽에 남기려고
 * 마지막 `patch` 를 ref 로 부른다.
 */
function useLoginShare(shared?: LoginShared) {
  const [local, setLocal] = useState<LoginShare>(EMPTY_SHARE);
  const { state, sending } = shared?.value ?? local;
  const patchRef = useRef<(patch: Partial<LoginShare>) => void>(() => {});
  const rev = shared?.value.rev ?? local.rev;
  const sharedRev = useRef(rev);
  useLayoutEffect(() => {
    patchRef.current =
      shared?.patch ?? ((patch) => setLocal((c) => mergeShare(c, patch)));
    sharedRev.current = rev;
  });
  const setState = useCallback(
    (next: LoginCardState) => patchRef.current({ state: next }),
    [],
  );
  const setSending = useCallback(
    (next: boolean) => patchRef.current({ sending: next }),
    [],
  );
  return { state, sending, setState, setSending, sharedRev };
}

/**
 * 기억한 간편 로그인이면 카드를 펼친 뒤 카드마다 한 번만 고른다. 접힌 카드는 고르지 않아 대화를 열기만 해도 승인 요청이 가지 않는다. 서버가
 * 같은 글의 단추를 못 찾으면 선택지를 돌려준다(설계 「PR7 로그인 방식 저장」).
 */
function useRememberedMethod(
  state: LoginCardState | null,
  chooseProvider: (option: LoginOption) => void,
  expanded: boolean,
) {
  const remembered = state?.method ?? null;
  const chosen = useRef(false);
  useEffect(() => {
    if (remembered === null || !expanded || chosen.current) return;
    chosen.current = true;
    chooseProvider(remembered);
  }, [remembered, chooseProvider, expanded]);
}

/**
 * 승인 카드의 남은 시간이다. 받은 시각에 `remaining` 초를 더해 끝 시각을 정하고 1초마다 줄여 보인다. 다음 읽기에서 남은 시간을 못 찾으면 앞의
 * 끝 시각을 그대로 쓰고, 새 값이 오면 그 값으로 맞춘다. 사람이 보낸 요청의 응답이 남은 시간을 못 찾았으면 앞의 끝 시각을 버린다(설계 「PR6 승인
 * 화면 읽기」). 남은 시간이 0 이거나 화면이 시간 지남이면 `expired` 다.
 */
function useApprovalClock(state: LoginCardState | null) {
  const [deadline, setDeadline] = useState<number | null>(null);
  const [now, setNow] = useState(() => Date.now());
  // 사람이 보낸 요청(넣기, 단추, 다시 요청)의 응답은 새 승인 기다림이라 남은 시간을 못 찾으면 앞의 끝 시각을 버린다
  const update = useCallback((next: LoginCardState, fresh: boolean) => {
    const remaining = next.approval?.remaining ?? null;
    if (!next.approval || next.step !== "SETTLED") setDeadline(null);
    else if (remaining !== null) {
      const at = Date.now();
      setNow(at);
      setDeadline(at + remaining * 1000);
    } else if (fresh) setDeadline(null);
  }, []);
  const approval = state?.step === "SETTLED" ? (state.approval ?? null) : null;
  useEffect(() => {
    if (deadline === null || !approval) return;
    const timer = window.setInterval(() => setNow(Date.now()), TICK_MS);
    return () => window.clearInterval(timer);
  }, [deadline, approval]);
  const remainingSeconds =
    deadline === null ? null : Math.max(0, Math.ceil((deadline - now) / 1000));
  const expired = Boolean(approval?.expired) || remainingSeconds === 0;
  return { approval, remainingSeconds, expired, update };
}

/**
 * 승인 카드의 단추 누르기와 다시 요청, 간편 로그인 고르기다. 보내는 동안은 `sending` 으로 단추를 막아 두 번 보내지 않고, 받은 상태를 사람이 보낸 요청의 결과로
 * 카드에 보인다. 실패하면 오류 문구를 보인다(설계 「PR6 카드 단추와 누르기」, 「PR6 다시 요청」).
 */
function useApprovalRequests(
  conversationId: string,
  handoffId: string,
  sending: boolean,
  setSending: (sending: boolean) => void,
  setFailure: (failure: string | null) => void,
  accept: (next: LoginCardState, submitted: boolean) => void,
  bump: () => void,
) {
  async function send(
    step: "action" | "retry" | "method",
    body?: { action: string } | LoginOption,
  ) {
    if (sending) return;
    setSending(true);
    setFailure(null);
    bump();
    const result = await callLoginStep(conversationId, handoffId, step, body);
    bump();
    setSending(false);
    if (result.ok) accept(result.state, true);
    else setFailure(result.message);
  }
  return {
    pressApproval: (actionId: string) =>
      void send("action", { action: actionId }),
    retryApproval: () => void send("retry"),
    chooseProvider: (option: LoginOption) =>
      void send("method", { name: option.name, label: option.label }),
  };
}

/**
 * 휴대폰 승인을 기다리는 동안(`settled`)과 저장한 로그인으로 다시 로그인하는 동안(`relogging`) 2초마다 카드 상태를 다시 읽는다. 읽기를 시작한 뒤
 * 사람의 요청이 있었으면(`token` 이 바뀌었으면) 그 응답은 버린다.
 */
function useStatePolling(
  conversationId: string,
  handoffId: string,
  settled: boolean,
  relogging: boolean,
  token: () => string,
  accept: (next: LoginCardState, submitted: boolean) => void,
) {
  useEffect(() => {
    if (!settled) return;
    const timer = window.setInterval(() => {
      const started = token();
      void callLoginCard(conversationId, handoffId).then((result) => {
        if (result.ok && started === token()) accept(result.state, false);
      });
    }, SETTLED_POLL_MS);
    return () => window.clearInterval(timer);
  }, [accept, conversationId, token, handoffId, settled]);

  // 저장한 로그인으로 다시 로그인하는 동안은 끝나기를 되풀이해 읽는다. 실패하면 카드가 그 단계로 바뀌고, 마치면 넘기기가 닫혀 카드가 사라진다
  useEffect(() => {
    if (!relogging) return;
    const timer = window.setInterval(() => {
      const started = token();
      void callLoginCard(conversationId, handoffId).then((result) => {
        if (!result.ok) window.clearInterval(timer);
        else if (started === token()) accept(result.state, false);
      });
    }, SETTLED_POLL_MS);
    return () => window.clearInterval(timer);
  }, [accept, conversationId, token, handoffId, relogging]);
}
