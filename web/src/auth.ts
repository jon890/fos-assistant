import NextAuth from "next-auth";
import Google from "next-auth/providers/google";
import { isSignInAllowed } from "@/lib/control-plane";
import { recordSignIn } from "@/lib/signin-activity";

/**
 * 로그인 화면을 그려 놓고 동작하지 않는 대신 첫 요청에서 실패한다.
 *
 * <p>compose 파일이 아니라 여기 두는 이유는, Google 클라이언트가 생기기 전에도 백엔드를 배포하고
 * 확인할 수 있어야 하기 때문이다. compose 에 필수 변수 검사를 두면 그 파일 전체가 뜨지 않는다.
 */
function requireEnv(name: string): string {
  const value = process.env[name];
  if (!value || value.trim().length === 0) {
    throw new Error(
      `${name} is not set; the web tier cannot sign anyone in without it`,
    );
  }
  return value;
}

/**
 * 로그인 쿠키 이름의 앞머리다. 값이 없으면 Auth.js 기본 이름을 쓴다.
 *
 * <p>로컬 검증 스택은 슬롯마다 다른 비밀값으로 같은 localhost 에 뜨고, 쿠키는 포트를 가리지 않는다.
 * 그래서 한 슬롯에서 로그인하면 다른 슬롯의 쿠키를 덮어 그 슬롯이 쿠키를 풀지 못했다(2026-12-16 실측).
 * 로컬 스택만 기본 슬롯이 아닌 슬롯에 이 값을 준다. 운영은 주지 않는다.
 */
function slotCookies() {
  const prefix = process.env.AUTH_COOKIE_PREFIX?.trim();
  if (!prefix) return undefined;
  return {
    sessionToken: { name: `${prefix}.session-token` },
    callbackUrl: { name: `${prefix}.callback-url` },
    csrfToken: { name: `${prefix}.csrf-token` },
  };
}

export const { handlers, auth, signIn, signOut } = NextAuth({
  cookies: slotCookies(),
  providers: [
    Google({
      clientId: requireEnv("AUTH_GOOGLE_ID"),
      clientSecret: requireEnv("AUTH_GOOGLE_SECRET"),
      // 늘 계정 고르기 화면을 보인다. 같은 기기에서 로그아웃한 뒤 다른 가족이 자기 계정을 고를 수 있어야 한다
      // (docs/features/chat/app-shell/spec.md 의 DECISION23).
      authorization: { params: { prompt: "select_account" } },
    }),
  ],
  callbacks: {
    /**
     * 누가 들어올 수 있는지는 Control Plane 의 허용 목록이 정한다.
     *
     * <p>목록이 실행 중에 바뀌므로 이 판정을 매번 묻는다. Control Plane 이 답하지 않으면 거짓을
     * 돌려준다. 판정하지 못하는 동안 들여보내지 않는다.
     */
    async signIn({ profile }) {
      const email = profile?.email;
      if (!email) return false;
      return isSignInAllowed(email);
    },
  },
  events: {
    async signIn({ user }) {
      if (user.email) await recordSignIn(user.email);
    },
  },
  pages: { signIn: "/signin" },
});
