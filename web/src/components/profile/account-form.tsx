"use client";

import { useRef, type FormEvent } from "react";
import { useWipeOnLeave } from "@/components/profile/use-wipe-on-leave";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import { NativeSelect } from "@/components/ui/native-select";
import {
  ACCOUNT_OWNERS,
  MAX_ACCOUNT_LABEL,
  accountInput,
  type SavedAccount,
} from "@/lib/saved-accounts";

const LABELS = [
  { name: "bank", label: "은행", placeholder: "예: 신한은행", required: true },
  {
    name: "nickname",
    label: "별명",
    placeholder: "예: 생활비",
    required: true,
  },
  {
    name: "holder",
    label: "예금주(선택)",
    placeholder: undefined,
    required: false,
  },
] as const;

/** 계좌를 더하거나 고치는 양식이다. 번호를 React 상태에 두지 않고, 고칠 때도 저장한 번호를 채워 두지 않는다. */
export function AccountForm({
  account,
  busy,
  onSubmit,
  onCancel,
}: {
  /** 고칠 계좌다. 없으면 더한다 */
  account: SavedAccount | null;
  busy: boolean;
  onSubmit(input: Record<string, string>): void;
  onCancel(): void;
}) {
  const number = useRef<HTMLInputElement>(null);
  useWipeOnLeave(number, (input) => {
    input.value = "";
  });
  const id = (name: string) => `account-${account?.id ?? "new"}-${name}`;

  function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    onSubmit(accountInput(new FormData(event.currentTarget), account));
  }

  return (
    <form
      aria-label={account ? `${account.nickname} 고치기` : "계좌 더하기"}
      autoComplete="off"
      onSubmit={submit}
      className="flex flex-col gap-3"
    >
      <div className="grid gap-3 sm:grid-cols-2">
        <div className="flex flex-col gap-1.5">
          <Label htmlFor={id("owner")}>누구 계좌인가요</Label>
          <NativeSelect
            id={id("owner")}
            name="owner"
            autoFocus
            disabled={busy}
            defaultValue={account?.owner ?? "SELF"}
          >
            {ACCOUNT_OWNERS.map((owner) => (
              <option key={owner.value} value={owner.value}>
                {owner.label}
              </option>
            ))}
          </NativeSelect>
        </div>
        {LABELS.map((field) => (
          <div key={field.name} className="flex flex-col gap-1.5">
            <Label htmlFor={id(field.name)}>{field.label}</Label>
            <Input
              id={id(field.name)}
              name={field.name}
              disabled={busy}
              required={field.required}
              maxLength={MAX_ACCOUNT_LABEL}
              placeholder={field.placeholder}
              defaultValue={account?.[field.name]}
            />
          </div>
        ))}
        <div className="flex flex-col gap-1.5">
          <Label htmlFor={id("number")}>
            {account ? "새 계좌번호" : "계좌번호"}
          </Label>
          <Input
            ref={number}
            id={id("number")}
            name="number"
            disabled={busy}
            required={account === null}
            inputMode="numeric"
            autoComplete="off"
            aria-describedby={id("number-help")}
          />
          <p id={id("number-help")} className="text-sm text-muted-foreground">
            {account
              ? `비워 두면 뒤 네 자리 ${account.last4} 번호가 그대로 남아요.`
              : "숫자 7자리부터 14자리까지예요. 붙임표를 넣어도 돼요."}
          </p>
        </div>
      </div>
      <div className="flex flex-wrap gap-2">
        <Button
          type="submit"
          data-account-focus="submit"
          loading={busy}
          loadingText="저장하는 중"
        >
          저장
        </Button>
        <Button variant="outline" disabled={busy} onClick={onCancel}>
          취소
        </Button>
      </div>
    </form>
  );
}
