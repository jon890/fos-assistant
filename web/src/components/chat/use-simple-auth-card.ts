"use client";

import {
  useCallback,
  useEffect,
  useLayoutEffect,
  useRef,
  useState,
  useSyncExternalStore,
} from "react";
import {
  callSimpleAuthCard,
  type SimpleAuthCardState,
  type SimpleAuthValues,
} from "@/lib/handoff-simple-auth";

/** 승인을 기다리는 동안 다시 읽는 간격이다(설계 「PR8 간편인증 카드」). */
const POLL_MS = 2_000;
/** 끝난 안내를 보인 뒤 카드를 닫기까지의 틈이다. 로그인 카드와 같다. */
const DONE_DELAY_MS = 1_500;
/** 처음 읽기가 겹침(409)이나 일시 실패로 끝났을 때 다시 읽는 간격과 최대 횟수다. */
const INITIAL_RETRY_MS = 1_500;
const INITIAL_RETRY_MAX = 5;

/**
 * 카드가 지워졌다 다시 그려져도 이어받을 상태다. 답이 끝나 카드의 자리가 바뀌면 카드가 새로 그려지는데, 그 사이에 도는 요청의 응답과 보내는 중
 * 표시를 잃지 않게 넘기기 번호마다 모듈에 둔다. 값(본인 정보)은 두지 않는다. `rev` 는 사람이 보낸 요청의 시작과 끝마다 오르고, 그 앞에 시작한
 * 읽기의 응답이 늦게 오면 버리는 데 쓴다(rule-68).
 */
type Entry = {
  state: SimpleAuthCardState | null;
  sending: boolean;
  rev: number;
};
const EMPTY: Entry = { state: null, sending: false, rev: 0 };
/**
 * 저절로 마침을 보낸 넘기기다. 거절되거나 다시 열린 카드가 끝난 상태로 그려져도 되풀이하지 않는다. 서버가 끝 아닌 단계를 알리면 지워, 다음 끝은 다시 저절로
 * 마친다. 로그인 카드와 같다.
 */
const autoFinished = new Set<string>();
const entries = new Map<string, Entry>();
const listeners = new Map<string, Set<() => void>>();

function patchEntry(id: string, patch: Partial<Entry>) {
  entries.set(id, { ...(entries.get(id) ?? EMPTY), ...patch });
  listeners.get(id)?.forEach((listener) => listener());
}

function useEntry(id: string): Entry {
  const subscribe = useCallback(
    (listener: () => void) => {
      const set = listeners.get(id) ?? new Set();
      set.add(listener);
      listeners.set(id, set);
      return () => {
        set.delete(listener);
        if (set.size === 0) listeners.delete(id);
      };
    },
    [id],
  );
  return useSyncExternalStore(
    subscribe,
    () => entries.get(id) ?? EMPTY,
    () => EMPTY,
  );
}

/**
 * 간편인증 카드의 상태를 읽고 값을 보낸다. 처음 그릴 때 한 번 읽고, 승인을 기다리는 동안(`APPROVAL`) 펼친 카드는 2초마다 다시 읽는다.
 * 끝(`DONE`)이면 안내를 보인 뒤 `onFinished` 를 부른다. 원격 화면(`SCREEN`)은 저절로 열지 않고 사람이 단추를 누를 때 연다(스펙 DECISION64 와
 * 같다). 보낸 뒤 가린 칸(주민등록번호 뒷자리)은 응답을 받으면 비운다. 동작은
 * `docs/features/connectors/chat-service-connection/design.md` 의 「PR8 간편인증 카드」 가 갖는다.
 */
export function useSimpleAuthCard(
  conversationId: string,
  handoffId: string,
  expanded: boolean,
  onFinished: () => void,
  /** 사람이 새로 보냈을 때 부른다 */
  onActed?: () => void,
) {
  const { state, sending } = useEntry(handoffId);
  const [values, setValues] = useState<SimpleAuthValues>({});
  const [failure, setFailure] = useState<string | null>(null);
  // 보낸 뒤 서버가 다시 칸을 물었다. 일부 칸만 보냈거나 저장한 정보로 채우지 못한 경우다
  const [asked, setAsked] = useState(false);
  const [loadFailure, setLoadFailure] = useState<string | null>(null);
  const [loadTry, setLoadTry] = useState(0);
  const latest = useRef(onFinished);
  useLayoutEffect(() => {
    latest.current = onFinished;
  });
  const rev = useCallback(() => entries.get(handoffId)?.rev ?? 0, [handoffId]);
  const bump = useCallback(
    () => patchEntry(handoffId, { rev: rev() + 1 }),
    [handoffId, rev],
  );
  const accept = useCallback(
    (next: SimpleAuthCardState) => patchEntry(handoffId, { state: next }),
    [handoffId],
  );

  // 처음 읽기다. 겹침이나 일시 실패면 잠시 뒤 다시 읽고, 몇 번 실패하면 오류와 「다시 읽기」 를 보인다
  useEffect(() => {
    let alive = true;
    let timer: number | null = null;
    const started = rev();
    const read = (attempt: number) => {
      void callSimpleAuthCard(conversationId, handoffId).then((result) => {
        if (!alive) return;
        if (result.ok) {
          setLoadFailure(null);
          if (started === rev()) accept(result.state);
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
  }, [accept, conversationId, handoffId, loadTry, rev]);

  // 승인을 기다리는 동안 펼친 카드는 2초마다 다시 읽는다. 읽기를 시작한 뒤 사람의 요청이 있었으면 그 응답은 버린다
  const polling = expanded && !sending && state?.step === "APPROVAL";
  useEffect(() => {
    if (!polling) return;
    let alive = true;
    const timer = window.setInterval(() => {
      const started = rev();
      void callSimpleAuthCard(conversationId, handoffId).then((result) => {
        if (alive && result.ok && started === rev()) accept(result.state);
      });
    }, POLL_MS);
    return () => {
      alive = false;
      window.clearInterval(timer);
    };
  }, [accept, conversationId, handoffId, polling, rev]);

  // 끝났으면 안내를 보인 뒤 닫는다. 카드가 새로 그려져 끝난 상태를 이어받아도 닫되, 저절로 보내는 마침은 끝마다 한 번뿐이다
  const done = state?.step === "DONE";
  const leftDone = state !== null && !done;
  useEffect(() => {
    if (leftDone) autoFinished.delete(handoffId);
  }, [leftDone, handoffId]);
  useEffect(() => {
    if (!done) return;
    const timer = window.setTimeout(() => {
      if (autoFinished.has(handoffId)) return;
      autoFinished.add(handoffId);
      latest.current();
    }, DONE_DELAY_MS);
    return () => window.clearTimeout(timer);
  }, [done, handoffId]);

  const apps = state?.apps ?? [];
  const fields = state?.fields ?? [];
  const ready =
    state?.step === "FORM" &&
    (apps.length === 0 || apps.some((app) => app.id === values.app)) &&
    fields.every((field) => (values[field.kind] ?? "").trim() !== "") &&
    (apps.length > 0 || fields.length > 0 || state.saved);

  async function submit() {
    if (!ready || sending) return;
    // 카드가 물은 칸과 고른 앱만 보낸다. 묻지 않은 칸은 저장한 본인 정보로 서버가 채운다
    const body: SimpleAuthValues = {};
    if (apps.length > 0) body.app = values.app;
    for (const field of fields) body[field.kind] = values[field.kind] ?? "";
    patchEntry(handoffId, { sending: true });
    setFailure(null);
    onActed?.();
    bump();
    const result = await callSimpleAuthCard(conversationId, handoffId, body);
    bump();
    // 가린 칸은 응답을 받으면 비운다. 다시 묻는 단계(FORM)면 나머지는 고쳐 쓰도록 남기고, 다른 단계로 넘어가면 모두 비운다
    // (설계 「PR8 간편인증 카드」)
    const secrets = new Set<string>(
      fields.filter((field) => field.secret).map((field) => field.kind),
    );
    const again = result.ok && result.state.step === "FORM";
    setValues((current) =>
      again
        ? Object.fromEntries(
            Object.entries(current).filter(
              ([key]) => !secrets.has(key) && key !== "rrn_back",
            ),
          )
        : {},
    );
    setAsked(again);
    patchEntry(handoffId, { sending: false });
    if (result.ok) accept(result.state);
    else setFailure(result.message);
  }

  return {
    state,
    values,
    setValues,
    sending,
    failure,
    asked,
    loadFailure: state === null ? loadFailure : null,
    reload: () => {
      setLoadFailure(null);
      setLoadTry((count) => count + 1);
    },
    ready,
    submit,
    /** 끝난 카드에서 사람이 먼저 마쳤다. 저절로 한 번 더 보내지 않는다 */
    finishedByHand: () => {
      if (done) autoFinished.add(handoffId);
    },
  };
}
