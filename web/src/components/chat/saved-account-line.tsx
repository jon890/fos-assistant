"use client";

import { useEffect, useRef, useState } from "react";
import Link from "next/link";
import { readAccountFailure } from "@/components/account/account-failure";
import { AccountNumber } from "@/components/account/account-number";
import { AccountSummary } from "@/components/account/account-summary";
import { DeleteBrowserDialog } from "@/components/browser/delete-browser-dialog";
import { Button } from "@/components/ui/button";
import { Notice } from "@/components/ui/notice";
import type { AccountCard } from "@/lib/account-card";
import {
  deleteAccount,
  fetchSavedAccounts,
  revealAccountNumber,
  SAVED_ACCOUNTS_PATH,
  type SavedAccounts,
} from "@/lib/saved-accounts";

const CHANGED =
  "그사이 저장한 계좌가 바뀌어 지우지 않았어요. 설정의 「저장한 계좌」 에서 확인해 주세요.";
const UNCERTAIN = "지웠는지 확인하지 못했어요. 다시 눌러 주세요.";

/** 저장했거나 고친 계좌를 알리는 줄의 내용이다. 줄은 저장한 때의 이름표를 보이고, 그 뒤의 변경을 따라가지 않는다. */
export function SavedAccountLine({ card }: { card: AccountCard }) {
  const place = useRef<HTMLDivElement>(null);
  const sending = useRef(false);
  const [asking, setAsking] = useState(false);
  const [busy, setBusy] = useState(false);
  const [gone, setGone] = useState(false);
  const [failure, setFailure] = useState<string | null>(null);
  const { accountId, last4 } = card;
  const name = card.nickname ?? "저장한 계좌";

  // 지우면 누른 단추가 사라져 초점을 잃는다
  useEffect(() => {
    if (gone) place.current?.focus({ preventScroll: true });
  }, [gone]);

  /** 지웠거나 이미 없으면 null 이고, 지우지 못했으면 까닭이다. */
  async function remove(id: string): Promise<string | null> {
    // 줄이 뜬 뒤 다른 곳에서 고친 계좌를 옛 이름표만 보고 지우지 않게 한다
    const read = await fetchSavedAccounts();
    if (!read.ok) return (await readAccountFailure(read)).message;
    const saved = (await read.json()) as SavedAccounts;
    if (saved.available && saved.readable) {
      const now = saved.accounts.find((account) => account.id === id);
      if (!now) return null;
      const same = (
        ["owner", "bank", "nickname", "holder", "last4"] as const
      ).every((field) => now[field] === card[field]);
      if (!same) return CHANGED;
    }
    const response = await deleteAccount(id);
    if (response.ok || response.status === 404) return null;
    return response.status >= 500
      ? UNCERTAIN
      : (await readAccountFailure(response)).message;
  }

  async function confirm() {
    if (sending.current || accountId === null) return;
    sending.current = true;
    setBusy(true);
    const refused = await remove(accountId).catch(() => UNCERTAIN);
    sending.current = false;
    setBusy(false);
    setAsking(false);
    setFailure(refused);
    setGone(refused === null);
  }

  return (
    <div ref={place} tabIndex={-1} className="space-y-3 outline-none">
      <AccountSummary account={card} />
      {gone ? (
        <p role="status">지운 계좌예요.</p>
      ) : (
        <>
          <p className="text-muted-foreground">
            대화에 번호를 적었다면 그 글은 대화에 남아요.
          </p>
          {accountId !== null && last4 !== null ? (
            <div className="flex flex-wrap items-center gap-x-3 gap-y-2">
              <AccountNumber
                name={name}
                last4={last4}
                reveal={(signal) => revealAccountNumber(accountId, signal)}
                onStart={() => setFailure(null)}
                onFailed={({ message }) => setFailure(message)}
              />
              <Button size="sm" variant="outline" asChild>
                <Link
                  href={SAVED_ACCOUNTS_PATH}
                  prefetch={false}
                  aria-label={`${name} 고치기`}
                >
                  고치기
                </Link>
              </Button>
              <Button
                size="sm"
                variant="outline"
                aria-label={`${name} 지우기`}
                onClick={() => {
                  setFailure(null);
                  setAsking(true);
                }}
              >
                지우기
              </Button>
            </div>
          ) : null}
          {failure ? (
            <Notice variant="error" role="alert">
              {failure}
            </Notice>
          ) : null}
        </>
      )}
      {asking ? (
        <DeleteBrowserDialog
          title={`「${name}」 계좌를 지울까요?`}
          description={`${card.bank ?? ""} 뒤 네 자리 ${last4} 계좌를 지워요. 되돌릴 수 없어요.`.trim()}
          busy={busy}
          onCancel={() => setAsking(false)}
          onConfirm={() => void confirm()}
        />
      ) : null}
    </div>
  );
}
