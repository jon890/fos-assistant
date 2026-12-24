"use client";

import { useId, useState, type FormEvent } from "react";
import { describeAdminError } from "@fos/shared/components/error-message.ts";
import { Button } from "@fos/shared/components/ui/button.tsx";
import {
  Dialog,
  DialogContent,
  DialogDescription,
  DialogFooter,
  DialogHeader,
  DialogTitle,
  DialogTrigger,
} from "@fos/shared/components/ui/dialog.tsx";
import { Input } from "@fos/shared/components/ui/input.tsx";
import { Label } from "@fos/shared/components/ui/label.tsx";
import {
  dollarInputOf,
  formatDollars,
  parseDollars,
} from "../../lib/daily-quota.ts";
import { changeDailyQuota } from "../../lib/people-api.ts";
import type { Person } from "../../lib/people.ts";

type DailyQuota = NonNullable<Person["dailyQuota"]>;

type Props = {
  person: Person;
  /** 목록의 다른 요청이 돌고 있다. 그 응답이 바꾼 한도를 덮지 않게 창을 열지 못한다. */
  busy: boolean;
  onSaved(person: Person): void;
};

/** 오늘 공용 계정으로 쓴 금액과 하루 한도다. 아직 가입하지 않은 사람은 아무것도 그리지 않는다. */
export function PersonDailyQuota({ person, busy, onSaved }: Props) {
  const [open, setOpen] = useState(false);
  const [saving, setSaving] = useState(false);
  const quota = person.dailyQuota;
  if (!quota) return null;
  return (
    <div className="grid justify-items-start gap-1">
      <span className="tabular-nums">
        {formatDollars(quota.usedMicros)} / {formatDollars(quota.limitMicros)}
      </span>
      {quota.unpricedCount > 0 ? (
        <span className="text-xs text-muted-foreground">
          금액 미확인 {quota.unpricedCount.toLocaleString("ko-KR")}건
        </span>
      ) : null}
      <Dialog
        open={open}
        onOpenChange={(next) => {
          if (!saving) setOpen(next);
        }}
      >
        <DialogTrigger asChild>
          <Button
            variant="outline"
            size="sm"
            disabled={busy}
            aria-label={`${person.displayName} 하루 한도 변경`}
          >
            한도 변경
          </Button>
        </DialogTrigger>
        <DialogContent>
          <DialogHeader>
            <DialogTitle>하루 한도 변경</DialogTitle>
            <DialogDescription>{person.displayName}</DialogDescription>
          </DialogHeader>
          <DailyQuotaForm
            personId={person.id}
            quota={quota}
            saving={saving}
            onSavingChange={setSaving}
            onSaved={(saved) => {
              setOpen(false);
              onSaved(saved);
            }}
          />
        </DialogContent>
      </Dialog>
    </div>
  );
}

const SAVE_FAILED = "한도를 저장하지 못했어요. 잠시 뒤 다시 시도해 주세요.";

/** 한도를 저장한다. 오류 본문이 없거나 연결이 끊겨도 안내할 문구를 돌려준다. */
async function save(
  id: Person["id"],
  limitMicros: number | null,
): Promise<{ person: Person } | { error: string }> {
  try {
    const response = await changeDailyQuota(id, limitMicros);
    if (response.ok) return { person: (await response.json()) as Person };
    const failure = (await response.json()) as {
      code: string;
      message: string;
    };
    return { error: describeAdminError(failure.code, failure.message) };
  } catch {
    return { error: SAVE_FAILED };
  }
}

/** 창을 열 때마다 새로 만들어져 저장된 한도에서 시작한다. */
function DailyQuotaForm({
  personId,
  quota,
  saving,
  onSavingChange,
  onSaved,
}: {
  personId: Person["id"];
  quota: DailyQuota;
  saving: boolean;
  onSavingChange(saving: boolean): void;
  onSaved(person: Person): void;
}) {
  const id = useId();
  const [text, setText] = useState(() => dollarInputOf(quota.limitMicros));
  const [invalid, setInvalid] = useState(false);
  const [error, setError] = useState<string | null>(null);

  async function submit(limitMicros: number | null) {
    if (saving) return;
    onSavingChange(true);
    setInvalid(false);
    setError(null);
    const result = await save(personId, limitMicros);
    onSavingChange(false);
    if ("person" in result) onSaved(result.person);
    else setError(result.error);
  }

  function submitInput(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const limitMicros = parseDollars(text);
    if (limitMicros === null) {
      setInvalid(true);
      setError("0 이상의 금액을 소수 둘째 자리까지 넣어 주세요.");
      return;
    }
    void submit(limitMicros);
  }

  return (
    <form noValidate onSubmit={submitInput} className="grid gap-4">
      <div className="grid gap-1.5">
        <Label htmlFor={`${id}-limit`}>하루 한도(달러)</Label>
        <Input
          id={`${id}-limit`}
          inputMode="decimal"
          autoComplete="off"
          value={text}
          aria-invalid={invalid}
          aria-describedby={error ? `${id}-error` : undefined}
          onChange={(event) => {
            setText(event.target.value);
            setInvalid(false);
            setError(null);
          }}
        />
        {error ? (
          <p
            id={`${id}-error`}
            role="alert"
            className="text-sm text-destructive"
          >
            {error}
          </p>
        ) : null}
      </div>
      <DialogFooter>
        {quota.defaultLimit ? null : (
          <Button
            type="button"
            variant="outline"
            disabled={saving}
            onClick={() => void submit(null)}
          >
            기본값으로 되돌리기
          </Button>
        )}
        <Button type="submit" loading={saving} loadingText="저장하는 중">
          저장
        </Button>
      </DialogFooter>
    </form>
  );
}
