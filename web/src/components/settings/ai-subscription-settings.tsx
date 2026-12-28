"use client";

import {
  useEffect,
  useId,
  useRef,
  useState,
  type FormEvent,
  type ReactNode,
  type Ref,
} from "react";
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
  subscriptionStatus,
  type AiSubscription,
  type SubscriptionStatus,
} from "@/lib/ai-subscription";

type ErrorPayload = { code?: string; message?: string };

const DOT_COLOR: Record<SubscriptionStatus["tone"], string> = {
  on: "bg-success",
  warning: "bg-warning",
  off: "bg-muted-foreground",
};

/** 표식의 그림과 색이다. 회사 로고가 아니라 우리가 그린 그림이다. */
type Mark = { path: string; className: string };

/** provider 를 모를 때 쓰는 공통 표식이다. */
const COMMON_MARK: Mark = {
  path: "M12 4v16M4 12h16M7 7l10 10M17 7L7 17",
  className: "bg-agent-slate-soft text-agent-slate",
};

/** provider 이름은 그림을 고르는 데만 쓴다. 동작은 응답이 준 값으로만 정한다. */
const MARKS = new Map<string, Mark>([
  [
    "claude-subscription",
    {
      path: "M4 7h16M4 12h11M4 17h7",
      className: "bg-agent-orange-soft text-agent-orange",
    },
  ],
]);

async function errorOf(response: Response): Promise<ErrorPayload> {
  return (await response.json().catch(() => ({}))) as ErrorPayload;
}

/**
 * 지운 뒤의 줄을 서버에서 다시 읽는다. 답하는 중인 에이전트가 있으면 사본이 남아 한동안 「지우는 중」 이다. 다시 읽지 못하면 다 지워졌는지 알 수
 * 없으므로 「지우는 중」 으로 둔다.
 */
async function afterRemoval(
  row: AiSubscription,
): Promise<AiSubscription | null> {
  try {
    const response = await fetchAiSubscriptions();
    if (response.ok) {
      const rows = (await response.json()) as AiSubscription[];
      return rows.find((next) => next.provider === row.provider) ?? null;
    }
  } catch {
    // 지우기는 이미 성공했다. 아래에서 「지우는 중」 으로 둔다.
  }
  return {
    ...row,
    credential: row.credential && { ...row.credential, state: "REMOVING" },
  };
}

/**
 * 설정의 「AI 구독」 이다(docs/features/admin/claude-subscription/spec.md 의 REQ2, REQ3).
 *
 * <p>관리자가 켠 개인 구독마다 카드 한 장으로 상태를 보이고, 단추를 눌러 펼친 자리에서 토큰을 넣고 바꾸고 지운다. 이름과 만드는 방법, 안내는
 * 응답이 주는 그대로 보인다. 관리자가 끈 구독에 남은 토큰은 지우기만 된다. 토큰 원문은 다시 보이지 않는다.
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
        내 구독을 연결하면 내 비서가 그 구독으로 답해요.
      </p>
      <SharedQuotaContinuation rows={rows ?? []} />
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
        <div className="flex flex-col gap-4">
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

/**
 * 공용 한도를 다 쓴 뒤에도 이 구독의 한도를 쓴다는 안내다(하루 한도 스펙의 「다른 기능의 규칙 변경」). 넣을 수 있는 구독이 있을 때만 보인다.
 * 이어 가는 순서는 `SharedQuotaGate` 가 정한다. 사용자 기본 범주가 먼저고 다음은 이 목록의 차례인 선언 순서다.
 */
function SharedQuotaContinuation({
  rows,
}: {
  rows: readonly AiSubscription[];
}) {
  const offered = rows.filter((row) => row.offered);
  if (offered.length === 0) return null;
  const connected = offered.filter(
    (row) => row.credential && row.credential.state !== "REMOVING",
  );
  return (
    <div
      data-testid="shared-quota-continuation"
      className="-mt-2 mb-4 text-sm text-muted-foreground"
    >
      <p>
        오늘 공용 사용량을 다 쓰면 내 비서는 연결한 구독으로 이어서 답해요.
        그때는 그 구독의 한도를 써요.
      </p>
      {connected.length > 1 ? (
        <p>
          새 대화의 기본으로 둔 구독을 먼저 쓰고, 다음은 이 화면의 순서예요.
        </p>
      ) : null}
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
  const panelId = useId();
  const [now] = useState(() => new Date());
  const [open, setOpen] = useState(false);
  const toggleRef = useRef<HTMLButtonElement>(null);
  const refocus = useRef(false);
  const [value, setValue] = useState("");
  const [formatError, setFormatError] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [saving, setSaving] = useState(false);
  const [confirming, setConfirming] = useState(false);
  const [removing, setRemoving] = useState(false);
  const [removeError, setRemoveError] = useState<string | null>(null);
  const title = row.name ?? "이전에 넣은 구독";
  const status = subscriptionStatus(row, now);
  const busy = saving || removing || confirming;

  // 저장하거나 끊으면 누른 단추가 접히며 사라진다. 초점이 문서 처음으로 튀지 않게 카드의 단추로 옮긴다.
  useEffect(() => {
    if (busy || !refocus.current) return;
    refocus.current = false;
    toggleRef.current?.focus();
  }, [busy]);

  function collapse() {
    setOpen(false);
    refocus.current = true;
  }

  async function save(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    // 저장과 지우기는 서로를 잠근다. 겹치면 지운 뒤에 저장이 토큰을 되살리거나 화면이 실제와 달라진다.
    if (busy || value.trim() === "") return;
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
      collapse();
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
            "연결을 끊지 못했어요.",
          ),
        );
        return;
      }
      const next = await afterRemoval(row);
      setConfirming(false);
      collapse();
      onChange(next);
    } catch {
      setRemoveError("연결을 끊지 못했어요. 잠시 뒤 다시 시도해 주세요.");
    } finally {
      setRemoving(false);
    }
  }

  const disconnect = row.credential ? (
    <Button
      type="button"
      variant="outline"
      className={cn(SETTINGS_BUTTON, !row.offered && "w-full sm:w-auto")}
      disabled={saving}
      onClick={() => setConfirming(true)}
    >
      연결 끊기
    </Button>
  ) : null;

  return (
    <div className="flex flex-col gap-2">
      <section aria-label={title} className={SETTINGS_CARD}>
        <div className="flex flex-wrap items-center gap-3">
          <SubscriptionMark provider={row.provider} />
          <div className="min-w-0 flex-1">
            <h2 className="text-base font-semibold">{title}</h2>
            <StatusLine status={status} />
          </div>
          {row.offered ? (
            <PanelToggle
              ref={toggleRef}
              row={row}
              open={open}
              panelId={panelId}
              disabled={saving}
              onToggle={() => setOpen((current) => !current)}
            />
          ) : (
            disconnect
          )}
        </div>
        {!row.offered ? (
          <p className="mt-3 text-sm text-muted-foreground">
            관리자가 이 구독을 꺼 두었어요. 연결을 끊는 것만 할 수 있어요.
          </p>
        ) : null}
        {row.offered && open ? (
          <div
            id={panelId}
            className="mt-4 flex flex-col gap-3 border-t border-border pt-4"
          >
            {error ? (
              <Notice variant="error" role="alert">
                {error}
              </Notice>
            ) : null}
            <TokenForm
              row={row}
              value={value}
              formatError={formatError}
              saving={saving}
              locked={busy}
              onValue={setValue}
              onSubmit={(event) => void save(event)}
            >
              {disconnect}
            </TokenForm>
            <TokenGuide
              howTo={row.howTo}
              notices={row.credential ? row.notices : []}
            />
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
      {status.tone === "on" ? (
        <p className="px-4 text-sm text-muted-foreground">
          입력창의 더하기 메뉴에 있는 「모델」 에서 고르면 이 구독으로 답해요.
          오늘 공용 사용량에는 들지 않아요.
        </p>
      ) : null}
    </div>
  );
}

/** 토큰을 넣거나 바꾸는 폼이다. 접었다 펴도 넣던 값이 남게 상태는 카드가 갖는다. `children` 은 저장 옆의 단추다. */
function TokenForm({
  row,
  value,
  formatError,
  saving,
  locked,
  onValue,
  onSubmit,
  children,
}: {
  row: AiSubscription;
  value: string;
  formatError: string | null;
  saving: boolean;
  locked: boolean;
  onValue(value: string): void;
  onSubmit(event: FormEvent<HTMLFormElement>): void;
  children: ReactNode;
}) {
  const inputId = useId();
  const hintId = useId();
  return (
    <form onSubmit={onSubmit} className="flex flex-col gap-1.5">
      <Label htmlFor={inputId}>
        {row.credential ? "새 토큰으로 바꾸기" : "토큰"}
      </Label>
      <Input
        id={inputId}
        type="password"
        autoComplete="off"
        spellCheck={false}
        placeholder="여기에 토큰을 붙여 넣어 주세요"
        value={value}
        aria-invalid={formatError ? true : undefined}
        aria-describedby={formatError ? hintId : undefined}
        onChange={(event) => onValue(event.target.value)}
      />
      {formatError ? (
        <p id={hintId} className="text-sm text-destructive">
          {formatError}
        </p>
      ) : null}
      {row.credential?.prefix ? (
        <p className="text-sm text-muted-foreground">
          지금 토큰은{" "}
          <span className="font-mono">{row.credential.prefix}…</span> 로
          시작해요.
        </p>
      ) : null}
      {/* 처음 넣을 때는 돈이 드는 안내를 놓치지 않게 저장 단추 바로 위에 펼쳐 둔다. */}
      {row.credential ? null : <Notices notices={row.notices} />}
      <div className="mt-2 flex flex-wrap items-center gap-3">
        <Button
          type="submit"
          className={SETTINGS_BUTTON}
          disabled={locked || value.trim() === ""}
        >
          {saving ? "저장하는 중" : "저장"}
        </Button>
        {children}
      </div>
    </form>
  );
}

function SubscriptionMark({ provider }: { provider: string }) {
  const mark = MARKS.get(provider) ?? COMMON_MARK;
  return (
    <span
      aria-hidden="true"
      className={cn(
        "grid size-12 shrink-0 place-items-center rounded-md",
        mark.className,
      )}
    >
      <svg
        viewBox="0 0 24 24"
        className="size-6"
        fill="none"
        stroke="currentColor"
        strokeWidth={2.4}
        strokeLinecap="round"
        strokeLinejoin="round"
      >
        <path d={mark.path} />
      </svg>
    </span>
  );
}

function StatusLine({ status }: { status: SubscriptionStatus }) {
  return (
    <p
      data-testid="ai-subscription-status"
      className={cn(
        "flex items-center gap-1.5 text-sm",
        status.tone === "warning" ? "text-warning" : "text-muted-foreground",
      )}
    >
      <span
        aria-hidden="true"
        className={cn("size-2 shrink-0 rounded-full", DOT_COLOR[status.tone])}
      />
      {status.text}
    </p>
  );
}

/** 카드의 단추다. 토큰을 넣어야 하는 카드만 강조한다. */
function PanelToggle({
  ref,
  row,
  open,
  panelId,
  disabled,
  onToggle,
}: {
  ref: Ref<HTMLButtonElement>;
  row: AiSubscription;
  open: boolean;
  panelId: string;
  disabled: boolean;
  onToggle(): void;
}) {
  const rejected = row.credential?.state === "REJECTED";
  const needsToken = row.credential === null || rejected;
  const label = rejected ? "다시 연결" : needsToken ? "연결" : "관리";
  return (
    <Button
      ref={ref}
      type="button"
      variant={needsToken && !open ? "default" : "outline"}
      className={cn("w-full sm:w-auto", SETTINGS_BUTTON)}
      aria-expanded={open}
      aria-controls={open ? panelId : undefined}
      disabled={disabled}
      onClick={onToggle}
    >
      {open ? "닫기" : label}
    </Button>
  );
}

/** 눌렀을 때만 보이는 만드는 방법이다. 보일 글이 없으면 단추도 없다. */
function TokenGuide({
  howTo,
  notices,
}: {
  howTo: string | null;
  notices: readonly string[];
}) {
  const [open, setOpen] = useState(false);
  const contentId = useId();
  if (!howTo && notices.length === 0) return null;
  return (
    <div className="flex flex-col items-start gap-2">
      <Button
        type="button"
        variant="link"
        size="sm"
        className="-ml-control-x-sm"
        aria-expanded={open}
        aria-controls={open ? contentId : undefined}
        onClick={() => setOpen((current) => !current)}
      >
        {open ? "만드는 방법 접기" : "토큰 만드는 방법"}
      </Button>
      {open ? (
        <div id={contentId} className="flex flex-col gap-2">
          {howTo ? (
            <p className="text-sm text-muted-foreground">{howTo}</p>
          ) : null}
          <Notices notices={notices} />
        </div>
      ) : null}
    </div>
  );
}

function Notices({ notices }: { notices: readonly string[] }) {
  if (notices.length === 0) return null;
  return (
    <ul className="list-disc pl-5 text-sm text-muted-foreground">
      {notices.map((notice) => (
        <li key={notice}>{notice}</li>
      ))}
    </ul>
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
          <AlertDialogTitle>연결을 끊을까요?</AlertDialogTitle>
          <AlertDialogDescription>
            넣어 둔 토큰을 지워요. 이 구독을 고른 대화는 다시 연결하거나 다른
            범주를 고를 때까지 답하지 않아요.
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
            loadingText="끊는 중"
            onClick={onConfirm}
          >
            연결 끊기
          </Button>
        </AlertDialogFooter>
      </AlertDialogContent>
    </AlertDialog>
  );
}
