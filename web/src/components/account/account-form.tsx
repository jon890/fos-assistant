"use client";

import { useRef, type FormEvent } from "react";
import { useWipeOnLeave } from "@/components/account/use-wipe-on-leave";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import { NativeSelect } from "@/components/ui/native-select";
import {
  ACCOUNT_OWNERS,
  MAX_ACCOUNT_LABEL,
  accountInput,
  numberInput,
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

/** 양식에 미리 채울 이름표다. 비서가 모르는 칸은 null 이다 */
export type AccountLabels = {
  [Name in "owner" | "bank" | "nickname" | "holder"]: SavedAccount[Name] | null;
};

/**
 * 계좌를 더하거나 고치는 양식이다. 「내 프로필」 과 대화의 계좌 카드가 함께 쓴다. 번호를 React 상태에 두지 않고, 고칠 때도 저장한 번호를 채워 두지
 * 않는다.
 */
export function AccountForm({
  account,
  labels = account,
  fields = "all",
  formId = account?.id ?? "new",
  title = account ? `${account.nickname} 고치기` : "계좌 더하기",
  autoFocus = true,
  busy,
  busyText = "저장하는 중",
  cancelText = "취소",
  buttonClassName,
  onSubmit,
  onCancel,
}: {
  /** 고칠 계좌다. 없으면 더한다 */
  account: SavedAccount | null;
  /** 이름표 칸의 처음 값이다. 주지 않으면 고칠 계좌의 값이다 */
  labels?: AccountLabels | null;
  /** 보이고 보낼 칸이다. 저장할지 묻는 카드는 이름표만, 이미 저장한 계좌의 번호 넣기 카드는 번호만 받는다 */
  fields?: "all" | "labels" | "number";
  /** 칸의 id 에 쓰는 이름이다. 한 화면에 양식이 여럿이면 서로 달라야 한다 */
  formId?: string;
  title?: string;
  /** 사람이 양식을 열었을 때만 켠다. 대화에 저절로 뜬 카드가 초점을 가져가지 않게 한다 */
  autoFocus?: boolean;
  busy: boolean;
  busyText?: string;
  cancelText?: string;
  /** 단추의 크기를 화면에 맞출 때 더하는 클래스다. 대화의 카드는 주지 않는다 */
  buttonClassName?: string;
  onSubmit(input: Record<string, string>): void;
  onCancel(): void;
}) {
  const number = useRef<HTMLInputElement>(null);
  useWipeOnLeave(number, (input) => {
    input.value = "";
  });
  const numberOnly = fields === "number";
  const id = (name: string) => `account-${formId}-${name}`;

  function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const form = new FormData(event.currentTarget);
    onSubmit(numberOnly ? numberInput(form) : accountInput(form, account));
  }

  return (
    <form
      aria-label={title}
      autoComplete="off"
      onSubmit={submit}
      className="flex flex-col gap-3"
    >
      <div className="grid gap-3 sm:grid-cols-2">
        {numberOnly ? null : (
          <>
            <div className="flex flex-col gap-1.5">
              <Label htmlFor={id("owner")}>누구 계좌인가요</Label>
              <NativeSelect
                id={id("owner")}
                name="owner"
                autoFocus={autoFocus}
                disabled={busy}
                defaultValue={labels?.owner ?? "SELF"}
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
                  defaultValue={labels?.[field.name] ?? undefined}
                />
              </div>
            ))}
          </>
        )}
        {fields === "labels" ? null : (
          <div className="flex flex-col gap-1.5">
            <Label htmlFor={id("number")}>
              {account || numberOnly ? "새 계좌번호" : "계좌번호"}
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
        )}
      </div>
      <div className="flex flex-wrap gap-2">
        <Button
          type="submit"
          data-account-focus="submit"
          className={buttonClassName}
          loading={busy}
          loadingText={busyText}
        >
          저장
        </Button>
        <Button
          variant="outline"
          className={buttonClassName}
          disabled={busy}
          onClick={onCancel}
        >
          {cancelText}
        </Button>
      </div>
    </form>
  );
}
