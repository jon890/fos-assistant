"use client";

import { useEffect, useRef, useState } from "react";
import { BrowserScreen } from "@/components/browser/browser-screen";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import { Notice } from "@/components/ui/notice";
import { ApprovalPanel } from "./approval-panel";
import { ChatCardFrame } from "./chat-card-frame";
import {
  handoffActions,
  type Handoff,
  type HandoffAction,
} from "@/lib/handoff";
import {
  loginCardText,
  withRo,
  type LoginCardState,
  type LoginField,
} from "@/lib/handoff-login";
import { useLoginCard } from "./use-login-card";
import type { LoginShared } from "./use-login-share";

const noop = () => {};

const FIELD_LABEL: Record<LoginField, string> = {
  username: "아이디",
  password: "비밀번호",
  code: "인증번호",
};

const FIELD_INPUT: Record<
  LoginField,
  { type: string; autoComplete: string; inputMode?: "numeric" }
> = {
  username: { type: "text", autoComplete: "username" },
  password: { type: "password", autoComplete: "current-password" },
  code: { type: "text", autoComplete: "one-time-code", inputMode: "numeric" },
};

/**
 * 답 아래의 로그인 카드다. 카드의 칸에 넣은 값은 Control Plane 이 사이트 로그인 칸에 넣어 제출하고, 2단계 인증은 같은 카드의 다음 칸으로
 * 받는다. 칸을 알아보지 못하는 화면이면 큰 「화면에서 직접 할게요」 를 보이고, 원격 화면은 사람이 누를 때만 그 자리에 연다(스펙 DECISION64). 동작은 `docs/features/browser/in-chat-login/design.md` 의 「PR1 카드 API」 가 갖는다.
 *
 * <p>보던 중 새로 생기거나 다시 요청된 카드(`jump`, 번호와 넘긴 시각의 열쇠라 다시 요청할 때마다 바뀐다)와 알림으로 들어온 카드(`jumpFromNotice`)는 저절로 펼친다. 대화를 열 때 이미 있던 카드는 접어 두고
 * 「로그인하기」 로 펼친다(스펙 DECISION41, 설계 「PR1 카드의 자리(웹)」).
 */
export function LoginCard({
  conversationId,
  handoff,
  jump,
  jumpFromNotice,
  screenOpen,
  error,
  shared,
  onScreenChange,
  onDone,
}: {
  conversationId: string;
  handoff: Handoff;
  jump?: string | null;
  jumpFromNotice?: boolean;
  screenOpen: boolean;
  error?: string;
  /** 위쪽이 넘기기 번호별로 들고 있는 카드 상태다. 카드가 지워졌다 새로 그려져도 이어받는다 */
  shared?: LoginShared;
  onScreenChange: (open: boolean) => void;
  onDone: (handoff: Handoff, action: HandoffAction) => void;
}) {
  const card = useRef<HTMLElement>(null);
  const [screenKey, setScreenKey] = useState(0);
  const [done, stop] = handoffActions("LOGIN");
  const [expanded, setExpanded] = useState(Boolean(jump || jumpFromNotice));
  // 펼치라는 신호가 뒤에 와도 펼친다. 한 번 펼친 카드는 신호가 꺼져도 접지 않는다
  if ((jump || jumpFromNotice) && !expanded) setExpanded(true);
  const login = useLoginCard(
    conversationId,
    handoff.handoffId,
    () => onDone(handoff, done),
    () => onScreenChange(true),
    expanded,
    shared,
  );
  const { state } = login;
  // 사람이 할 것이 정해진 단계(휴대폰 승인, 인증번호)면 접힌 카드도 펼쳐 안내를 보인다
  const waiting = state?.step === "SETTLED" || state?.step === "CODE";
  if (waiting && !expanded) setExpanded(true);
  const close = () => onScreenChange(false);

  useEffect(() => {
    if (jump) card.current?.scrollIntoView({ block: "nearest" });
  }, [jump]);

  useEffect(() => {
    if (jumpFromNotice) card.current?.scrollIntoView({ block: "nearest" });
  }, [jumpFromNotice]);

  const title = loginCardTitle(state);
  // 승인 시간이 지나면 「로그인을 마쳤어요」 를 가리키는 문구 대신 승인 부분의 「시간이 지났어요」 가 알린다
  const text =
    state && !(login.approval && login.expired) ? loginCardText(state) : null;
  const shown = error ?? login.failure;

  return (
    <ChatCardFrame
      ref={card}
      testId="login-card"
      expanded={expanded}
      className="mt-2"
      title={title}
      status={handoff.connectorTitle}
    >
      {!screenOpen && shown ? <Notice variant="error">{shown}</Notice> : null}
      {text && !screenOpen && (expanded || state?.step === "DONE") ? (
        <p data-testid="login-card-text" className="text-sm">
          {text}
        </p>
      ) : null}
      {!screenOpen && login.loadFailure ? (
        <div className="space-y-2">
          <Notice variant="error">{login.loadFailure}</Notice>
          <Button size="sm" variant="outline" onClick={login.reload}>
            다시 읽기
          </Button>
        </div>
      ) : null}
      {screenOpen ? (
        <div
          data-testid="login-card-screen"
          data-card-screen=""
          className="fixed inset-0 z-50 space-y-2 overflow-auto bg-background p-3 lg:static lg:bg-transparent lg:p-0"
        >
          <BrowserScreen
            key={screenKey}
            startUrl={null}
            startTab={login.screenTab ?? state?.tab ?? handoff.tab}
            conversationId={conversationId}
            onOpen={noop}
            onClose={close}
            onReopen={() => setScreenKey((value) => value + 1)}
          />
          {shown ? <Notice variant="error">{shown}</Notice> : null}
          <div className="flex flex-wrap gap-2">
            <Button
              size="sm"
              disabled={login.sending}
              onClick={() => void login.finishScreen(close)}
            >
              {done.label}
            </Button>
            <Button
              size="sm"
              variant="ghost"
              onClick={() => onDone(handoff, stop)}
            >
              {stop.label}
            </Button>
          </div>
        </div>
      ) : state?.step === "DONE" && !login.reenter ? (
        // 끝난 뒤 저절로 닫기가 실패했을 때만 다시 누를 단추를 둔다
        shown ? (
          <div className="flex flex-wrap gap-2">
            <Button size="sm" onClick={() => onDone(handoff, done)}>
              {done.label}
            </Button>
            <Button
              size="sm"
              variant="ghost"
              onClick={() => onDone(handoff, stop)}
            >
              {stop.label}
            </Button>
          </div>
        ) : null
      ) : !expanded ? (
        <div className="flex flex-wrap gap-2">
          <Button size="sm" onClick={() => setExpanded(true)}>
            로그인하기
          </Button>
          <Button
            size="sm"
            variant="ghost"
            onClick={() => onDone(handoff, stop)}
          >
            {stop.label}
          </Button>
        </div>
      ) : (
        <LoginForm
          handoffId={handoff.handoffId}
          login={login}
          stopLabel={stop.label}
          onFinished={() => onDone(handoff, done)}
          onScreen={login.openScreen}
          onStop={() => onDone(handoff, stop)}
        />
      )}
    </ChatCardFrame>
  );
}

/** 카드 제목이다. 사람이 해야 하는 단계면 그 일을 제목으로 쓴다. */
function loginCardTitle(state: LoginCardState | null): string {
  const site = state?.siteName ? `${state.siteName} ` : "";
  if (state?.step === "SETTLED") return `${site}휴대폰에서 승인해 주세요`;
  if (state?.step === "CODE") return `${site}인증번호를 넣어 주세요`;
  return `${site}로그인이 필요해요`;
}

/**
 * 단계에 맞는 칸과 단추다. 칸이 없으면 「화면 보기」 가 기본 단추다. 카드로 할 수 없는 화면(`UNKNOWN`)이면 그 단추가 큰 「화면에서 직접
 * 할게요」 가 된다. 원격 화면은 저절로 열지 않는다(스펙 DECISION64).
 */
function LoginForm({
  handoffId,
  login,
  stopLabel,
  onFinished,
  onScreen,
  onStop,
}: {
  handoffId: string;
  login: ReturnType<typeof useLoginCard>;
  stopLabel: string;
  onFinished: () => void;
  onScreen: () => void;
  onStop: () => void;
}) {
  const { settled, sending, reenter, approval, expired } = login;
  // 간편 로그인 선택지가 있으면 고르기 전에는 칸을 숨긴다. 사이트 아이디를 고르면 지금처럼 칸을 보인다
  const [siteChosen, setSiteChosen] = useState(false);
  const options = login.state?.options ?? [];
  const choosing = options.length > 0 && !siteChosen;
  // 기억한 간편 로그인은 고르지 않고 바로 간다. 그동안 사이트 칸은 숨긴다
  const remembered = login.state?.method ?? null;
  const fields = choosing || remembered ? [] : (login.state?.fields ?? []);
  const provider = login.state?.provider ?? null;
  // 카드의 칸으로 할 수 없는 화면이다. 사람이 원격 화면에서 직접 하도록 큰 단추로 보인다
  const cannot =
    login.state?.step === "UNKNOWN" && fields.length === 0 && !choosing;
  return (
    <form
      className="space-y-2"
      onSubmit={(event) => {
        event.preventDefault();
        void login.submit();
      }}
    >
      {choosing ? (
        <div data-testid="login-card-options" className="space-y-2">
          <p className="text-sm">어떤 계정으로 로그인할까요?</p>
          <div className="flex flex-wrap gap-2">
            {(login.state?.fields ?? []).length > 0 ? (
              <Button
                size="sm"
                type="button"
                variant="outline"
                disabled={sending}
                onClick={() => setSiteChosen(true)}
              >
                {login.state?.siteName} 아이디로
              </Button>
            ) : null}
            {options.map((option) => (
              <Button
                key={option.label}
                size="sm"
                type="button"
                variant="outline"
                disabled={sending}
                onClick={() => login.chooseProvider(option)}
              >
                {withRo(option.name)}
              </Button>
            ))}
          </div>
        </div>
      ) : null}
      {remembered ? (
        <RememberedMethod
          name={remembered.name}
          retry={
            login.failure && !sending
              ? () => login.chooseProvider(remembered)
              : null
          }
        />
      ) : null}
      {provider ? (
        <p data-testid="login-card-provider" className="text-sm font-medium">
          {provider.name} 계정으로 로그인
        </p>
      ) : null}
      {fields.map((field) => (
        <div key={field} className="space-y-1">
          <Label htmlFor={`${handoffId}-${field}`}>{FIELD_LABEL[field]}</Label>
          <Input
            id={`${handoffId}-${field}`}
            name={field}
            {...FIELD_INPUT[field]}
            value={login.values[field] ?? ""}
            readOnly={sending}
            onChange={(event) =>
              login.setValues((current) => ({
                ...current,
                [field]: event.target.value,
              }))
            }
          />
        </div>
      ))}
      {approval ? (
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
        <p className="text-sm text-muted-foreground" role="status">
          {reenter ? "저장하는 중이에요" : "로그인하는 중이에요"}
        </p>
      ) : null}
      <div className="flex flex-wrap gap-2">
        {fields.length > 0 ? (
          <Button size="sm" type="submit" disabled={!login.ready || sending}>
            {reenter ? "저장" : "로그인"}
          </Button>
        ) : null}
        {reenter ? (
          // 원격 화면으로 로그인을 마쳤다. 저장하지 않고 맡긴 일을 이어 간다
          <Button size="sm" type="button" variant="ghost" onClick={onFinished}>
            저장 안 함
          </Button>
        ) : null}
        {settled && !(approval && expired) ? (
          <Button size="sm" type="button" onClick={onFinished}>
            로그인을 마쳤어요
          </Button>
        ) : null}
        {reenter ? null : (
          <>
            <Button
              size={cannot ? "default" : "sm"}
              className={cannot ? "w-full" : undefined}
              type="button"
              variant={
                !cannot &&
                (fields.length > 0 || settled || choosing || remembered)
                  ? "outline"
                  : "default"
              }
              onClick={onScreen}
            >
              {cannot ? "화면에서 직접 할게요" : "화면 보기"}
            </Button>
            <Button size="sm" type="button" variant="ghost" onClick={onStop}>
              {stopLabel}
            </Button>
          </>
        )}
      </div>
    </form>
  );
}

/** 기억한 간편 로그인으로 바로 가는 안내다. 자동으로 고른 요청이 실패하면 사람이 다시 누를 단추를 둔다. */
function RememberedMethod({
  name,
  retry,
}: {
  name: string;
  retry: (() => void) | null;
}) {
  return (
    <div data-testid="login-card-method" className="space-y-2">
      <p className="text-sm font-medium">{withRo(name)} 로그인할게요</p>
      {retry ? (
        <Button size="sm" type="button" variant="outline" onClick={retry}>
          {withRo(name)} 다시 로그인
        </Button>
      ) : null}
    </div>
  );
}
