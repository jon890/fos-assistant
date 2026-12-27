import Link from "next/link";
import { BROWSER_SECTION_ID } from "@/components/connector/browser-section";
import { SAVED_LOGINS_TITLE_ID } from "@/components/connector/saved-login-rows";
import { Notice } from "@/components/ui/notice";
import type { RemainingBrowserLogin } from "@/lib/connection-browser-login";

const LINK = "touch-area text-sm text-foreground underline underline-offset-4";

/**
 * 연결을 끊은 뒤 그 서비스의 로그인이 비서 쪽에 남았는지 알린다. 끊기는 로그인을 지우지 않으므로 지우는 화면으로 가는 링크만 준다.
 * 저장한 로그인의 「끊기」 와 「모든 사이트에서 로그아웃」 은 그 화면에서 따로 확인을 받는다. 브라우저 기능이 꺼져 있으면 그 칸이 없어 링크도 보이지 않는다. 남지 않았으면 그리지 않는다.
 */
export function BrowserLoginNotice({
  login,
}: {
  login: RemainingBrowserLogin | null | undefined;
}) {
  if (!login || login.status === "NONE") return null;
  const names = login.siteNames.join(", ");
  return (
    <Notice variant="info" role="status" data-testid="browser-login-remains">
      {login.status === "REMAINS" ? (
        <p>
          {`비서에 저장한 ${names ? `${names} ` : ""}로그인은 남아 있어요. `}
          <Link href={`/connections#${SAVED_LOGINS_TITLE_ID}`} className={LINK}>
            저장한 로그인에서 끊기
          </Link>
        </p>
      ) : (
        <p>
          비서에 이 서비스의 로그인이 남아 있는지는 알 수 없어요.{" "}
          <Link href={`/connections#${SAVED_LOGINS_TITLE_ID}`} className={LINK}>
            저장한 로그인 확인
          </Link>
          {login.browserEnabled ? (
            <>
              {" "}
              <Link
                href={`/connections#${BROWSER_SECTION_ID}`}
                className={LINK}
              >
                브라우저 로그인 관리
              </Link>
            </>
          ) : null}
        </p>
      )}
    </Notice>
  );
}
