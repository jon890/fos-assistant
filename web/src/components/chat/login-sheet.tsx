"use client";

import { X } from "lucide-react";
import { useEffect, type CSSProperties } from "react";
import { createPortal } from "react-dom";
import { cn } from "cn";
import { useScreenEscape } from "@/components/browser/use-screen-escape";
import { useBackToClose } from "@/components/media/use-back-to-close";
import { Button } from "@/components/ui/button";
import { Label } from "@/components/ui/label";
import type { LoginFace } from "@/lib/login-face";
import type { ServiceMark } from "@/lib/service-marks";
import { BRAND_BUTTON, LoginDomain } from "./login-card-parts";
import { optionalPassword } from "@/lib/login-form-state";
import { FIELD_LABEL, FieldInput } from "./login-fields";
import {
  FormNotice,
  NoticeLive,
  submitLabel,
  type FormText,
} from "./login-form";
import { ProviderAddress } from "./login-provider-parts";
import { isOneTimeOnly, StepHead, stepQuestion } from "./login-steps";
import { SiteIcon } from "./site-icon";
import type { useLoginCard } from "./use-login-card";

/**
 * 1024px 보다 좁은 화면의 로그인 칸 입력창이다. 화면 전체를 덮어 비서 얼굴, 확인할 일, 메시지 입력창, 하단 메뉴를 가리고 사이트 이름,
 * 그 단계의 칸, 주 단추, 닫기만 보인다(스펙 REQ40). 칸이 있는 동안 늘 그려 두고 보이기만 바꾼다. 카드의 칸을 누른 같은 누르기 안에서
 * 이 입력창의 칸에 초점을 주어야 휴대폰 키보드가 오르기 때문이다. 값은 카드와 같은 입력 상태를 쓰므로 닫아도 넣던 글자가 카드 칸에 남는다.
 * 닫기, 뒤로 가기, Esc 는 제출하지 않는다. 모양은 `docs/features/browser/in-chat-login/design.md` 의 「PR11 휴대폰 전체 화면 입력창」 이 갖는다.
 */
export function LoginSheet({
  open,
  login,
  handoffId,
  mark,
  face,
  style,
  title,
  notice,
  onClose,
}: {
  open: boolean;
  login: ReturnType<typeof useLoginCard>;
  handoffId: string;
  mark: ServiceMark;
  /** 카드 머리와 같은 표시다. 값을 받는 사이트의 이름, 도메인, 그림이다 */
  face: LoginFace;
  /** 카드 틀과 같은 서비스 색 CSS 변수다. 입력창은 카드 밖에 그리므로 따로 받는다 */
  style: CSSProperties;
  title: string;
  /** 틀린 값이나 사이트 거부, 넣던 값을 비운 까닭처럼 칸 위에 둘 안내다 */
  notice: FormText;
  onClose: () => void;
}) {
  const close = useBackToClose(open, onClose, { release: "unmount" });
  useScreenEscape(open, close);
  const fields = login.state?.fields ?? [];
  // 열린 사이 다시 읽은 단계에 칸이 없으면 입력창을 닫는다
  const empty = fields.length === 0;
  useEffect(() => {
    if (open && empty) close();
  }, [open, empty, close]);

  return createPortal(
    <div
      data-testid="login-sheet"
      data-login-sheet={handoffId}
      // 열린 동안만 하단 메뉴를 숨기고 키보드가 올라온 높이에 맞춘다(globals.css)
      data-screen-stage={open ? "" : undefined}
      data-card-screen={open ? "" : undefined}
      role="dialog"
      aria-modal="true"
      aria-label={title}
      style={style}
      className={cn(
        "fixed inset-0 z-50 flex-col bg-background pb-[max(0.5rem,env(safe-area-inset-bottom))]",
        open ? "flex" : "hidden",
      )}
    >
      {/* 머리는 스크롤하지 않는다. 키보드가 올라와 화면이 낮아져도 값을 받는 도메인이 늘 온전히 보여야 한다(스펙 DECISION125).
          키보드가 올라오면 위아래 여백을 줄여 치는 칸의 자리를 남긴다. 아이폰은 창이 줄지 않아 키보드 표지로 안다 */}
      <div
        data-testid="login-sheet-head"
        className="grid shrink-0 grid-cols-[auto_minmax(0,1fr)_auto] items-center gap-x-3 border-b border-border px-4 py-3 [@media(max-height:26rem)]:py-0.5 [html[data-keyboard=open]_&]:py-0.5"
      >
        <SiteIcon mark={mark} favicon={face.favicon} className="size-9" />
        {/* 사이트가 정한 긴 이름은 두 줄로 줄인다. 도메인 줄이 따로 없으면 제목이 곧 도메인일 수 있어 줄이지 않는다 */}
        <h2
          className={cn(
            "text-lg font-bold wrap-anywhere",
            face.domain && "line-clamp-2",
          )}
        >
          {title}
        </h2>
        <Button
          type="button"
          variant="ghost"
          size="icon"
          aria-label="닫기"
          onClick={close}
        >
          <X aria-hidden="true" className="size-5" />
        </Button>
        <LoginDomain
          domain={face.domain}
          className="col-span-2 col-start-2 text-foreground-soft"
        />
      </div>
      <form
        className="flex-1 space-y-3 overflow-y-auto px-4 py-4"
        onSubmit={(event) => {
          event.preventDefault();
          if (!login.ready || login.sending) return;
          // 이력 칸을 먼저 빼고 열림도 바로 끈다. 제출하면 카드가 접힌 줄이 되어 입력창이 내려가 뒤로 가기 사건을 받지 못하므로,
          // 끄지 않으면 다음 칸 단계에서 입력창이 저절로 다시 열린다
          close();
          onClose();
          void login.submit();
        }}
      >
        {/* 비어 있을 때는 자리를 차지하지 않게 흐름에서만 뺀다. 숨기면 읽히는 자리가 아니게 된다 */}
        <NoticeLive className="empty:absolute">
          {notice?.announced ? <FormNotice text={notice} /> : null}
        </NoticeLive>
        {notice?.announced ? null : <FormNotice text={notice} />}
        <ProviderAddress provider={login.state?.provider ?? null} />
        {fields.map((field) => (
          <div key={field} className="space-y-1.5">
            <StepHead
              login={login}
              field={field}
              inputId={`${handoffId}-${field}-sheet`}
            />
            {stepQuestion(login, field) ? null : (
              <Label
                htmlFor={`${handoffId}-${field}-sheet`}
                className="text-sm font-semibold text-foreground-soft"
              >
                {FIELD_LABEL[field]}
                {field === "password" && optionalPassword(login.state)
                  ? " (선택)"
                  : ""}
              </Label>
            )}
            <FieldInput
              id={`${handoffId}-${field}-sheet`}
              field={field}
              value={login.values[field] ?? ""}
              readOnly={login.sending}
              onChange={(value) =>
                login.setValues((current) => ({ ...current, [field]: value }))
              }
            />
          </div>
        ))}
        {fields.includes("password") ? (
          <p className="text-xs text-muted-foreground">
            로그인 정보는 암호화해 보관하고, 비서도 비밀번호는 볼 수 없어요.
          </p>
        ) : null}
        <Button
          type="submit"
          className={BRAND_BUTTON}
          disabled={!login.ready || login.sending}
        >
          {submitLabel(
            face.name,
            login.reenter,
            isOneTimeOnly(fields),
            login.state?.provider ?? null,
          )}
        </Button>
      </form>
    </div>,
    document.body,
  );
}

/** 그 넘기기의 입력창에서 칸 이름에 맞는 칸을 찾는다. 카드가 칸을 누른 같은 누르기 안에서 초점을 줄 때 쓴다. */
export function sheetField(
  handoffId: string,
  field: string,
): HTMLInputElement | null {
  return document.querySelector<HTMLInputElement>(
    `[data-login-sheet="${handoffId}"] [name="${field}"]`,
  );
}
