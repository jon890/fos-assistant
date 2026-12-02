"use client";

import {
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
} from "@/lib/handoff-login";

/** 휴대폰 승인을 기다리는 동안 다시 읽는 간격이다. */
const SETTLED_POLL_MS = 2_000;
/** 승인을 이만큼 기다리면 그 자리에 화면을 연다. */
export const SETTLED_LIMIT_MS = 5 * 60_000;
/** 끝난 안내를 보인 뒤 카드를 닫기까지의 틈이다. */
const DONE_DELAY_MS = 1_500;

export type LoginValues = Partial<Record<LoginField, string>>;

/**
 * 로그인 카드의 상태를 읽고 값을 제출한다. 처음 그릴 때 한 번 읽고, 휴대폰 승인을 기다리는 동안 2초마다 다시 읽는다. 끝이면 안내를 보인 뒤
 * `onFinished` 를 부르고, 제출 뒤 칸을 알아보지 못하거나 승인을 5분 넘게 기다리면 원격 화면을 연다. 화면을 열 때는 서버가 로그인 탭에 제출
 * 감지를 걸고 그 탭(`screenTab`)을 돌려준다. 화면의 「다 했어요」 는 서버가 받은 값을 저장하거나, 못 받았으면 `reenter` 로 칸을 다시 보인다.
 * 동작은 `docs/features/browser/in-chat-login/design.md` 의 「PR1 카드 API」 단계 표와 「PR2 저장」 이 갖는다.
 */
export function useLoginCard(
  conversationId: string,
  handoffId: string,
  onFinished: () => void,
  onScreen: () => void,
) {
  const [state, setState] = useState<LoginCardState | null>(null);
  const [values, setValues] = useState<LoginValues>({});
  const [sending, setSending] = useState(false);
  const [failure, setFailure] = useState<string | null>(null);
  const [screenTab, setScreenTab] = useState<string | null>(null);
  const settledSince = useRef<number | null>(null);
  const screenOpening = useRef(false);
  const finished = useRef(false);
  const finishTimer = useRef<number | null>(null);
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
      if (next.step === "SETTLED") settledSince.current ??= Date.now();
      else settledSince.current = null;
      // 다시 넣어 달라는 끝은 사람이 저장하거나 「저장 안 함」 을 누를 때까지 닫지 않는다
      if (
        next.step === "DONE" &&
        next.notice !== "reenter" &&
        !finished.current
      ) {
        finished.current = true;
        finishTimer.current = window.setTimeout(
          () => latest.current.onFinished(),
          DONE_DELAY_MS,
        );
      }
      if (next.step === "UNKNOWN" && submitted) openScreen();
    },
    [openScreen],
  );

  // 카드가 사라지면 끝난 안내 뒤의 닫기를 보내지 않는다
  useEffect(
    () => () => {
      if (finishTimer.current !== null)
        window.clearTimeout(finishTimer.current);
    },
    [],
  );

  useEffect(() => {
    let alive = true;
    void callLoginCard(conversationId, handoffId).then((result) => {
      if (alive && result.ok) accept(result.state, false);
    });
    return () => {
      alive = false;
    };
  }, [accept, conversationId, handoffId]);

  const settled = state?.step === "SETTLED";
  useEffect(() => {
    if (!settled) return;
    const timer = window.setInterval(() => {
      if (
        settledSince.current !== null &&
        Date.now() - settledSince.current >= SETTLED_LIMIT_MS
      ) {
        // 화면을 연 뒤에는 더 읽지 않는다
        window.clearInterval(timer);
        openScreen();
        return;
      }
      void callLoginCard(conversationId, handoffId).then((result) => {
        if (result.ok) accept(result.state, false);
      });
    }, SETTLED_POLL_MS);
    return () => window.clearInterval(timer);
  }, [accept, conversationId, handoffId, openScreen, settled]);

  // 저장한 로그인으로 다시 로그인하는 동안은 끝나기를 되풀이해 읽는다. 실패하면 카드가 그 단계로 바뀌고, 마치면 넘기기가 닫혀 카드가 사라진다
  const relogging = state?.notice === "relogging";
  useEffect(() => {
    if (!relogging) return;
    const timer = window.setInterval(() => {
      void callLoginCard(conversationId, handoffId).then((result) => {
        if (result.ok) accept(result.state, false);
        else window.clearInterval(timer);
      });
    }, SETTLED_POLL_MS);
    return () => window.clearInterval(timer);
  }, [accept, conversationId, handoffId, relogging]);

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
    const result = await callLoginCard(conversationId, handoffId, body);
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
    const result = await callLoginStep(conversationId, handoffId, "done");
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

  return {
    state,
    values,
    setValues,
    sending,
    failure,
    ready,
    settled,
    submit,
    screenTab,
    openScreen,
    finishScreen,
    reenter: state?.notice === "reenter",
  };
}
