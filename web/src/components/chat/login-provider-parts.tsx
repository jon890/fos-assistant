"use client";

import { LoaderCircle } from "lucide-react";
import { Button } from "@/components/ui/button";
import { withRo, type LoginProvider } from "@/lib/handoff-login";
import type { LoginChoice } from "@/lib/handoff-login-steps";
import { serviceMark } from "@/lib/service-marks";
import { LARGE_OUTLINE } from "./login-card-parts";
import { ServiceIcon } from "./service-icon";
import { SiteIcon } from "./site-icon";

/*
 * 로그인 카드의 간편 로그인 부품이다. 제공자 단추, 기억한 방식의 안내, 고른 제공자의 계정 로그인 줄을 그린다. 모양은
 * docs/features/browser/in-chat-login/design.md 의 「로그인 카드 모양(시안 B)」 이 갖는다.
 */

/** 고른 간편 로그인의 계정 로그인 칸 위 줄이다. 제공자 아이콘과 「<제공자> 계정으로 로그인」 을 보인다. */
export function ProviderHead({ provider }: { provider: LoginProvider }) {
  return (
    <div className="space-y-2">
      <div className="flex items-center gap-2.5">
        <SiteIcon
          mark={serviceMark(provider.site, provider.name)}
          favicon={provider.faviconDataUri}
          className="size-7"
        />
        <p
          data-testid="login-card-provider"
          className="text-base font-semibold"
        >
          {provider.name} 계정으로 로그인
        </p>
      </div>
      <ProviderAddress provider={provider} />
    </div>
  );
}

/** 열린 화면이 고른 서비스의 것인지 확인하지 못했을 때 실제 도메인을 보이는 줄이다. 값을 넣는 자리마다 함께 둔다. */
export function ProviderAddress({
  provider,
}: {
  provider: LoginProvider | null;
}) {
  if (!provider?.confirmSite) return null;
  return (
    <p
      data-testid="login-card-provider-address"
      className="text-sm text-foreground-soft"
    >
      실제 주소:{" "}
      <strong className="font-semibold break-all text-foreground">
        {provider.site}
      </strong>
      . 고른 서비스의 주소가 맞는지 확인한 뒤 계속해 주세요.
    </p>
  );
}

/** 간편 로그인 단추다. 제공자 아이콘과 「카카오로 계속」 을 보인다. */
export function OptionButton({
  option,
  disabled,
  onClick,
}: {
  option: LoginChoice;
  disabled: boolean;
  onClick: () => void;
}) {
  return (
    <Button
      type="button"
      variant="outline"
      className={LARGE_OUTLINE}
      disabled={disabled}
      onClick={onClick}
    >
      <ServiceIcon
        mark={serviceMark(option.site, option.name)}
        className="size-7"
      />
      {withRo(option.name)} 계속
    </Button>
  );
}

/**
 * 기억한 간편 로그인으로 바로 가는 안내다. 자동으로 고른 요청이 실패하면 사람이 다시 누를 단추를 둔다. `asks` 면 저절로 고르지 않는 카드라
 * 사람이 누를 단추만 보인다.
 */
export function RememberedMethod({
  option,
  busy,
  asks,
  failed,
  onChoose,
}: {
  option: LoginChoice;
  busy: boolean;
  asks: boolean;
  failed: boolean;
  onChoose: () => void;
}) {
  if (asks)
    return <OptionButton option={option} disabled={busy} onClick={onChoose} />;
  return (
    <div className="space-y-2">
      <div className="flex items-center gap-3 rounded-xl bg-muted px-3 py-3">
        <ServiceIcon
          mark={serviceMark(option.site, option.name)}
          className="size-9"
        />
        <p
          data-testid="login-card-method"
          className="flex-1 text-base font-semibold"
        >
          {withRo(option.name)} 로그인할게요
        </p>
        {busy ? (
          <LoaderCircle
            aria-hidden="true"
            className="size-5 animate-spin text-muted-foreground motion-reduce:animate-none"
          />
        ) : null}
      </div>
      {failed && !busy ? (
        <Button
          type="button"
          variant="outline"
          className={LARGE_OUTLINE}
          onClick={onChoose}
        >
          {withRo(option.name)} 다시 로그인
        </Button>
      ) : null}
    </div>
  );
}
