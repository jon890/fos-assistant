"use client";

import { Check, Copy, IdCard, KeyRound, QrCode, RefreshCw } from "lucide-react";
import { useEffect, useState } from "react";
import { Button } from "@/components/ui/button";
import type { LoginApproval } from "@/lib/handoff-login";
import {
  wayName,
  type LoginWay,
  type LoginWays,
} from "@/lib/handoff-login-ways";
import { serviceMark } from "@/lib/service-marks";
import { BRAND_BUTTON, LARGE_OUTLINE } from "./login-card-parts";
import { ServiceIcon } from "./service-icon";

/*
 * 로그인 방법 고르기와, 휴대폰 앱에 옮길 코드와 QR 의 부품이다. 흐름은 docs/features/browser/in-chat-login/flow.md 의 "로그인 방법 고르기" 가
 * 갖는다. 코드와 QR 은 받은 카드 상태로만 그리고 브라우저 저장소에 남기지 않는다.
 */

/** 복사했다는 표시를 보이는 시간이다. */
const COPIED_MS = 2_000;

function WayIcon({ way }: { way: LoginWay }) {
  if (way.kind === "provider")
    return (
      <ServiceIcon
        mark={serviceMark(way.site, wayName(way))}
        className="size-7"
      />
    );
  const Icon = { id: IdCard, code: KeyRound, qr: QrCode }[way.kind];
  return <Icon aria-hidden="true" className="size-6 shrink-0" />;
}

/** 방법 단추 목록이다. 첫 방법을 서비스 색으로 크게 권하고 까닭 한 줄을 붙인다. */
export function WayList({
  ways,
  busy,
  onChoose,
}: {
  ways: LoginWays;
  busy: boolean;
  onChoose: (way: LoginWay) => void;
}) {
  const [first, ...rest] = ways.options;
  if (!first) return null;
  return (
    <div data-testid="login-ways" className="space-y-2">
      <Button
        type="button"
        className={`${BRAND_BUTTON} min-h-14 justify-start gap-3 px-4 text-left`}
        disabled={busy}
        onClick={() => onChoose(first)}
      >
        <WayIcon way={first} />
        <span className="min-w-0 flex-1">
          <span className="block">{wayName(first)}</span>
          {ways.why ? (
            <span
              data-testid="login-ways-why"
              className="block text-sm font-medium opacity-90"
            >
              {ways.why}
            </span>
          ) : null}
        </span>
      </Button>
      {rest.map((way) => (
        <Button
          key={way.id}
          type="button"
          variant="outline"
          className={LARGE_OUTLINE}
          disabled={busy}
          onClick={() => onChoose(way)}
        >
          <WayIcon way={way} />
          {wayName(way)}
        </Button>
      ))}
    </div>
  );
}

/** 휴대폰 앱에 옮길 코드와 QR 이다. 코드가 있으면 QR 보다 먼저 보인다. 휴대폰으로 보는 사람은 자기 화면의 QR 을 찍을 수 없다. */
export function PhonePanel({
  approval,
  remaining,
  expired,
  busy,
  onRefresh,
  onConfirm,
}: {
  approval: LoginApproval;
  /** 줄어드는 남은 시간의 글이다. 모르면 `null` 이다 */
  remaining: string | null;
  expired: boolean;
  busy: boolean;
  onRefresh: () => void;
  /** 사이트 화면의 확인 단추까지 눌러야 끝나는 곳에만 있다. 서버가 그 단추를 누른다 */
  onConfirm?: () => void;
}) {
  if (expired)
    return (
      <div
        data-testid="login-phone"
        role="status"
        className="space-y-3 text-center"
      >
        <p className="text-lg font-bold">시간이 지났어요</p>
        <Button
          type="button"
          className={BRAND_BUTTON}
          disabled={busy}
          onClick={onRefresh}
        >
          새 코드 받기
        </Button>
      </div>
    );
  return (
    <div data-testid="login-phone" className="space-y-3 text-center">
      {approval.guide.map((line) => (
        <p key={line} className="text-sm break-keep text-foreground-soft">
          {line}
        </p>
      ))}
      {approval.code ? <AppCode code={approval.code} /> : null}
      {approval.qr ? (
        // oxlint-disable-next-line fos/theme-colors -- 어두운 테마에서도 휴대폰이 QR 을 읽도록 바탕은 늘 흰색이다
        <div className="mx-auto w-fit rounded-xl border border-border bg-white p-4">
          {/* 카드 응답에만 있는 data URL 이라 이미지 최적화를 거치지 않는다 */}
          {/* oxlint-disable-next-line nextjs/no-img-element */}
          <img
            src={approval.qr}
            alt="휴대폰 앱으로 찍을 QR"
            className="size-48 object-contain [image-rendering:pixelated]"
          />
        </div>
      ) : null}
      {remaining ? (
        <p
          data-testid="login-phone-remaining"
          className="text-base font-bold tabular-nums text-muted-foreground"
        >
          남은 시간 {remaining}
        </p>
      ) : null}
      <p className="text-sm break-keep text-muted-foreground">
        {onConfirm
          ? "앱에서 승인한 뒤 아래 단추를 눌러 주세요."
          : "앱에서 승인하면 저절로 이어서 할게요."}
      </p>
      {onConfirm ? (
        <Button
          type="button"
          className={BRAND_BUTTON}
          disabled={busy}
          onClick={onConfirm}
        >
          앱에서 승인했어요
        </Button>
      ) : null}
      <Button
        type="button"
        variant="outline"
        className={`${LARGE_OUTLINE} justify-center`}
        disabled={busy}
        onClick={onRefresh}
      >
        <RefreshCw aria-hidden="true" className="size-4" />
        {approval.code ? "새 코드 받기" : "새 QR 받기"}
      </Button>
    </div>
  );
}

/**
 * 코드가 바뀐 것만 화면 읽기 프로그램에 짧게 알린다. 새 코드를 받는 동안 코드 패널이 사라지므로 카드가 이 줄을 계속 둔다. 처음 보인 코드는 알리지 않고, 코드가
 * 없으면 글을 비운다.
 */
export function CodeNews({ code }: { code: string | null }) {
  const [seen, setSeen] = useState<string | null>(null);
  const [changed, setChanged] = useState(false);
  if (code !== null && code !== seen) {
    setSeen(code);
    setChanged(seen !== null);
  }
  if (seen === null) return null;
  return (
    <p data-testid="login-code-news" role="status" className="sr-only">
      {changed && code !== null ? `새 코드 ${code}` : ""}
    </p>
  );
}

/** 앱에 넣을 코드와 복사 단추다. 코드가 바뀌면 복사했다는 표시를 지운다. */
function AppCode({ code }: { code: string }) {
  const [copied, setCopied] = useState<string | null>(null);
  useEffect(() => {
    if (copied === null) return;
    const timer = window.setTimeout(() => setCopied(null), COPIED_MS);
    return () => window.clearTimeout(timer);
  }, [copied]);
  const done = copied === code;
  return (
    <div className="space-y-3 rounded-xl bg-muted px-3 py-4">
      <p
        data-testid="login-code"
        className="text-4xl font-bold tracking-widest break-all tabular-nums select-all"
      >
        {code}
      </p>
      <Button
        type="button"
        className={BRAND_BUTTON}
        onClick={() => {
          // 앱의 칸은 숫자만 받는 때가 많아 띄어쓰기와 줄표를 뺀다
          void navigator.clipboard
            ?.writeText(code.replace(/[\s-]/g, ""))
            .then(() => setCopied(code))
            .catch(() => undefined);
        }}
      >
        {done ? (
          <Check aria-hidden="true" className="size-4" />
        ) : (
          <Copy aria-hidden="true" className="size-4" />
        )}
        {done ? "복사했어요" : "코드 복사"}
      </Button>
    </div>
  );
}
