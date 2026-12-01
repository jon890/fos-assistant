"use client";

import { useEffect, useState } from "react";
import {
  AlertDialog,
  AlertDialogCancel,
  AlertDialogContent,
  AlertDialogDescription,
  AlertDialogFooter,
  AlertDialogHeader,
  AlertDialogTitle,
} from "@/components/ui/alert-dialog";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Label } from "@/components/ui/label";
import { Notice } from "@/components/ui/notice";
import { Switch } from "@/components/ui/switch";
import { describeFailure } from "@/components/error-message";
import { formatWhen } from "@/lib/format";
import {
  deleteSavedLogin,
  fetchSavedLogins,
  RECENT_HISTORY,
  savedLoginHistoryText,
  savedLoginStatusView,
  setSavedLoginEnabled,
  type DeletedSavedLogin,
  type SavedLoginHistory,
  type SavedLoginItem,
  type SavedLoginList,
} from "@/lib/saved-logins";

const SEND_FAILED = "요청을 보내지 못했어요. 잠시 뒤 다시 해 주세요.";

/** 목록을 읽는다. 읽지 못하면 빈 값이다. */
async function readList(): Promise<SavedLoginList | null> {
  try {
    const response = await fetchSavedLogins();
    return response.ok ? ((await response.json()) as SavedLoginList) : null;
  } catch {
    return null;
  }
}

/**
 * 「내 브라우저」 의 「저장한 로그인」 부분이다. 동작은 `docs/features/in-chat-login/design.md` 의 「PR2 목록 API」 가 갖는다.
 * 브라우저가 없거나 기능이 꺼져도 보인다. 저장한 로그인은 브라우저와 따로 남기 때문이다.
 */
export function SavedLogins() {
  const [list, setList] = useState<SavedLoginList | null>(null);
  const [loadError, setLoadError] = useState(false);
  const [pending, setPending] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [confirming, setConfirming] = useState<SavedLoginItem | null>(null);

  function apply(next: SavedLoginList | null) {
    if (next === null) setLoadError(true);
    else {
      setList(next);
      setLoadError(false);
    }
  }

  useEffect(() => {
    void readList().then(apply);
  }, []);

  /** 스위치와 지우기는 바뀐 목록을 돌려준다. */
  async function change(site: string, request: () => Promise<Response>) {
    setPending(site);
    setError(null);
    try {
      const response = await request();
      if (response.ok) setList((await response.json()) as SavedLoginList);
      else setError(await describeFailure(response));
    } catch {
      setError(SEND_FAILED);
    }
    setPending(null);
  }

  return (
    <section
      aria-label="저장한 로그인"
      className="space-y-3 rounded-md border border-border p-4"
    >
      <h2 className="font-semibold">저장한 로그인</h2>
      <p className="text-sm text-muted-foreground">
        대화에서 로그인한 사이트의 아이디와 비밀번호를 암호화해 보관해요.
        로그인이 끊기면 이 정보로 다시 로그인해요. 비밀번호는 다시 보이지
        않아요.
      </p>
      {loadError ? (
        <Notice variant="error" role="alert">
          저장한 로그인을 읽지 못했어요.{" "}
          <Button variant="link" onClick={() => void readList().then(apply)}>
            다시 읽기
          </Button>
        </Notice>
      ) : null}
      {list && !list.available ? (
        <Notice variant="warning">지금은 저장한 로그인을 쓰지 않아요.</Notice>
      ) : null}
      {list ? (
        <SavedLoginItems
          items={list.items}
          pending={pending}
          onToggle={(site, enabled) =>
            void change(site, () => setSavedLoginEnabled(site, enabled))
          }
          onDelete={setConfirming}
        />
      ) : null}
      {list && list.deleted.length > 0 ? (
        <DeletedSavedLogins
          deleted={list.deleted}
          pending={pending}
          onToggle={(site, enabled) =>
            void change(site, () => setSavedLoginEnabled(site, enabled))
          }
        />
      ) : null}
      {error ? (
        <Notice variant="error" role="alert">
          {error}
        </Notice>
      ) : null}
      {confirming ? (
        <DeleteSavedLoginDialog
          item={confirming}
          busy={pending === confirming.site}
          onCancel={() => setConfirming(null)}
          onConfirm={async () => {
            await change(confirming.site, () =>
              deleteSavedLogin(confirming.site),
            );
            setConfirming(null);
          }}
        />
      ) : null}
    </section>
  );
}

function SavedLoginItems({
  items,
  pending,
  onToggle,
  onDelete,
}: {
  items: SavedLoginItem[];
  pending: string | null;
  onToggle(site: string, enabled: boolean): void;
  onDelete(item: SavedLoginItem): void;
}) {
  if (items.length === 0)
    return (
      <p className="text-sm text-muted-foreground">
        아직 저장한 로그인이 없어요.
      </p>
    );
  return (
    <ul className="space-y-3">
      {items.map((item) => {
        const status = savedLoginStatusView(item);
        return (
          <li
            key={item.site}
            data-testid="saved-login"
            className="space-y-2 rounded-md border border-border p-3"
          >
            <div className="flex flex-wrap items-center gap-2">
              <span className="font-medium">{item.siteName}</span>
              {item.siteName !== item.site ? (
                <span className="text-sm text-muted-foreground">
                  {item.site}
                </span>
              ) : null}
              <Badge variant={status.variant}>{status.label}</Badge>
            </div>
            <dl className="grid grid-cols-[auto_1fr] gap-x-3 gap-y-1 text-sm">
              <dt className="text-muted-foreground">아이디</dt>
              <dd className="break-all">{item.username || "-"}</dd>
              <dt className="text-muted-foreground">저장한 때</dt>
              <dd>{formatWhen(item.savedAt)}</dd>
              <dt className="text-muted-foreground">마지막으로 쓴 때</dt>
              <dd>{item.lastUsedAt ? formatWhen(item.lastUsedAt) : "-"}</dd>
            </dl>
            <EnabledSwitch
              site={item.site}
              siteName={item.siteName}
              enabled={item.enabled}
              busy={pending === item.site}
              onToggle={onToggle}
            />
            <RecentHistory history={item.history} />
            <Button
              variant="outline"
              size="sm"
              disabled={pending !== null}
              onClick={() => onDelete(item)}
              aria-label={`${item.siteName} 로그인 지우기`}
            >
              지우기
            </Button>
          </li>
        );
      })}
    </ul>
  );
}

function DeletedSavedLogins({
  deleted,
  pending,
  onToggle,
}: {
  deleted: DeletedSavedLogin[];
  pending: string | null;
  onToggle(site: string, enabled: boolean): void;
}) {
  return (
    <div className="space-y-2 border-t border-border pt-3">
      <h3 className="text-sm font-semibold">지운 로그인의 기록</h3>
      <ul className="space-y-3">
        {deleted.map((item) => (
          <li
            key={item.site}
            data-testid="deleted-saved-login"
            className="space-y-2"
          >
            <div className="flex flex-wrap items-center gap-2">
              <span className="font-medium">{item.siteName}</span>
              {item.siteName !== item.site ? (
                <span className="text-sm text-muted-foreground">
                  {item.site}
                </span>
              ) : null}
            </div>
            <EnabledSwitch
              site={item.site}
              siteName={item.siteName}
              enabled={item.enabled}
              busy={pending === item.site}
              onToggle={onToggle}
            />
            <RecentHistory history={item.history} />
          </li>
        ))}
      </ul>
    </div>
  );
}

function EnabledSwitch({
  site,
  siteName,
  enabled,
  busy,
  onToggle,
}: {
  site: string;
  siteName: string;
  enabled: boolean;
  busy: boolean;
  onToggle(site: string, enabled: boolean): void;
}) {
  const id = `saved-login-enabled-${site}`;
  return (
    <div className="flex items-center justify-between gap-4">
      <Label htmlFor={id}>저장과 자동 다시 로그인</Label>
      <Switch
        id={id}
        aria-label={`${siteName} 저장과 자동 다시 로그인`}
        checked={enabled}
        loading={busy}
        onCheckedChange={(next) => onToggle(site, next)}
      />
    </div>
  );
}

function RecentHistory({ history }: { history: SavedLoginHistory[] }) {
  if (history.length === 0) return null;
  return (
    <ul aria-label="최근 기록" className="space-y-0.5 text-sm">
      {history.slice(0, RECENT_HISTORY).map((entry) => (
        <li
          key={`${entry.day}-${entry.kind}-${entry.result ?? ""}`}
          className="text-muted-foreground"
        >
          {formatWhen(entry.lastAt)} {savedLoginHistoryText(entry)}
        </li>
      ))}
    </ul>
  );
}

function DeleteSavedLoginDialog({
  item,
  busy,
  onCancel,
  onConfirm,
}: {
  item: SavedLoginItem;
  busy: boolean;
  onCancel(): void;
  onConfirm(): void;
}) {
  return (
    <AlertDialog
      open
      onOpenChange={(open) => {
        if (!open && !busy) onCancel();
      }}
    >
      <AlertDialogContent>
        <AlertDialogHeader>
          <AlertDialogTitle>
            {item.siteName} 로그인을 지울까요?
          </AlertDialogTitle>
          <AlertDialogDescription>
            아이디와 비밀번호를 지워요. 다음에 로그인이 끊기면 대화에서 다시
            로그인해 주세요. 기록은 90일 동안 남아요.
          </AlertDialogDescription>
        </AlertDialogHeader>
        <AlertDialogFooter>
          <AlertDialogCancel asChild>
            <Button variant="outline" disabled={busy}>
              취소
            </Button>
          </AlertDialogCancel>
          <Button
            variant="destructive"
            loading={busy}
            loadingText="지우는 중…"
            onClick={onConfirm}
          >
            지우기
          </Button>
        </AlertDialogFooter>
      </AlertDialogContent>
    </AlertDialog>
  );
}
