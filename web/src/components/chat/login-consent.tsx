"use client";

import { Button } from "@/components/ui/button";
import type { LoginCardState } from "@/lib/handoff-login";
import type { LoginAccount, LoginConsent } from "@/lib/handoff-login-steps";
import { BRAND_BUTTON, LARGE_OUTLINE } from "./login-card-parts";

/*
 * 로그인 카드가 간편 로그인 제공자의 정보 제공 동의 화면(`CONSENT`)과 계정 고르기 화면(`ACCOUNT`)에서 보이는 부분이다. 항목 글과 계정 글은
 * 사이트 화면의 것이라 글자 그대로 그린다. 단추는 서버가 준 번호만 `action` 으로 보내고, 서버는 사람이 누른 뒤에만 그 단추를 누른다.
 * 계약은 docs/features/browser/in-chat-login/design.md 의 「PR9 동의와 계정 고르기」 가 갖는다.
 */

/** 카드로 그릴 동의나 계정 고르기가 있는가. 없으면 카드로 할 수 없는 화면이라 큰 「화면에서 직접 할게요」 를 둔다. */
export function hasProviderPick(state: LoginCardState | null): boolean {
  if (state?.step === "CONSENT") return Boolean(state.consent?.allow);
  if (state?.step === "ACCOUNT") return state.accounts.length > 0;
  return false;
}

/**
 * 동의 카드와 계정 고르기 카드의 본문이다. 다른 단계면 그리지 않는다. 카드로 누를 것이 없어도 화면이 적은 알려 줄 정보가 있으면
 * 원격 화면에서 동의하기 전에 무엇을 알리는지 보이도록 안내만 그린다.
 */
export function ProviderPick({
  state,
  busy,
  onPress,
}: {
  state: LoginCardState | null;
  busy: boolean;
  onPress: (id: string) => void;
}) {
  if (!state) return null;
  const { consent } = state;
  if (!hasProviderPick(state)) {
    const lead = SCREEN_LEAD[state.step];
    if (!lead || !consent || consent.items.length === 0) return null;
    return (
      <div data-testid="login-card-consent-notice">
        <ConsentItems
          text={`${lead} ${shareSentence(state, "줘요")}`}
          consent={consent}
        />
      </div>
    );
  }
  if (state.step === "CONSENT" && consent?.allow) {
    const allow = consent.allow;
    return (
      <div data-testid="login-card-consent" className="space-y-3">
        <ConsentItems
          text={shareSentence(state, "줘도 될까요?")}
          consent={consent}
        />
        <Button
          type="button"
          className={BRAND_BUTTON}
          disabled={busy}
          loading={busy}
          loadingText="보내는 중이에요"
          onClick={() => onPress(allow)}
        >
          동의하고 계속
        </Button>
      </div>
    );
  }
  return (
    <div data-testid="login-card-accounts" className="space-y-3">
      {consent && consent.items.length > 0 ? (
        // 처음 쓰는 앱이면 계정을 고르는 것이 곧 정보 제공 동의라 그 안내를 함께 보인다
        <ConsentItems
          text={`계정을 고르면 ${shareSentence(state, "줘요")}`}
          consent={consent}
        />
      ) : null}
      <div className="space-y-2">
        {state.accounts.map((account) => (
          <AccountButton
            key={account.id}
            account={account}
            disabled={busy}
            onClick={() => onPress(account.id)}
          />
        ))}
      </div>
    </div>
  );
}

/** 카드로 누를 것이 없는 단계에서 안내 문장 앞에 둘 말이다. 사람이 원격 화면에서 직접 한다. */
const SCREEN_LEAD: Partial<Record<LoginCardState["step"], string>> = {
  CONSENT: "화면에서 동의하면",
  ACCOUNT: "화면에서 계정을 고르면",
};

/**
 * 「Google 계정의 아래 정보를 LinkedIn에 알려 줘도 될까요?」 처럼 누가 어디에 알리는지 쓴 문장이다. 끝(`ending`)은 묻는 꼴과 알리는 꼴로 받는다. 영어 이름에도
 * 맞도록 받침을 타는 조사(이, 가)를 쓰지 않는다.
 */
function shareSentence(state: LoginCardState, ending: string): string {
  const from = state.provider?.name;
  const to = state.siteName || "이 사이트";
  return `${from ? `${from} 계정의 ` : ""}아래 정보를 ${to}에 알려 ${ending}`;
}

/** 안내 문장과 화면이 적은 알려 줄 정보 목록이다. */
function ConsentItems({
  text,
  consent,
}: {
  text: string;
  consent: LoginConsent;
}) {
  return (
    <div className="space-y-2 rounded-xl bg-muted px-3 py-3">
      <p className="text-base font-semibold break-words">{text}</p>
      {consent.items.length > 0 ? (
        <ul
          data-testid="login-card-consent-items"
          className="list-disc space-y-1 pl-5 text-sm text-foreground-soft"
        >
          {consent.items.map((item, index) => (
            <li key={index} className="break-words">
              {item}
            </li>
          ))}
        </ul>
      ) : null}
    </div>
  );
}

/** 계정 항목 하나다. 첫 글 덩어리(보통 이름)를 굵게, 나머지(이메일 등)를 작게 보인다. */
function AccountButton({
  account,
  disabled,
  onClick,
}: {
  account: LoginAccount;
  disabled: boolean;
  onClick: () => void;
}) {
  const [first, ...rest] = account.texts;
  return (
    <Button
      type="button"
      variant="outline"
      className={`${LARGE_OUTLINE} h-auto min-h-12 flex-col items-start gap-0.5 py-2.5 text-left whitespace-normal`}
      disabled={disabled}
      onClick={onClick}
    >
      <span className="break-all">{first}</span>
      {rest.map((text, index) => (
        <span
          key={index}
          className="text-sm font-normal break-all text-muted-foreground"
        >
          {text}
        </span>
      ))}
    </Button>
  );
}
