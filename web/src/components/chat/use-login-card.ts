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
  clearedText,
  loginErrorMessage,
  pressedWorking,
  shownLoginSite,
  workingLineText,
  workingText,
  type ClearedValues,
  type LoginCardState,
  type LoginField,
  type LoginWorking,
} from "@/lib/handoff-login";
import type { LoginChoice } from "@/lib/handoff-login-steps";
import { useLoginShare, type LoginShared } from "./use-login-share";

/** 펼친 카드가 끝나지 않은 단계에서 다시 읽는 간격이다. 화면을 읽는 중(`JUDGING`)이면 더 자주 읽는다. */
const POLL_MS = 2_000;
const JUDGING_POLL_MS = 1_000;
/** 승인 카드의 남은 시간을 줄여 보이는 간격이다. */
const TICK_MS = 1_000;
/** 끝난 안내를 보인 뒤 카드를 닫기까지의 틈이다. */
const DONE_DELAY_MS = 1_500;

/** 처음 상태 읽기가 겹침(409)이나 일시 실패로 끝났을 때 다시 읽는 간격과 최대 횟수다. */
const INITIAL_RETRY_MS = 1_500;
const INITIAL_RETRY_MAX = 5;

/**
 * 끝난 안내 뒤 저절로 마침을 보낸 넘기기 번호다. 카드가 지워졌다 새로 그려져도 같은 넘기기에 저절로 두 번 보내지 않게 모듈에 둔다. 마침이
 * 거절되면 사람이 카드의 단추로 다시 보낸다. 저절로 다시 보내면 거절이 되풀이되며 사이트를 거듭 열게 한다.
 */
const autoFinished = new Set<string>();

export type LoginValues = Partial<Record<LoginField, string>>;

/** 누른 뒤 응답을 기다리는 동안 접힌 줄에 보일 누른 종류다. 간편 로그인은 고른 제공자 이름을 함께 든다. */
type Pending = { working: LoginWorking; providerName: string | null };

/**
 * 로그인 카드의 상태를 읽고 값을 제출한다. 처음 그릴 때 한 번 읽고, 펼친 카드가 끝나지 않은 단계면 2초(화면을 읽는 중이면 1초)마다 다시
 * 읽는다. 사이트 화면이 승인이나 인증번호로 바뀌면 칸을 보이던 카드도 바뀐다. 끝이면 안내를 보인 뒤
 * `onFinished` 를 부른다. 승인 화면이면 남은 시간을 1초마다 줄여 보인다. 원격 화면은 어느 단계에서도 저절로 열지 않고 사람이 단추를 누를 때만
 * 연다. 제출 뒤 칸을 알아보지 못해도 카드가 큰 「화면 열기」 를 보일 뿐이다(스펙 DECISION64). 화면을 열 때는 서버가 로그인 창에 제출
 * 감지를 건다. 화면은 탭을 고르지 않고 지금 화면을 연다(browser-single-screen 설계 「PR2 화면과 API」). 화면의 「다 했어요」 는 서버가 받은 값을 저장하거나, 못 받았으면 `reenter` 로 칸을 다시 보인다.
 * 동작은 `docs/features/browser/in-chat-login/design.md` 의 「PR1 카드 API」 단계 표와 「PR2 저장」 이 갖는다.
 */
export function useLoginCard(
  conversationId: string,
  handoffId: string,
  onFinished: () => void,
  onScreen: () => void,
  expanded: boolean,
  screenOpen: boolean,
  shared?: LoginShared,
) {
  const { state, sending, setState, setSending, sharedRev } = useLoginShare(
    handoffId,
    shared,
  );
  const { values, setValues, valuesSite, cleared, pressed, missed } =
    useLoginValues(state);
  const [loadFailure, setLoadFailure] = useState<string | null>(null);
  const [loadTry, setLoadTry] = useState(0);
  const { failure, setFailure } = useStepFailure(state?.step);
  // 누르면 응답을 기다리지 않고 바로 접는다(설계 「PR11 웹 카드」). 응답이 오면 지우고, 응답이 `WORKING` 이면 서버 상태로 계속 접는다
  const [pending, setPending] = useState<Pending | null>(null);
  // 서버의 `WORKING` 에는 간편 로그인의 계정 사이트가 아직 없을 수 있어 마지막에 고른 제공자 이름을 둔다
  const [pressedProvider, setPressedProvider] = useState<string | null>(null);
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
  // 오류를 보여 「화면 열기」 로 다시 요청하게 한다. 감지 없이 연 화면에서 넣은 값은 저장할 기회가 없기 때문이다
  const openScreen = useCallback(() => {
    if (screenOpening.current) return;
    screenOpening.current = true;
    setFailure(null);
    pressed(false);
    void callLoginStep(conversationId, handoffId, "screen").then((result) => {
      screenOpening.current = false;
      if (!result.ok) {
        setFailure(result.message);
        return;
      }
      latest.current.onScreen();
    });
  }, [conversationId, handoffId, setFailure, pressed]);

  const accept = useCallback(
    (next: LoginCardState, submitted: boolean) => {
      if (next.unpressed) missed();
      setState(next);
      updateClock(next, submitted);
    },
    [setState, updateClock, missed],
  );

  // 끝났으면 안내를 보인 뒤 닫는다. 다시 넣어 달라는 끝은 사람이 저장하거나 「저장 안 함」 을 누를 때까지 닫지 않는다.
  // 카드가 새로 그려져 위쪽에서 끝난 상태를 이어받아도 닫되, 저절로 보내는 마침은 넘기기마다 한 번뿐이다
  const doneState = state?.step === "DONE" && state.notice !== "reenter";
  // 서버가 끝 아닌 단계를 알리면 앞선 끝은 지났다. 다음에 오는 끝은 서버가 작업 탭을 다시 확인한 새 끝이라 한 번 더 저절로 마친다.
  // 새로 그려진 카드가 이어받은 끝은 끝 아닌 단계를 거치지 않아 다시 보내지 않는다
  const leftDone = state !== null && state.step !== "DONE";
  useEffect(() => {
    if (!leftDone) return;
    if (finishTimer.current !== null) window.clearTimeout(finishTimer.current);
    finishTimer.current = null;
    finished.current = false;
    autoFinished.delete(handoffId);
  }, [leftDone, handoffId]);
  useEffect(() => {
    if (!doneState || finished.current || autoFinished.has(handoffId)) return;
    finished.current = true;
    finishTimer.current = window.setTimeout(() => {
      autoFinished.add(handoffId);
      latest.current.onFinished();
    }, DONE_DELAY_MS);
  }, [doneState, handoffId]);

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

  const settled = state?.step === "HUMAN";
  const relogging = state?.notice === "relogging";
  // 접힌 카드와 보내는 중에는 읽지 않는다. 다시 로그인하는 중은 아래 따로 읽는다. 서버가 누른 일을 하는 동안(`WORKING`)은 대화를
  // 새로 열어 카드가 접혀 있어도 화면을 읽는 중처럼 1초마다 읽는다. 원격 화면이 열려 있으면 읽지 않는다. 읽은 끝으로 카드가 닫히면
  // 「다 했어요」 가 받은 값을 저장하지 못한다
  const working = state?.step === "WORKING";
  const pollMs =
    !(expanded || working) ||
    screenOpen ||
    sending ||
    relogging ||
    !state ||
    state.step === "DONE"
      ? null
      : state.step === "JUDGING" || working
        ? JUDGING_POLL_MS
        : POLL_MS;
  useStatePolling(conversationId, handoffId, pollMs, relogging, token, accept);

  const fields = state?.fields ?? [];
  // 사이트를 모르면 서버가 값을 넣을 사이트와 비교할 수 없다. 카드를 다시 읽어 사이트를 알게 될 때까지 보내지 않는다
  const ready =
    valuesSite !== null &&
    fields.length > 0 &&
    fields.every((field) => (values[field] ?? "") !== "");

  async function submit() {
    if (!ready || sending) return;
    const body = {
      ...Object.fromEntries(
        fields.map((field) => [field, values[field] ?? ""]),
      ),
      site: valuesSite,
    };
    setSending(true);
    setFailure(null);
    pressed(false);
    // 다시 넣어 달라는 칸은 저장만 하고 사이트에 넣지 않으므로 접지 않는다
    if (state && state.notice !== "reenter")
      setPending({ working: pressedWorking(fields), providerName: null });
    bump();
    const result = await callLoginCard(conversationId, handoffId, body);
    bump();
    // 서버가 받은 비밀번호와 인증번호는 응답을 받으면 비운다. 아이디는 틀렸을 때 다시 쓰도록 남긴다. 요청이 실패하면(겹침, 끊김)
    // 서버가 값을 받지 못했으므로 다시 누를 수 있게 넣은 값을 모두 남긴다
    if (result.ok) setValues((current) => ({ username: current.username }));
    setSending(false);
    setPending(null);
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
    // 끝난 로그인만 넘기기를 마친다. 입력이나 추가 인증이 남은 카드(칸, 인증번호, 사람 할 일)나 안내가 붙은 카드는 화면을 닫고 그 카드를 보인다
    if (result.state.notice !== null || result.state.step !== "DONE") {
      closeScreen();
      accept(result.state, false);
      // 서버가 아직 확인하는 중이면(`WORKING`) 거절이 아니다. 접힌 줄로 두고 상태를 되풀이해 읽다 끝나면 저절로 넘어간다
      // 안내가 없는 카드면 왜 화면이 닫혔는지 알리지 않으므로 「로그인을 마쳤어요」 의 거절과 같은 안내를 보인다. 거부 카드는 제 문구가 있다
      if (
        result.state.notice === null &&
        result.state.step !== "REJECTED" &&
        result.state.step !== "WORKING"
      )
        setFailure(
          loginErrorMessage("BROWSER_LOGIN_NOT_DONE"),
          result.state.step,
        );
      return;
    }
    latest.current.onFinished();
  }

  const approvalCalls = useApprovalRequests(
    conversationId,
    handoffId,
    state,
    sending,
    setSending,
    setFailure,
    (next) => {
      setPending(next);
      // 접지 않는 누르기(「다른 그림」, 승인의 「다시 요청」)도 안내를 지운다
      pressed(next === null ? null : next.providerName !== null);
      if (next?.providerName) setPressedProvider(next.providerName);
    },
    accept,
    bump,
  );

  // 접힌 줄의 글이다. 누른 뒤 응답을 기다리는 동안과 서버가 누른 일을 하는 동안(`WORKING`)에 있다
  const workingLine = pending
    ? workingText(state ?? EMPTY_SITE, pending.working, pending.providerName)
    : state
      ? workingLineText(state, pressedProvider)
      : null;

  const asksMethod = useRememberedMethod(
    state,
    approvalCalls.chooseProvider,
    expanded,
  );

  return {
    asksMethod,
    ...approvalCalls,
    state,
    values,
    setValues,
    clearedNotice:
      cleared !== null && valuesSite !== null
        ? clearedText(cleared, valuesSite)
        : null,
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
    workingLine,
    openScreen,
    finishScreen,
    reenter: state?.notice === "reenter",
  };
}

/**
 * 카드 칸에 넣던 값이다. 칸을 보이는 카드의 사이트가 앞과 달라지면 앞 사이트의 비밀번호와 인증번호가 새 사이트로 가지 않게 아이디만 남기고
 * 비운다. 화면을 읽는 중처럼 칸이 없는 카드와 서버가 주소를 읽지 못해 사이트가 빈 글인 카드는 사이트가 바뀐 것으로 보지 않아, 같은 사이트의
 * 칸이 다시 오면 넣던 값이 남는다. `valuesSite` 는 값을 넣던 카드의 사이트이고 아직 모르면 null 이다. 제출할 때 이 사이트를 보낸다.
 * `cleared` 는 새 카드가 묻는 칸에 넣던 값이 있어 비웠을 때 그 종류와 바뀐 사이트다. 카드가 까닭을 알리게 다음 제출이나 누르기, 화면 열기까지
 * 두고, 카드가 그 칸을 더 묻지 않으면 그 전에도 지운다. 사람이 이 카드에서 간편 로그인을 골라 계정 화면으로 간 것이면 앞 사이트의 비밀번호를
 * 계정 칸에 넣으라는 말로 읽히므로 만들지 않는다. 고르지 않았는데 계정 화면으로 바뀌었으면 만든다.
 */
function useLoginValues(state: LoginCardState | null) {
  const [values, setValues] = useState<LoginValues>({});
  const [valuesSite, setValuesSite] = useState<string | null>(null);
  const [cleared, setCleared] = useState<ClearedValues | null>(null);
  const [chose, setChose] = useState(false);
  /** 사람이 카드에서 눌렀다. 비운 안내를 지우고, 누른 것이 간편 로그인인지 적는다. 요청이 끝난 때와 접지 않는 단추는 `null` 이고 적은 것을 바꾸지 않는다. */
  const pressed = useCallback((provider: boolean | null) => {
    setCleared(null);
    if (provider !== null) setChose(provider);
  }, []);
  const site =
    state !== null && state.fields.length > 0
      ? shownLoginSite(state) || null
      : null;
  if (site !== null && site !== valuesSite) {
    setValuesSite(site);
    if (valuesSite !== null && state !== null) {
      const lost = state.fields.filter(
        (field) => field !== "username" && values[field],
      );
      if (lost.length > 0 && !(chose && state.provider))
        setCleared({
          kind: lost.includes("password") ? "password" : "input",
          site,
        });
      setValues({ username: values.username });
      // 고른 것은 그 이동 한 번에만 쓴다. 뒤에 다른 계정 창으로 바뀌면 사람이 고른 것이 아니다
      setChose(false);
    }
  }
  // 다른 기기에서 낸 로그인이 다음 단계로 넘어간 것처럼 비운 칸을 더 묻지 않으면 안내를 지운다. 화면을 읽는 중이면 곧 칸이 오므로 남긴다
  if (
    cleared !== null &&
    state !== null &&
    state.step !== "JUDGING" &&
    !asksCleared(state, cleared.kind)
  )
    setCleared(null);
  /** 고른 단추를 누르지 못했다. 그 뒤의 이동은 사람이 고른 것이 아니다. */
  const missed = useCallback(() => setChose(false), []);
  return { values, setValues, valuesSite, cleared, pressed, missed };
}

/** 비운 종류의 칸을 카드가 아직 묻는가. 기억한 간편 로그인이 있는 카드는 칸을 숨기고, 저장할지 묻는 카드(`reenter`)는 이미 로그인이 끝나 다시 로그인하라고 하지 않는다. */
function asksCleared(
  state: LoginCardState,
  kind: ClearedValues["kind"],
): boolean {
  if (state.method !== null || state.notice === "reenter") return false;
  return kind === "password"
    ? state.fields.includes("password")
    : state.fields.some(
        (field) => field !== "username" && field !== "password",
      );
}

/**
 * 사람이 보낸 요청의 오류나 거절 안내다. 카드가 다른 단계로 바뀌면 낡은 안내라 보이지 않는다. 화면을 다시 읽거나 누른 일을 하는 동안(`JUDGING`,
 * `WORKING`)은 단계가 바뀐 것으로 보지 않는다.
 */
function useStepFailure(step: LoginCardState["step"] | undefined) {
  const [failed, setFailed] = useState<{
    message: string;
    step: LoginCardState["step"] | undefined;
  } | null>(null);
  const latestStep = useRef(step);
  useLayoutEffect(() => {
    latestStep.current = step;
  });
  const setFailure = useCallback(
    (message: string | null, at?: LoginCardState["step"]) =>
      setFailed(
        message === null ? null : { message, step: at ?? latestStep.current },
      ),
    [],
  );
  const stale =
    failed !== null &&
    failed.step !== undefined &&
    failed.step !== step &&
    step !== "JUDGING" &&
    step !== "WORKING";
  return { failure: stale ? null : (failed?.message ?? null), setFailure };
}

/**
 * 기억한 간편 로그인이면 카드를 펼친 뒤 카드마다 한 번만 고른다. 접힌 카드는 고르지 않아 대화를 열기만 해도 승인 요청이 가지 않는다. 서버가
 * 그 번호의 단추를 못 찾으면 선택지를 돌려준다(설계 「PR7 로그인 방식 저장」). 다른 사이트라 값을 넣지 않은 카드면 고르지 않고
 * 사람이 까닭을 보고 누르게 `true` 를 돌려준다. 화면을 열어 까닭이 지워진 뒤에도 저절로 고르지 않게 그 카드에서는 계속 `true` 다.
 */
function useRememberedMethod(
  state: LoginCardState | null,
  chooseProvider: (option: LoginChoice) => void,
  expanded: boolean,
): boolean {
  const remembered = state?.method ?? null;
  const [asks, setAsks] = useState(false);
  if (state?.refusedReason && !asks) setAsks(true);
  const chosen = useRef(false);
  useEffect(() => {
    if (remembered === null || asks || !expanded || chosen.current) return;
    chosen.current = true;
    chooseProvider(remembered);
  }, [remembered, asks, chooseProvider, expanded]);
  return asks;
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
    if (!next.approval || next.step !== "HUMAN") setDeadline(null);
    else if (remaining !== null) {
      const at = Date.now();
      setNow(at);
      setDeadline(at + remaining * 1000);
    } else if (fresh) setDeadline(null);
  }, []);
  const approval = state?.step === "HUMAN" ? (state.approval ?? null) : null;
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
  state: LoginCardState | null,
  sending: boolean,
  setSending: (sending: boolean) => void,
  setFailure: (failure: string | null) => void,
  setPending: (pending: Pending | null) => void,
  accept: (next: LoginCardState, submitted: boolean) => void,
  bump: () => void,
) {
  async function send(
    step: "action" | "retry" | "method",
    body: { action: string } | { id: string } | undefined,
    pending: Pending | null,
  ) {
    if (sending) return;
    setSending(true);
    setFailure(null);
    setPending(pending);
    bump();
    const result = await callLoginStep(conversationId, handoffId, step, body);
    bump();
    setSending(false);
    setPending(null);
    if (result.ok) accept(result.state, true);
    else setFailure(result.message);
  }
  const step = state?.step;
  return {
    pressApproval: (actionId: string) => {
      const working = actionWorking(step);
      void send(
        "action",
        { action: actionId },
        working ? { working, providerName: null } : null,
      );
    },
    // 사이트 거부 카드의 「다시 해 보기」 는 아이디와 비밀번호를 다시 넣으므로 접는다. 간편 로그인의 계정 탭이면 고른
    // 단추부터 다시 해 다시 누른 화면의 카드라 접지 않는다. 승인 기다림의 「다시 요청」 은 다시 승인을 기다리는 단계라 접지 않는다
    retryApproval: () =>
      void send(
        "retry",
        undefined,
        step === "REJECTED" && !state?.provider
          ? { working: "credentials", providerName: null }
          : null,
      ),
    chooseProvider: (option: LoginChoice) =>
      void send(
        "method",
        { id: option.id },
        { working: "provider", providerName: option.name },
      ),
  };
}

/** 사이트를 모를 때 접힌 줄의 글에 쓰는 빈 자리다. */
const EMPTY_SITE = { site: "", siteName: "", provider: null };

/**
 * 카드 단추를 누를 때 접힌 줄의 종류다. 서버의 `LoginApprovals.pressedKind` 와 같다. 그림 글자의 「다른 그림」 은 같은 칸을 다시 보이므로
 * 접지 않는다.
 */
function actionWorking(step: LoginCardState["step"] | undefined) {
  if (step === "CONSENT") return "consent";
  if (step === "ACCOUNT") return "account";
  if (step === "CAPTCHA") return null;
  return "request";
}

/**
 * 펼친 카드가 끝나지 않은 단계면 `pollMs` 마다, 저장한 로그인으로 다시 로그인하는 동안(`relogging`) 2초마다 카드 상태를 다시 읽는다. 읽기를
 * 시작한 뒤 사람의 요청이 있었으면(`token` 이 바뀌었으면) 그 응답은 버린다(rule-68).
 */
function useStatePolling(
  conversationId: string,
  handoffId: string,
  pollMs: number | null,
  relogging: boolean,
  token: () => string,
  accept: (next: LoginCardState, submitted: boolean) => void,
) {
  useEffect(() => {
    if (pollMs === null) return;
    let alive = true;
    const timer = window.setInterval(() => {
      const started = token();
      void callLoginCard(conversationId, handoffId).then((result) => {
        if (alive && result.ok && started === token())
          accept(result.state, false);
      });
    }, pollMs);
    return () => {
      alive = false;
      window.clearInterval(timer);
    };
  }, [accept, conversationId, token, handoffId, pollMs]);

  // 저장한 로그인으로 다시 로그인하는 동안은 끝나기를 되풀이해 읽는다. 실패하면 카드가 그 단계로 바뀌고, 마치면 넘기기가 닫혀 카드가 사라진다
  useEffect(() => {
    if (!relogging) return;
    let alive = true;
    const timer = window.setInterval(() => {
      const started = token();
      void callLoginCard(conversationId, handoffId).then((result) => {
        if (!alive) return;
        if (!result.ok) window.clearInterval(timer);
        else if (started === token()) accept(result.state, false);
      });
    }, POLL_MS);
    return () => {
      alive = false;
      window.clearInterval(timer);
    };
  }, [accept, conversationId, token, handoffId, relogging]);
}
