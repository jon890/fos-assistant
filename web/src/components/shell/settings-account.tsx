"use client";

import Link from "next/link";
import { useId, useRef, useState, useSyncExternalStore } from "react";
import { useTheme } from "next-themes";
import { LogOut, ShieldCheck } from "lucide-react";
import { cn } from "cn";
import { Button } from "@/components/ui/button";
import { releaseThisDevice } from "@/lib/push";
import { requestSignOut } from "@/lib/sign-out-client";
import { useShellAccount } from "./shell-account";

/** 「화면 밝기」 가 고르는 값이다. `next-themes` 의 값과 화면 이름을 함께 둔다. */
const THEMES = [
  { value: "light", label: "밝게" },
  { value: "dark", label: "어둡게" },
  { value: "system", label: "기기 설정" },
] as const;

function subscribeNothing(): () => void {
  return () => {};
}

const rowClass =
  "flex min-h-11 w-full items-center gap-2 rounded-md px-3 py-2 text-left text-sm text-muted-foreground hover:bg-accent hover:text-foreground";

/**
 * 설정 묶음 목록 맨 아래의 「계정」 묶음이다(single-chat-ui spec REQ4, DECISION21). 주소가 없는 줄이라 목록 안에서 바로 동작한다.
 *
 * <p>「관리자 화면」 은 `ADMIN` 에게만 보인다. 역할을 읽지 못했으면 입구를 말없이 빼지 않고 안내와 「다시 읽기」 를 보인다
 * (web/docs/code-architecture.md 의 「관리자 입구」). 로그아웃이 실패하면 그 줄 위에 안내를 둔다.
 */
export function SettingsAccount() {
  const account = useShellAccount();
  const labelId = useId();
  const themeId = useId();
  const { theme, setTheme } = useTheme();
  // 서버와 hydration 동안은 저장된 밝기를 모르므로 라디오를 고르지 않은 채 둔다.
  const mounted = useSyncExternalStore(
    subscribeNothing,
    () => true,
    () => false,
  );
  const [signOutFailed, setSignOutFailed] = useState(false);
  /** 로그아웃 요청이 도는 중인지다. 도는 동안 다시 눌러도 요청을 겹쳐 보내지 않는다 */
  const signingOut = useRef(false);

  async function signOut(): Promise<void> {
    if (signingOut.current) return;
    signingOut.current = true;
    setSignOutFailed(false);
    // 같은 브라우저를 다른 사용자가 쓸 수 있어 이 기기의 푸시를 먼저 끊는다. 2초 안에서만 기다린다.
    await releaseThisDevice();
    if (await requestSignOut()) {
      // 문서째 새로 열어 클라이언트 라우터 캐시와 화면 상태를 함께 버린다.
      window.location.replace("/signin");
      return;
    }
    setSignOutFailed(true);
    signingOut.current = false;
  }

  return (
    <div role="group" aria-labelledby={labelId} className="flex flex-col">
      <p id={labelId} className="px-3 pt-2 pb-1 text-xs text-muted-foreground">
        계정
      </p>
      {account.displayName ? (
        <p className="truncate px-3 pb-1 text-sm" title={account.displayName}>
          {account.displayName}
        </p>
      ) : null}
      <fieldset className="px-3 pt-1 pb-2.5">
        <legend id={themeId} className="pb-1 text-sm text-muted-foreground">
          화면 밝기
        </legend>
        <div className="flex flex-wrap gap-1">
          {THEMES.map((option) => {
            const checked = mounted && theme === option.value;
            return (
              <label
                key={option.value}
                className={cn(
                  "touch-area cursor-pointer rounded-md border border-border px-2 py-1 text-xs has-focus-visible:ring-3 has-focus-visible:ring-ring/50",
                  checked
                    ? "bg-accent font-medium text-foreground"
                    : "text-muted-foreground hover:text-foreground",
                )}
              >
                <input
                  type="radio"
                  name={themeId}
                  value={option.value}
                  checked={checked}
                  onChange={() => setTheme(option.value)}
                  className="sr-only"
                />
                {option.label}
              </label>
            );
          })}
        </div>
      </fieldset>
      {account.state === "admin" ? (
        <Link href="/admin" data-testid="admin-entry" className={rowClass}>
          <ShieldCheck aria-hidden="true" className="size-4 shrink-0" />
          관리자 화면
        </Link>
      ) : null}
      {account.state === "failed" ? (
        <div className="flex items-center gap-2 px-3 py-1 text-xs text-muted-foreground">
          <span className="min-w-0 truncate">계정 정보를 읽지 못했어요</span>
          <Button
            variant="outline"
            size="sm"
            className="shrink-0 bg-background hover:bg-accent"
            onClick={account.retry}
          >
            다시 읽기
          </Button>
        </div>
      ) : null}
      {signOutFailed ? (
        <p role="alert" className="px-3 text-xs text-destructive">
          로그아웃하지 못했어요. 아직 로그인된 상태예요
        </p>
      ) : null}
      <button type="button" className={rowClass} onClick={() => void signOut()}>
        <LogOut aria-hidden="true" className="size-4 shrink-0" />
        로그아웃
      </button>
    </div>
  );
}
