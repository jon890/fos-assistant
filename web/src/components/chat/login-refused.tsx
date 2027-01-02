"use client";

import { Button } from "@/components/ui/button";
import type { LoginCardState } from "@/lib/handoff-login";
import { loginCardText } from "@/lib/handoff-login";
import {
  BRAND_BUTTON,
  FootLink,
  LARGE_OUTLINE,
  ScreenOpeningNotice,
} from "./login-card-parts";

/**
 * 사이트가 로그인을 받지 않은 카드(`REJECTED`)다. 정해 둔 문장 뒤에 사이트 문구를
 * 글자 그대로 보이고, 카드가 닫힐 때 그 값을 확인 안 됨으로 저장할 것이면 그 안내를 둔다. 단추는 큰 「화면에서 직접 로그인할게요」, 「다시 해 보기」, 작은
 * 「그만할래요」 다(스펙 REQ38, DECISION107, DECISION116). 모양은 `docs/features/browser/in-chat-login/design.md` 의 「PR11 웹 카드」 가 갖는다.
 */
export function LoginRefused({
  state,
  busy,
  openingScreen,
  stopLabel,
  onScreen,
  onRetry,
  onStop,
}: {
  state: LoginCardState;
  busy: boolean;
  openingScreen: boolean;
  stopLabel: string;
  onScreen: () => void;
  onRetry: () => void;
  onStop: () => void;
}) {
  return (
    <div data-testid="login-card-refused" className="space-y-3">
      <p
        data-testid="login-card-text"
        role="alert"
        className="text-base font-semibold break-words"
      >
        {loginCardText(state)}
      </p>
      {state.saved === "unverified" ? (
        <p className="rounded-xl bg-muted px-3 py-2.5 text-sm text-foreground-soft">
          카드를 닫으면 아이디와 비밀번호를 저장해 둘게요(확인 안 됨).
        </p>
      ) : null}
      <ScreenOpeningNotice opening={openingScreen} />
      <Button
        type="button"
        className={BRAND_BUTTON}
        disabled={busy}
        data-screen-open=""
        onClick={onScreen}
      >
        화면에서 직접 로그인할게요
      </Button>
      <Button
        type="button"
        variant="outline"
        className={`${LARGE_OUTLINE} justify-center`}
        disabled={busy}
        onClick={onRetry}
      >
        다시 해 보기
      </Button>
      <div className="flex justify-end">
        <FootLink onClick={onStop}>{stopLabel}</FootLink>
      </div>
    </div>
  );
}
