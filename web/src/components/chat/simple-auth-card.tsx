"use client";

import {
  type CSSProperties,
  type ReactNode,
  useEffect,
  useRef,
  useState,
} from "react";
import { Button } from "@/components/ui/button";
import { Notice } from "@/components/ui/notice";
import { showCard } from "./card-hold";
import { ChatCardFrame } from "./chat-card-frame";
import {
  handoffActions,
  type Handoff,
  type HandoffAction,
} from "@/lib/handoff";
import {
  simpleAuthApprovalLine,
  simpleAuthDoneLine,
  simpleAuthExpiredText,
  type SimpleAuthCardState,
} from "@/lib/handoff-simple-auth";
import { stageGuide, stageKind } from "@/lib/handoff-stage";
import {
  NEUTRAL_MARK,
  serviceMark,
  serviceMarkVars,
  type ServiceMark,
} from "@/lib/service-marks";
import {
  BRAND_BUTTON,
  FootLink,
  LoginBand,
  LoginCollapsed,
  LoginLine,
  focusScreenOpen,
} from "./login-card-parts";
import { LoginScreen } from "./login-card";
import { SimpleAuthForm } from "./simple-auth-form";
import type { FinishEnd } from "./use-auto-finish";
import { useSimpleAuthCard } from "./use-simple-auth-card";

/** 접힌 카드와 한 줄 카드의 틀이다. 로그인 카드와 같다. */
const BARE = "mt-3 space-y-2 border-0 bg-transparent p-0";
/** 누를 수 없는 작은 글 단추의 모양이다. 로그인 카드와 같다. */
const DISABLED_LINK =
  "disabled:cursor-not-allowed disabled:no-underline disabled:opacity-50 disabled:hover:text-muted-foreground";

/**
 * 답 아래의 간편인증 카드다. 사람이 인증 앱을 고르고 그 화면이 묻는 본인 정보를 넣어 「인증 요청」 을 누르면, Control Plane 이 사이트 칸에 넣고
 * 인증을 요청한다. 카드는 휴대폰 승인을 기다리며 2초마다 읽고, 화면이 바뀌면 닫혀 비서가 이어 간다. 저장한 본인 정보가 있으면 빠진 칸과 앱만 묻는다.
 * 주민등록번호 뒷자리는 비밀번호 칸처럼 가리고 보기 단추도 두지 않는다. 카드로 넣지 못하는 화면이면 「화면 열기」 로 원격 화면을 연다.
 * 동작은 `docs/features/connectors/chat-service-connection/design.md` 의 「PR8 간편인증 카드」 가 갖는다.
 */
export function SimpleAuthCard({
  conversationId,
  handoff,
  jump,
  jumpFromNotice,
  screenOpen,
  error,
  onActed,
  onScreenChange,
  onDone,
}: {
  conversationId: string;
  handoff: Handoff;
  jump?: string | null;
  jumpFromNotice?: boolean;
  screenOpen: boolean;
  error?: string;
  /** 사람이 카드에서 새로 보내거나 눌렀을 때 부른다. 다시 열린 카드의 까닭을 지운다 */
  onActed?: () => void;
  onScreenChange: (open: boolean) => void;
  onDone: (handoff: Handoff, action: HandoffAction) => Promise<FinishEnd>;
}) {
  const card = useRef<HTMLElement>(null);
  const [screenKey, setScreenKey] = useState(0);
  const [done, stop] = handoffActions("SIMPLE_AUTH");
  const [expanded, setExpanded] = useState(Boolean(jump || jumpFromNotice));
  if ((jump || jumpFromNotice) && !expanded) setExpanded(true);
  const auth = useSimpleAuthCard(
    conversationId,
    handoff.handoffId,
    expanded,
    () => onDone(handoff, done),
    onActed,
  );
  const { state, sending } = auth;
  const step = state?.step;
  // 저장한 본인 정보로 이미 요청했으면(승인 기다림) 접힌 카드도 펼쳐 안내를 보인다
  if (step === "APPROVAL" && !expanded) setExpanded(true);

  useEffect(() => {
    if (jump || jumpFromNotice) showCard(card.current);
  }, [jump, jumpFromNotice]);

  const siteName = state?.siteName ?? "";
  const name = siteName || handoff.connectorTitle;
  const mark = state ? serviceMark(state.site, name) : NEUTRAL_MARK;
  const shown = error ?? auth.failure;
  const stopCard = () => auth.finish.stopping(onDone(handoff, stop));
  const frame = {
    ref: card,
    testId: "simple-auth-card",
    handoffId: handoff.handoffId,
    expanded,
    style: serviceMarkVars(mark) as CSSProperties,
    label: `${name} 간편인증`,
  };
  const errorNotice = shown ? <Notice variant="error">{shown}</Notice> : null;

  // 끝났거나 휴대폰 승인을 기다리면 사람이 넣을 것이 없어 한 줄만 보인다
  if ((step === "DONE" || step === "APPROVAL") && state)
    return (
      <ChatCardFrame {...frame} className={BARE}>
        <SimpleAuthLine
          state={state}
          mark={mark}
          name={name}
          left={auth.finish.left}
          error={
            step === "APPROVAL" ? (
              errorNotice
            ) : auth.finish.reason ? (
              <Notice variant="error">{auth.finish.reason}</Notice>
            ) : null
          }
          doneLabel={done.label}
          stopLabel={stop.label}
          onFinish={auth.finish.byHand}
          onStop={stopCard}
        />
      </ChatCardFrame>
    );

  if (!expanded && !screenOpen)
    return (
      <ChatCardFrame {...frame} className={BARE}>
        {errorNotice}
        <LoadFailure message={auth.loadFailure} onReload={auth.reload} />
        <LoginCollapsed
          mark={mark}
          title={siteName ? `${siteName} 간편인증하기` : "간편인증하기"}
          sub={`${handoff.connectorTitle}에서 간편인증이 필요해요`}
          stopLabel={stop.label}
          onOpen={() => setExpanded(true)}
          onStop={stopCard}
        />
      </ChatCardFrame>
    );

  const title = siteName ? `${siteName} 간편인증` : "간편인증이 필요해요";
  return (
    <ChatCardFrame
      {...frame}
      label={title}
      className="mt-3 space-y-0 overflow-hidden rounded-2xl p-0 shadow-card"
      head={
        <LoginBand
          mark={mark}
          title={title}
          sub={bandSub(state, handoff.connectorTitle)}
        />
      }
    >
      <div className="space-y-3 p-4">
        {screenOpen ? (
          <LoginScreen
            handoffId={handoff.handoffId}
            screenKey={screenKey}
            line={title}
            guide={stageGuide(handoff.guide, false)}
            kind={stageKind(handoff.need)}
            error={shown}
            busy={false}
            doneLabel={done.label}
            onClose={() => {
              onScreenChange(false);
              focusScreenOpen(card.current);
            }}
            onReopen={() => setScreenKey((value) => value + 1)}
            onDone={auth.finish.byHand}
          />
        ) : (
          <>
            {errorNotice}
            <LoadFailure message={auth.loadFailure} onReload={auth.reload} />
            {step === "EXPIRED" && state ? (
              <Notice variant="warning">{simpleAuthExpiredText(state)}</Notice>
            ) : null}
            {step === "SCREEN" ? (
              <ScreenOnly onOpen={() => onScreenChange(true)} />
            ) : null}
            {step === "FORM" ? (
              <SimpleAuthForm handoffId={handoff.handoffId} auth={auth} />
            ) : null}
            <div className="flex justify-end">
              <FootLink
                className={DISABLED_LINK}
                disabled={sending}
                onClick={stopCard}
              >
                {stop.label}
              </FootLink>
            </div>
          </>
        )}
      </div>
    </ChatCardFrame>
  );
}

/**
 * 끝난 카드와 승인 기다림의 한 줄이다. 승인 기다림은 「휴대폰의 ○○ 앱에서 승인해 주세요」 와, 넘어간 것을 알아채지 못할 때 누를 「로그인을
 * 마쳤어요」 를 둔다(스펙 DECISION92). 요청이 갔는지 모르면 두 줄 모두 요청했거나 마쳤다고 하지 않는다.
 */
function SimpleAuthLine({
  state,
  mark,
  name,
  left,
  error,
  doneLabel,
  stopLabel,
  onFinish,
  onStop,
}: {
  state: SimpleAuthCardState;
  mark: ServiceMark;
  name: string;
  /** 마침을 보냈는데 카드가 아직 열려 있다. 다시 누를 단추를 둔다 */
  left: boolean;
  error: ReactNode;
  doneLabel: string;
  stopLabel: string;
  onFinish: () => void;
  onStop: () => void;
}) {
  if (state.step === "DONE")
    return (
      <>
        <LoginLine
          mark={mark}
          tone="done"
          {...simpleAuthDoneLine(state, name)}
        />
        {left ? (
          // 저절로 닫기가 실패했으면 다시 닫을 단추와 그만두기를 둔다. 로그인 카드의 끝난 줄과 같다
          <div className="space-y-2">
            {error}
            <Button type="button" className={BRAND_BUTTON} onClick={onFinish}>
              {doneLabel}
            </Button>
            <div className="flex justify-end">
              <FootLink onClick={onStop}>{stopLabel}</FootLink>
            </div>
          </div>
        ) : null}
      </>
    );
  return (
    <>
      {error}
      <LoginLine mark={mark} tone="busy" {...simpleAuthApprovalLine(state)} />
      <Button type="button" className={BRAND_BUTTON} onClick={onFinish}>
        로그인을 마쳤어요
      </Button>
      <div className="flex justify-end">
        <FootLink onClick={onStop}>{stopLabel}</FootLink>
      </div>
    </>
  );
}

/** 카드로 넣지 못하는 화면이다. 원격 화면은 사람이 이 단추를 누를 때만 연다. */
function ScreenOnly({ onOpen }: { onOpen: () => void }) {
  return (
    <>
      <p className="text-sm text-foreground-soft">
        이 화면은 카드로 넣을 수 없어요. 화면에서 직접 인증해 주세요.
      </p>
      <Button
        type="button"
        data-screen-open=""
        className={BRAND_BUTTON}
        onClick={onOpen}
      >
        화면 열기
      </Button>
    </>
  );
}

function bandSub(
  state: SimpleAuthCardState | null,
  connectorTitle: string,
): string {
  if (state?.step === "SCREEN") return "화면에서 직접 인증해 주세요";
  if (state?.step === "EXPIRED")
    return state.notice === "unsure"
      ? "휴대폰을 먼저 확인해 주세요"
      : "승인을 받지 못했어요";
  return `${connectorTitle}에서 간편인증이 필요해요`;
}

/** 처음 상태 읽기가 계속 실패했을 때의 오류와 「다시 읽기」 다. */
function LoadFailure({
  message,
  onReload,
}: {
  message: string | null;
  onReload: () => void;
}) {
  if (!message) return null;
  return (
    <div className="space-y-2">
      <Notice variant="error">{message}</Notice>
      <Button size="sm" variant="outline" onClick={onReload}>
        다시 읽기
      </Button>
    </div>
  );
}
