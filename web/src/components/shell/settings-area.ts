import {
  Bell,
  BookOpen,
  Bot,
  Brain,
  CalendarClock,
  FolderOpen,
  Globe,
  History,
  KeyRound,
  ListChecks,
  ShieldQuestion,
  Sunrise,
  type LucideIcon,
} from "lucide-react";

/**
 * 설정 줄 하나다. `when` 이 있으면 설정 틀이 그 조건을 확인했을 때만 그린다.
 * `aiSubscription` 은 「AI 구독」 목록이 비지 않았을 때다(관리자가 켰거나 넣어 둔 토큰이 남음).
 */
export type SettingsLink = {
  href: string;
  label: string;
  icon: LucideIcon;
  when?: "aiSubscription";
};
export type SettingsGroup = { label: string; links: readonly SettingsLink[] };

/** 보관함의 주소다. 기본 대화를 뺀 지난 대화를 읽기만 한다(single-chat-ui spec REQ2) */
export const HISTORY_PATH = "/settings/history";

/** 「AI 구독」 의 주소다. 관리자가 개인 구독을 켰을 때만 설정 줄이 보인다(claude-subscription spec REQ2) */
export const AI_SUBSCRIPTION_PATH = "/settings/ai-subscription";

/**
 * 「설정」 화면의 묶음과 줄이다(docs/features/chat/app-shell/spec.md 의 REQ4, single-chat-ui spec REQ4).
 *
 * <p>설정 틀과 테스트가 이 배열 하나를 읽는다. 「외부 서비스 연결」 은 「연결」 곳이라 넣지 않는다. 주소가 없는 「계정」 묶음
 * (「화면 밝기」, 「관리자 화면」, 「로그아웃」)은 `settings-account.tsx` 가 이 묶음들 뒤에 그린다.
 */
export const SETTINGS_GROUPS: readonly SettingsGroup[] = [
  {
    label: "비서",
    links: [
      { href: "/agents", label: "에이전트", icon: Bot },
      {
        href: AI_SUBSCRIPTION_PATH,
        label: "AI 구독",
        icon: KeyRound,
        when: "aiSubscription",
      },
    ],
  },
  {
    label: "대화",
    links: [
      { href: HISTORY_PATH, label: "지난 대화", icon: History },
      { href: "/settings/work-log", label: "작업 기록", icon: ListChecks },
      { href: "/tasks", label: "예약 작업", icon: CalendarClock },
      { href: "/memory", label: "기억", icon: Brain },
    ],
  },
  {
    label: "알림",
    links: [
      { href: "/settings/notifications", label: "알림", icon: Bell },
      { href: "/settings/briefing", label: "아침 브리핑", icon: Sunrise },
    ],
  },
  {
    label: "연결",
    links: [{ href: "/browser", label: "내 브라우저", icon: Globe }],
  },
  {
    label: "내 데이터",
    links: [{ href: "/files", label: "파일 공간", icon: FolderOpen }],
  },
  {
    label: "도움말",
    links: [
      { href: "/dev-docs", label: "개발 문서", icon: BookOpen },
      { href: "/privacy", label: "데이터 보관 안내", icon: ShieldQuestion },
    ],
  },
];

export const SETTINGS_PATH = "/settings";

function under(pathname: string, href: string): boolean {
  return pathname === href || pathname.startsWith(`${href}/`);
}

/**
 * 설정 틀에서 보일 경로인지 정한다. `/privacy` 는 로그인했을 때만 설정 틀이고 아니면 공개 화면 틀이다.
 */
export function isSettingsArea(pathname: string, hasSession: boolean): boolean {
  if (pathname === "/privacy") return hasSession;
  if (under(pathname, SETTINGS_PATH)) return true;
  return SETTINGS_GROUPS.some((group) =>
    group.links.some(
      (link) => link.href !== "/privacy" && under(pathname, link.href),
    ),
  );
}

/**
 * 경로에서 골라진 줄의 주소를 정한다. `/settings` 자체는 처음 보이는 「에이전트」 고, 그 아래 주소는 자기 줄이다.
 */
export function selectedSettingsHref(pathname: string): string | null {
  if (pathname === SETTINGS_PATH) return "/agents";
  for (const group of SETTINGS_GROUPS)
    for (const link of group.links)
      if (under(pathname, link.href)) return link.href;
  return null;
}
