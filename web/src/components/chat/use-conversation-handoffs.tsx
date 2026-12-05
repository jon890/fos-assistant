"use client";

import {
  useCallback,
  useEffect,
  useRef,
  useState,
  type Dispatch,
  type SetStateAction,
} from "react";
import { usePathname, useRouter, useSearchParams } from "next/navigation";
import {
  giveBackSends,
  handoffCloseSends,
  handoffDoneText,
  HUMAN_BROWSER_DONE,
  handoffKey,
  inChatHandoff,
  newHandoffs,
  type Handoff,
  type HandoffAction,
} from "@/lib/handoff";
import { closeHandoff, readHandoffs } from "@/lib/handoff-api";
import { HANDOFF_ENTRY_PARAM, handoffEntry } from "@/lib/notification";
import type { SidePanelTarget } from "./conversation-session-types";
import { HandoffCard } from "./handoff-list";
import { HandoffBrowser } from "./handoff-browser";
import { ConnectionCard } from "./connection-card";
import { LoginCard } from "./login-card";
import { EMPTY_SHARE, mergeShare, type LoginShare } from "./use-login-share";

/** 대화마다 마지막으로 읽은 목록이다. `ok` 는 읽기에 성공했는지다. 실패한 첫 읽기는 빈 목록으로 둔다. */
type Loaded = { conversationId: string; handoffs: Handoff[]; ok: boolean };

/** 대화마다 들고 있는 번호 묶음이다. 대화가 바뀌면 버린다. */
type Ids = { conversationId: string; ids: ReadonlySet<string> };

const EMPTY_EXECUTIONS: readonly number[] = [];

function idsFor(current: Ids | null, conversationId: string): Set<string> {
  return new Set(
    current?.conversationId === conversationId ? current.ids : undefined,
  );
}

/**
 * 대화의 화면 넘기기 카드와 옆 패널의 「내 브라우저」 탭을 잇는다. 동작은 `docs/features/browser/user-browser/README.md` 의 「대화 위 화면」 이 갖는다.
 *
 * <p>카드 목록은 `refreshKey` 가 바뀌면 다시 읽는다. 넘기기를 적거나 닫을 때 오는 대화 사건이 올린다. 처음 성공한 읽기의
 * 번호를 기억해, 그 뒤에 처음 보인 로그인과 연결 넘기기에서만 답 아래 카드로 간다. 새 넘기기가 와도 옆 패널은 열지 않고
 * 사람이 카드의 단추로 연다(user-browser spec REQ2 개정, 사용자 2026-12-02). 주소의 `handoff=<이 대화 번호>`(알림 진입,
 * 옛 주소는 `handoff=open`)는 가장 최근 넘기기를 연다. 로그인 알림은 해당 대화의 로그인 카드로 옮기고 주소에서 진입 값을 지운다.
 */
export function useConversationHandoffs({
  conversationId,
  refreshKey,
  panelTarget,
  setPanelTarget,
  closePanel,
  submit,
  attached,
  shownAnswers,
  writable,
}: {
  conversationId: string | null;
  refreshKey: number;
  panelTarget: SidePanelTarget | null;
  setPanelTarget: Dispatch<SetStateAction<SidePanelTarget | null>>;
  closePanel: () => void;
  submit: (text: string) => void;
  /** 맡긴 일 카드 안에 그리는 넘기기다. 답 아래나 대화 맨 아래의 따로 선 카드와 수에서 뺀다 */
  attached: ReadonlySet<string>;
  shownAnswers: ReadonlySet<number>;
  writable: boolean;
}) {
  const [loginScreen, setLoginScreen] = useState<string | null>(null);
  const [loginError, setLoginError] = useState<{
    id: string;
    message: string;
  } | null>(null);
  const [loginJump, setLoginJump] = useState<string | null>(null);
  const [loaded, setLoaded] = useState<Loaded | null>(null);
  // 로그인 카드의 상태를 넘기기 번호별로 둔다. 응답이 끝나 카드의 자리가 바뀌어 새로 그려져도 마지막 상태와 제출 응답을 이어받는다
  const [loginShares, setLoginShares] = useState<Record<string, LoginShare>>(
    {},
  );
  const patchLogin = useCallback(
    (id: string, patch: Partial<LoginShare>) =>
      setLoginShares((previous) => ({
        ...previous,
        [id]: mergeShare(previous[id] ?? EMPTY_SHARE, patch),
      })),
    [],
  );
  /** 단추를 누른 넘기기다. 서버가 닫기 전에 다시 누르지 않게 감춘다. 닫기 요청이 실패하면 다시 보인다. */
  const [hidden, setHidden] = useState<Ids | null>(null);
  /** 이어 가게 닫은 넘기기를 띄운 실행이다. 요청 카드가 이어 가는 실행을 그 카드에 묶으려고 읽는다(chat-service-connection spec DECISION98). */
  const [resumed, setResumed] = useState<{
    conversationId: string;
    ids: readonly number[];
  } | null>(null);
  /** 처음 성공한 읽기부터 본 번호다. 여기에 없는 번호가 새 카드다. */
  const seen = useRef<Ids | null>(null);
  const hiddenRef = useRef(hidden);
  useEffect(() => {
    hiddenRef.current = hidden;
  }, [hidden]);
  const searchParams = useSearchParams();
  // 보관함 대화의 넘기기 알림은 「할 일」 탭이 맡는다(`useTodoPanelControl`). 여기서는 이 대화의 넘기기만 연다.
  const entry =
    handoffEntry(searchParams.get(HANDOFF_ENTRY_PARAM), conversationId) ===
    "here";
  const router = useRouter();
  const pathname = usePathname();

  const open = useCallback(
    (handoff: Handoff) => {
      if (!inChatHandoff(handoff.need))
        setPanelTarget({ kind: "todo", tab: "browser", handoff });
    },
    [setPanelTarget],
  );

  useEffect(() => {
    if (conversationId === null) return;
    let stale = false;
    void readHandoffs(conversationId).then((result) => {
      if (stale) return;
      if (!result.ok) {
        setLoaded((current) =>
          current?.conversationId === conversationId
            ? current
            : { conversationId, handoffs: [], ok: false },
        );
        return;
      }
      const hiddenIds = idsFor(hiddenRef.current, conversationId);
      const shown = result.data.filter(
        (handoff) => !hiddenIds.has(handoff.handoffId),
      );
      const known =
        seen.current?.conversationId === conversationId ? seen.current : null;
      // 처음 성공한 읽기의 카드는 이미 있던 것이라 건너뛴다. 그 뒤에 처음 보인 것 가운데 가장 최근 것이 로그인이면 그 카드로 간다.
      const fresh = known ? newHandoffs(known.ids, shown)[0] : undefined;
      if (writable && fresh && inChatHandoff(fresh.need))
        setLoginJump(handoffKey(fresh));
      seen.current = {
        conversationId,
        ids: new Set([
          ...idsFor(known, conversationId),
          ...result.data.map(handoffKey),
        ]),
      };
      // 보이던 넘기기가 닫혔으면 「내 브라우저」 탭의 패널을 닫고, 「할 일」 탭이면 기억만 지운다. 다른 옆 패널은 건드리지 않는다.
      const openIds = new Set(shown.map((handoff) => handoff.handoffId));
      setPanelTarget((previous) =>
        previous?.kind === "todo" &&
        previous.handoff !== null &&
        !openIds.has(previous.handoff.handoffId)
          ? previous.tab === "browser"
            ? null
            : { ...previous, handoff: null }
          : previous,
      );
      setLoaded({ conversationId, handoffs: result.data, ok: true });
    });
    return () => {
      stale = true;
    };
  }, [conversationId, refreshKey, setPanelTarget, writable]);

  const current =
    loaded !== null && loaded.conversationId === conversationId ? loaded : null;
  const hiddenIds = idsFor(hidden, conversationId ?? "");
  const shown = (current?.handoffs ?? []).filter(
    (handoff) => !hiddenIds.has(handoff.handoffId),
  );
  const ready = current?.ok === true;
  const latest = shown[0];
  // 알림으로 들어온 로그인 카드는 펼친다. 카드가 그려지기 전에 진입 값이 지워져도 펼친 채로 두게 기억한다
  if (
    entry &&
    ready &&
    writable &&
    latest !== undefined &&
    inChatHandoff(latest.need) &&
    loginJump !== handoffKey(latest)
  )
    setLoginJump(handoffKey(latest));

  // 알림에서 들어왔다. 같은 대화를 보는 중에 눌러도 검색어가 바뀌어 여기로 온다. 성공한 읽기가 있을 때 처리한다.
  useEffect(() => {
    if (!entry || !ready) return;
    if (latest) open(latest);
    // 경로는 그대로라 대화 화면이 다시 만들어지지 않고 입력창의 글과 첨부가 남는다. 다른 검색어는 둔다.
    const rest = new URLSearchParams(searchParams.toString());
    rest.delete(HANDOFF_ENTRY_PARAM);
    const query = rest.toString();
    router.replace(query ? `${pathname}?${query}` : pathname);
  }, [entry, ready, latest, open, router, pathname, searchParams]);

  // 카드의 단추다. 서버가 그 카드 하나만 닫고, 처음 닫은 「다 했어요」 일 때만 사이트 이름을 붙인 이어 가는 글을 보낸다(mobile-default-chat spec REQ3, REQ4).
  // 그만뒀으면 서버가 비서의 마무리 답(못 쓰면 알림 줄)을, 이어 갈 수 없으면 알림 줄을 남기므로 여기서는 보내지 않는다. 그만두는 글을 보내면 비서가 다른 일을 멈출 수 있다.
  const done = useCallback(
    (handoff: Handoff, action: HandoffAction) => {
      if (conversationId === null) return;
      const id = handoff.handoffId;
      if (inChatHandoff(handoff.need)) setLoginError(null);
      setHidden((previous) => ({
        conversationId,
        ids: new Set([...idsFor(previous, conversationId), id]),
      }));
      if (!inChatHandoff(handoff.need)) {
        setPanelTarget((previous) =>
          previous?.kind === "todo" ? null : previous,
        );
      }
      void closeHandoff(conversationId, id, action.outcome).then((result) => {
        if (!result.ok) {
          if (inChatHandoff(handoff.need))
            setLoginError({ id, message: result.message });
          setHidden((previous) => {
            const ids = idsFor(previous, conversationId);
            ids.delete(id);
            return { conversationId, ids };
          });
          return;
        }
        // 보관함 대화(`writable` 거짓)에는 이어 가는 글을 보낼 수 없다. 로그인은 서버가 원래 대화에서 이어 간다.
        const sends = writable && handoffCloseSends(result.data.result);
        // 맡긴 일 카드의 넘기기는 하위 작업이 이어 가므로 요청 카드에 묶을 실행이 없다.
        const origin = attached.has(id) ? null : handoff.originExecutionId;
        if ((sends || result.data.result === "RESUMED") && origin != null)
          setResumed((previous) => ({
            conversationId,
            ids: [
              ...(previous?.conversationId === conversationId
                ? previous.ids
                : []),
              origin,
            ],
          }));
        if (sends)
          submit(handoffDoneText(handoff, result.data.siteName ?? null));
      });
    },
    [attached, conversationId, setPanelTarget, submit, writable],
  );

  // 패널의 「돌려주기」 다. 결제 밖의 열린 넘기기가 있을 때만 정해 둔 글을 보낸다(user-browser spec DECISION12, DECISION24).
  // 카드는 닫지 않는다. 플러그인의 다음 호출이 넘기기 없이 끝나면 서버가 닫는다(mobile-default-chat spec DECISION23).
  const givenBack = useCallback(() => {
    if (giveBackSends(shown.filter((handoff) => !inChatHandoff(handoff.need))))
      submit(HUMAN_BROWSER_DONE);
  }, [shown, submit]);

  const panelHandoff =
    panelTarget?.kind === "todo" ? panelTarget.handoff : null;
  const others = shown.filter((handoff) => !inChatHandoff(handoff.need));
  const loose = others.filter((handoff) => !attached.has(handoff.handoffId));
  // 보관함 대화의 로그인과 연결 카드도 그 대화에 그린다. 기본 대화의 「다른 대화에서 기다리는 것」 줄이 이리로 온다(chat-flow-only spec REQ3).
  const logins = shown.filter((handoff) => inChatHandoff(handoff.need));
  // 맡긴 일 카드에 묶인 로그인과 연결 카드는 그 일 카드 안에 그린다(chat-service-connection spec DECISION100).
  const looseLoginIds = new Set(
    logins
      .filter((handoff) => !attached.has(handoff.handoffId))
      .map((handoff) => handoff.handoffId),
  );
  // 넘기기 카드는 승인 카드처럼 대화 흐름에 그린다(chat-flow-only spec REQ1). 위 막대 한 줄과 알림 진입이 찾는 표시를 단다.
  const otherCard = (handoff: Handoff) => (
    <div key={handoff.handoffId} data-flow-todo="true">
      {writable ? (
        <HandoffCard
          handoff={handoff}
          onOpen={() => open(handoff)}
          onDone={(action) => done(handoff, action)}
        />
      ) : (
        // 보관함 대화에는 이어 가는 글을 보낼 수 없어 「그만할래요」 만 둔다(single-chat-ui design DECISION9).
        <HandoffCard
          handoff={handoff}
          onStop={() => done(handoff, { label: "그만할래요", outcome: "STOP" })}
        />
      )}
    </div>
  );
  const loginCards = logins.map((handoff) => ({
    handoffId: handoff.handoffId,
    executionId: handoff.originExecutionId,
    card: !conversationId ? null : handoff.need === "CONNECTION" ? (
      <ConnectionCard
        key={handoff.handoffId}
        conversationId={conversationId}
        handoff={handoff}
        jump={loginJump?.startsWith(`${handoff.handoffId}@`) ?? false}
        jumpFromNotice={entry && handoff.handoffId === latest?.handoffId}
        error={
          loginError?.id === handoff.handoffId ? loginError.message : undefined
        }
        onDone={done}
      />
    ) : (
      <LoginCard
        key={handoff.handoffId}
        conversationId={conversationId}
        handoff={handoff}
        jump={loginJump?.startsWith(`${handoff.handoffId}@`) ? loginJump : null}
        jumpFromNotice={entry && handoff.handoffId === latest?.handoffId}
        screenOpen={handoff.handoffId === loginScreen}
        shared={{
          value: loginShares[handoff.handoffId] ?? EMPTY_SHARE,
          patch: (patch) => patchLogin(handoff.handoffId, patch),
        }}
        error={
          loginError?.id === handoff.handoffId ? loginError.message : undefined
        }
        onScreenChange={(open) =>
          setLoginScreen(open ? handoff.handoffId : null)
        }
        onDone={done}
      />
    ),
  }));
  return {
    /** 이 대화의 넘기기 목록을 한 번이라도 성공해 읽었는지다. 알림 진입이 넘기기 카드까지 그려진 뒤 맨 위 카드를 찾으려고 쓴다 */
    ready,
    count: loose.length,
    shown: others,
    /** 그 대화의 열린 넘기기 전부다. 브라우저 카드와 상태 줄이 답마다 기다림을 정할 때 읽는다 */
    all: shown,
    loginVersion: logins.map((handoff) => handoff.handoffId).join(","),
    looseLogins: loginCards
      .filter(
        ({ handoffId, executionId }) =>
          looseLoginIds.has(handoffId) &&
          (executionId == null || !shownAnswers.has(executionId)),
      )
      .map(({ card }) => card),
    loginCardsFor: (executionId: number | null | undefined) =>
      loginCards
        .filter(
          (login) =>
            looseLoginIds.has(login.handoffId) &&
            executionId != null &&
            login.executionId === executionId,
        )
        .map(({ card }) => card),
    /** 맡긴 일 카드 안에 그릴 로그인과 연결 카드다 */
    attachedLoginCards: (handoffIds: readonly string[]) =>
      loginCards
        .filter((login) => handoffIds.includes(login.handoffId))
        .map(({ card }) => card),
    /** 이 화면에서 이어 가게 닫은 넘기기를 띄운 실행이다 */
    resumedFrom:
      resumed !== null && resumed.conversationId === conversationId
        ? resumed.ids
        : EMPTY_EXECUTIONS,
    open,
    done,
    /** 그 답 아래에 그릴, 맡긴 일 카드에 묶이지 않은 로그인과 연결 밖의 넘기기 카드다 */
    othersFor: (executionId: number | null | undefined) =>
      loose
        .filter(
          (handoff) =>
            executionId != null &&
            handoff.originExecutionId === executionId &&
            shownAnswers.has(executionId),
        )
        .map(otherCard),
    /** 띄운 답이 화면에 없는 넘기기 카드다. 대화 맨 아래에 그린다 */
    looseOthers: loose
      .filter(
        (handoff) =>
          handoff.originExecutionId == null ||
          !shownAnswers.has(handoff.originExecutionId),
      )
      .map(otherCard),
    othersVersion: loose.map((handoff) => handoff.handoffId).join(","),
    browser: panelHandoff ? (
      <HandoffBrowser
        key={panelHandoff.handoffId}
        handoff={panelHandoff}
        onClose={closePanel}
        onDone={(action) => done(panelHandoff, action)}
        conversationId={conversationId}
        onGivenBack={givenBack}
      />
    ) : null,
    givenBack,
  };
}
