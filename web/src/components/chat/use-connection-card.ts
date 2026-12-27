"use client";

import { useCallback, useEffect, useRef, useState } from "react";
import { registerConnection } from "@/lib/connection";
import {
  CARD_OAUTH_CHANNEL,
  oauthOutcomeMessage,
  oauthFailureMessage,
  rememberCardOAuth,
  safeCardOAuthResult,
  startOAuth,
} from "@/lib/connection-oauth";
import {
  readConnectionCard,
  startConnection,
  type ConnectionCard,
} from "@/lib/handoff-connection";

/** 저장한 뒤 「연결했어요」 를 보이고 카드를 닫기까지의 틈이다. */
const DONE_DELAY_MS = 1200;

const NOT_YET = "아직 연결되지 않았어요. 연결을 마친 뒤 다시 눌러 주세요.";
const UNCHECKED =
  "저장했지만 연결 확인이 끝나지 않았어요. 「외부 서비스 연결」에서 확인해 주세요.";

/**
 * 연결 카드의 상태와 저장이다. 카드가 뜬 뒤 저장했는지는 서버만 안다. 연결 칸이 선택인 플러그인은 카드가 뜰 때 이미 연결돼 있어, 카드 API 의
 * `saved` 가 참일 때만 `onFinished` 를 부른다(`docs/features/browser/in-chat-login/design.md` 의 「PR5 연결 칸을 대화에서 받기」).
 */
export function useConnectionCard(
  conversationId: string,
  handoffId: string,
  expanded: boolean,
  onFinished: () => void,
  /** 거짓이면 저장을 알아채도 저절로 닫지 않는다. 앞선 닫기가 실패해 오류를 보이는 동안 닫기를 되풀이하지 않게 한다 */
  autoClose = true,
  /** 사람이 새로 저장하거나 연결을 시작했을 때 부른다 */
  onActed?: () => void,
) {
  const [card, setCard] = useState<ConnectionCard | null>(null);
  const [values, setValues] = useState<Record<string, string>>({});
  const [busy, setBusy] = useState(false);
  const [failure, setFailure] = useState<string | null>(null);
  const [finished, setFinished] = useState(false);
  const finishing = useRef(false);
  const finishedRef = useRef(onFinished);
  const autoCloseRef = useRef(autoClose);
  useEffect(() => {
    finishedRef.current = onFinished;
    autoCloseRef.current = autoClose;
  }, [onFinished, autoClose]);

  /** 다시 읽은 결과를 받는다. 저장을 마쳤으면 참이다. */
  const accept = useCallback(
    (result: Awaited<ReturnType<typeof readConnectionCard>>): boolean => {
      if (!result.ok) {
        setFailure(result.message);
        return false;
      }
      setCard(result.data);
      if (result.data.saved && !finishing.current) {
        finishing.current = true;
        setFinished(true);
        if (autoCloseRef.current)
          window.setTimeout(() => finishedRef.current(), DONE_DELAY_MS);
      }
      return result.data.saved;
    },
    [],
  );

  const refresh = useCallback(
    () => readConnectionCard(conversationId, handoffId).then(accept),
    [conversationId, handoffId, accept],
  );

  useEffect(() => {
    if (!expanded) return;
    void readConnectionCard(conversationId, handoffId).then(accept);
  }, [expanded, conversationId, handoffId, accept]);

  // 단추 연결의 새 창이 결과를 알리거나 이 창이 다시 보이면 다시 읽는다. 알림이 오지 않아도 끝을 놓치지 않게 한다
  const connectorId = card?.connectorId;
  // 카드를 읽을 때마다 새 객체라 의존성에 두면 알림 채널을 닫았다 다시 열어 그사이 온 알림을 놓친다
  const oauth = useRef<ConnectionCard["oauth"]>(null);
  useEffect(() => {
    oauth.current = card?.oauth ?? null;
  }, [card]);
  useEffect(() => {
    if (!connectorId) return;
    const channel =
      typeof BroadcastChannel === "undefined"
        ? null
        : new BroadcastChannel(CARD_OAUTH_CHANNEL);
    if (channel)
      channel.onmessage = (event: MessageEvent) => {
        const result = safeCardOAuthResult(event.data);
        if (!result || result.connectorId !== connectorId) return;
        if (result.outcome === "CONNECTED") void refresh();
        else
          setFailure(
            oauthOutcomeMessage(result.outcome, result.reason, oauth.current),
          );
      };
    const visible = () => {
      if (document.visibilityState === "visible") void refresh();
    };
    document.addEventListener("visibilitychange", visible);
    return () => {
      channel?.close();
      document.removeEventListener("visibilitychange", visible);
    };
  }, [connectorId, refresh]);

  /** 칸 값을 지금 연결 등록 API 로 저장한다. 비밀 칸은 응답을 받으면 비운다. */
  const save = async () => {
    if (!card) return;
    setBusy(true);
    setFailure(null);
    onActed?.();
    const sent = Object.fromEntries(
      Object.entries(values).filter(([, value]) => value.trim() !== ""),
    );
    const result = await registerConnection(card.connectorId, sent);
    setValues({});
    setBusy(false);
    if (!result.ok) return setFailure(result.message);
    if (!(await refresh())) setFailure(UNCHECKED);
  };

  /** 단추 연결을 새 창에서 시작한다. 팝업 차단을 피하려고 누르는 순간 빈 창을 열고, 열지 못하면 이 창으로 간다. */
  const connect = async () => {
    if (!card) return;
    setBusy(true);
    setFailure(null);
    onActed?.();
    const popup = window.open("", "_blank");
    const result = await startOAuth(card.connectorId, values);
    setBusy(false);
    if (!result.ok) {
      popup?.close();
      return setFailure(oauthFailureMessage(card.oauth, result));
    }
    if (popup) {
      rememberCardOAuth(card.connectorId);
      popup.opener = null;
      popup.location.href = result.data.authorizeUrl;
    } else {
      window.location.assign(result.data.authorizeUrl);
    }
  };

  /**
   * 칸이 없는 플러그인의 「연결하기」 다. 확인이 통과하면 다시 읽어 저장을 알아채고, 로그인 화면에서 멈췄으면 서버가 카드를 로그인 카드로 바꾼다.
   * 바뀐 카드는 대화가 다시 읽어 보인다.
   */
  const begin = async () => {
    setBusy(true);
    setFailure(null);
    onActed?.();
    const result = await startConnection(conversationId, handoffId);
    setBusy(false);
    if (!result.ok) return setFailure(result.message);
    if (result.data.result === "LOGIN") return;
    if (!(await refresh())) setFailure(UNCHECKED);
  };

  /** 연결 화면에서 마쳤다고 누른 때다. 아직이면 알린다. */
  const recheck = () => {
    onActed?.();
    void refresh().then((saved) => {
      if (!saved) setFailure(NOT_YET);
    });
  };

  return {
    card,
    values,
    setValues,
    busy,
    failure,
    finished,
    save,
    connect,
    begin,
    recheck,
    /** 카드를 처음 읽지 못했을 때 다시 읽는다 */
    reload: () => {
      setFailure(null);
      void refresh();
    },
  };
}
