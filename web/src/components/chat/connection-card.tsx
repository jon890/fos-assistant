"use client";

import { cn } from "cn";
import Link from "next/link";
import { useEffect, useRef, useState } from "react";
import { LINK_CLASS } from "@/lib/link-class";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import { Notice } from "@/components/ui/notice";
import { SecretNotice } from "@/components/connector/secret-notice";
import { showCard } from "./card-hold";
import { ChatCardFrame } from "./chat-card-frame";
import { useConnectionCard } from "./use-connection-card";
import { finishSent, type FinishEnd } from "./use-auto-finish";
import { actionSentence, examplesSentence } from "@/lib/connection-explain";
import { oauthSetupMessage, providerName } from "@/lib/connection-oauth";
import {
  handoffActions,
  type Handoff,
  type HandoffAction,
} from "@/lib/handoff";
import {
  cardNeedsSetup,
  cardStartsCheck,
  cardTakesFields,
  cardUsesButton,
  type ConnectionCard as ConnectionCardView,
  type ConnectionCardField,
} from "@/lib/handoff-connection";

/**
 * 답 아래의 연결 카드다. 플러그인 연결 칸이 비었거나 거절돼 멈추면 뜬다. 단추 연결을 쓸 수 있으면 단추만, 아니면 선언한 칸과 「만드는 방법」 을
 * 보인다(스펙 DECISION45). 값은 지금 연결 등록 API 와 단추 연결로만 저장하고, 카드가 뜬 뒤 저장해 확인을 통과했을 때만 닫기 API 를 `DONE` 으로
 * 불러 정해 둔 글을 보낸다(스펙 DECISION46). 동작은 `docs/features/browser/in-chat-login/design.md` 의 「PR5 연결 칸을 대화에서 받기」 가 갖는다.
 */
export function ConnectionCard({
  conversationId,
  handoff,
  jump,
  jumpFromNotice,
  error,
  onActed,
  onDone,
}: {
  conversationId: string;
  handoff: Handoff;
  jump?: boolean;
  jumpFromNotice?: boolean;
  error?: string;
  /** 사람이 카드에서 새로 보내거나 눌렀을 때 부른다. 다시 열린 카드의 까닭을 지운다 */
  onActed?: () => void;
  onDone: (handoff: Handoff, action: HandoffAction) => Promise<FinishEnd>;
}) {
  const ref = useRef<HTMLElement>(null);
  const [done, stop] = handoffActions("CONNECTION");
  const [expanded, setExpanded] = useState(
    // 이미 마침을 보낸 카드가 아직 열려 있으면 펼쳐 다시 누를 단추를 보인다
    () => Boolean(jump || jumpFromNotice) || finishSent(handoff.handoffId),
  );
  if ((jump || jumpFromNotice) && !expanded) setExpanded(true);
  const {
    card,
    values,
    setValues,
    busy,
    failure,
    finish,
    save,
    connect,
    begin,
    recheck,
    reload,
  } = useConnectionCard(
    conversationId,
    handoff.handoffId,
    expanded,
    () => onDone(handoff, done),
    onActed,
  );

  useEffect(() => {
    if (jump || jumpFromNotice) showCard(ref.current);
  }, [jump, jumpFromNotice]);

  const title = `${card?.connectorTitle ?? handoff.connectorTitle} 연결이 필요해요`;
  const button = card !== null && cardUsesButton(card);
  const needsSetup = card !== null && cardNeedsSetup(card);
  const inputs =
    card === null || needsSetup
      ? []
      : card.fields.filter(
          (field) =>
            !field.options &&
            !(button && card.oauth?.fields.includes(field.key)),
        );
  const filled =
    inputs.every((field) => !field.required || values[field.key]?.trim()) &&
    (button || inputs.some((field) => values[field.key]?.trim()));

  const finished = card?.saved === true;
  const shown = finished ? finish.reason : (error ?? failure);
  const stopButton = (
    <Button
      size="sm"
      variant="ghost"
      onClick={() => finish.stopping(onDone(handoff, stop))}
    >
      {stop.label}
    </Button>
  );

  return (
    <ChatCardFrame
      ref={ref}
      testId="connection-card"
      handoffId={handoff.handoffId}
      expanded={expanded}
      className="mt-2"
      title={title}
      status={handoff.connectorTitle}
    >
      {shown ? <Notice variant="error">{shown}</Notice> : null}
      {finished && finish.left ? (
        // 저장은 끝났는데 카드를 닫지 못했다(다른 대화의 이어 가기 거절 등). 다시 닫을 단추를 둔다
        <div className="flex flex-wrap gap-x-2 gap-y-3">
          <Button size="sm" onClick={finish.byHand}>
            {done.label}
          </Button>
          {stopButton}
        </div>
      ) : finished ? (
        <p data-testid="connection-card-done" className="text-sm">
          연결했어요. 맡긴 일을 이어 갈게요.
        </p>
      ) : !expanded ? (
        <div className="flex flex-wrap gap-x-2 gap-y-3">
          <Button size="sm" onClick={() => setExpanded(true)}>
            연결하기
          </Button>
          {stopButton}
        </div>
      ) : card === null ? (
        // 처음 읽기가 실패해도 다시 읽거나 그만둘 수 있게 단추를 둔다
        failure ? (
          <div className="flex flex-wrap gap-x-2 gap-y-3">
            <Button size="sm" onClick={reload}>
              다시 읽기
            </Button>
            {stopButton}
          </div>
        ) : null
      ) : (
        <div className="space-y-3">
          <CardExplain card={card} />
          {needsSetup ? (
            <Notice variant="info" role="status">
              {oauthSetupMessage(card.oauth?.provider)}
            </Notice>
          ) : null}
          {inputs.map((field) => (
            <FieldInput
              key={field.key}
              id={`${handoff.handoffId}-${field.key}`}
              field={field}
              value={values[field.key] ?? ""}
              readOnly={busy}
              onChange={(value) =>
                setValues((current) => ({ ...current, [field.key]: value }))
              }
            />
          ))}
          <div className="flex flex-wrap gap-x-2 gap-y-3">
            {button ? (
              <Button
                size="sm"
                disabled={busy || !filled}
                onClick={() => void connect()}
              >
                {`${providerName(card.oauth?.provider)} 으로 연결`}
              </Button>
            ) : cardTakesFields(card) ? (
              <Button
                size="sm"
                disabled={busy || !filled}
                onClick={() => void save()}
              >
                저장
              </Button>
            ) : cardStartsCheck(card) ? (
              <Button size="sm" disabled={busy} onClick={() => void begin()}>
                연결하기
              </Button>
            ) : needsSetup ? null : (
              <>
                <Link
                  href={`/connections/${card.connectorId}`}
                  target="_blank"
                  className={cn(LINK_CLASS, "touch-area")}
                >
                  「외부 서비스 연결」에서 연결하기
                </Link>
                <Button size="sm" variant="outline" onClick={recheck}>
                  연결을 마쳤어요
                </Button>
              </>
            )}
            {stopButton}
          </div>
          {button || inputs.some((field) => field.secret) ? (
            <SecretNotice
              secretCopied={card.secretCopied}
              provider={button ? providerName(card.oauth?.provider) : null}
            />
          ) : null}
        </div>
      )}
    </ChatCardFrame>
  );
}

/** 연결하면 맡길 수 있는 일과 그 일을 하는 방식이다(docs/features/connectors/connection-explain/spec.md REQ1, REQ2). */
function CardExplain({ card }: { card: ConnectionCardView }) {
  const examples = examplesSentence(card.examples);
  const action = actionSentence(card.actionSummary);
  if (examples === null && action === null) return null;
  return (
    <div
      data-testid="connection-card-explain"
      className="space-y-1 break-words text-sm"
    >
      {examples ? <p>{examples}</p> : null}
      {action ? <p className="text-muted-foreground">{action}</p> : null}
    </div>
  );
}

/** 선언한 칸 하나와 「만드는 방법」 이다. 비밀 칸은 가린다. */
function FieldInput({
  id,
  field,
  value,
  readOnly,
  onChange,
}: {
  id: string;
  field: ConnectionCardField;
  value: string;
  readOnly: boolean;
  onChange: (value: string) => void;
}) {
  return (
    <div className="space-y-1">
      <Label htmlFor={id}>{field.label}</Label>
      <Input
        id={id}
        name={field.key}
        type={field.secret ? "password" : "text"}
        autoComplete="off"
        value={value}
        readOnly={readOnly}
        onChange={(event) => onChange(event.target.value)}
      />
      {field.description ? (
        <p className="text-xs text-muted-foreground">{field.description}</p>
      ) : null}
      {field.guideUrl ? (
        <p data-testid="connection-card-guide" className="text-xs">
          <a
            href={field.guideUrl}
            target="_blank"
            rel="noopener noreferrer"
            className={LINK_CLASS}
          >
            만드는 방법
          </a>
          {field.guideText ? ` ${field.guideText}` : null}
        </p>
      ) : null}
    </div>
  );
}
