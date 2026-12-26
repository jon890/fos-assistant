"use client";

import { useState } from "react";
import { Button } from "@/components/ui/button";
import { withRo } from "@/lib/handoff-login";
import {
  phoneMethodText,
  providerMethod,
  type SavedLoginItem,
} from "@/lib/saved-logins";
import { cn } from "@/lib/utils";

/**
 * 「저장한 로그인」 줄의 로그인 방식이다. 간편 로그인으로 들어온 사이트면 "○○로 로그인", 앱에 코드를 넣거나 QR 을 찍어 들어온 사이트면 그 방식을 보이고, 바꾸거나 지운다. 스위치가 꺼진
 * 줄의 방식은 쓰지 않으므로 흐리게 보이고 지우기만 둔다. 동작은 `docs/features/browser/in-chat-login/design.md` 의 「PR7 로그인 방식
 * 저장」 이 갖는다.
 */
export function SavedLoginMethod({
  item,
  locked,
  onChange,
}: {
  item: SavedLoginItem;
  locked: boolean;
  /** 단추 글이나 `"SITE"` 로 바꾸고, `null` 이면 지운다. */
  onChange(site: string, method: string | null): void;
}) {
  const [choosing, setChoosing] = useState(false);
  const method = providerMethod(item);
  const text = method ? `${withRo(method.name)} 로그인` : phoneMethodText(item);
  if (text === null) return null;
  const others = (method?.options ?? []).filter(
    (option) => option.label !== method?.label,
  );
  const canChange = item.enabled && (others.length > 0 || item.username !== "");
  return (
    <div data-testid="saved-login-method" className="space-y-2 text-sm">
      <div className="flex flex-wrap items-center gap-x-3 gap-y-1">
        <span className="text-muted-foreground">로그인 방식</span>
        <span
          className={cn("font-medium", !item.enabled && "opacity-50")}
          aria-disabled={!item.enabled || undefined}
        >
          {text}
        </span>
        {!item.enabled ? (
          <span className="text-muted-foreground">(꺼져 있어 쓰지 않아요)</span>
        ) : null}
      </div>
      {choosing && canChange ? (
        <div
          role="group"
          className="flex flex-wrap gap-x-2 gap-y-3"
          aria-label="바꿀 로그인 방식"
        >
          {others.map((option) => (
            <Button
              key={option.label}
              size="sm"
              variant="outline"
              disabled={locked}
              onClick={() => {
                setChoosing(false);
                onChange(item.site, option.label);
              }}
            >
              {withRo(option.name)}
            </Button>
          ))}
          {item.username !== "" ? (
            <Button
              size="sm"
              variant="outline"
              disabled={locked}
              onClick={() => {
                setChoosing(false);
                onChange(item.site, "SITE");
              }}
            >
              {item.siteName} 아이디로
            </Button>
          ) : null}
        </div>
      ) : null}
      <div className="flex flex-wrap gap-x-2 gap-y-3">
        {canChange ? (
          <Button
            size="sm"
            variant="outline"
            disabled={locked}
            aria-expanded={choosing}
            onClick={() => setChoosing((open) => !open)}
          >
            방식 바꾸기
          </Button>
        ) : null}
        <Button
          size="sm"
          variant="outline"
          disabled={locked}
          onClick={() => onChange(item.site, null)}
          aria-label={`${item.siteName} 로그인 방식 지우기`}
        >
          방식 지우기
        </Button>
      </div>
    </div>
  );
}
