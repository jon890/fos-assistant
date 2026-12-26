"use client";

import Link from "next/link";
import { UserRound } from "lucide-react";
import { cn } from "cn";
import { SETTINGS_PATH } from "./settings-area";
import { useShellAccount } from "./shell-account";

/**
 * 모든 사용자 화면의 오른쪽 위에 떠 있는 이름 단추다. 설정을 연다(docs/features/platform/ui-redesign/spec.md 의 REQ8).
 *
 * <p>휴대폰은 사람 아이콘만 둔 동그라미이고 이름은 읽기 프로그램에 알린다. 이름 첫 글자를 담은 원은 두지 않는다(assistant-presence spec REQ6). 가운데 비서 묶음이 좌우로 비운 64px 안에 들도록 크기를 px 로 둔다. 글자를 키워도
 * 비서와 겹치지 않는다. 넓은 화면은 메뉴와 같은 높이에 이름을 보인다. 이름을 읽지 못했으면 사람 아이콘을 둔다.
 * 원격 화면이 덮거나 옆에 붙을 때의 자리는 메뉴와 함께 `globals.css` 가 정한다.
 */
export function SettingsButton({ current }: { current: boolean }) {
  const { displayName } = useShellAccount();
  const name = displayName?.trim() || null;
  return (
    <Link
      href={SETTINGS_PATH}
      data-name-button=""
      aria-label={name ? `${name}, 설정 열기` : "설정 열기"}
      aria-current={current ? "page" : undefined}
      title={name ?? undefined}
      className={cn(
        "glass absolute top-[6px] right-[10px] z-40 flex size-[44px] items-center justify-center rounded-full text-sm font-medium",
        "md:top-2 md:right-4 md:h-(--menu-height) md:w-auto md:max-w-36 md:min-w-(--menu-height) md:px-4",
        current ? "text-foreground" : "text-muted-foreground",
        "hover:text-foreground",
      )}
    >
      {name ? (
        <>
          <UserRound
            data-name-icon=""
            aria-hidden="true"
            className="size-5 shrink-0 md:hidden"
          />
          <span data-name-full="" className="truncate max-md:hidden">
            {name}
          </span>
        </>
      ) : (
        <UserRound aria-hidden="true" className="size-5 shrink-0" />
      )}
    </Link>
  );
}
