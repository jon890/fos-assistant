"use client";

import { useState } from "react";
import type { AccountFailure } from "@/components/account/account-failure";
import { AccountForm } from "@/components/account/account-form";
import { AccountNumber } from "@/components/account/account-number";
import { AccountSummary } from "@/components/account/account-summary";
import { Button } from "@/components/ui/button";
import { revealCardNumber, type AccountCard } from "@/lib/account-card";
import { ACCOUNT_OWNERS } from "@/lib/saved-accounts";

/**
 * 말만 한 계좌번호를 저장할지 묻는 카드의 내용이다. 이름표는 글로 보이고, 「고치기」 를 누르거나 별명이 겹쳐 거절됐을 때만 칸을 연다. 번호는 서버가 갖고 있어 받지도
 * 보내지도 않는다.
 */
export function AskSaveAccount({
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
  onReveal(): void;
  onFailed(failure: AccountFailure): void;
}) {
  const [editing, setEditing] = useState(false);
  const owner = ACCOUNT_OWNERS.find(({ value }) => value === card.owner);
  return (
    <>
      <AccountSummary account={{ ...card, last4: card.newLast4 }} />
      {card.newLast4 !== null ? (
        <AccountNumber
          name={card.nickname ?? "새 계좌"}
          last4={card.newLast4}
          reveal={(signal) =>
            revealCardNumber(conversationId, card.cardId, signal)
          }
          onStart={onReveal}
          onFailed={onFailed}
        />
      ) : null}
      {editing || nicknameTaken ? (
        <AccountForm
          account={null}
          labels={card}
          fields="labels"
          formId={card.cardId}
          title="저장할 계좌 고치기"
          autoFocus={editing}
          busy={pending !== null}
          busyText={pending === "close" ? "닫는 중" : undefined}
          cancelText="저장하지 않기"
          onSubmit={onConfirm}
          onCancel={onClose}
        />
      ) : (
        <>
          <p className="text-muted-foreground">
            {owner ? `「${owner.label}」 로 저장해요. ` : null}
            저장하면 다음에 번호를 다시 말하지 않아도 돼요. 비서에게는 뒤 네
            자리만 보여요.
          </p>
          <div className="flex flex-wrap gap-2">
            <Button
              data-account-focus="submit"
              loading={pending === "confirm"}
              loadingText="저장하는 중"
              disabled={pending !== null}
              onClick={() => onConfirm(null)}
            >
              저장
            </Button>
            <Button
              variant="outline"
              disabled={pending !== null}
              onClick={() => setEditing(true)}
            >
              고치기
            </Button>
            <Button
              variant="outline"
              loading={pending === "close"}
              disabled={pending !== null}
              onClick={onClose}
            >
              저장하지 않기
            </Button>
          </div>
        </>
      )}
    </>
  );
}
