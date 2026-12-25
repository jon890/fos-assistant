"use client";

import { LoaderCircle } from "lucide-react";
import Link from "next/link";
import { Button } from "@/components/ui/button";
import { Label } from "@/components/ui/label";
import {
  onPhone,
  savingText,
  storedUnusedText,
  withRo,
  type LoginApprovalAction,
  type LoginCardState,
  type LoginField,
  type LoginProvider,
} from "@/lib/handoff-login";
import { wayName } from "@/lib/handoff-login-ways";
import { loginFace } from "@/lib/login-face";
import { ApprovalPanel, clock } from "./approval-panel";
import {
  BRAND_BUTTON,
  Divider,
  FootLink,
  LARGE_OUTLINE,
} from "./login-card-parts";
import { FIELD_LABEL, FieldInput } from "./login-fields";
import { hasProviderPick, ProviderPick } from "./login-consent";
import {
  OptionButton,
  ProviderHead,
  RememberedMethod,
} from "./login-provider-parts";
import { isOneTimeOnly, StepFoot, StepHead, stepQuestion } from "./login-steps";
import { PhonePanel, WayList } from "./login-ways";
import type { useLoginCard } from "./use-login-card";

/** 단계 안내 글이다. 다른 사이트라 넣지 않은 값, 틀린 값, 다시 넣어 달라는 안내, 로그인 화면이 아니라는 안내만 칸 위에 둔다. 다른 단계의 안내는 머리 띠가 보인다. */
export type FormText = { text: string; tone: "error" | "info" } | null;

/**
 * 단계에 맞는 칸과 단추다. 칸과 간편 로그인 단추를 함께 보이고(스펙 DECISION64), 원격 화면은 맨 아래 작은 「화면 열기」 로 연다.
 * 카드로 할 수 없는 화면(서버의 `screen` 이 `primary`)이면 그 단추가 큰 주 단추가 된다. 화면을 읽는 동안(`JUDGING`)은 도는 표시를 보인다.
 * 제공자의 정보 제공 동의와 계정 고르기는 그 카드를 그린다(`login-consent.tsx`).
 * 로그인 화면이 아니라고 본 화면(`NOT_LOGIN`)과 알아보지 못한 화면(`UNKNOWN`)은 사람이 이미 마쳤을 수 있어 「로그인을 마쳤어요」 도 둔다. 원격 화면은 저절로 열지 않는다. 모양은
 * `docs/features/browser/in-chat-login/design.md` 의 「로그인 카드 모양(시안 B)」 이 갖는다.
 */
export function LoginForm({
  handoffId,
  login,
  text,
  stopLabel,
  onFinished,
  onContinue,
  onScreen,
  onStop,
  onOpenField,
}: {
  handoffId: string;
  login: ReturnType<typeof useLoginCard>;
  text: FormText;
  stopLabel: string;
  onFinished: () => void;
  /** 로그인됐는지 확인하지 못해 그대로 이어서 할 수 있을 때만 있다 */
  onContinue?: () => void;
  onScreen: () => void;
  onStop: () => void;
  /** 휴대폰 입력창이 있으면 칸을 누를 때 그 칸 이름으로 부른다. 카드의 칸은 글자를 받지 않는다 */
  onOpenField?: (field: LoginField) => void;
}) {
  const { state, settled, sending, reenter, approval, expired } = login;
  // 기억한 간편 로그인은 고르지 않고 바로 간다(다른 사이트라 값을 넣지 않은 카드만 단추로 둔다). 그동안 사이트 칸과 선택지는 숨긴다
  const remembered = state?.method ?? null;
  const fields = remembered ? [] : (state?.fields ?? []);
  const options = remembered ? [] : (state?.providers ?? []);
  const provider = state?.provider ?? null;
  const back = state?.ways?.back ?? null;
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
  // 넣거나 누르지 못한 카드는 칸과 선택지를 두고도 원격 화면을 크게 권한다
  const wideScreen =
    cannot ||
    state?.notice === "unfilled" ||
    state?.hint === "not_accepted" ||
    Boolean(state?.unpressed);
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
      <WayStep login={login} />
      {/* 실제 도메인을 확인하라는 줄이 동의와 계정 단추보다 먼저 보여야 한다 */}
      {provider ? <ProviderHead provider={provider} /> : null}
      <ProviderPick
        state={state}
        busy={sending}
        onPress={login.pressApproval}
      />
      {remembered ? (
        <RememberedMethod
          option={remembered}
          busy={sending}
          asks={login.asksMethod}
          failed={login.failure !== null}
          onChoose={() => login.chooseProvider(remembered)}
        />
      ) : null}
      {fields.map((field) => (
        <div key={field} className="space-y-1.5">
          <StepHead
            login={login}
            field={field}
            inputId={`${handoffId}-${field}`}
          />
          {stepQuestion(login, field) ? null : (
            <Label
              htmlFor={`${handoffId}-${field}`}
              className="text-sm font-semibold text-foreground-soft"
            >
              {FIELD_LABEL[field]}
            </Label>
          )}
          <FieldInput
            id={`${handoffId}-${field}`}
            field={field}
            value={login.values[field] ?? ""}
            readOnly={sending}
            onOpen={onOpenField ? () => onOpenField(field) : undefined}
            onChange={(value) =>
              login.setValues((current) => ({ ...current, [field]: value }))
            }
          />
        </div>
      ))}
      {fields.includes("password") && state ? (
        <SavingNote state={state} />
      ) : null}
      <StepFoot login={login} fields={fields} requests={codeRequests} />
      {settled ? <HumanStep login={login} /> : null}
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
          {submitLabel(loginFace(state).name, reenter, oneTimeOnly, provider)}
        </Button>
      ) : null}
      <MainButtons
        cannot={wideScreen}
        finish={
          // 앱에 옮긴 코드와 QR 은 서버가 끝을 알아채므로 마쳤다는 단추를 두지 않는다
          (settled && !(approval && (expired || onPhone(approval)))) ||
          state?.step === "NOT_LOGIN" ||
          (state?.step === "UNKNOWN" && cannot)
        }
        onFinished={onFinished}
        onContinue={onContinue}
        onScreen={onScreen}
      />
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
        cannot={wideScreen}
        reenter={reenter}
        stopLabel={stopLabel}
        onFinished={onFinished}
        onScreen={onScreen}
        onStop={onStop}
        onBack={back ? () => login.chooseWay(back) : undefined}
      />
    </form>
  );
}

/** 제출 단추 글이다. 사이트 이름을 알면 「<사이트>로 로그인」 처럼 쓴다. 휴대폰 입력창의 주 단추도 같은 글이다. */
export function submitLabel(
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

/** 로그인 방법이 둘 이상인 화면의 방법 고르기다. 간편 로그인은 지금의 선택지와 같은 길로 고른다. */
function WayStep({ login }: { login: ReturnType<typeof useLoginCard> }) {
  const { state, sending } = login;
  if (state?.step !== "METHOD" || !state.ways) return null;
  return (
    <WayList
      ways={state.ways}
      busy={sending}
      onChoose={(way) => {
        const name = wayName(way);
        if (way.kind === "provider")
          login.chooseProvider({
            id: way.id,
            name,
            label: name,
            site: way.site,
          });
        else login.chooseWay(way.id);
      }}
    />
  );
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
          ? "text-sm font-semibold break-words text-destructive"
          : "text-sm text-foreground-soft"
      }
    >
      {text.text}
    </p>
  );
}

/**
 * 큰 단추다. 카드로 할 수 없는 화면이면 먼저 할 일인 「화면 열기」 가 앞의 주 단추이고 「로그인을 마쳤어요」 는 그 아래 테두리 단추다. 카드로 할 수 있는
 * 화면이면 「로그인을 마쳤어요」 가 주 단추다.
 */
function MainButtons({
  cannot,
  finish,
  onFinished,
  onContinue,
  onScreen,
}: {
  cannot: boolean;
  /** 사람이 로그인을 마쳤다고 알릴 수 있는 단계다 */
  finish: boolean;
  onFinished: () => void;
  onContinue?: () => void;
  onScreen: () => void;
}) {
  return (
    <>
      {cannot ? (
        <Button
          type="button"
          data-screen-open=""
          className={BRAND_BUTTON}
          onClick={onScreen}
        >
          화면 열기
        </Button>
      ) : null}
      {finish ? (
        <Button
          type="button"
          variant={cannot ? "outline" : undefined}
          className={cannot ? `${LARGE_OUTLINE} justify-center` : BRAND_BUTTON}
          onClick={onFinished}
        >
          로그인을 마쳤어요
        </Button>
      ) : null}
      {onContinue ? (
        <Button
          type="button"
          variant="outline"
          className={`${LARGE_OUTLINE} justify-center`}
          onClick={onContinue}
        >
          이대로 이어서 할게요
        </Button>
      ) : null}
    </>
  );
}

/**
 * 카드 맨 아래다. 카드로 할 수 없는 화면이면 큰 「화면 열기」 가 위(`MainButtons`)에 있어 두지 않고, 아니면 작은 글 단추로 둔다.
 * 다시 넣어 달라는 단계에는 「저장 안 함」 만 둔다.
 */
function FormFoot({
  cannot,
  reenter,
  stopLabel,
  onFinished,
  onScreen,
  onStop,
  onBack,
}: {
  cannot: boolean;
  reenter: boolean;
  stopLabel: string;
  onFinished: () => void;
  onScreen: () => void;
  onStop: () => void;
  /** 방법 목록으로 돌아갈 수 있을 때만 있다 */
  onBack?: () => void;
}) {
  return (
    <>
      <div className="flex items-center justify-between gap-2">
        {reenter ? (
          // 원격 화면으로 로그인을 마쳤다. 저장하지 않고 맡긴 일을 이어 간다
          <FootLink onClick={onFinished}>저장 안 함</FootLink>
        ) : (
          <>
            {onBack ? <FootLink onClick={onBack}>다른 방법</FootLink> : null}
            {cannot ? (
              <span />
            ) : (
              <FootLink data-screen-open="" onClick={onScreen}>
                화면 열기
              </FootLink>
            )}
            <FootLink onClick={onStop}>{stopLabel}</FootLink>
          </>
        )}
      </div>
    </>
  );
}

/**
 * 사람 할 일(`HUMAN`) 카드의 단추 부분이다. 서버가 승인 기다림 화면을 읽었을 때만 휴대폰 승인 패널을 그리고, 그 밖에는 판단이 고른 화면 단추를 화면 글
 * 그대로 보인다. 누르면 서버가 같은 단추를 누른다(flow.md 「로그인 고리」).
 */
function HumanStep({ login }: { login: ReturnType<typeof useLoginCard> }) {
  const { state, approval, expired, sending } = login;
  const refresh = approval?.refresh;
  const confirm = approval?.confirm;
  if (approval && refresh)
    return (
      <PhonePanel
        approval={approval}
        remaining={
          login.remainingSeconds === null ? null : clock(login.remainingSeconds)
        }
        expired={expired}
        busy={sending}
        onRefresh={() => login.chooseWay(refresh)}
        onConfirm={confirm ? () => login.chooseWay(confirm) : undefined}
      />
    );
  if (approval)
    return (
      <ApprovalPanel
        approval={approval}
        remainingSeconds={login.remainingSeconds}
        expired={expired}
        busy={sending}
        onAction={login.pressApproval}
        onRetry={login.retryApproval}
      />
    );
  return (
    <ChoiceButtons
      choices={state?.choices ?? []}
      busy={sending}
      onPress={login.pressApproval}
    />
  );
}

/** 판단이 고른 화면 단추다. 화면 글 그대로 보인다. */
function ChoiceButtons({
  choices,
  busy,
  onPress,
}: {
  choices: LoginApprovalAction[];
  busy: boolean;
  onPress: (id: string) => void;
}) {
  if (choices.length === 0) return null;
  return (
    <div data-testid="login-choices" className="space-y-2">
      {choices.map((choice) => (
        <Button
          key={choice.id}
          type="button"
          variant="outline"
          className={`${LARGE_OUTLINE} h-auto min-h-12 justify-center py-2.5 text-center whitespace-normal`}
          disabled={busy}
          onClick={() => onPress(choice.id)}
        >
          {choice.label}
        </Button>
      ))}
    </div>
  );
}

/** 비밀번호 칸 아래의 저장 안내다. 서버가 저장한다고 답했을 때만 저장한다고 말한다(카드 이용 내역 설계의 「지키는 규칙」). */
function SavingNote({ state }: { state: LoginCardState }) {
  const saving = savingText(state);
  const unused = storedUnusedText(state);
  if (!saving && !unused) return null;
  return (
    <div
      data-testid="login-card-saving"
      className="rounded-xl bg-muted px-3 py-2.5 text-sm text-foreground-soft"
    >
      {unused ? (
        <p>
          {unused}{" "}
          <Link href="/connections" className="underline underline-offset-2">
            저장한 로그인
          </Link>
        </p>
      ) : null}
      {saving ? (
        <>
          <p>{saving}</p>
          <p className="text-xs text-muted-foreground">
            {state.valueSaving?.state === "not_saved"
              ? "비서도 비밀번호는 볼 수 없어요."
              : "암호화해 보관하고, 비서도 비밀번호는 볼 수 없어요."}
          </p>
        </>
      ) : null}
    </div>
  );
}
