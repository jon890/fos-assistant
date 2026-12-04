"use client";

import { usePathname } from "next/navigation";
import {
  createContext,
  useCallback,
  useContext,
  useEffect,
  useMemo,
  useRef,
  useState,
  type Dispatch,
  type SetStateAction,
} from "react";
import { AdminShell } from "./admin-shell";
import { ChatChromeProvider, type ChatPurpose } from "./chat-chrome";
import { ConversationsProvider } from "./conversations-provider";
import { MobileTopBar } from "./mobile-top-bar";
import { NavPendingBody, NavStatus } from "./nav-pending";
import { hidesTabBar, placeOf } from "./place-of";
import { PlaceNav } from "./places";
import { shellRoleState } from "./role-state";
import { ScreenTransition } from "./screen-transition";
import { isSettingsArea } from "./settings-area";
import { SettingsShell } from "./settings-shell";
import {
  AppNameContext,
  ShellAccountContext,
  useAppName,
} from "./shell-account";
import { TodoDotProvider, useTodoDot } from "./todo-dot";
import { useKeyboardViewport } from "./use-keyboard-viewport";
import { NotificationsProvider } from "@/components/notification/notifications-provider";
import { TooltipProvider } from "@/components/ui/tooltip";
import { useMediaQuery } from "@/components/ui/use-media-query";
import { fetchMe, type ClientMe } from "@/lib/me-client";
import { hasBrowserSession } from "@/lib/sign-out-client";
import { STILL_FACE, type FaceLook } from "@/lib/jelly-mood";

/** 좁은 화면 위 막대의 제목이다. 화면이 정하지 않았으면 `null` 이고 앱 이름을 보인다 */
const TitleContext = createContext<Dispatch<
  SetStateAction<string | null>
> | null>(null);
/** 레이아웃이 한 번 읽은 사용자 이름이다. 화면마다 다시 읽지 않고 여기서 꺼낸다. 읽지 못했으면 null 이다 */
const DisplayNameContext = createContext<string | null>(null);
/** 역할이 `ADMIN` 인지다. `useAdminView()` 만 읽는다. 관리자 영역 안인지는 그 훅이 경로로 따로 본다. */
const AdminContext = createContext(false);

function isAdminArea(pathname: string): boolean {
  return pathname === "/admin" || pathname.startsWith("/admin/");
}

/** 관리자 전용 표시를 그릴지 정한다. 역할이 `ADMIN` 이어도 관리자 영역 밖에서는 거짓이다. */
export function useAdminView(): boolean {
  const isAdmin = useContext(AdminContext);
  return isAdminArea(usePathname()) && isAdmin;
}

export function useShellDisplayName(): string | null {
  return useContext(DisplayNameContext);
}

export function useShellTitle(title: string | null): void {
  const setTitle = useContext(TitleContext);
  useEffect(() => {
    setTitle?.(title || null);
    return () => setTitle?.(null);
  }, [setTitle, title]);
}

function ShellBody({
  children,
  signedIn,
  hasSession,
}: {
  children: React.ReactNode;
  signedIn: boolean;
  hasSession: boolean;
}) {
  const pathname = usePathname();
  const inAdminArea = isAdminArea(pathname);
  const inSettingsArea = isSettingsArea(pathname, hasSession);
  const appName = useAppName();
  const [title, setTitle] = useState<string | null>(null);
  const [purpose, setPurpose] = useState<ChatPurpose>(null);
  const [subtitleSlot, setSubtitleSlot] = useState<HTMLElement | null>(null);
  const [actionSlot, setActionSlot] = useState<HTMLElement | null>(null);
  const [statusSlot, setStatusSlot] = useState<HTMLElement | null>(null);
  const [faceLook, setFace] = useState<FaceLook>(STILL_FACE);
  useKeyboardViewport();
  // 첫 그림에서 폭을 모르면(null) 준비 중으로 알린다. 배치는 CSS 가 나눈다.
  const wide = useMediaQuery("(min-width: 768px)");
  const todoDot = useTodoDot();
  const chrome = useMemo(
    () => ({
      setPurpose,
      setFace,
      slots: {
        subtitle: subtitleSlot,
        actions: actionSlot,
        status: statusSlot,
      },
    }),
    [subtitleSlot, actionSlot, statusSlot],
  );

  if (!signedIn) {
    return (
      <main
        aria-busy={wide === null}
        className="mx-auto min-h-0 w-full flex-1 overflow-y-auto px-4 py-5"
      >
        {children}
      </main>
    );
  }

  if (inAdminArea)
    return <AdminShell ready={wide !== null}>{children}</AdminShell>;

  const onChat = pathname === "/" || pathname.startsWith("/chat/");
  const place = placeOf(pathname, inSettingsArea, onChat ? purpose : null);
  const archived = onChat && purpose !== null && purpose !== "ROOM";
  // 기본 대화는 앱 이름이나 사용자가 지은 비서 이름 앞에 비서 얼굴을 둔다(warm-companion 스펙 REQ9, agent-avatar 스펙 DECISION6).
  const face = onChat && !archived && (title === null || purpose === "ROOM");
  const dots = todoDot ? (["todo"] as const) : [];

  return (
    <TitleContext.Provider value={setTitle}>
      <ChatChromeProvider value={chrome}>
        <NavStatus />
        <div className="flex h-full min-h-0 min-w-0 flex-1">
          <PlaceNav variant="rail" current={place} dots={dots} />
          <div className="flex min-h-0 min-w-0 flex-1 flex-col">
            {inSettingsArea ? (
              <SettingsShell ready={wide !== null}>{children}</SettingsShell>
            ) : (
              <>
                <MobileTopBar
                  title={title ?? appName}
                  archived={archived}
                  face={face}
                  faceLook={faceLook}
                  onSubtitleSlot={setSubtitleSlot}
                  onActionSlot={setActionSlot}
                  onStatusSlot={setStatusSlot}
                />
                {/* 서버의 첫 그림에는 아직 동작이 붙지 않았다. 폭을 읽은 뒤 준비 상태를 낭독기에도 알린다. */}
                <NavPendingBody>
                  <main
                    aria-busy={wide === null}
                    className="mx-auto min-h-0 w-full flex-1 overflow-y-auto px-4 py-5"
                  >
                    <ScreenTransition>{children}</ScreenTransition>
                  </main>
                </NavPendingBody>
              </>
            )}
            <PlaceNav
              variant="tabs"
              current={place}
              hidden={hidesTabBar(pathname)}
              dots={dots}
            />
          </div>
        </div>
      </ChatChromeProvider>
    </TitleContext.Provider>
  );
}

export function AppShell({
  role,
  displayName,
  appName,
  hasSession,
  children,
}: {
  /** 레이아웃이 읽은 역할이다. 읽지 못했으면 `null` 이다 */
  role: "ADMIN" | "MEMBER" | null;
  displayName?: string;
  /** 서버가 요청마다 환경에서 읽은 앱 이름이다 */
  appName: string;
  /** 레이아웃이 읽은 로그인 세션이 있는지다. `/privacy` 의 틀을 정한다 */
  hasSession: boolean;
  children: React.ReactNode;
}) {
  const pathname = usePathname();
  // `/privacy` 는 로그인 화면에서도 여는 공개 화면이라, 로그인했을 때만 설정 틀에서 보인다.
  const signedIn =
    pathname !== "/signin" && (pathname !== "/privacy" || hasSession);
  const inAdminArea = isAdminArea(pathname);
  /** 레이아웃이 역할을 읽지 못했을 때 브라우저에서 다시 읽은 결과다 */
  const [reread, setReread] = useState<ClientMe | null>(null);
  const [retried, setRetried] = useState(false);

  /** 「다시 읽기」 가 도는 중인지다. 도는 동안 다시 눌러도 요청을 겹쳐 보내지 않는다 */
  const retrying = useRef(false);

  const retry = useCallback(() => {
    if (retrying.current) return;
    retrying.current = true;
    setRetried(false);
    void fetchMe().then((me) => {
      retrying.current = false;
      setReread(me);
      setRetried(true);
    });
  }, []);
  // 레이아웃이 읽지 못했으면 올라온 뒤 한 번 다시 읽는다. 그래도 못 읽으면 실패로 두고 「다시 읽기」 를 기다린다.
  useEffect(() => {
    if (role !== null || !signedIn) return;
    let stale = false;
    void fetchMe().then((me) => {
      if (stale) return;
      setReread(me);
      setRetried(true);
    });
    return () => {
      stale = true;
    };
  }, [role, signedIn]);

  // 로그아웃한 뒤 뒤로 가기로 돌아온 문서는 브라우저가 bfcache 에서 그대로 꺼낼 수 있다. 브라우저마다 달라
  // 기대지 않고 세션을 확인해, 없거나 모르면 다시 읽는다. 다시 읽은 page 가 로그인 화면으로 보낸다.
  // 세션이 있으면 다시 읽지 않아 쓰던 글과 스크롤이 남는다(docs/features/chat/app-shell/design.md 의 「로그아웃」).
  useEffect(() => {
    if (!signedIn) return;
    const reloadRestored = (event: PageTransitionEvent) => {
      if (!event.persisted) return;
      void hasBrowserSession().then((present) => {
        if (present !== true) window.location.reload();
      });
    };
    window.addEventListener("pageshow", reloadRestored);
    return () => window.removeEventListener("pageshow", reloadRestored);
  }, [signedIn]);

  const knownRole = role ?? reread?.role ?? null;
  const knownName = displayName || reread?.displayName || null;
  const account = useMemo(
    () => ({
      state: shellRoleState(knownRole, retried),
      displayName: knownName,
      retry,
    }),
    [knownRole, retried, knownName, retry],
  );

  return (
    <TooltipProvider>
      <AdminContext.Provider value={knownRole === "ADMIN"}>
        <DisplayNameContext.Provider value={knownName}>
          <ShellAccountContext.Provider value={account}>
            <AppNameContext.Provider value={appName}>
              {/* 관리자 영역에서는 대화 목록을 읽지 않는다. */}
              <ConversationsProvider enabled={signedIn && !inAdminArea}>
                <NotificationsProvider enabled={signedIn && !inAdminArea}>
                  <TodoDotProvider enabled={signedIn && !inAdminArea}>
                    <ShellBody signedIn={signedIn} hasSession={hasSession}>
                      {children}
                    </ShellBody>
                  </TodoDotProvider>
                </NotificationsProvider>
              </ConversationsProvider>
            </AppNameContext.Provider>
          </ShellAccountContext.Provider>
        </DisplayNameContext.Provider>
      </AdminContext.Provider>
    </TooltipProvider>
  );
}
