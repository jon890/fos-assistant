"use client";

import { useEffect, useRef, useState } from "react";
import Link from "next/link";
import { LINK_CLASS } from "@/lib/link-class";
import {
  readAccountFailure,
  type AccountFailure,
} from "@/components/account/account-failure";
import { AccountForm } from "@/components/account/account-form";
import { AccountNumber } from "@/components/account/account-number";
import { AccountSummary } from "@/components/account/account-summary";
import { Button } from "@/components/ui/button";
import { Notice } from "@/components/ui/notice";
import {
  accountCardResult,
  closeAccountCard,
  confirmAccountCard,
  revealCardNumber,
  type AccountCard,
} from "@/lib/account-card";
import { revealAccountNumber, SAVED_ACCOUNTS_PATH } from "@/lib/saved-accounts";
import { ChatCardFrame } from "./chat-card-frame";
import { AskSaveAccount } from "./ask-save-account";
import { SavedAccountLine } from "./saved-account-line";

const TITLES: Record<AccountCard["kind"], string> = {
  ENTER_NUMBER: "계좌번호 넣기",
  ASK_SAVE: "이 계좌를 저장할까요?",
  CHANGE_NUMBER: "계좌번호 바꾸기",
  DELETE: "저장한 계좌 지우기",
  SHOW: "계좌번호 보기",
  SAVED: "저장한 계좌",
};
/** 서버가 답을 했는지 알 수 없는 때의 글이다. 다시 읽은 카드가 결과를 알리므로 카드가 그대로일 때만 보인다. */
const UNCERTAIN =
  "결과를 받지 못했어요. 카드가 그대로 남아 있으면 다시 눌러 주세요.";

/**
 * 저장한 계좌 카드 한 장이다. 답을 기다리면 단추를, 끝났으면 결과 한 줄을 보인다. 번호는 입력칸과 화면의 글자에만 두고, 카드가 끝나거나 사라지면
 * {@link AccountForm} 과 {@link AccountNumber} 가 지운다.
 */
export function AccountCardView({
  conversationId,
  card,
  todo,
  newest,
  onAnswered,
}: {
  conversationId: string;
  card: AccountCard;
  /** 위 막대가 찾아갈 카드인가 */
  todo: boolean;
  /** 계좌 카드의 알림이 찾아갈, 답을 기다리는 가장 새 카드인가 */
  newest: boolean;
  /** 답의 결과다. 결과를 받지 못했거나 거절되면 null 이고, 서버의 상태를 다시 읽는다 */
  onAnswered(next: AccountCard | null): void;
}) {
  const place = useRef<HTMLDivElement>(null);
  /** 상태가 그려지기 전에 온 두 번째 누르기도 막는다 */
  const sending = useRef(false);
  const [pending, setPending] = useState<"confirm" | "close" | null>(null);
  const [failure, setFailure] = useState<string | null>(null);
  const [nicknameTaken, setNicknameTaken] = useState(false);
  const open = card.state === "OPEN";

  // 누른 단추가 잠기거나 사라지면 초점을 잃는다. 거절되면 양식의 저장 단추로, 끝나면 카드로 되돌린다
  const refocus = useRef(false);
  useEffect(() => {
    if (!refocus.current || pending !== null) return;
    refocus.current = false;
    if (document.activeElement !== document.body) return;
    const submit = place.current?.querySelector<HTMLElement>(
      "[data-account-focus]",
    );
    (submit ?? place.current)?.focus({ preventScroll: true });
  }, [pending]);

  async function answer(
    kind: "confirm" | "close",
    request: () => Promise<Response>,
  ) {
    if (sending.current) return;
    sending.current = true;
    setPending(kind);
    setFailure(null);
    let next: AccountCard | null = null;
    try {
      const response = await request();
      if (response.ok) next = (await response.json()) as AccountCard;
      else if (response.status >= 500) setFailure(UNCERTAIN);
      else {
        const refused = await readAccountFailure(response);
        setFailure(refused.message);
        if (refused.nicknameTaken) setNicknameTaken(true);
      }
    } catch {
      setFailure(UNCERTAIN);
    }
    refocus.current = true;
    onAnswered(next);
    sending.current = false;
    setPending(null);
  }
  const confirm = (input: Record<string, string> | null) =>
    void answer("confirm", () =>
      confirmAccountCard(conversationId, card.cardId, input),
    );
  const close = () =>
    void answer("close", () => closeAccountCard(conversationId, card.cardId));

  // 처리 중으로 바뀌었다가 거절되어 돌아올 수 있어, 끝날 때까지 양식을 없애지 않고 숨겨 적은 번호를 지킨다
  const answering = open || card.state === "WORKING";
  return (
    <div
      ref={place}
      tabIndex={-1}
      data-flow-todo={todo || undefined}
      data-account-open={newest || undefined}
      className="outline-none"
    >
      <ChatCardFrame
        title={TITLES[card.kind]}
        label={TITLES[card.kind]}
        testId="account-card"
      >
        {card.kind === "SAVED" ? (
          <SavedAccountLine card={card} />
        ) : (
          <>
            {answering ? (
              <div hidden={!open} className="space-y-3">
                <Asking
                  conversationId={conversationId}
                  card={card}
                  nicknameTaken={nicknameTaken}
                  pending={pending}
                  onConfirm={confirm}
                  onClose={close}
                  onReveal={() => setFailure(null)}
                  onFailed={({ message }) => setFailure(message)}
                />
                {failure ? (
                  <Notice variant="error" role="alert">
                    {failure}
                  </Notice>
                ) : null}
              </div>
            ) : null}
            {open ? null : (
              <p role="status" className="break-words">
                {accountCardResult(card)}
                {card.state === "UNKNOWN" ? (
                  <>
                    {" "}
                    <Link
                      href={SAVED_ACCOUNTS_PATH}
                      prefetch={false}
                      className={LINK_CLASS}
                    >
                      저장한 계좌 열기
                    </Link>
                  </>
                ) : null}
              </p>
            )}
          </>
        )}
      </ChatCardFrame>
    </div>
  );
}

/** 답을 기다리는 카드의 내용과 단추다. */
function Asking({
  conversationId,
  card,
  nicknameTaken,
  pending,
  onConfirm,
  onClose,
  onReveal,
  onFailed,
}: {
  conversationId: string;
  card: AccountCard;
  /** 별명이 겹쳐 거절된 적이 있다 */
  nicknameTaken: boolean;
  pending: "confirm" | "close" | null;
  onConfirm(input: Record<string, string> | null): void;
  onClose(): void;
  /** 번호를 다시 받기 시작했다 */
  onReveal(): void;
  onFailed(failure: AccountFailure): void;
}) {
  const saved = card.accountId !== null;
  const name = card.nickname ?? "저장한 계좌";
  if (card.kind === "ENTER_NUMBER")
    return (
      <>
        {saved ? <AccountSummary account={card} /> : null}
        <p className="text-muted-foreground">
          번호는 대화에 적지 말고 이 카드에 넣어 주세요. 비서에게는 뒤 네 자리만
          보여요.
        </p>
        <AccountForm
          account={null}
          labels={card}
          fields={saved ? "number" : "all"}
          formId={card.cardId}
          title={TITLES.ENTER_NUMBER}
          autoFocus={false}
          busy={pending !== null}
          busyText={pending === "close" ? "닫는 중" : undefined}
          onSubmit={onConfirm}
          onCancel={onClose}
        />
      </>
    );
  if (card.kind === "ASK_SAVE")
    return (
      <AskSaveAccount
        conversationId={conversationId}
        card={card}
        nicknameTaken={nicknameTaken}
        pending={pending}
        onConfirm={onConfirm}
        onClose={onClose}
        onReveal={onReveal}
        onFailed={onFailed}
      />
    );
  if (card.kind === "SHOW")
    return (
      <>
        <AccountSummary account={card} />
        {card.accountId !== null && card.last4 !== null ? (
          <AccountNumber
            name={name}
            last4={card.last4}
            reveal={(signal) => revealAccountNumber(card.accountId!, signal)}
            onStart={onReveal}
            onFailed={onFailed}
          />
        ) : null}
        <Button
          size="sm"
          variant="outline"
          loading={pending !== null}
          onClick={onClose}
        >
          닫기
        </Button>
      </>
    );
  const change = card.kind === "CHANGE_NUMBER";
  return (
    <>
      <AccountSummary account={card} />
      {change && card.newLast4 !== null ? (
        <>
          <p>뒤 네 자리 {card.newLast4} 번호로 바꿔요.</p>
          <AccountNumber
            name={`${name} 새`}
            last4={card.newLast4}
            reveal={(signal) =>
              revealCardNumber(conversationId, card.cardId, signal)
            }
            onStart={onReveal}
            onFailed={onFailed}
          />
        </>
      ) : null}
      {change ? null : (
        <p className="text-muted-foreground">지우면 되돌릴 수 없어요.</p>
      )}
      <div className="flex flex-wrap gap-2">
        <Button
          variant={change ? "default" : "destructive"}
          loading={pending === "confirm"}
          loadingText={change ? "바꾸는 중" : "지우는 중"}
          disabled={pending !== null}
          onClick={() => onConfirm(null)}
        >
          {change ? "번호 바꾸기" : "지우기"}
        </Button>
        <Button
          variant="outline"
          loading={pending === "close"}
          disabled={pending !== null}
          onClick={onClose}
        >
          취소
        </Button>
      </div>
    </>
  );
}
