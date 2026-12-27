"use client";

import { useEffect, useRef, useState } from "react";
import { cn } from "cn";
import { DeleteBrowserDialog } from "@/components/browser/delete-browser-dialog";
import type { AccountFailure } from "@/components/account/account-failure";
import { AccountForm } from "@/components/account/account-form";
import { AccountNumber } from "@/components/account/account-number";
import { AccountSummary } from "@/components/account/account-summary";
import { useSavedAccounts } from "@/components/profile/use-saved-accounts";
import {
  SETTINGS_BUTTON,
  SETTINGS_CARD,
} from "@/components/settings/settings-style";
import { Button } from "@/components/ui/button";
import { Notice } from "@/components/ui/notice";
import {
  ACCOUNT_MESSAGES,
  MAX_ACCOUNTS,
  accountGroups,
  accountsState,
  revealAccountNumber,
  type SavedAccount,
} from "@/lib/saved-accounts";

/** 초점을 옮길 자리다. 계좌 id 는 그 줄의 「고치기」 다 */
type FocusSpot = "heading" | "add" | "submit" | (string & {});

/**
 * 설정의 「내 프로필」 에 두는 저장한 계좌 카드다(docs/features/memory/account-numbers/design.md 의 「API 와 화면」). 목록에는 뒤 네 자리만 있고, 번호 전체는
 * {@link AccountNumber} 가 누른 때만 받아 보인다.
 */
export function SavedAccountsCard() {
  const section = useRef<HTMLElement>(null);
  const nextFocus = useRef<FocusSpot | null>(null);
  const accounts = useSavedAccounts();
  const { view, unreadable, error, message, busy } = accounts;
  /** 열린 양식이다. `new` 면 더하고, 아니면 그 id 의 계좌를 고친다 */
  const [opened, setForm] = useState<string | null>(null);
  const [deleting, setDeleting] = useState<SavedAccount | "ALL" | null>(null);

  // 고치던 계좌가 다시 읽은 목록에 없으면 양식도 닫힌 것이다. 그대로 두면 다른 단추가 계속 잠긴다
  const form =
    opened === "new" || view?.accounts.some(({ id }) => id === opened)
      ? opened
      : null;

  // 번호를 풀지 못하면 줄과 양식이 사라지므로 안내 앞의 제목으로 옮긴다. 확인 창이 열려 있으면 닫힌 뒤에 옮긴다
  useEffect(() => {
    if (unreadable && deleting === null) nextFocus.current = "heading";
  }, [unreadable, deleting]);

  // 누른 단추가 사라지거나 잠기면 초점을 잃는다. 옮길 자리가 다시 눌릴 수 있게 된 그림에서 옮긴다
  useEffect(() => {
    if (nextFocus.current === null) return;
    const spot = section.current?.querySelector<HTMLElement>(
      `[data-account-focus="${nextFocus.current}"]:not(:disabled)`,
    );
    if (!spot) return;
    nextFocus.current = null;
    spot.focus();
  });

  function openForm(target: string) {
    nextFocus.current = null;
    setForm(target);
    accounts.clearNotices();
  }

  function closeForm() {
    nextFocus.current = form === "new" ? "add" : form;
    setForm(null);
    accounts.clearNotices();
  }

  async function save(input: Record<string, string>) {
    if (Object.keys(input).length === 0) {
      closeForm();
      return;
    }
    // 보내는 동안 잠긴 저장 단추로 돌아온다. 저장됐으면 아래에서 그 줄로 바꾼다
    nextFocus.current = "submit";
    const saved = await accounts.save(form === "new" ? null : form, input);
    if (!saved) return;
    nextFocus.current = saved.id;
    setForm(null);
  }

  async function remove(target: SavedAccount | "ALL") {
    if (await accounts.remove(target)) nextFocus.current = "heading";
    setDeleting(null);
  }

  const state = view ? accountsState(view, unreadable) : null;
  const locked = busy || form !== null;
  return (
    <section
      ref={section}
      aria-labelledby="saved-accounts-heading"
      className={cn("mt-4", SETTINGS_CARD)}
    >
      <h2
        id="saved-accounts-heading"
        tabIndex={-1}
        data-account-focus="heading"
        className="font-semibold"
      >
        저장한 계좌
      </h2>
      <p className="mt-1 mb-3 text-sm text-muted-foreground">
        환불이나 입금에 쓸 계좌를 암호화해 보관해요. 목록에는 뒤 네 자리만
        보이고, 번호 전체는 「번호 보기」 를 누를 때만 보여요. 카드 번호와
        비밀번호는 적지 마세요.
      </p>
      {error ? (
        <Notice variant="error" role="alert" className="mb-3">
          {error}
        </Notice>
      ) : null}
      <div className="flex flex-col gap-4">
        {view === null && !error ? (
          <p className="text-sm text-muted-foreground">
            저장한 계좌를 불러오는 중이에요.
          </p>
        ) : null}
        {state === "LOCKED" && !error ? (
          <Notice variant="warning">
            {ACCOUNT_MESSAGES.SAVED_ACCOUNT_UNAVAILABLE}
          </Notice>
        ) : null}
        {state === "BROKEN" ? (
          <>
            <Notice variant="warning" role="alert">
              저장한 계좌를 읽지 못해요. 모두 지우면 다시 넣을 수 있어요.
            </Notice>
            <div>
              <Button
                variant="outline"
                className={SETTINGS_BUTTON}
                disabled={busy}
                onClick={() => setDeleting("ALL")}
              >
                모두 지우기
              </Button>
            </div>
          </>
        ) : null}
        {state === "LOCKED" || (view === null && error) ? (
          <div>
            <Button
              variant="outline"
              className={SETTINGS_BUTTON}
              loading={busy}
              onClick={() => void accounts.reload()}
            >
              다시 읽기
            </Button>
          </div>
        ) : null}
        {view && state === "READY" ? (
          <>
            {view.accounts.length === 0 && form === null ? (
              <p className="text-sm">아직 저장한 계좌가 없어요.</p>
            ) : null}
            {accountGroups(view.accounts).map((group) => (
              <div key={group.owner}>
                <h3 className="text-sm font-medium text-muted-foreground">
                  {group.label}
                </h3>
                <ul aria-label={group.label} className="divide-y divide-border">
                  {group.accounts.map((account) => (
                    <li key={account.id} className="py-3">
                      {form === account.id ? (
                        <AccountForm
                          account={account}
                          busy={busy}
                          buttonClassName={SETTINGS_BUTTON}
                          onSubmit={(input) => void save(input)}
                          onCancel={closeForm}
                        />
                      ) : (
                        <AccountRow
                          account={account}
                          locked={locked}
                          onEdit={() => openForm(account.id)}
                          onDelete={() => setDeleting(account)}
                          onReveal={accounts.clearNotices}
                          onFailed={(failure) => void accounts.fail(failure)}
                        />
                      )}
                    </li>
                  ))}
                </ul>
              </div>
            ))}
            {form === "new" ? (
              <AccountForm
                account={null}
                busy={busy}
                buttonClassName={SETTINGS_BUTTON}
                onSubmit={(input) => void save(input)}
                onCancel={closeForm}
              />
            ) : (
              <div className="flex flex-wrap items-center gap-x-3 gap-y-2">
                <Button
                  data-account-focus="add"
                  className={SETTINGS_BUTTON}
                  disabled={locked || view.accounts.length >= MAX_ACCOUNTS}
                  onClick={() => openForm("new")}
                >
                  계좌 더하기
                </Button>
                {view.accounts.length >= MAX_ACCOUNTS ? (
                  <span className="text-sm text-muted-foreground">
                    계좌는 {MAX_ACCOUNTS}개까지 저장해요. 더하려면 하나를 지워
                    주세요.
                  </span>
                ) : null}
                {message ? (
                  <span role="status" className="text-sm text-muted-foreground">
                    {message}
                  </span>
                ) : null}
              </div>
            )}
          </>
        ) : null}
      </div>
      {deleting ? (
        <DeleteBrowserDialog
          title={
            deleting === "ALL"
              ? "저장한 계좌를 모두 지울까요?"
              : `「${deleting.nickname}」 계좌를 지울까요?`
          }
          description={
            deleting === "ALL"
              ? "읽지 못하는 계좌를 모두 지워요. 되돌릴 수 없어서 번호를 다시 넣어야 해요."
              : `${deleting.bank} 뒤 네 자리 ${deleting.last4} 계좌를 지워요. 되돌릴 수 없어요.`
          }
          busy={busy}
          onCancel={() => setDeleting(null)}
          onConfirm={() => void remove(deleting)}
        />
      ) : null}
    </section>
  );
}

/** 계좌 한 줄이다. */
function AccountRow({
  account,
  locked,
  onEdit,
  onDelete,
  onReveal,
  onFailed,
}: {
  account: SavedAccount;
  /** 다른 양식이 열려 있거나 요청을 보내는 중이다 */
  locked: boolean;
  onEdit(): void;
  onDelete(): void;
  /** 번호를 받기 시작했다 */
  onReveal(): void;
  onFailed(failure: AccountFailure): void;
}) {
  return (
    <div className="flex flex-col gap-2">
      <AccountSummary account={account} />
      <div className="flex flex-wrap items-center gap-x-3 gap-y-2">
        <AccountNumber
          name={account.nickname}
          last4={account.last4}
          reveal={(signal) => revealAccountNumber(account.id, signal)}
          onStart={onReveal}
          onFailed={onFailed}
        />
        <Button
          size="sm"
          variant="outline"
          aria-label={`${account.nickname} 고치기`}
          data-account-focus={account.id}
          disabled={locked}
          onClick={onEdit}
        >
          고치기
        </Button>
        <Button
          size="sm"
          variant="outline"
          aria-label={`${account.nickname} 지우기`}
          disabled={locked}
          onClick={onDelete}
        >
          지우기
        </Button>
      </div>
    </div>
  );
}
