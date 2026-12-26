import Link from "next/link";
import { BROWSER_SECTION_ID } from "@/components/connector/browser-section";
import { Notice } from "@/components/ui/notice";

/**
 * 브라우저로 로그인하는 플러그인을 해제한 뒤의 안내다. 해제는 연결 값만 지우고 비서 브라우저의 로그인은 건드리지 않는다.
 * 로그아웃은 「외부 서비스 연결」 화면의 브라우저 칸이 한다.
 */
export function BrowserLoginKept() {
  return (
    <Notice variant="info" role="status" data-testid="browser-login-kept">
      비서 브라우저의 로그인은 그대로 남아요.{" "}
      <Link
        href={`/connections#${BROWSER_SECTION_ID}`}
        className="touch-area text-sm text-foreground underline underline-offset-4"
      >
        브라우저 로그인 관리
      </Link>
    </Notice>
  );
}
