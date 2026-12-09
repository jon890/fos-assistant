"use client";

import { ChevronDown } from "lucide-react";
import { useState } from "react";
import { DeleteBrowserDialog } from "@/components/browser/delete-browser-dialog";
import { SavedLoginMethod } from "@/components/connector/saved-login-method";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Label } from "@/components/ui/label";
import { Notice } from "@/components/ui/notice";
import { Switch } from "@/components/ui/switch";
import { describeFailure } from "@/components/error-message";
import { formatWhen } from "@/lib/format";
import {
  deleteSavedLogin,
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
import { cn } from "@/lib/utils";

const SEND_FAILED = "요청을 보내지 못했어요. 잠시 뒤 다시 해 주세요.";
const BUSY = "지금은 끊을 수 없어요. 잠시 뒤 다시 해 주세요.";

type ConfirmDisconnect = { site: string; siteName: string; retry: boolean };

/**
 * 「외부 서비스 연결」 화면의 저장한 로그인 줄과 「지운 로그인의 기록」 이다. 목록은 화면이 읽어 넘기고, 바꾼 목록은 `onList` 로 돌려준다.
 * 「끊기」 는 저장한 값과 그 사이트의 쿠키를 함께 지운다(chat-service-connection design 「PR3 연결 관리 화면」). 줄을 누르면 아이디와
 * 저장한 때, 스위치, 최근 기록이 펼쳐진다. 비밀번호는 어디에도 없다.
 */
export function SavedLoginSection({
  list,
  showItems,
  showDeleted,
  onList,
  onReload,
}: {
  list: SavedLoginList;
  showItems: boolean;
  showDeleted: boolean;
  onList(next: SavedLoginList): void;
  /** 서버가 일을 반쯤 하고 실패했을 때 목록을 다시 읽는다 */
  onReload(): void;
}) {
  const [pending, setPending] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [confirming, setConfirming] = useState<ConfirmDisconnect | null>(null);

  /** 스위치와 끊기는 바뀐 목록을 돌려준다. */
  async function change(site: string, request: () => Promise<Response>) {
    // 응답이 목록 전체를 바꾸므로 한 번에 하나만 보낸다. 늦게 온 응답이 다른 사이트의 바뀐 값을 되돌리지 않게 한다
    if (pending !== null) return;
    setPending(site);
    setError(null);
    try {
      const response = await request();
      if (response.ok) onList((await response.json()) as SavedLoginList);
      else {
        setError(await describeFailure(response, { BROWSER_LOGIN_BUSY: BUSY }));
        // 끊기는 값을 지운 뒤 쿠키 삭제가 실패하면 500 이다. 값은 지워졌고 쿠키 삭제가 남았으므로 목록을 다시 읽어 지운 기록에 보인다
        if (response.status >= 500) onReload();
      }
    } catch {
      setError(SEND_FAILED);
    }
    setPending(null);
  }

  const toggle = (site: string, enabled: boolean) =>
    void change(site, () => setSavedLoginEnabled(site, enabled));
  // 등급 구역 뒤에 서비스 이름 순으로 둔다(design 「PR3 연결 관리 화면」)
  const items = showItems
    ? [...list.items].sort((a, b) => a.siteName.localeCompare(b.siteName, "ko"))
    : [];
  const deleted = showDeleted ? list.deleted : [];
  if (items.length === 0 && deleted.length === 0 && !error) return null;

  return (
    <>
      {items.length > 0 ? (
        <section aria-labelledby="saved-logins-title" className="space-y-3">
          <h2 id="saved-logins-title" className="text-lg font-semibold">
            저장한 로그인
          </h2>
          {!list.available ? (
            <Notice variant="warning">
              지금은 저장한 로그인을 쓰지 않아요.
            </Notice>
          ) : null}
          <ul className="space-y-3">
            {items.map((item) => (
              <SavedLoginRow
                key={item.site}
                item={item}
                pending={pending}
                onToggle={toggle}
                onDisconnect={() =>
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
            ))}
          </ul>
        </section>
      ) : null}
      {error ? (
        <Notice variant="error" role="alert">
          {error}
        </Notice>
      ) : null}
      {deleted.length > 0 ? (
        <DeletedSavedLogins
          deleted={deleted}
          pending={pending}
          onToggle={toggle}
          onRetry={(item) =>
            setConfirming({
              site: item.site,
              siteName: item.siteName,
              retry: true,
            })
          }
        />
      ) : null}
      {confirming ? (
        <DeleteBrowserDialog
          title={
            confirming.retry
              ? `${confirming.siteName} 쿠키를 다시 지울까요?`
              : `${confirming.siteName} 연결을 끊을까요?`
          }
          description={`${
            confirming.retry
              ? "비서 브라우저에서 이 사이트의 쿠키를 다시 지워요."
              : "저장한 로그인 정보를 지우고 비서 브라우저에서 이 사이트의 쿠키를 지워 로그아웃해요."
          } 브라우저가 꺼져 있으면 다음에 켤 때 쿠키를 지워요. 비서 브라우저가 지울 수 없는 쿠키는 남을 수 있어요.`}
          confirmLabel={confirming.retry ? "다시 지우기" : "끊기"}
          busyLabel={confirming.retry ? "지우는 중…" : "끊는 중…"}
          busy={pending === confirming.site}
          onCancel={() => setConfirming(null)}
          onConfirm={() =>
            void change(confirming.site, () =>
              deleteSavedLogin(confirming.site),
            ).then(() => setConfirming(null))
          }
        />
      ) : null}
    </>
  );
}

function SavedLoginRow({
  item,
  pending,
  onToggle,
  onDisconnect,
  onMethod,
}: {
  item: SavedLoginItem;
  pending: string | null;
  onToggle(site: string, enabled: boolean): void;
  onDisconnect(): void;
  onMethod(site: string, method: string | null): void;
}) {
  const [open, setOpen] = useState(false);
  const status = savedLoginStatusView(item);
  // 간편 로그인으로 들어온 사이트는 아이디와 비밀번호가 없다
  const methodOnly = item.username === "" && providerMethod(item) !== null;
  const detailsId = `saved-login-details-${item.site}`;
  return (
    <li
      data-testid="saved-login"
      className="space-y-3 rounded-md border border-border p-3"
    >
      <div className="flex flex-wrap items-center gap-2">
        <button
          type="button"
          aria-expanded={open}
          aria-controls={detailsId}
          onClick={() => setOpen((value) => !value)}
          className="flex min-w-0 flex-1 items-center gap-2 rounded-sm text-left focus-visible:outline-none focus-visible:ring-3 focus-visible:ring-ring/50"
        >
          <SiteName site={item.site} siteName={item.siteName}>
            <Badge variant={status.variant}>{status.label}</Badge>
          </SiteName>
          <ChevronDown
            aria-hidden
            className={cn(
              "ml-auto size-4 shrink-0 text-muted-foreground transition-transform",
              open && "rotate-180",
            )}
          />
        </button>
        <Button
          variant="outline"
          size="sm"
          disabled={pending !== null}
          onClick={onDisconnect}
          aria-label={`${item.siteName} 끊기`}
        >
          끊기
        </Button>
      </div>
      {open ? (
        <div id={detailsId} className="space-y-2">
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
        </div>
      ) : null}
    </li>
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
    <section
      aria-labelledby="deleted-saved-logins-title"
      className="space-y-2 border-t border-border pt-4"
    >
      <h2 id="deleted-saved-logins-title" className="text-sm font-semibold">
        지운 로그인의 기록
      </h2>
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
    </section>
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
    <span className="flex min-w-0 flex-wrap items-center gap-2">
      <span className="font-medium">{siteName}</span>
      {siteName !== site ? (
        <span className="text-sm text-muted-foreground">{site}</span>
      ) : null}
      {children}
    </span>
  );
}
