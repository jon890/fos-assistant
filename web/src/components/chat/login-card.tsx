"use client";

import {
  type CSSProperties,
  type RefObject,
  useEffect,
  useLayoutEffect,
  useRef,
  useState,
} from "react";
import { flushSync } from "react-dom";
import { BrowserScreen } from "@/components/browser/browser-screen";
import { ScreenBar } from "@/components/browser/screen-bar";
import { ScreenStage } from "@/components/browser/screen-stage";
import { useMediaQuery } from "@/components/ui/use-media-query";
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
  hintText,
  loginCardText,
  refusedText,
  rejectedText,
  unpressedText,
  type LoginCardState,
  type LoginField,
} from "@/lib/handoff-login";
import { stageActions, stageGuide, stageKind } from "@/lib/handoff-stage";
import { loginFace } from "@/lib/login-face";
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
  PENDING_DOMAIN,
  ScreenOpeningNotice,
  focusScreenOpen,
} from "./login-card-parts";
import { LoginForm, NoticeLive, type FormText } from "./login-form";
import { LoginRefused } from "./login-refused";
import { LoginSheet, sheetField } from "./login-sheet";
import { useLoginCard } from "./use-login-card";
import type { FinishEnd } from "./use-auto-finish";
import type { LoginShared } from "./use-login-share";

/** 서버가 로그인됐는지 확인하지 못했을 때 사람이 고르는 이어 가기다. 연결됐다고 보이거나 저장하지 않는다(design 「마침 단추의 화면 확인」). */
const CONTINUE_UNCONFIRMED: HandoffAction = {
  label: "이대로 이어서 할게요",
  outcome: "DONE_UNCONFIRMED",
};
/** 끝난 카드를 사람이 누르지 않아도 닫는 마침이다. 누른 마침과 값이 달라 서버가 앱에서 승인만 한 것을 가려낸다. */
const DONE_AUTO: HandoffAction = { label: "다 했어요", outcome: "DONE_AUTO" };

/**
 * 답 아래의 로그인 카드다. 카드의 칸에 넣은 값은 Control Plane 이 사이트 로그인 칸에 넣어 제출하고, 2단계 인증은 같은 카드의 다음 칸으로
 * 받는다. 칸을 알아보지 못하는 화면이면 큰 「화면 열기」 를 보이고, 원격 화면은 사람이 누를 때만 그 자리에 연다(스펙 DECISION64). 동작은 `docs/features/browser/in-chat-login/design.md` 의 「PR1 카드 API」 가 갖는다.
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
  errorCode,
  onErrorClear,
  onActed,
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
  /** 닫기가 거절된 오류 코드다. 로그인됐는지 확인하지 못했으면 그대로 이어서 할 단추를 보인다 */
  errorCode?: string;
  /** 마침이 거절된 뒤 서버가 다시 끝을 알리면 지난 거절 오류를 지우게 부른다 */
  onErrorClear?: () => void;
  /** 사람이 카드에서 새로 보내거나 눌렀을 때 부른다. 다시 열린 카드의 까닭을 지운다 */
  onActed?: (action?: "screen") => void;
  /** 위쪽이 넘기기 번호별로 들고 있는 카드 상태다. 카드가 지워졌다 새로 그려져도 이어받는다 */
  shared?: LoginShared;
  onScreenChange: (open: boolean) => void;
  onDone: (handoff: Handoff, action: HandoffAction) => Promise<FinishEnd>;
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
    (automatic) => onDone(handoff, automatic ? DONE_AUTO : done),
    () => onScreenChange(true),
    expanded,
    screenOpen,
    shared,
    onActed,
  );
  const { state } = login;
  const sheet = useLoginSheet(handoff.handoffId, state, screenOpen);
  // 사람이 할 것이 정해진 단계(휴대폰 승인, 인증번호, 보안 질문, 그림 글자, 정보 제공 동의, 계정 고르기)면 접힌 카드도 펼쳐 안내를 보인다
  // 서버가 누른 일을 하는 카드도 펼친 것으로 둔다. 접힌 줄 뒤 사람이 할 단계가 오면 펼친 채 보인다(설계 「PR11 웹 카드」)
  const waiting =
    WAITING_STEPS.includes(state?.step ?? "UNKNOWN") ||
    state?.step === "WORKING";
  if ((waiting || login.openingScreen) && !expanded) setExpanded(true);
  const close = () => {
    onScreenChange(false);
    focusScreenOpen(card.current);
  };

  useEffect(() => {
    if (jump) showCard(card.current);
  }, [jump]);

  useEffect(() => {
    if (jumpFromNotice) showCard(card.current);
  }, [jumpFromNotice]);

  useUnfoldScroll(card, Boolean(login.workingLine), state?.step === "DONE");

  // 마침이 거절된 뒤 카드의 단계가 바뀌면 지난 거절은 낡았다. 그리기 전에 지워 새 단계의 카드나 끝난 카드의 제목에 남지 않게 한다. 화면을
  // 다시 읽거나 누른 일을 하는 동안은 단계가 바뀐 것으로 보지 않는다. 새로 그려진 카드가 이어받은 단계도 바뀐 것이 아니라 지우지 않는다
  const seenStep = useRef(state?.step);
  const unconfirmed = errorCode === "BROWSER_LOGIN_UNCONFIRMED";
  const approval = Boolean(state?.approval);
  useLayoutEffect(() => {
    if (state?.step === "JUDGING" || state?.step === "WORKING") return;
    const before = seenStep.current;
    seenStep.current = state?.step;
    // 새로 확인한 답이 카드의 단계를 바꿔도 로그인됐는지 모르는 단계 사이면 이어서 할 단추를 남긴다
    if (unconfirmed && UNSURE_STEPS.includes(state?.step ?? "") && !approval)
      return;
    if (before !== undefined && before !== state?.step && error)
      onErrorClear?.();
  }, [state?.step, approval, unconfirmed, error, onErrorClear]);

  // 간편 로그인의 계정 화면이면 제공자의 표시다. 이름, 도메인, 그림, 색이 모두 값을 받는 사이트 하나를 가리킨다
  const face = loginFace(state);
  const siteName = face.name;
  // 사이트를 아직 모르면(저장한 값으로 다시 로그인하는 중 등) 플러그인 이름으로 부르고 기본 색을 쓴다.
  // 상태를 읽기 전에는 중립 색으로 두어 테마 색에서 서비스 색으로 번쩍 바뀌지 않게 한다
  const name = siteName || handoff.connectorTitle;
  const mark = state ? serviceMark(face.markSite, name) : NEUTRAL_MARK;
  const shownSite = {
    mark,
    favicon: face.favicon,
    domain: state ? face.domain : PENDING_DOMAIN,
  };
  // 로그인 확인을 못 했다는 선택은 남겨 두되, 지금 한 화면 요청이 실패했으면 그 까닭을 먼저 보인다.
  const shown = unconfirmed
    ? (login.failure ?? error)
    : (error ?? login.failure);
  const step = state?.step;
  // 제출 감지를 준비하는 요청의 응답을 기다리는 동안만 보인다. 화면 연결 상태와 별개다.
  const opening = login.openingScreen && !screenOpen;
  const openingNotice = <ScreenOpeningNotice opening={opening} />;
  const finishCard = (action: HandoffAction) => {
    login.clearFailure();
    return onDone(handoff, action);
  };
  const stopCard = () => {
    const allowRetry = login.cancelOpeningScreen();
    const stopped = finishCard(stop);
    login.finish.stopping(stopped);
    if (allowRetry)
      void stopped.then((end) => {
        if (!end.closed) allowRetry();
      });
  };
  // 서비스 색은 표마다 다른 값이라 클래스로 만들 수 없어 카드 틀과 휴대폰 입력창에 CSS 변수로 둔다
  const markStyle = serviceMarkVars(mark) as CSSProperties;
  const frame = {
    ref: card,
    testId: "login-card",
    handoffId: handoff.handoffId,
    expanded,
    style: markStyle,
    // 접힌 줄과 펼친 카드가 바뀌어도 남는 읽는 자리다. 글은 칸을 보이는 펼친 카드에서만 넣는다
    announcer: <NoticeLive className="sr-only" />,
  };

  if (step === "DONE" && !login.reenter)
    return (
      <ChatCardFrame {...frame} label={`${name} 로그인`} className={BARE}>
        <LoginDone
          shownSite={shownSite}
          title={doneTitle(siteName, login.finish.left)}
          sub={state ? doneNotice(state) : null}
          left={login.finish.left}
          error={login.finish.reason}
          doneLabel={done.label}
          stopLabel={stop.label}
          onDone={login.finish.byHand}
          onStop={stopCard}
        />
      </ChatCardFrame>
    );

  // 카드에서 누른 뒤와 서버가 누른 일을 하는 동안(WORKING)은 칸을 치우고 누른 종류의 글 한 줄만 보인다. 누를 단추가 없다(스펙 REQ37)
  // 응답을 기다리는 동안 칸 단계가 그대로면 휴대폰 입력창을 숨긴 채 남겨 응답 뒤 칸으로 돌아와도 새로 만들지 않는다(rule-61)
  const sheetView = sheet.typing ? (
    <LoginSheet
      open={sheet.open}
      login={login}
      handoffId={handoff.handoffId}
      mark={mark}
      face={face}
      style={markStyle}
      title={bandText(state, name, siteName, handoff.connectorTitle).title}
      notice={sheetNotice(state, login.reenter, login.clearedNotice)}
      onClose={sheet.close}
    />
  ) : null;
  if (login.workingLine && !screenOpen)
    return (
      <ChatCardFrame {...frame} label={`${name} 로그인`} className={BARE}>
        <LoginLine
          {...shownSite}
          tone="busy"
          testId="login-card-working"
          title={login.workingLine}
        />
        {openingNotice}
        {sheetView}
      </ChatCardFrame>
    );

  // 저장한 값으로 다시 로그인하는 동안은 사람이 할 것이 없어 서비스 색 한 줄만 보인다
  if (state?.notice === "relogging" && !screenOpen)
    return (
      <ChatCardFrame {...frame} label={`${name} 로그인`} className={BARE}>
        {shown ? <Notice variant="error">{shown}</Notice> : null}
        <LoginLine
          {...shownSite}
          tone="busy"
          title="다시 로그인하는 중이에요"
          sub={loginCardText(state)}
        />
        {openingNotice}
        <div className="flex items-center justify-between gap-2">
          <FootLink data-screen-open="" onClick={login.openScreen}>
            화면 열기
          </FootLink>
          <FootLink onClick={stopCard}>{stop.label}</FootLink>
        </div>
      </ChatCardFrame>
    );

  if (!expanded && !screenOpen)
    return (
      <ChatCardFrame {...frame} label={`${name} 로그인`} className={BARE}>
        {shown ? <Notice variant="error">{shown}</Notice> : null}
        <LoadFailure message={login.loadFailure} onReload={login.reload} />
        {openingNotice}
        <LoginCollapsed
          {...shownSite}
          title={siteName ? `${siteName} 로그인하기` : "로그인하기"}
          sub={`${handoff.connectorTitle}에서 로그인이 필요해요`}
          stopLabel={stop.label}
          onOpen={() => setExpanded(true)}
          onStop={stopCard}
        />
      </ChatCardFrame>
    );

  const head = bandText(state, name, siteName, handoff.connectorTitle);
  const text = formText(state, login.reenter, login.clearedNotice);
  return (
    <ChatCardFrame
      {...frame}
      label={head.title}
      className="mt-3 space-y-0 overflow-hidden rounded-2xl p-0 shadow-card"
      head={<LoginBand {...shownSite} title={head.title} sub={head.sub} />}
      announcer={
        <NoticeLive className="sr-only" silent={sheet.open}>
          {!screenOpen && text?.announced ? text.text : null}
        </NoticeLive>
      }
    >
      <div className="space-y-3 p-4">
        {!screenOpen && shown ? <Notice variant="error">{shown}</Notice> : null}
        {screenOpen ? null : (
          <LoadFailure message={login.loadFailure} onReload={login.reload} />
        )}
        {screenOpen ? (
          <LoginScreen
            handoffId={handoff.handoffId}
            screenKey={screenKey}
            line={head.title}
            guide={stageGuide(handoff.guide, false)}
            kind={stageKind(handoff.need)}
            error={shown}
            busy={login.sending}
            doneLabel={done.label}
            onClose={close}
            onReopen={() => setScreenKey((value) => value + 1)}
            onDone={() => void login.finishScreen(close)}
          />
        ) : state && step === "REJECTED" ? (
          <LoginRefused
            state={state}
            busy={login.sending}
            openingScreen={opening}
            stopLabel={stop.label}
            onScreen={login.openScreen}
            onRetry={login.retryApproval}
            onStop={stopCard}
          />
        ) : (
          <LoginForm
            handoffId={handoff.handoffId}
            login={login}
            text={text}
            stopLabel={stop.label}
            onFinished={() => finishCard(done)}
            onContinue={
              unconfirmed ? () => finishCard(CONTINUE_UNCONFIRMED) : undefined
            }
            onScreen={login.openScreen}
            onStop={stopCard}
            onOpenField={sheet.typing ? sheet.openField : undefined}
          />
        )}
      </div>
      {sheetView}
    </ChatCardFrame>
  );
}

/**
 * 접힌 줄이 사람이 할 단계로 다시 펼쳐지면 늘어난 카드가 메시지 입력창 뒤에 가리지 않게 화면에 들인다. 끝나 닫히는 줄은 옮기지 않는다.
 */
function useUnfoldScroll(
  card: RefObject<HTMLElement | null>,
  folded: boolean,
  finishing: boolean,
) {
  const wasFolded = useRef(false);
  useEffect(() => {
    if (wasFolded.current && !folded && !finishing)
      card.current?.scrollIntoView({ block: "nearest" });
    wasFolded.current = folded;
  }, [card, folded, finishing]);
}

/**
 * 휴대폰 전체 화면 입력창의 열림이다. 1024px 보다 좁고 카드가 글자를 넣는 칸을 보이는 동안(`typing`) 입력창을 그려 둔다. 칸을 누르면
 * 같은 누르기 안에서 입력창을 보이고 누른 칸에 맞는 입력창의 칸에 초점을 준다. 휴대폰 브라우저는 사람의 누르기 안에서 준 초점에만 키보드를
 * 올린다(설계 「PR11 휴대폰 전체 화면 입력창」). 기억한 간편 로그인을 고르는 동안은 칸을 숨기므로 열지 않는다.
 */
function useLoginSheet(
  handoffId: string,
  state: LoginCardState | null,
  screenOpen: boolean,
) {
  const narrow = useMediaQuery("(min-width: 1024px)") === false;
  const [open, setOpen] = useState(false);
  const typing =
    narrow &&
    !screenOpen &&
    state !== null &&
    state.fields.length > 0 &&
    state.method === null &&
    state.step !== "REJECTED";
  // 입력창을 내리면 다음에 칸이 생겨도 닫힌 채 그린다
  if (!typing && open) setOpen(false);
  return {
    typing,
    open: typing && open,
    close: () => setOpen(false),
    openField: (field: LoginField) => {
      flushSync(() => setOpen(true));
      sheetField(handoffId, field)?.focus();
    },
  };
}

/** 로그인됐는지 알 수 없는 카드의 단계다. 그대로 이어서 할지 사람이 정한다 */
const UNSURE_STEPS: readonly string[] = ["NOT_LOGIN", "UNKNOWN", "HUMAN"];

/** 사람이 할 것이 정해져 접힌 카드도 펼치는 단계다. */
const WAITING_STEPS: readonly LoginCardState["step"][] = [
  "HUMAN",
  "CODE",
  "QUESTION",
  "CAPTCHA",
  "CONSENT",
  "ACCOUNT",
  "REJECTED",
];

/** 접힌 카드와 한 줄 카드의 틀이다. 테두리와 바탕은 안쪽 부품이 그린다. */
const BARE = "mt-3 space-y-2 border-0 bg-transparent p-0";

/** 머리 띠의 제목과 작은 줄이다. 사람이 해야 하는 단계면 그 일을 작은 줄로 쓴다. */
function bandText(
  state: LoginCardState | null,
  name: string,
  siteName: string,
  connectorTitle: string,
): { title: string; sub: string } {
  const step = state?.step;
  // 단계 안내 문구에서 끝 마침표만 뺀다
  const sub = (state && loginCardText(state)?.replace(/\.$/, "")) ?? "";
  // 사람 할 일은 판단이 쓴 안내 한 줄을 작은 줄로 쓴다. 승인, 퍼즐 같은 방식을 단계 이름으로 정해 쓰지 않는다
  // 제목은 판단이 고른 화면 글 그대로, 없으면 판단이 쓴 방식, 그것도 없으면 단계 중립 문구 하나다. 웹이 단계 문구를 짓지 않는다(flow.md 「로그인 고리」)
  if (step === "HUMAN")
    return {
      title: state?.humanTitle
        ? `${name}에 "${state.humanTitle}" 화면이 떴어요`
        : state?.humanMethod
          ? `${name} 로그인에 ${state.humanMethod}${subjectParticle(state.humanMethod)} 필요해요`
          : `${name} 로그인`,
      sub:
        state?.siteMessage?.replace(/\.$/, "") ??
        "화면에서 남은 로그인 단계를 마쳐 주세요",
    };
  if (step === "CODE") return { title: `${name} 인증번호`, sub };
  if (step === "QUESTION") return { title: `${name} 보안 질문`, sub };
  // 그림 보안문자의 물음은 띠가 아니라 본문의 Q 줄이 보인다. 띠는 할 일만 쓴다(시안 A3)
  if (step === "CAPTCHA") return { title: `${name} 그림 확인`, sub };
  if (step === "CONSENT" || step === "ACCOUNT")
    return { title: `${name} 로그인`, sub };
  if (step === "NOT_LOGIN")
    return {
      title: `${name} 로그인`,
      sub:
        state?.siteMessage?.replace(/\.$/, "") ?? "로그인 화면을 찾지 못했어요",
    };
  return {
    title: siteName ? `${siteName} 로그인` : "로그인이 필요해요",
    sub: `${connectorTitle}에서 로그인이 필요해요`,
  };
}

/** 서버가 준 카드 상태로 정한 칸 위 안내다. 다른 사이트라 넣지 않은 값, 틀린 값, 넣지 못한 값, 누르지 못한 간편 로그인, 사이트가 받지 않은 로그인, 다시 넣어 달라는 안내, 로그인 화면이 아니라는 안내만 둔다. 다른 단계의 안내는 머리 띠와 승인 부분이 보인다. */
function serverText(state: LoginCardState | null, reenter: boolean): FormText {
  if (!state) return null;
  const refused = refusedText(state);
  if (refused) return { text: refused, tone: "error" };
  const unpressed = unpressedText(state);
  if (unpressed) return { text: unpressed, tone: "error" };
  // 저장하지 않은 값의 「다시 해 보기」 는 칸을 다시 보이고 사이트 거부 문구를 칸 위에 그대로 둔다(스펙 DECISION117)
  if (state.siteMessage && state.fields.length > 0 && state.step !== "CAPTCHA")
    return {
      text: rejectedText(state, state.siteMessage),
      tone: "error",
    };
  const hint = hintText(state);
  if (hint) return { text: hint, tone: "error" };
  const text = loginCardText(state);
  if (!text) return null;
  if (reenter || state.step === "NOT_LOGIN") return { text, tone: "info" };
  if (
    state.notice === "wrong" ||
    state.notice === "unfilled" ||
    state.step === "WRONG"
  )
    return { text, tone: "error" };
  return null;
}

/** 칸 위에 둘 안내 하나다. 서버가 알린 오류가 먼저이고, 없으면 웹이 넣던 값을 비운 까닭(`cleared`), 그다음이 서버의 다른 안내다. */
function formText(
  state: LoginCardState | null,
  reenter: boolean,
  cleared: string | null,
): FormText {
  const text = serverText(state, reenter);
  return cleared !== null && text?.tone !== "error"
    ? { text: cleared, tone: "info", announced: true }
    : text;
}

/**
 * 카드 안에서 연 넘겨받은 화면이다. 휴대폰(1024px 미만)은 화면 전체를 덮고 데스크톱은 창 오른쪽에 연다. 얇은 줄의 한 줄은 카드 머리의
 * 제목이고, 「다 했어요」 는 사람이 로그인을 마쳤다는 카드의 완료다. 「그만할래요」 는 서버를 부르지 않고 화면만 접어 카드의 칸과 단계로
 * 돌아간다. 로그인 포기는 카드에 남은 단추가 맡는다(handoff-screen 스펙 REQ4, DECISION35, 설계 「진입점마다 단추」).
 */
export function LoginScreen({
  handoffId,
  screenKey,
  line,
  guide,
  kind,
  error,
  busy,
  doneLabel,
  onClose,
  onReopen,
  onDone,
}: {
  handoffId: string;
  /**
   * 「다시 열기」 마다 바뀐다. 원격 화면만 새로 만들고 껍데기는 그대로 둔다. 껍데기를 새로 만들면 옛 껍데기가 이력 칸을 빼는 뒤로 가기를
   * 새 껍데기가 받아 화면이 접힌다
   */
  screenKey: number;
  /** 카드 머리의 제목이다 */
  line: string;
  /** 비서가 로그인 알림에 쓴 한 줄이다. 있으면 얇은 줄의 한 줄을 이 글로 바꾼다(handoff-screen 스펙 REQ7) */
  guide: string | null;
  /** 넘기기 종류다. 비서 글 아래에 작게 보인다 */
  kind: string;
  error: string | null | undefined;
  busy: boolean;
  doneLabel: string;
  onClose: () => void;
  onReopen: () => void;
  onDone: () => void;
}) {
  const [left, right] = stageActions({ kind: "login", doneLabel });
  return (
    <ScreenStage
      testId="login-card-screen"
      id={handoffId}
      label={line}
      onClose={onClose}
    >
      <BrowserScreen
        key={screenKey}
        handoffId={handoffId}
        onReopen={onReopen}
        fill
        bar={(ctx) => (
          <ScreenBar
            ctx={ctx}
            line={line}
            guide={guide}
            kind={kind}
            notice={error ? <Notice variant="error">{error}</Notice> : null}
            left={{
              label: left.label,
              onClick: onDone,
              busy: busy ? "로그인을 확인하고 있어요" : undefined,
            }}
            right={{ label: right.label, onClick: onClose }}
          />
        )}
      />
    </ScreenStage>
  );
}

/** 끝난 카드의 한 줄이다. 끝난 뒤 저절로 닫기가 실패했을 때만 다시 누를 단추를 둔다. */
function LoginDone({
  shownSite,
  title,
  sub,
  left,
  error,
  doneLabel,
  stopLabel,
  onDone,
  onStop,
}: {
  /** 카드 머리와 같은 사이트 표시다 */
  shownSite: {
    mark: ServiceMark;
    favicon: string | null;
    domain: string | null;
  };
  title: string;
  sub: string | null;
  /** 마침을 보냈는데 카드가 아직 열려 있다. 다시 누를 단추를 둔다 */
  left: boolean;
  error: string | null;
  doneLabel: string;
  stopLabel: string;
  onDone: () => void;
  onStop: () => void;
}) {
  return (
    <>
      <LoginLine
        {...shownSite}
        tone={left ? "unfinished" : "done"}
        title={title}
        sub={left ? null : sub}
      />
      {left ? (
        <div className="space-y-2">
          {error ? <Notice variant="error">{error}</Notice> : null}
          <Button type="button" className={BRAND_BUTTON} onClick={onDone}>
            {doneLabel}
          </Button>
          <div className="flex justify-end">
            <FootLink onClick={onStop}>{stopLabel}</FootLink>
          </div>
        </div>
      ) : null}
    </>
  );
}

/**
 * 끝난 카드의 제목이다. 마침이 거절됐으면(오류가 있으면) 로그인했다고 말하지 않고 아직 마치지 못한 상태를 말한다. 까닭과 다음 행동은 아래 오류 안내가
 * 보인다.
 */
function doneTitle(siteName: string, failed: boolean): string {
  if (failed)
    return siteName
      ? `${siteName} 로그인을 아직 마치지 못했어요`
      : "로그인을 아직 마치지 못했어요";
  return siteName ? `${siteName}에 로그인했어요` : "로그인했어요";
}

/** 휴대폰 입력창의 칸 위에 둘 안내다. `formText` 의 오류와, 웹이 넣던 값을 비운 까닭만 둔다. */
function sheetNotice(
  state: LoginCardState | null,
  reenter: boolean,
  cleared: string | null,
): FormText {
  const text = formText(state, reenter, cleared);
  return text?.tone === "error" || text?.text === cleared ? text : null;
}

/** 끝난 줄 아래 한 줄로 보일 저장 안내다. 저장 결과가 없으면 없다. */
function doneNotice(state: LoginCardState): string | null {
  if (state.notice !== "saved" && state.notice !== "save_unavailable")
    return null;
  return loginCardText(state);
}

/** 처음 상태 읽기가 계속 실패했을 때의 오류와 「다시 읽기」 다. 접힌 카드에서도 보인다. */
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

/** 주어 조사다. 끝 괄호 안의 덧말은 빼고 그 앞 글자의 받침으로 "이" 나 "가" 를 고른다. 한글이 아니면 "이" 다. */
function subjectParticle(word: string): string {
  const head = word.replace(/\s*\([^()]*\)\s*$/, "");
  const last = head.charCodeAt(head.length - 1);
  if (last < 0xac00 || last > 0xd7a3) return "이";
  return (last - 0xac00) % 28 === 0 ? "가" : "이";
}
