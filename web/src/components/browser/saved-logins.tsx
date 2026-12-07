"use client";

import { useEffect, useState } from "react";
import { DeleteBrowserDialog } from "@/components/browser/delete-browser-dialog";
import { SavedLoginMethod } from "@/components/browser/saved-login-method";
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
  providerMethod,
  savedLoginStatusView,
  setSavedLoginEnabled,
  setSavedLoginMethod,
  type SavedLoginHistory,
  type SavedLoginItem,
  type SavedLoginList,
} from "@/lib/saved-logins";

const SEND_FAILED = "요청을 보내지 못했어요. 잠시 뒤 다시 해 주세요.";

type ConfirmDelete = { site: string; siteName: string; retry: boolean };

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
 * 「내 브라우저」 의 「저장한 로그인」 부분이다. 동작은 `docs/features/browser/in-chat-login/design.md` 의 「PR2 목록 API」 가 갖는다.
 * 브라우저가 없거나 기능이 꺼져도 보인다. 저장한 로그인은 브라우저와 따로 남기 때문이다.
 */
export function SavedLogins() {
  const [list, setList] = useState<SavedLoginList | null>(null);
  const [loadError, setLoadError] = useState(false);
  const [pending, setPending] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [confirming, setConfirming] = useState<ConfirmDelete | null>(null);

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
    // 응답이 목록 전체를 바꾸므로 한 번에 하나만 보낸다. 늦게 온 응답이 다른 사이트의 바뀐 값을 되돌리지 않게 한다
    if (pending !== null) return;
    setPending(site);
    setError(null);
    try {
      const response = await request();
      if (response.ok) setList((await response.json()) as SavedLoginList);
      else
        setError(
          await describeFailure(response, {
            BROWSER_LOGIN_BUSY:
              "지금은 끊을 수 없어요. 잠시 뒤 다시 해 주세요.",
          }),
        );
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
          onDelete={(item) =>
            setConfirming({
              site: item.site,
              siteName: item.siteName,
              retry: false,
            })
          }
          onMethod={(site, method) =>
            void change(site, () => setSavedLoginMethod(site, method))
          }
        />
      ) : null}
      {list && list.deleted.length > 0 ? (
        <DeletedSavedLogins
          deleted={list.deleted}
          pending={pending}
          onToggle={(site, enabled) =>
            void change(site, () => setSavedLoginEnabled(site, enabled))
          }
          onRetry={(item) =>
            setConfirming({
              site: item.site,
              siteName: item.siteName,
              retry: true,
            })
          }
        />
      ) : null}
      {error ? (
        <Notice variant="error" role="alert">
          {error}
        </Notice>
      ) : null}
      {confirming ? (
        <DeleteBrowserDialog
          title={
            confirming.retry
              ? `${confirming.siteName} 쿠키를 다시 지울까요?`
              : `${confirming.siteName} 로그인을 지울까요?`
          }
          description={`${
            confirming.retry
              ? "비서 브라우저에서 이 사이트의 쿠키를 다시 지워요."
              : "저장한 로그인 정보를 지우고 비서 브라우저에서 이 사이트의 쿠키를 지워요."
          } 브라우저가 꺼져 있으면 다음에 켤 때 쿠키를 지워요. 비서 브라우저가 지울 수 없는 쿠키는 남을 수 있어요.`}
          busy={pending === confirming.site}
          onCancel={() => setConfirming(null)}
          onConfirm={() =>
            void change(confirming.site, () =>
              deleteSavedLogin(confirming.site),
            ).then(() => setConfirming(null))
          }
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
  onMethod,
}: {
  items: SavedLoginList["items"];
  pending: string | null;
  onToggle(site: string, enabled: boolean): void;
  onDelete(item: SavedLoginItem): void;
  onMethod(site: string, method: string | null): void;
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
        // 간편 로그인으로 들어온 사이트는 아이디와 비밀번호가 없다. 지우기는 「방식 지우기」 하나다
        const methodOnly =
          item.username === "" && providerMethod(item) !== null;
        return (
          <li
            key={item.site}
            data-testid="saved-login"
            className="space-y-2 rounded-md border border-border p-3"
          >
            <SiteName site={item.site} siteName={item.siteName}>
              <Badge variant={status.variant}>{status.label}</Badge>
            </SiteName>
            <SavedLoginMethod
              item={item}
              locked={pending !== null}
              onChange={onMethod}
            />
            <dl className="grid grid-cols-[auto_1fr] gap-x-3 gap-y-1 text-sm">
              {methodOnly ? null : (
                <>
                  <dt className="text-muted-foreground">아이디</dt>
                  <dd className="break-all">{item.username || "-"}</dd>
                </>
              )}
              <dt className="text-muted-foreground">저장한 때</dt>
              <dd>{item.savedAt ? formatWhen(item.savedAt) : "-"}</dd>
              <dt className="text-muted-foreground">마지막으로 쓴 때</dt>
              <dd>{item.lastUsedAt ? formatWhen(item.lastUsedAt) : "-"}</dd>
            </dl>
            <EnabledSwitch
              site={item.site}
              siteName={item.siteName}
              enabled={item.enabled}
              busy={pending === item.site}
              locked={pending !== null}
              onToggle={onToggle}
            />
            <RecentHistory history={item.history} />
            {methodOnly ? null : (
              <Button
                variant="outline"
                size="sm"
                disabled={pending !== null}
                onClick={() => onDelete(item)}
                aria-label={`${item.siteName} 로그인 지우기`}
              >
                지우기
              </Button>
            )}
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
  onRetry,
}: {
  deleted: SavedLoginList["deleted"];
  pending: string | null;
  onToggle(site: string, enabled: boolean): void;
  onRetry(item: SavedLoginList["deleted"][number]): void;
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
            <SiteName site={item.site} siteName={item.siteName} />
            <EnabledSwitch
              site={item.site}
              siteName={item.siteName}
              enabled={item.enabled}
              busy={pending === item.site}
              locked={pending !== null}
              onToggle={onToggle}
            />
            <RecentHistory history={item.history} />
            {item.cookieClearPending ? (
              <>
                <p className="text-sm text-muted-foreground">
                  이 사이트의 쿠키 삭제가 남았어요. 브라우저를 켜면 먼저 지워요.
                </p>
                <Button
                  variant="outline"
                  size="sm"
                  disabled={pending !== null}
                  onClick={() => onRetry(item)}
                  aria-label={`${item.siteName} 쿠키 다시 지우기`}
                >
                  다시 지우기
                </Button>
              </>
            ) : null}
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
  locked,
  onToggle,
}: {
  site: string;
  siteName: string;
  enabled: boolean;
  busy: boolean;
  locked: boolean;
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
        disabled={locked}
        loading={busy}
        onCheckedChange={(next) => onToggle(site, next)}
      />
    </div>
  );
}

function RecentHistory({ history }: { history: readonly SavedLoginHistory[] }) {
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

/** 이름표가 있으면 이름 옆에 사이트를 함께 보인다. */
function SiteName({
  site,
  siteName,
  children,
}: {
  site: string;
  siteName: string;
  children?: React.ReactNode;
}) {
  return (
    <div className="flex flex-wrap items-center gap-2">
      <span className="font-medium">{siteName}</span>
      {siteName !== site ? (
        <span className="text-sm text-muted-foreground">{site}</span>
      ) : null}
      {children}
    </div>
  );
}
