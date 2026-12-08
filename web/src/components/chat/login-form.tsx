"use client";

import { LoaderCircle } from "lucide-react";
import { Button } from "@/components/ui/button";
import { Label } from "@/components/ui/label";
import {
  withRo,
  type LoginField,
  type LoginProvider,
} from "@/lib/handoff-login";
import type { LoginChoice } from "@/lib/handoff-login-steps";
import { serviceMark } from "@/lib/service-marks";
import { ApprovalPanel } from "./approval-panel";
import {
  BRAND_BUTTON,
  Divider,
  FootLink,
  LARGE_OUTLINE,
  LoginInput,
  PasswordInput,
} from "./login-card-parts";
import { hasProviderPick, ProviderPick } from "./login-consent";
import { isOneTimeOnly, StepFoot, StepHead } from "./login-steps";
import { ServiceIcon } from "./service-icon";
import type { useLoginCard } from "./use-login-card";

const FIELD_LABEL: Record<LoginField, string> = {
  username: "아이디",
  password: "비밀번호",
  code: "인증번호",
  answer: "답",
  captcha: "그림의 글자",
};

const FIELD_INPUT: Record<
  LoginField,
  { autoComplete: string; inputMode?: "numeric"; placeholder?: string }
> = {
  username: { autoComplete: "username", placeholder: "아이디나 이메일" },
  password: { autoComplete: "current-password", placeholder: "비밀번호" },
  code: { autoComplete: "one-time-code", inputMode: "numeric" },
  answer: { autoComplete: "off" },
  captcha: { autoComplete: "off" },
};

/** 단계 안내 글이다. 틀린 값, 다시 넣어 달라는 안내, 로그인 화면이 아니라는 안내만 칸 위에 둔다. 다른 단계의 안내는 머리 띠가 보인다. */
export type FormText = { text: string; tone: "error" | "info" } | null;

/**
 * 단계에 맞는 칸과 단추다. 칸과 간편 로그인 단추를 함께 보이고(스펙 DECISION64), 원격 화면은 맨 아래 작은 「화면에서 직접 할게요」 로 연다.
 * 카드로 할 수 없는 화면(서버의 `screen` 이 `primary`)이면 그 단추가 큰 주 단추가 된다. 화면을 읽는 동안(`JUDGING`)은 도는 표시를 보인다.
 * 제공자의 정보 제공 동의와 계정 고르기는 그 카드를 그린다(`login-consent.tsx`).
 * 로그인 화면이 아니라고 본 화면(`NOT_LOGIN`)은 사람이 이미 마쳤을 수 있어 「로그인을 마쳤어요」 도 둔다. 원격 화면은 저절로 열지 않는다. 모양은
 * `docs/features/browser/in-chat-login/design.md` 의 「로그인 카드 모양(시안 B)」 이 갖는다.
 */
export function LoginForm({
  handoffId,
  login,
  text,
  stopLabel,
  onFinished,
  onScreen,
  onStop,
}: {
  handoffId: string;
  login: ReturnType<typeof useLoginCard>;
  text: FormText;
  stopLabel: string;
  onFinished: () => void;
  onScreen: () => void;
  onStop: () => void;
}) {
  const { state, settled, sending, reenter, approval, expired } = login;
  // 기억한 간편 로그인은 고르지 않고 바로 간다. 그동안 사이트 칸과 선택지는 숨긴다
  const remembered = state?.method ?? null;
  const fields = remembered ? [] : (state?.fields ?? []);
  const options = remembered ? [] : (state?.providers ?? []);
  const provider = state?.provider ?? null;
  const codeRequests = remembered ? [] : (state?.codeRequests ?? []);
  const oneTimeOnly = isOneTimeOnly(fields);
  // 카드의 칸으로 할 수 없는 화면이다(서버의 `screen` 이 `primary`). 사람이 원격 화면에서 직접 하도록 큰 단추로 보인다.
  // 동의와 계정 고르기는 서버가 `primary` 로 보내도 카드로 그릴 허용 단추나 계정 항목이 있으면 카드로 한다
  const cannot =
    state?.screen === "primary" &&
    !hasProviderPick(state) &&
    fields.length === 0 &&
    options.length === 0 &&
    codeRequests.length === 0 &&
    !remembered;
  return (
    <form
      className="space-y-3"
      onSubmit={(event) => {
        event.preventDefault();
        void login.submit();
      }}
    >
      <FormNotice text={text} />
      {state?.step === "JUDGING" ? <JudgingLine /> : null}
      <ProviderPick
        state={state}
        busy={sending}
        onPress={login.pressApproval}
      />
      {remembered ? (
        <RememberedMethod
          option={remembered}
          busy={sending}
          retry={
            login.failure && !sending
              ? () => login.chooseProvider(remembered)
              : null
          }
        />
      ) : null}
      {provider ? <ProviderHead provider={provider} /> : null}
      {fields.map((field) => (
        <div key={field} className="space-y-1.5">
          <StepHead login={login} field={field} />
          <Label
            htmlFor={`${handoffId}-${field}`}
            className="text-sm font-semibold text-foreground-soft"
          >
            {FIELD_LABEL[field]}
          </Label>
          <FieldInput
            id={`${handoffId}-${field}`}
            field={field}
            value={login.values[field] ?? ""}
            readOnly={sending}
            onChange={(value) =>
              login.setValues((current) => ({ ...current, [field]: value }))
            }
          />
        </div>
      ))}
      {fields.includes("password") ? (
        <div className="rounded-xl bg-muted px-3 py-2.5 text-sm text-foreground-soft">
          <p>로그인 정보를 저장해 다음부터 자동으로 로그인해요.</p>
          <p className="text-xs text-muted-foreground">
            암호화해 보관하고, 비서도 비밀번호는 볼 수 없어요.
          </p>
        </div>
      ) : null}
      <StepFoot login={login} fields={fields} requests={codeRequests} />
      {settled ? (
        <ApprovalPanel
          approval={approval}
          remainingSeconds={login.remainingSeconds}
          expired={expired}
          busy={sending}
          onAction={login.pressApproval}
          onRetry={login.retryApproval}
        />
      ) : null}
      {sending ? (
        // 단추의 도는 표시는 화면 읽기가 알리지 않으므로 보내는 중을 따로 알린다
        <p className="sr-only" role="status">
          {reenter ? "저장하는 중이에요" : "로그인하는 중이에요"}
        </p>
      ) : null}
      {fields.length > 0 ? (
        <Button
          type="submit"
          className={BRAND_BUTTON}
          disabled={!login.ready || sending}
          loading={sending}
          loadingText={reenter ? "저장하는 중이에요" : "로그인하는 중이에요"}
        >
          {submitLabel(state?.siteName ?? "", reenter, oneTimeOnly, provider)}
        </Button>
      ) : null}
      {(settled && !(approval && expired)) || state?.step === "NOT_LOGIN" ? (
        <Button type="button" className={BRAND_BUTTON} onClick={onFinished}>
          로그인을 마쳤어요
        </Button>
      ) : null}
      {options.length > 0 ? (
        <div data-testid="login-card-options" className="space-y-2">
          {fields.length > 0 ? <Divider>또는</Divider> : null}
          {options.map((option) => (
            <OptionButton
              key={option.id}
              option={option}
              disabled={sending}
              onClick={() => login.chooseProvider(option)}
            />
          ))}
        </div>
      ) : null}
      <FormFoot
        cannot={cannot}
        reenter={reenter}
        stopLabel={stopLabel}
        onFinished={onFinished}
        onScreen={onScreen}
        onStop={onStop}
      />
    </form>
  );
}

/** 고른 간편 로그인의 계정 로그인 칸 위 줄이다. 제공자 아이콘과 「<제공자> 계정으로 로그인」 을 보인다. */
function ProviderHead({ provider }: { provider: LoginProvider }) {
  return (
    <div className="flex items-center gap-2.5">
      <ServiceIcon
        mark={serviceMark(provider.site, provider.name)}
        className="size-7"
      />
      <p data-testid="login-card-provider" className="text-base font-semibold">
        {provider.name} 계정으로 로그인
      </p>
    </div>
  );
}

/** 제출 단추 글이다. 사이트 이름을 알면 「<사이트>로 로그인」 처럼 쓴다. */
function submitLabel(
  siteName: string,
  reenter: boolean,
  oneTimeOnly: boolean,
  provider: LoginProvider | null,
): string {
  if (reenter) return "저장";
  if (oneTimeOnly) return "확인";
  if (provider || !siteName) return "로그인";
  return `${withRo(siteName)} 로그인`;
}

/** 서버가 로그인 화면을 읽는 동안의 도는 표시다. */
function JudgingLine() {
  return (
    <p
      role="status"
      data-testid="login-card-judging"
      className="flex items-center justify-center gap-2 py-3 text-sm text-muted-foreground"
    >
      <LoaderCircle
        aria-hidden="true"
        className="size-4 animate-spin motion-reduce:animate-none"
      />
      로그인 화면을 읽고 있어요
    </p>
  );
}

/** 칸 위 안내다. 틀린 값은 오류 색으로 쓴다. */
function FormNotice({ text }: { text: FormText }) {
  if (!text) return null;
  return (
    <p
      data-testid="login-card-text"
      // 틀린 값은 바로 알리고, 안내는 고칠 때만 읽힌다
      role={text.tone === "error" ? "alert" : undefined}
      className={
        text.tone === "error"
          ? "text-sm font-semibold text-destructive"
          : "text-sm text-foreground-soft"
      }
    >
      {text.text}
    </p>
  );
}

/**
 * 카드 맨 아래다. 카드로 할 수 없는 화면이면 큰 「화면에서 직접 할게요」 를 주 단추로 두고, 아니면 작은 글 단추로 둔다. 다시 넣어 달라는
 * 단계에는 「저장 안 함」 만 둔다.
 */
function FormFoot({
  cannot,
  reenter,
  stopLabel,
  onFinished,
  onScreen,
  onStop,
}: {
  cannot: boolean;
  reenter: boolean;
  stopLabel: string;
  onFinished: () => void;
  onScreen: () => void;
  onStop: () => void;
}) {
  return (
    <>
      {cannot ? (
        <Button type="button" className={BRAND_BUTTON} onClick={onScreen}>
          화면에서 직접 할게요
        </Button>
      ) : null}
      <div className="flex items-center justify-between gap-2">
        {reenter ? (
          // 원격 화면으로 로그인을 마쳤다. 저장하지 않고 맡긴 일을 이어 간다
          <FootLink onClick={onFinished}>저장 안 함</FootLink>
        ) : (
          <>
            {cannot ? (
              <span />
            ) : (
              <FootLink onClick={onScreen}>화면에서 직접 할게요</FootLink>
            )}
            <FootLink onClick={onStop}>{stopLabel}</FootLink>
          </>
        )}
      </div>
    </>
  );
}

/** 칸 하나다. 비밀번호와 보안 질문의 답은 「보기」 가 있는 가린 칸, 인증번호는 큰 칸 하나다(스펙 DECISION95). */
function FieldInput({
  id,
  field,
  value,
  readOnly,
  onChange,
}: {
  id: string;
  field: LoginField;
  value: string;
  readOnly: boolean;
  onChange: (value: string) => void;
}) {
  const common = {
    id,
    name: field,
    value,
    readOnly,
    ...FIELD_INPUT[field],
    onChange: (event: { target: { value: string } }) =>
      onChange(event.target.value),
  };
  if (field === "password" || field === "answer")
    return <PasswordInput {...common} />;
  if (field === "code")
    return (
      <LoginInput
        {...common}
        type="text"
        className="h-15 text-center text-2xl font-bold tracking-widest md:text-2xl"
      />
    );
  return <LoginInput {...common} type="text" />;
}

/** 간편 로그인 단추다. 제공자 아이콘과 「카카오로 계속」 을 보인다. */
function OptionButton({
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
      <ServiceIcon mark={serviceMark(null, option.name)} className="size-7" />
      {withRo(option.name)} 계속
    </Button>
  );
}

/** 기억한 간편 로그인으로 바로 가는 안내다. 자동으로 고른 요청이 실패하면 사람이 다시 누를 단추를 둔다. */
function RememberedMethod({
  option,
  busy,
  retry,
}: {
  option: LoginChoice;
  busy: boolean;
  retry: (() => void) | null;
}) {
  return (
    <div className="space-y-2">
      <div className="flex items-center gap-3 rounded-xl bg-muted px-3 py-3">
        <ServiceIcon mark={serviceMark(null, option.name)} className="size-9" />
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
      {retry ? (
        <Button
          type="button"
          variant="outline"
          className={LARGE_OUTLINE}
          onClick={retry}
        >
          {withRo(option.name)} 다시 로그인
        </Button>
      ) : null}
    </div>
  );
}
