import type { Metadata, Viewport } from "next";
import localFont from "next/font/local";
import { ThemeProvider } from "@/components/theme-provider";
import { AppShell } from "@/components/shell/app-shell";
import { AppearanceProvider } from "@/components/shell/appearance";
import { cookies } from "next/headers";
import { connection } from "next/server";
import { appName } from "@/lib/app-name";
import { readMe } from "@/lib/me";
import { auth } from "@/auth";
import { shownAvatarPack } from "@/avatars/avatar-choice";
import { readAppearance } from "@/themes/appearance";
import "./globals.css";

const pretendard = localFont({
  src: "../../node_modules/pretendard/dist/web/variable/woff2/PretendardVariable.woff2",
  display: "swap",
  variable: "--font-pretendard",
  weight: "45 920",
});

// 앱 이름은 실행할 때의 환경에서 읽는다. 빌드할 때 굳지 않게 요청마다 만든다.
export async function generateMetadata(): Promise<Metadata> {
  await connection();
  const name = appName();
  // iOS 가 홈 화면 앱을 주소창 없이 연다(docs/features/proactive/attention/spec.md 의 REQ4).
  return {
    title: name,
    description: "함께 쓰는 AI 비서",
    appleWebApp: { capable: true, title: name },
  };
}

// 가상 키보드가 올라오면 레이아웃 뷰포트(h-dvh)가 줄어 입력창이 키보드 위에 남는다. 지원하지 않는 브라우저는 기본 동작 그대로다.
// 화면을 기기 끝까지 쓰고(viewport-fit=cover), body 가 안전 영역만큼 안쪽으로 비운다. 아이폰 홈 표시줄과 노치에 입력창과 위 막대가 겹치지 않는다.
// 안전 영역이 없는 PC 에서는 env() 가 0 이라 그대로다.
export const viewport: Viewport = {
  interactiveWidget: "resizes-content",
  viewportFit: "cover",
};

export default async function RootLayout({
  children,
}: {
  children: React.ReactNode;
}) {
  const me = await readMe();
  // Auth.js 의 세션 확인은 Control Plane 을 부르지 않는다. 로그인 없이 연 `/privacy` 도 그대로 공개 화면이다.
  const session = await auth();
  // 첫 HTML 부터 계정에서 고른 모양으로 보낸다. 내 정보를 읽지 못했으면 이 기기의 쿠키를 쓴다(docs/features/platform/ui-redesign/design.md 의 "첫 화면").
  const cookieStore = await cookies();
  const appearance = readAppearance(
    (name) => cookieStore.get(name)?.value,
    me?.themePack,
  );

  return (
    <html
      lang="ko"
      className={pretendard.variable}
      data-theme-pack={appearance.themePack}
      data-transparency={appearance.reduced ? "reduced" : undefined}
      suppressHydrationWarning
    >
      <body className="flex h-dvh overflow-hidden bg-background backdrop-waves pt-[env(safe-area-inset-top)] pr-[env(safe-area-inset-right)] pb-[env(safe-area-inset-bottom)] pl-[env(safe-area-inset-left)] text-foreground">
        <ThemeProvider>
          <AppearanceProvider
            initial={appearance}
            initialAvatar={shownAvatarPack(me?.avatarPack)}
          >
            <AppShell
              role={me?.role ?? null}
              displayName={me?.displayName}
              appName={appName()}
              hasSession={Boolean(session?.user?.email)}
            >
              {children}
            </AppShell>
          </AppearanceProvider>
        </ThemeProvider>
      </body>
    </html>
  );
}
