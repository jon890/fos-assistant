"use client";

import {
  useCallback,
  useEffect,
  useRef,
  useState,
  type ReactNode,
} from "react";
import { usePathname, useRouter, useSearchParams } from "next/navigation";
import {
  HANDOFF_PRESS_AGAIN,
  handoffKey,
  handoffsInOrder,
  inChatHandoff,
  newHandoffs,
  opensScreen,
  type Handoff,
  type HandoffAction,
} from "@/lib/handoff";
import { closeHandoff, readHandoffs, reopenLogin } from "@/lib/handoff-api";
import { handoffCloseError } from "@/lib/handoff-retry";
import { closedLoginLines } from "@/lib/closed-login";
import { HANDOFF_ENTRY_PARAM, handoffEntry } from "@/lib/notification";
import { CardDock, CardSlot, DockedCard } from "./card-dock";
import { ClosedLogin } from "./closed-login";
import { HandoffCard } from "./handoff-list";
import { HandoffScreen, useHandoffWatches } from "./handoff-screen";
import { FLOW_SEEK_EVENT } from "./todo-entry-focus";
import { FoldAway } from "./fold-away";
import { InChatHandoffCard } from "./in-chat-handoff-card";
import { useHandoffResumes } from "./use-handoff-resumes";
import { loginCardSlots } from "./login-card-slots";
import {
  EMPTY_SHARE,
  mergeShare,
  type LoginShare,
  type LoginSharePatch,
  useLoginScreenRequests,
} from "./use-login-share";
import { finishReopened, type FinishEnd } from "./use-auto-finish";

/** 대화마다 마지막으로 읽은 목록이다. `ok` 는 읽기에 성공했는지다. 실패한 첫 읽기는 빈 목록으로 둔다. */
type Loaded = { conversationId: string; handoffs: Handoff[]; ok: boolean };

/** 대화마다 들고 있는 번호 묶음이다. 대화가 바뀌면 버린다. */
type Ids = { conversationId: string; ids: ReadonlySet<string> };

type Leaving = {
  conversationId: string;
  handoffs: ReadonlyMap<string, Handoff>;
};

const REOPEN_FAILED = "다시 열지 못했어요. 잠시 뒤 다시 눌러 주세요.";

const NO_LEAVING: ReadonlyMap<string, Handoff> = new Map();

function idsFor(current: Ids | null, conversationId: string): Set<string> {
  return new Set(
    current?.conversationId === conversationId ? current.ids : undefined,
  );
}

/** 메시지 목록에 맨 아래 따라가기를 멈추라고 알린다. 펼친 원격 화면을 새 답이 밀어내지 않게 한다 */
function stopFollowing(conversationId: string | null) {
  document
    .querySelector(
      conversationId === null
        ? '[data-testid="message-scroll"]'
        : `[data-testid="message-scroll"][data-conversation-id="${conversationId}"]`,
    )
    ?.dispatchEvent(new Event(FLOW_SEEK_EVENT));
}

/** 마침을 누른 카드다. `after` 는 누를 때까지 받은 가장 큰 메시지 번호다 */
type Pressed = { conversationId: string; handoff: Handoff; after: number };

/** 카드를 누른 뒤에 생긴 실패 알림 줄이 있는가. */
function keptAfter(keptLine: number | null, after: number): boolean {
  return keptLine !== null && keptLine > after;
}

/**
 * 대화의 화면 넘기기 카드와 그 카드 자리의 원격 화면을 잇는다. 동작은 `docs/features/browser/user-browser/flow.md` 의 「대화 위 화면」 이 갖는다.
 *
 * <p>카드 목록은 `refreshKey` 가 바뀌면 다시 읽는다. 넘기기를 적거나 닫을 때 오는 대화 사건이 올린다. 처음 성공한 읽기의
 * 번호를 기억해, 그 뒤에 처음 보인 로그인과 연결 넘기기에서만 답 아래 카드로 간다. 새 넘기기가 와도 원격 화면은 펼치지 않고
 * 사람이 카드의 단추로 연다(user-browser spec REQ2 개정, 사용자 2026-12-02).
 * <p>펼친 넘기기는 한 번에 하나(`screen`)이고 대화 화면 상태라 새 답에는 그대로, 다른 곳에 갔다 오면 접힌다(todo-screen spec DECISION17).
 * 주소 바뀜의 기준은 넘기기 번호마다 들어 카드가 자리를 옮겨도 남는다. 주소의 `handoff=<이 대화 번호>`(알림 진입, 옛 주소는
 * `handoff=open`)는 가장 최근 넘기기를 연다. 로그인과 연결이면 그 카드를 펼치고, 그 밖이면 원격 화면을 펼친 뒤 그 카드로 갈
 * 번호를 `entrySeek` 로 알린다. 어느 경우든 주소에서 진입 값을 지운다.
 */
export function useConversationHandoffs({
  conversationId,
  refreshKey,
  attached,
  shownAnswers,
  placesReady,
  keptLine,
  lastLine,
  writable,
  onReopened,
}: {
  conversationId: string | null;
  refreshKey: string;
  /** 맡긴 일 카드 안에 그리는 넘기기다. 답 아래나 대화 맨 아래의 따로 선 카드와 수에서 뺀다 */
  attached: ReadonlySet<string>;
  shownAnswers: ReadonlySet<number>;
  /** 메시지와 맡긴 일 목록을 한 번씩 받아(실패 포함) 카드의 첫 자리가 정해졌는가 */
  placesReady: boolean;
  /** 서버가 이어 가지 못해 카드를 남겼다는 알림 줄 가운데 가장 큰 번호다. 없으면 null 이다 */
  keptLine: number | null;
  /** 받은 메시지의 가장 큰 번호다. 없으면 0 이다 */
  lastLine: number;
  writable: boolean;
  /** 로그인 카드를 다시 연 뒤 맡긴 일 카드를 다시 읽게 한다 */
  onReopened: () => void;
}) {
  const [loginScreen, setLoginScreen] = useState<string | null>(null);
  // 로그인 카드와 「다시 하기」 의 거절 까닭이다. 넘기기 번호로 그 카드에만 보인다.
  const [loginError, setLoginError] = useState<{
    id: string;
    message: string;
    code?: string;
    /** 닫기를 거절한 응답이 어떤 동작의 것이었는지 남긴다 */
    outcome?: HandoffAction["outcome"];
    /** 카드의 단계가 바뀌어도 남긴다. 서버가 다시 연 카드는 새 단계로 바뀌지만 다시 눌러야 하는 까닭은 그대로다. 사람이 새로 누르면 지운다 */
    kept?: boolean;
  } | null>(null);
  const [loginJump, setLoginJump] = useState<string | null>(null);
  /** 원격 화면을 펼친 넘기기 번호다. 한 번에 하나만 펼친다 */
  const [screen, setScreen] = useState<string | null>(null);
  /** 알림 진입이 찾아갈 넘기기 번호다. 대화 화면이 카드를 찾으면 비운다 */
  const [entrySeek, setEntrySeek] = useState<string | null>(null);
  /** 알림 진입으로 펼친 넘기기다. 같은 진입에 다시 펼치지 않게 기억하고, 진입 값이 지워지면 비운다 */
  const [entered, setEntered] = useState<string | null>(null);
  const watches = useHandoffWatches();
  const [loginRevision, setLoginRevision] = useState(0);
  const [loaded, setLoaded] = useState<Loaded | null>(null);
  // 로그인과 연결 카드는 한 곳에서 그리고 자리만 옮긴다. 자리가 바뀌어도 넣던 값과 열린 입력창이 남는다
  const [dock] = useState(() => new CardDock());
  // 로그인 카드의 상태를 넘기기 번호별로 둔다. 그릴 자리가 없어 지워졌다 새로 그려져도 마지막 상태와 제출 응답을 이어받는다
  const [loginShares, setLoginShares] = useState<Record<string, LoginShare>>(
    {},
  );
  const screenRequests = useLoginScreenRequests();
  const patchLogin = useCallback(
    (id: string, patch: LoginSharePatch) =>
      setLoginShares((previous) => ({
        ...previous,
        [id]: mergeShare(previous[id] ?? EMPTY_SHARE, patch),
      })),
    [],
  );
  /** 단추를 누른 넘기기다. 서버가 닫기 전에 다시 누르지 않게 감춘다. 닫기 요청이 실패하면 다시 보인다. */
  const [hidden, setHidden] = useState<Ids | null>(null);
  // 닫기에 성공해 접히는 중인 로그인과 연결 카드다. 서버 목록이 그 사이 바뀌어도 접힐 때까지 마지막 넘기기로 그린다
  const [leaving, setLeaving] = useState<Leaving | null>(null);
  const resumes = useHandoffResumes(conversationId, attached);
  const { start: startResume, cancel: cancelResume } = resumes;
  // 마침을 누른 카드와 그때까지 받은 가장 큰 메시지 번호다. 그 뒤에 생긴 알림 줄만 그 카드의 실패로 본다. 위로 스크롤해 불러온 옛 줄이나
  // 누르기 전부터 있던 줄은 번호가 작아 걸리지 않는다
  const [pressed, setPressed] = useState<Pressed[]>([]);
  const failed = pressed.filter(
    (press) =>
      press.conversationId === conversationId &&
      keptAfter(keptLine, press.after),
  );
  if (failed.length > 0) {
    const ids = new Set(failed.map((press) => press.handoff.handoffId));
    setPressed((previous) =>
      previous.filter((press) => !failed.includes(press)),
    );
    // 서버가 카드를 다시 열었다. 감춘 카드를 다시 보이고 접히던 카드는 멈춘다. 다 접힌 뒤 감추면 새로 고칠 때까지 보이지 않는다
    setHidden((previous) =>
      previous === null
        ? null
        : {
            ...previous,
            ids: new Set([...previous.ids].filter((id) => !ids.has(id))),
          },
    );
    setLeaving((previous) =>
      previous === null
        ? null
        : {
            ...previous,
            handoffs: new Map(
              [...previous.handoffs].filter(([id]) => !ids.has(id)),
            ),
          },
    );
    // 이어 간 실행이 없으므로 일하는 중으로 두지 않는다
    for (const press of failed) cancelResume(press.handoff);
    // 닫힌 사이에 읽은 목록이 남아 있을 수 있어 다시 읽는다
    setLoginRevision((value) => value + 1);
    const inChat = failed.findLast((press) =>
      inChatHandoff(press.handoff.need),
    );
    if (inChat)
      setLoginError({
        id: inChat.handoff.handoffId,
        message: HANDOFF_PRESS_AGAIN,
        kept: true,
      });
  }
  // 서버가 다시 연 카드는 마침의 기록에도 적는다. 끝난 카드의 단추와 까닭은 그 기록만 본다
  useEffect(() => {
    if (loginError?.kept) finishReopened(loginError.id, loginError.message);
  }, [loginError]);
  const linesRef = useRef({ keptLine, lastLine });
  useEffect(() => {
    linesRef.current = { keptLine, lastLine };
  }, [keptLine, lastLine]);
  /** 처음 성공한 읽기부터 본 번호다. 여기에 없는 번호가 새 카드다. */
  const seen = useRef<Ids | null>(null);
  const hiddenRef = useRef(hidden);
  useEffect(() => {
    hiddenRef.current = hidden;
  }, [hidden]);
  const searchParams = useSearchParams();
  // 보관함 대화의 넘기기 알림은 대화 흐름 진입이 맡는다. 여기서는 이 대화의 넘기기만 연다.
  const entry =
    handoffEntry(searchParams.get(HANDOFF_ENTRY_PARAM), conversationId) ===
    "here";
  const router = useRouter();
  const pathname = usePathname();

  const { reset: resetWatch, fold: foldWatch } = watches;
  /**
   * 카드의 「화면 열기」 다. 다른 카드의 화면은 접고, 펼친 카드를 다시 누르면 접는다. 펼칠 때 주소 바뀜의 기준을 비워 그때 화면을
   * 새 기준으로 삼는다(handoff-screen 스펙 DECISION31). 접히는 화면은 닫은 것으로 기억한다(payment-handoff 스펙 DECISION25)
   */
  const open = useCallback(
    (handoff: Handoff) => {
      if (inChatHandoff(handoff.need) || !opensScreen(handoff.need)) return;
      if (screen !== handoff.handoffId) resetWatch(handoff);
      const opened = loaded?.handoffs.find((item) => item.handoffId === screen);
      if (opened) foldWatch(opened);
      setScreen((current) =>
        current === handoff.handoffId ? null : handoff.handoffId,
      );
      stopFollowing(conversationId);
    },
    [conversationId, foldWatch, loaded, resetWatch, screen],
  );

  /**
   * 화면만 접고 넘기기는 열린 채 둔다. 닫은 것으로 기억하고, 초점이 갈 곳을 잃었으면 그 카드의 「화면 열기」 로 돌린다.
   * 다른 패널이나 화면이 자리를 가져가 접힐 때는 초점이 그쪽에 있으므로 옮기지 않는다.
   */
  const closeScreen = useCallback(
    (handoff: Handoff) => {
      const { handoffId } = handoff;
      foldWatch(handoff);
      setScreen((current) => (current === handoffId ? null : current));
      window.requestAnimationFrame(() => {
        if (document.activeElement !== document.body) return;
        document
          .querySelector<HTMLElement>(`[data-handoff-open="${handoffId}"]`)
          ?.focus();
      });
    },
    [foldWatch],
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
        (handoff) => !handoff.closedReason && !hiddenIds.has(handoff.handoffId),
      );
      const known =
        seen.current?.conversationId === conversationId ? seen.current : null;
      // 처음 성공한 읽기의 카드는 이미 있던 것이라 건너뛴다. 그 뒤에 처음 보인 것 가운데 가장 최근 것이 로그인이면 그 카드로 간다.
      const fresh = known ? newHandoffs(known.ids, shown)[0] : undefined;
      if (writable && fresh && inChatHandoff(fresh.need)) {
        setLoginJump(handoffKey(fresh));
        dock.follow(fresh.handoffId, true);
      }
      seen.current = {
        conversationId,
        ids: new Set([
          ...idsFor(known, conversationId),
          ...result.data.map(handoffKey),
        ]),
      };
      // 펼친 넘기기가 닫혔으면(같은 플러그인의 다음 호출 등) 화면도 접는다. 작업 과정 패널 같은 옆 자리는 건드리지 않는다.
      const openIds = new Set(shown.map((handoff) => handoff.handoffId));
      setScreen((current) =>
        current !== null && !openIds.has(current) ? null : current,
      );
      setLoaded({ conversationId, handoffs: result.data, ok: true });
    });
    return () => {
      stale = true;
    };
  }, [conversationId, refreshKey, writable, loginRevision, dock]);
  // 카드는 이 효과보다 먼저(layout effect) 옮겨진다. 첫 자리로 옮긴 것까지 따라간 뒤 멈춘다.
  useEffect(() => dock.settle(placesReady), [dock, placesReady]);
  useEffect(() => () => dock.unfollow(), [dock]);

  const current =
    loaded !== null && loaded.conversationId === conversationId ? loaded : null;
  const hiddenIds = idsFor(hidden, conversationId ?? "");
  const shown = (current?.handoffs ?? []).filter(
    (handoff) => !handoff.closedReason && !hiddenIds.has(handoff.handoffId),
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

  // 알림으로 들어온 넘기기는 원격 화면을 펼치고 그 카드로 갈 번호를 남긴다. 진입 값이 지워진 뒤에도 펼친 채로 둔다.
  if (!entry && entered !== null) setEntered(null);
  if (
    entry &&
    ready &&
    latest !== undefined &&
    !inChatHandoff(latest.need) &&
    entered !== handoffKey(latest)
  ) {
    setEntered(handoffKey(latest));
    if (opensScreen(latest.need)) {
      if (screen !== latest.handoffId) watches.reset(latest);
      setScreen(latest.handoffId);
    }
    setEntrySeek(latest.handoffId);
  }

  const followId =
    writable && latest !== undefined && inChatHandoff(latest.need)
      ? latest.handoffId
      : null;
  // 알림에서 들어왔다. 같은 대화를 보는 중에 눌러도 검색어가 바뀌어 여기로 온다. 성공한 읽기가 있을 때 처리한다.
  useEffect(() => {
    if (!entry || !ready) return;
    if (followId !== null) dock.follow(followId);
    // 경로는 그대로라 대화 화면이 다시 만들어지지 않고 입력창의 글과 첨부가 남는다. 다른 검색어는 둔다.
    const rest = new URLSearchParams(searchParams.toString());
    rest.delete(HANDOFF_ENTRY_PARAM);
    const query = rest.toString();
    router.replace(query ? `${pathname}?${query}` : pathname);
  }, [entry, ready, router, pathname, searchParams, dock, followId]);

  // 카드의 단추다. 서버가 그 카드 하나만 닫고, 멈춘 일을 이어 간다(mobile-default-chat spec REQ3, REQ4).
  // 그만뒀으면 서버가 비서의 마무리 답(못 쓰면 알림 줄)을, 이어 갈 수 없으면 알림 줄을 남긴다. 화면은 글을 보내지 않는다.
  // 로그인과 연결 카드는 닫기 응답을 받을 때까지 감추지 않는다. 감췄다가 거절되어 다시 보이면 카드가 새로 그려져 깜박이고, 새 카드가 끝난 상태를
  // 이어받아 마침을 다시 보낸다. 대신 응답을 기다리는 동안 같은 카드의 닫기를 한 번만 보낸다
  const closing = useRef(new Map<string, Promise<FinishEnd>>());
  const done = useCallback(
    (handoff: Handoff, action: HandoffAction): Promise<FinishEnd> => {
      if (conversationId === null)
        return Promise.resolve({ closed: false, message: "" });
      const id = handoff.handoffId;
      const inChat = inChatHandoff(handoff.need);
      const underway = inChat ? closing.current.get(id) : undefined;
      if (underway) return underway;
      const after = linesRef.current.lastLine;
      setLoginError(null);
      const hide = () =>
        setHidden((previous) => ({
          conversationId,
          ids: new Set([...idsFor(previous, conversationId), id]),
        }));
      if (!inChat) hide();
      setScreen((current) => (current === id ? null : current));
      // 이어 간 실행이 닫기 응답보다 먼저 보일 수 있어 닫기 전에 남기고, 이어 가지 않으면 지운다.
      if (action.outcome !== "STOP" && action.outcome !== "RETRY")
        startResume(handoff);
      setPressed((previous) => [
        ...previous.filter((press) => press.handoff.handoffId !== id),
        { conversationId, handoff, after },
      ]);
      const forget = () =>
        setPressed((previous) =>
          previous.filter((press) => press.handoff.handoffId !== id),
        );
      const sent = closeHandoff(conversationId, id, action.outcome).then(
        (result): FinishEnd => {
          closing.current.delete(id);
          if (!result.ok) {
            cancelResume(handoff);
            forget();
            const message = handoffCloseError(action, result);
            setLoginError({
              id,
              message,
              code: result.code,
              outcome: action.outcome,
            });
            if (!inChat)
              setHidden((previous) => {
                const ids = idsFor(previous, conversationId);
                ids.delete(id);
                return { conversationId, ids };
              });
            return { closed: false, message };
          }
          // 이어 가지 못했다는 알림 줄이 닫기 응답보다 먼저 왔다. 서버가 카드를 다시 열었으므로 접지 않고 다시 누르게 한다
          if (
            inChat &&
            result.data.result === "RESUMED" &&
            keptAfter(linesRef.current.keptLine, after)
          )
            return { closed: false, message: HANDOFF_PRESS_AGAIN };
          // 이어지는 답이나 변경 알림이 없어도 서버가 확정한 결과를 읽는다.
          if (handoff.need === "LOGIN") setLoginRevision((value) => value + 1);
          // 대화 안 카드는 바로 지우지 않고 접은 뒤 지운다(`FoldAway`)
          if (inChat)
            setLeaving((previous) => ({
              conversationId,
              handoffs: new Map([
                ...(previous?.conversationId === conversationId
                  ? previous.handoffs
                  : NO_LEAVING),
                [id, handoff],
              ]),
            }));
          if (result.data.result !== "RESUMED") {
            cancelResume(handoff);
            forget();
          }
          return { closed: true };
        },
      );
      if (inChat) closing.current.set(id, sent);
      return sent;
    },
    [cancelResume, conversationId, startResume],
  );

  /**
   * 시간이 지난 로그인 카드의 "다시 열기" 다. 성공했거나 서버가 다시 열 수 없다고 했으면 카드와 맡긴 일을 다시 읽어 지금 상태를 그린다. 그 밖의 실패만 다시
   * 누르라는 글을 돌려준다.
   */
  const reopen = useCallback(
    async (handoffId: string): Promise<string | null> => {
      if (conversationId === null) return null;
      const result = await reopenLogin(conversationId, handoffId);
      setLoginRevision((value) => value + 1);
      onReopened();
      return result.ok ||
        result.code === "BROWSER_LOGIN_NOT_REOPENABLE" ||
        result.code === "CONVERSATION_NOT_FOUND"
        ? null
        : REOPEN_FAILED;
    },
    [conversationId, onReopened],
  );

  const clearEntrySeek = useCallback(() => setEntrySeek(null), []);
  /** 그 넘기기의 카드 자리에 그릴 원격 화면이다. 펼치지 않았으면 null 이다 */
  const screenFor = (handoff: Handoff): ReactNode => {
    if (handoff.handoffId !== screen || inChatHandoff(handoff.need))
      return null;
    return (
      <HandoffScreen
        handoff={handoff}
        conversationId={conversationId}
        changed={watches.changed(handoff)}
        folded={watches.folded(handoff)}
        onScreen={(view) => watches.onScreen(handoff, view)}
        onReset={() => watches.reset(handoff)}
        onClose={() => closeScreen(handoff)}
        onDone={(action) => done(handoff, action)}
      />
    );
  };
  const others = handoffsInOrder(shown).filter(
    (handoff) => !inChatHandoff(handoff.need),
  );
  const loose = others.filter((handoff) => !attached.has(handoff.handoffId));
  // 보관함 대화의 로그인과 연결 카드도 그 대화에 그린다. 기본 대화의 「다른 대화에서 기다리는 것」 줄이 이리로 온다(chat-flow-only spec REQ3).
  const leavingNow =
    leaving !== null && leaving.conversationId === conversationId
      ? leaving.handoffs
      : NO_LEAVING;
  const logins = handoffsInOrder([
    ...shown.filter((handoff) => inChatHandoff(handoff.need)),
    ...[...leavingNow.values()].filter(
      (handoff) => !shown.some((item) => item.handoffId === handoff.handoffId),
    ),
  ]);
  // 다 접힌 카드를 숨김에 넣고 접히는 목록에서 뺀다
  const gone = (id: string) => {
    if (conversationId === null) return;
    setHidden((previous) => ({
      conversationId,
      ids: new Set([...idsFor(previous, conversationId), id]),
    }));
    setLeaving((previous) => {
      if (previous?.conversationId !== conversationId) return previous;
      const handoffs = new Map(previous.handoffs);
      handoffs.delete(id);
      return { conversationId, handoffs };
    });
  };
  // 넘기기 카드는 승인 카드처럼 대화 흐름에 그린다(chat-flow-only spec REQ1). 위 막대 한 줄과 알림 진입이 찾는 표시를 단다.
  const otherCard = (handoff: Handoff) => (
    <div key={handoff.handoffId} data-flow-todo="true">
      <HandoffCard
        handoff={handoff}
        screen={screenFor(handoff)}
        error={loginError?.id === handoff.handoffId ? loginError.message : null}
        onOpen={() => open(handoff)}
        onDone={(action) => done(handoff, action)}
      />
    </div>
  );
  // 카드가 접히는 동안에는 결과 줄을 함께 보이지 않는다. 다 접히면 마치지 못한 로그인만 그 자리에 한 줄이 남는다
  const closed = (current?.handoffs ?? []).filter(
    (item) => item.closedReason && !leavingNow.has(item.handoffId),
  );
  const loginSlots = logins.map((handoff) => ({
    handoffId: handoff.handoffId,
    executionId: handoff.originExecutionId,
    card: !conversationId ? null : (
      <CardSlot key={handoff.handoffId} dock={dock} id={handoff.handoffId} />
    ),
  }));
  const dockedLogins = logins.map((handoff) =>
    !conversationId ? null : (
      <DockedCard key={handoff.handoffId} dock={dock} id={handoff.handoffId}>
        <FoldAway
          leaving={leavingNow.has(handoff.handoffId)}
          onGone={() => gone(handoff.handoffId)}
        >
          <InChatHandoffCard
            conversationId={conversationId}
            handoff={handoff}
            jump={
              loginJump?.startsWith(`${handoff.handoffId}@`) ? loginJump : null
            }
            jumpFromNotice={Boolean(
              entry && handoff.handoffId === latest?.handoffId,
            )}
            screenOpen={handoff.handoffId === loginScreen}
            shared={{
              value: loginShares[handoff.handoffId] ?? EMPTY_SHARE,
              patch: (patch) => patchLogin(handoff.handoffId, patch),
              screenRequests,
            }}
            error={
              loginError?.id === handoff.handoffId
                ? loginError.message
                : undefined
            }
            errorCode={
              loginError?.id === handoff.handoffId ? loginError.code : undefined
            }
            onErrorClear={() =>
              setLoginError((previous) =>
                previous?.id === handoff.handoffId && !previous.kept
                  ? null
                  : previous,
              )
            }
            onActed={(action) =>
              setLoginError((previous) =>
                previous?.id === handoff.handoffId &&
                (previous.kept ||
                  (action === "screen" &&
                    previous.outcome === "STOP" &&
                    previous.code !== "BROWSER_LOGIN_UNCONFIRMED"))
                  ? null
                  : previous,
              )
            }
            onScreenChange={(open) =>
              setLoginScreen(open ? handoff.handoffId : null)
            }
            onDone={done}
          />
        </FoldAway>
      </DockedCard>
    ),
  );
  return {
    /** 이 대화의 넘기기 목록을 한 번이라도 성공해 읽었는지다. 알림 진입이 넘기기 카드까지 그려진 뒤 맨 위 카드를 찾으려고 쓴다 */
    ready,
    count: loose.length,
    shown: others,
    /** 그 대화의 열린 넘기기 전부다. 브라우저 카드와 상태 줄이 답마다 기다림을 정할 때 읽는다 */
    all: shown,
    loginVersion: [...logins, ...closed]
      .map(
        (item) =>
          `${item.handoffId}:${item.closedReason ?? ""}:${item.reopen ?? ""}`,
      )
      .join(","),
    /** 그 답이 띄운 닫힌 로그인의 결과 한 줄들이다 */
    closedFor: (id: number) =>
      closedLoginLines(closed, id).map((item) => (
        <ClosedLogin key={item.handoffId} handoff={item} onReopen={reopen} />
      )),
    ...loginCardSlots(loginSlots, attached, shownAnswers),
    /** 로그인과 연결 카드다. 대화 화면이 늘 같은 곳에 두어야 카드가 자리를 옮겨도 새로 만들어지지 않는다 */
    dockedLogins,
    resumes: resumes.resumes,
    open,
    done,
    reopen,
    /** 그 넘기기의 단추가 거절된 까닭이다. 없으면 null 이다 */
    retryErrorOf: (id: string) =>
      loginError?.id === id ? loginError.message : null,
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
      .map((handoff) => ({
        answer: handoff.originExecutionId ?? null,
        node: otherCard(handoff),
      })),
    othersVersion: loose.map((handoff) => handoff.handoffId).join(","),
    screenFor,
    /** 알림 진입이 찾아갈 넘기기 번호다. 대화 화면이 그 카드로 스크롤한 뒤 `clearEntrySeek` 로 비운다 */
    entrySeek,
    clearEntrySeek,
  };
}
