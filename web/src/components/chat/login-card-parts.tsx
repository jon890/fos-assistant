"use client";

import { Check, ChevronRight, LoaderCircle } from "lucide-react";
import { useState, type ComponentProps, type ReactNode } from "react";
import { cn } from "cn";
import { Input } from "@/components/ui/input";
import type { ServiceMark } from "@/lib/service-marks";
import { SiteIcon } from "./site-icon";

/*
 * 로그인 카드(시안 B)의 부품이다. 서비스 색은 카드 틀에 둔 CSS 변수(`--mark`, `--mark-band` 등, `serviceMarkVars`)로 읽는다.
 * 모양은 docs/features/browser/in-chat-login/design.md 의 「로그인 카드 모양(시안 B)」 이 갖는다.
 */

/** 서비스 색 단추다. 로그인, 확인, 로그인을 마쳤어요처럼 카드의 주 단추에 쓴다. 긴 도메인이 들어가면 줄을 바꾼다. */
export const BRAND_BUTTON =
  "h-auto min-h-12 w-full rounded-xl py-2 whitespace-normal wrap-anywhere bg-(--mark) text-base font-bold text-(--mark-fg) hover:bg-(--mark) hover:brightness-95 active:bg-(--mark) focus-visible:ring-(--mark-ring)/40";

/** 카드의 큰 보조 단추다. 간편 로그인과 승인 화면의 단추에 쓴다. 이름이 길면 줄을 바꾼다. */
export const LARGE_OUTLINE =
  "h-auto min-h-12 w-full justify-start gap-3 rounded-xl border-border bg-card px-4 py-2 text-left text-base font-semibold whitespace-normal wrap-anywhere";

/**
 * 아이콘 옆 글 칸이다. 좁은 화면에서 글자를 키워 이 너비가 남지 않으면 아이콘 아래 줄로 내려간다. 줄 틀은 `flex-wrap` 을 둔다. 그대로 두면
 * 아이콘과 화살표가 폭을 다 써 이름과 도메인이 한 글자씩 잘린다.
 */
const TEXT_COLUMN = "min-w-0 flex-1 basis-32";

/** 흰 바탕 위 아이콘이다. 머리 띠와 접힌 카드처럼 서비스 색 바탕 위에 둔다. */
function IconTile({
  mark,
  favicon,
  className,
}: {
  mark: ServiceMark;
  favicon?: string | null;
  className?: string;
}) {
  return (
    <span
      className={cn(
        "grid size-13 shrink-0 place-items-center rounded-2xl bg-card shadow-card",
        className,
      )}
    >
      <SiteIcon mark={mark} favicon={favicon} />
    </span>
  );
}

/** 카드 상태를 아직 읽지 못해 도메인을 모른다는 표시다. */
export const PENDING_DOMAIN = "";

/**
 * 이름 아래의 로그인 대상 도메인이다. 도메인의 끝은 가짜 사이트를 알아보는 근거라 자르지 않고 줄을 바꾼다(스펙 DECISION125). 이름과 같거나
 * 서버가 주지 않으면 그리지 않는다. 상태를 읽기 전(`PENDING_DOMAIN`)에는 빈 줄로 자리만 둔다. 읽은 뒤 카드가 자라 목록의 맨 아래가 밀리지 않는다.
 */
export function LoginDomain({
  domain,
  className,
}: {
  domain?: string | null;
  className?: string;
}) {
  if (domain === PENDING_DOMAIN)
    return (
      <span aria-hidden="true" className={cn("block text-sm", className)}>
        &nbsp;
      </span>
    );
  if (!domain) return null;
  return (
    <span
      data-testid="login-card-domain"
      className={cn("block text-sm font-medium wrap-anywhere", className)}
    >
      {domain}
    </span>
  );
}

/** 펼친 카드의 머리 띠다. 서비스 색 바탕에 아이콘, 제목, 작은 줄을 둔다. 제목은 도메인의 끝이 가려지지 않게 자르지 않고 줄을 바꾼다. */
export function LoginBand({
  mark,
  favicon,
  title,
  domain,
  sub,
}: {
  mark: ServiceMark;
  favicon?: string | null;
  title: string;
  domain?: string | null;
  sub?: ReactNode;
}) {
  return (
    <div
      data-testid="login-card-band"
      className="relative flex flex-wrap items-center gap-3.5 overflow-hidden bg-(--mark-band) px-4 pt-4.5 pb-4 text-(--mark-band-fg)"
    >
      <IconTile mark={mark} favicon={favicon} />
      <div className={TEXT_COLUMN}>
        <h3 className="text-lg font-bold wrap-anywhere">{title}</h3>
        <LoginDomain domain={domain} />
        {sub ? <p className="truncate text-sm opacity-90">{sub}</p> : null}
      </div>
    </div>
  );
}

/** 접힌 카드다. 카드 전체가 서비스 색 단추이고 누르면 펼친다. 아래에 작은 「그만할래요」 를 둔다. */
export function LoginCollapsed({
  mark,
  favicon,
  title,
  domain,
  sub,
  stopLabel,
  onOpen,
  onStop,
}: {
  mark: ServiceMark;
  favicon?: string | null;
  title: string;
  domain?: string | null;
  sub: string;
  stopLabel: string;
  onOpen: () => void;
  onStop: () => void;
}) {
  return (
    <div className="space-y-1">
      <button
        type="button"
        data-testid="login-card-open"
        className="flex w-full flex-wrap items-center gap-3.5 rounded-2xl bg-(--mark-band) px-4 py-3.5 text-left text-(--mark-band-fg) shadow-card transition-[filter] duration-fast outline-none hover:brightness-95 focus-visible:ring-3 focus-visible:ring-(--mark-ring)/40"
        onClick={onOpen}
      >
        <IconTile mark={mark} favicon={favicon} className="size-12" />
        <span className={TEXT_COLUMN}>
          <span className="block text-lg font-bold wrap-anywhere">{title}</span>
          <LoginDomain domain={domain} />
          <span className="block truncate text-sm opacity-90">{sub}</span>
        </span>
        <span className="grid size-9 shrink-0 place-items-center rounded-full bg-card/25">
          <ChevronRight className="size-5" />
        </span>
      </button>
      <div className="flex justify-center">
        <FootLink onClick={onStop}>{stopLabel}</FootLink>
      </div>
    </div>
  );
}

/**
 * 카드 한 줄이다. 끝난 카드(`done`)는 왼쪽 서비스 색 줄과 확인 표시를, 저장한 값으로 로그인하는 중(`busy`)은 서비스 색 바탕과 도는 표시를 그린다.
 * 마침을 서버가 받지 않은 카드(`unfinished`)는 끝난 카드의 틀에 확인 표시만 뺀다. 끝났다는 표시와 오류를 함께 보이지 않는다.
 */
export function LoginLine({
  mark,
  favicon,
  title,
  domain,
  sub,
  tone,
  testId,
}: {
  mark: ServiceMark;
  favicon?: string | null;
  title: string;
  domain?: string | null;
  sub?: string | null;
  tone: "done" | "busy" | "unfinished";
  testId?: string;
}) {
  const busy = tone === "busy";
  return (
    <div
      data-testid={testId}
      role={busy ? "status" : undefined}
      className={cn(
        "relative flex flex-wrap items-center gap-3.5 overflow-hidden rounded-2xl px-4 py-3.5",
        busy
          ? "bg-(--mark-band) text-(--mark-band-fg)"
          : "border border-border bg-card pl-5",
      )}
    >
      {busy ? null : (
        <span
          aria-hidden="true"
          className="absolute inset-y-0 left-0 w-1.5 bg-(--mark)"
        />
      )}
      {busy ? (
        <IconTile mark={mark} favicon={favicon} className="size-12" />
      ) : (
        <SiteIcon mark={mark} favicon={favicon} className="size-8" />
      )}
      <div className={TEXT_COLUMN}>
        <p className="text-base font-bold wrap-anywhere">{title}</p>
        <LoginDomain
          domain={domain}
          className={busy ? undefined : "text-foreground-soft"}
        />
        {sub ? (
          <p
            data-testid="login-card-text"
            className={cn(
              "text-sm",
              busy ? "opacity-90" : "text-muted-foreground",
            )}
          >
            {sub}
          </p>
        ) : null}
      </div>
      {busy ? (
        <LoaderCircle
          aria-hidden="true"
          className="size-6 shrink-0 animate-spin motion-reduce:animate-none"
        />
      ) : tone === "unfinished" ? null : (
        <span className="grid size-7 shrink-0 place-items-center rounded-full bg-success-soft text-success">
          <Check aria-hidden="true" className="size-4" />
        </span>
      )}
    </div>
  );
}

/** 준비 요청의 진행 안내는 누른 화면 열기 단추 곁에서 읽는다. */
export function ScreenOpeningNotice({ opening }: { opening: boolean }) {
  return (
    <div
      role="status"
      className={
        opening ? "text-sm wrap-anywhere text-foreground-soft" : "sr-only"
      }
    >
      {opening ? "로그인 화면을 준비하고 있어요" : null}
    </div>
  );
}

/** 카드 맨 아래의 작은 글 단추다. 「화면 열기」 와 「그만할래요」 에 쓴다. */
export function FootLink({ className, ...props }: ComponentProps<"button">) {
  return (
    <button
      type="button"
      className={cn(
        "touch-area mb-1.5 rounded-md px-1 py-1.5 text-sm text-muted-foreground underline decoration-muted-foreground/50 underline-offset-4 outline-none hover:text-foreground focus-visible:ring-3 focus-visible:ring-ring/50",
        className,
      )}
      {...props}
    />
  );
}

/**
 * 카드 안에서 연 원격 화면을 접은 뒤, 초점이 갈 곳을 잃었으면 다시 그려진 「화면 열기」 로 돌린다. 열 때 누른 단추는 화면이 열리며
 * 사라져 `ScreenStage` 가 기억할 수 없다.
 */
export function focusScreenOpen(card: HTMLElement | null) {
  window.requestAnimationFrame(() => {
    if (document.activeElement !== document.body) return;
    card?.querySelector<HTMLElement>("[data-screen-open]")?.focus();
  });
}

/** 「또는」 처럼 가운데 글을 둔 나눔 줄이다. */
export function Divider({ children }: { children: ReactNode }) {
  return (
    <div className="flex items-center gap-2.5 text-sm text-muted-foreground">
      <span className="h-px flex-1 bg-border" />
      {children}
      <span className="h-px flex-1 bg-border" />
    </div>
  );
}

/** 카드의 큰 입력 칸이다. 높이 48px 이상, 글자 16px 이상이다(스펙 DECISION93). */
export function LoginInput({ className, ...props }: ComponentProps<"input">) {
  return (
    <Input
      className={cn(
        "h-13 rounded-xl border-input bg-background px-4 text-base md:text-base",
        className,
      )}
      {...props}
    />
  );
}

/** 비밀번호 칸이다. 오른쪽 「보기」 로 넣은 글자를 잠깐 보인다. 저장한 비밀번호를 다시 보이는 것은 아니다(스펙 DECISION8). */
export function PasswordInput(props: Omit<ComponentProps<"input">, "type">) {
  const [shown, setShown] = useState(false);
  return (
    <div className="relative">
      <LoginInput
        {...props}
        type={shown ? "text" : "password"}
        className="pr-20"
      />
      <button
        type="button"
        aria-pressed={shown}
        className="touch-area absolute inset-y-1.5 right-1.5 rounded-lg px-3 text-sm font-semibold text-muted-foreground outline-none hover:bg-muted hover:text-foreground focus-visible:ring-3 focus-visible:ring-ring/50"
        onClick={() => setShown((value) => !value)}
      >
        {shown ? "숨기기" : "보기"}
      </button>
    </div>
  );
}
