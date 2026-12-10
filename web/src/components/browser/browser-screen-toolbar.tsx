"use client";

import type { RefObject } from "react";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { webUrl, type ScreenInput } from "@/components/browser/screen-input";
import { ScreenPaste } from "./screen-paste";

/**
 * 원격 화면의 제목, 주소 칸, 이동, 뒤로, 새로고침, 키보드, 붙여넣기, 닫기다. 탭을 고르지 않는다. 브라우저에는 화면이 하나뿐이다
 * (`docs/features/browser/browser-single-screen/spec.md` 의 REQ4).
 */
export function BrowserScreenToolbar({
  address,
  onAddress,
  addressRef,
  title,
  disabled,
  viewOnly = false,
  send,
  onNotice,
  onKeyboard,
  onClose,
}: {
  address: string;
  onAddress: (value: string) => void;
  addressRef: RefObject<HTMLInputElement | null>;
  /** 지금 화면의 제목이다. 아직 받지 못했거나 비어 있으면 그리지 않는다. */
  title: string | null;
  disabled: boolean;
  /** 사람이 쥐지 않아 보기 전용이다. 닫기만 남기고 막는다. */
  viewOnly?: boolean;
  send: (input: ScreenInput) => void;
  onNotice: (message: string | null) => void;
  onKeyboard: () => void;
  onClose: () => void;
}) {
  function navigate(event: React.FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const url = webUrl(address);
    if (!url) {
      onNotice("http:// 나 https:// 로 시작하는 주소를 넣어 주세요.");
      return;
    }
    onNotice(null);
    send({ type: "navigate", url });
  }

  const off = disabled || viewOnly;

  return (
    <>
      {title ? (
        <p
          data-testid="screen-title"
          className="truncate text-sm font-medium text-foreground"
        >
          {title}
        </p>
      ) : null}
      <form onSubmit={navigate} className="flex gap-2">
        <Input
          ref={addressRef}
          aria-label="주소"
          inputMode="url"
          autoCapitalize="off"
          value={address}
          onChange={(event) => onAddress(event.target.value)}
          disabled={off}
        />
        <Button type="submit" size="sm" disabled={off}>
          이동
        </Button>
      </form>
      <div className="flex flex-wrap items-center gap-2">
        <Button
          variant="outline"
          size="sm"
          disabled={off}
          onClick={() => send({ type: "back" })}
        >
          뒤로
        </Button>
        <Button
          variant="outline"
          size="sm"
          disabled={off}
          onClick={() => send({ type: "reload" })}
        >
          새로고침
        </Button>
        <Button variant="outline" size="sm" disabled={off} onClick={onKeyboard}>
          키보드
        </Button>
        <ScreenPaste send={send} off={off} />
        <Button variant="ghost" size="sm" onClick={onClose}>
          닫기
        </Button>
      </div>
    </>
  );
}
