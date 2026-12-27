"use client";

import { useEffect, useId, useState, type FormEvent } from "react";
import { cn } from "cn";
import { describeError } from "@/components/error-message";
import {
  SETTINGS_BUTTON,
  SETTINGS_CARD,
} from "@/components/settings/settings-style";
import {
  AlertDialog,
  AlertDialogCancel,
  AlertDialogContent,
  AlertDialogDescription,
  AlertDialogFooter,
  AlertDialogHeader,
  AlertDialogTitle,
} from "@/components/ui/alert-dialog";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import { Notice } from "@/components/ui/notice";
import {
  fetchAiSubscriptions,
  removeAiSubscriptionToken,
  saveAiSubscriptionToken,
  type AiSubscription,
} from "@/lib/ai-subscription";
import { SERVICE_TIME_ZONE } from "@/lib/service-time";

type ErrorPayload = { code?: string; message?: string };

const STATE_LABELS = {
  ACTIVE: "입력됨",
  REJECTED: "다시 넣어 주세요",
  REMOVING: "지우는 중",
} as const;

const SAVED_DAY = new Intl.DateTimeFormat("ko-KR", {
  dateStyle: "long",
  timeZone: SERVICE_TIME_ZONE,
});

async function errorOf(response: Response): Promise<ErrorPayload> {
  return (await response.json().catch(() => ({}))) as ErrorPayload;
}

/**
 * 설정의 「AI 구독」 이다(docs/features/admin/claude-subscription/spec.md 의 REQ2, REQ3).
 *
 * <p>관리자가 켠 개인 구독마다 토큰을 넣고 바꾸고 지운다. 이름과 만드는 방법, 안내는 응답이 주는 그대로 보인다.
 * 관리자가 끈 구독에 남은 토큰은 지우기만 된다. 토큰 원문은 다시 보이지 않는다.
 */
export function AiSubscriptionSettings() {
  const [rows, setRows] = useState<AiSubscription[] | null>(null);
  const [error, setError] = useState<string | null>(null);

  useEffect(() => {
    let cancelled = false;
    fetchAiSubscriptions()
      .then(async (response) => {
        if (!response.ok) {
          const payload = await errorOf(response);
          throw new Error(
            describeError(
              payload.code ?? "INTERNAL_ERROR",
              "AI 구독을 읽지 못했어요.",
            ),
          );
        }
        return response.json() as Promise<AiSubscription[]>;
      })
      .then((loaded) => {
        if (!cancelled) setRows(loaded);
      })
      .catch((caught: unknown) => {
        if (cancelled) return;
        setError(
          caught instanceof Error
            ? caught.message
            : "AI 구독을 읽지 못했어요. 잠시 뒤 다시 열어 주세요.",
        );
      });
    return () => {
      cancelled = true;
    };
  }, []);

  function replace(provider: string, next: AiSubscription | null) {
    setRows(
      (current) =>
        current
          ?.map((row) => (row.provider === provider ? next : row))
          .filter((row): row is AiSubscription => row !== null) ?? null,
    );
  }

  return (
    <div className="w-full">
      <h1 className="text-xl font-semibold">AI 구독</h1>
      <p className="mt-1 mb-4 text-sm text-muted-foreground">
        내 구독 토큰을 넣고 입력창의 더하기 메뉴에 있는 「모델」 에서 고르면 내
        에이전트와의 대화에서 그 구독으로 답을 받을 수 있어요. 내 구독으로 받은
        답은 오늘 공용 사용량에 들지 않아요.
      </p>
      {error ? (
        <Notice variant="error" role="alert" className="mb-3">
          {error}
        </Notice>
      ) : null}
      {rows === null ? (
        error ? null : (
          <p className="text-sm text-muted-foreground">
            AI 구독을 불러오는 중이에요.
          </p>
        )
      ) : rows.length === 0 ? (
        <p className="text-sm text-muted-foreground">
          지금 넣을 수 있는 AI 구독이 없어요.
        </p>
      ) : (
        <div className="flex flex-col gap-6">
          {rows.map((row) => (
            <SubscriptionCard
              key={row.provider}
              row={row}
              onChange={(next) => replace(row.provider, next)}
            />
          ))}
        </div>
      )}
    </div>
  );
}

function SubscriptionCard({
  row,
  onChange,
}: {
  row: AiSubscription;
  onChange(next: AiSubscription | null): void;
}) {
  const inputId = useId();
  const hintId = useId();
  const [value, setValue] = useState("");
  const [formatError, setFormatError] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [saving, setSaving] = useState(false);
  const [confirming, setConfirming] = useState(false);
  const [removing, setRemoving] = useState(false);
  const [removeError, setRemoveError] = useState<string | null>(null);
  const title = row.name ?? "이전에 넣은 구독";

  async function save(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    // 저장과 지우기는 서로를 잠근다. 겹치면 지운 뒤에 저장이 토큰을 되살리거나 화면이 실제와 달라진다.
    if (saving || removing || confirming || value.trim() === "") return;
    setSaving(true);
    setFormatError(null);
    setError(null);
    try {
      const response = await saveAiSubscriptionToken(row.provider, value);
      if (!response.ok) {
        const payload = await errorOf(response);
        const code = payload.code ?? "INTERNAL_ERROR";
        const message = describeError(code, "토큰을 저장하지 못했어요.");
        if (code === "SUBSCRIPTION_TOKEN_FORMAT") setFormatError(message);
        else setError(message);
        return;
      }
      setValue("");
      onChange((await response.json()) as AiSubscription);
    } catch {
      setError("토큰을 저장하지 못했어요. 잠시 뒤 다시 시도해 주세요.");
    } finally {
      setSaving(false);
    }
  }

  async function remove() {
    setRemoving(true);
    setError(null);
    setRemoveError(null);
    try {
      const response = await removeAiSubscriptionToken(row.provider);
      if (!response.ok) {
        const payload = await errorOf(response);
        setRemoveError(
          describeError(
            payload.code ?? "INTERNAL_ERROR",
            "토큰을 지우지 못했어요.",
          ),
        );
        return;
      }
      setConfirming(false);
      onChange(row.offered ? { ...row, credential: null } : null);
    } catch {
      setRemoveError("토큰을 지우지 못했어요. 잠시 뒤 다시 시도해 주세요.");
    } finally {
      setRemoving(false);
    }
  }

  return (
    <section
      aria-label={title}
      className={cn("flex flex-col gap-3", SETTINGS_CARD)}
    >
      <h2 className="text-base font-medium">{title}</h2>
      {row.howTo ? (
        <p className="text-sm text-muted-foreground">{row.howTo}</p>
      ) : null}
      {row.notices.length > 0 ? (
        <ul className="list-disc pl-5 text-sm text-muted-foreground">
          {row.notices.map((notice) => (
            <li key={notice}>{notice}</li>
          ))}
        </ul>
      ) : null}
      {row.credential ? (
        <CredentialSummary credential={row.credential} />
      ) : null}
      {!row.offered ? (
        <p className="text-sm text-muted-foreground">
          관리자가 이 구독을 꺼 두었어요. 넣어 둔 토큰은 지울 수 있어요.
        </p>
      ) : null}
      {error ? (
        <Notice variant="error" role="alert">
          {error}
        </Notice>
      ) : null}
      {row.offered ? (
        <form
          onSubmit={(event) => void save(event)}
          className="flex flex-col gap-1.5"
        >
          <Label htmlFor={inputId}>
            {row.credential ? "새 토큰으로 바꾸기" : "토큰"}
          </Label>
          <Input
            id={inputId}
            type="password"
            autoComplete="off"
            spellCheck={false}
            value={value}
            aria-invalid={formatError ? true : undefined}
            aria-describedby={formatError ? hintId : undefined}
            onChange={(event) => setValue(event.target.value)}
          />
          {formatError ? (
            <p id={hintId} className="text-sm text-destructive">
              {formatError}
            </p>
          ) : null}
          <div className="mt-2 flex items-center gap-3">
            <Button
              type="submit"
              className={SETTINGS_BUTTON}
              disabled={saving || removing || confirming || value.trim() === ""}
            >
              {saving ? "저장하는 중" : "저장"}
            </Button>
          </div>
        </form>
      ) : null}
      {row.credential ? (
        <div>
          <Button
            type="button"
            variant="outline"
            className={SETTINGS_BUTTON}
            disabled={saving}
            onClick={() => setConfirming(true)}
          >
            토큰 지우기
          </Button>
        </div>
      ) : null}
      {confirming ? (
        <RemoveTokenDialog
          removing={removing}
          error={removeError}
          onCancel={() => {
            setConfirming(false);
            setRemoveError(null);
          }}
          onConfirm={() => void remove()}
        />
      ) : null}
    </section>
  );
}

function CredentialSummary({
  credential,
}: {
  credential: NonNullable<AiSubscription["credential"]>;
}) {
  return (
    <dl
      className="grid grid-cols-[auto_1fr] gap-x-3 gap-y-1 text-sm"
      data-testid="ai-subscription-credential"
    >
      <dt className="text-muted-foreground">상태</dt>
      <dd>{STATE_LABELS[credential.state]}</dd>
      {credential.prefix ? (
        <>
          <dt className="text-muted-foreground">앞부분</dt>
          <dd className="font-mono">{credential.prefix}…</dd>
        </>
      ) : null}
      <dt className="text-muted-foreground">넣은 날</dt>
      <dd>{SAVED_DAY.format(new Date(credential.savedAt))}</dd>
    </dl>
  );
}

function RemoveTokenDialog({
  removing,
  error,
  onCancel,
  onConfirm,
}: {
  removing: boolean;
  error: string | null;
  onCancel(): void;
  onConfirm(): void;
}) {
  return (
    <AlertDialog
      open
      onOpenChange={(open) => {
        if (!open && !removing) onCancel();
      }}
    >
      <AlertDialogContent>
        <AlertDialogHeader>
          <AlertDialogTitle>토큰을 지울까요?</AlertDialogTitle>
          <AlertDialogDescription>
            지우면 이 구독을 고른 대화는 토큰을 다시 넣거나 다른 범주를 고를
            때까지 답하지 않아요.
          </AlertDialogDescription>
        </AlertDialogHeader>
        {error ? (
          <Notice variant="error" role="alert">
            {error}
          </Notice>
        ) : null}
        <AlertDialogFooter>
          <AlertDialogCancel asChild>
            <Button variant="outline" disabled={removing}>
              취소
            </Button>
          </AlertDialogCancel>
          <Button
            variant="destructive"
            loading={removing}
            loadingText="지우는 중"
            onClick={onConfirm}
          >
            지우기
          </Button>
        </AlertDialogFooter>
      </AlertDialogContent>
    </AlertDialog>
  );
}
