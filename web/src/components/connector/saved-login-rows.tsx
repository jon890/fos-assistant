"use client";

import { ChevronDown } from "lucide-react";
import { useRef, useState } from "react";
import { DeleteBrowserDialog } from "@/components/browser/delete-browser-dialog";
import { SavedLoginGuide } from "@/components/connector/saved-login-guide";
import { SavedLoginMethod } from "@/components/connector/saved-login-method";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Notice } from "@/components/ui/notice";
import { describeFailure } from "@/components/error-message";
import { formatWhen } from "@/lib/format";
import {
  deleteSavedLogin,
  fetchSavedLogins,
  savedLoginKey,
  savedLoginTitle,
  providerMethod,
  savedLoginStatusView,
  setSavedLoginEnabled,
  setSavedLoginMethod,
  type SavedLoginGuide as Guide,
  type SavedLoginItem,
  type SavedLoginKind,
  type SavedLoginList,
} from "@/lib/saved-logins";
import { cn } from "@/lib/utils";
import {
  EnabledSwitch,
  IdentityRows,
  RecentHistory,
  SiteName,
  type RowRef,
} from "./saved-login-parts";

const SEND_FAILED = "요청을 보내지 못했어요. 잠시 뒤 다시 해 주세요.";
const BUSY = "지금은 끊을 수 없어요. 잠시 뒤 다시 해 주세요.";

type ConfirmDisconnect = {
  site: string;
  kind: SavedLoginKind;
  title: string;
  retry: boolean;
};

/**
 * 「외부 서비스 연결」 화면의 저장한 로그인 줄과 「지운 로그인의 기록」 이다. 목록은 화면이 읽어 넘기고, 바꾼 목록은 `onList` 로 돌려준다.
 * 「끊기」 는 저장한 값과 그 사이트의 쿠키를 함께 지운다(chat-service-connection design 「PR3 연결 관리 화면」). 줄을 누르면 아이디와
 * 저장한 때, 스위치, 최근 기록이 펼쳐진다. 비밀번호는 어디에도 없다. 간편인증 줄(「○○ 간편인증」)은 이름, 휴대폰 뒤 네 자리, 인증 앱을 보이고
 * 주민등록번호 뒷자리는 어디에도 없다. 같은 사이트에 두 줄이 함께 있을 수 있어 스위치와 끊기는 줄의 종류(`kind`)로 그 줄만 바꾼다
 * (같은 설계 「PR8 본인 정보 저장」).
 */
export function SavedLoginSection({
  list,
  showItems,
  showDeleted,
  onList,
  onGuide,
  onReload,
}: {
  list: SavedLoginList;
  showItems: boolean;
  showDeleted: boolean;
  onList(next: SavedLoginList): void;
  /** 펼친 줄의 설명만 바꾼다. 다른 줄과 스위치 값은 건드리지 않는다 */
  onGuide(key: string, guide: Guide): void;
  /** 서버가 일을 반쯤 하고 실패했을 때 목록을 다시 읽는다 */
  onReload(): void;
}) {
  const [pending, setPending] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [confirming, setConfirming] = useState<ConfirmDisconnect | null>(null);
  // 줄마다 펼친 번호를 둔다. 빠르게 접었다 펼쳐 앞 응답이 늦게 와도 그 줄의 마지막 펼침 글만 남긴다
  const guideRequests = useRef(new Map<string, number>());

  /** 스위치와 끊기는 바뀐 목록을 돌려준다. */
  async function change(row: RowRef, request: () => Promise<Response>) {
    // 응답이 목록 전체를 바꾸므로 한 번에 하나만 보낸다. 늦게 온 응답이 다른 사이트의 바뀐 값을 되돌리지 않게 한다
    if (pending !== null) return;
    setPending(savedLoginKey(row));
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

  /**
   * 줄을 펼칠 때마다 목록을 다시 받아 그 줄의 설명만 바꾼다. 관리자가 작업 지식을 고친 뒤 새로 고치지 않고 다시 펼쳐도 고친 글이 보인다
   * (connection-guide design 「화면」). 목록 전체를 바꾸지 않아 스위치나 끊기의 응답을 되돌리지 않는다. 받지 못하면 앞 글을 그대로 둔다.
   */
  async function refreshGuide(row: RowRef) {
    const key = savedLoginKey(row);
    const request = (guideRequests.current.get(key) ?? 0) + 1;
    guideRequests.current.set(key, request);
    try {
      const response = await fetchSavedLogins();
      if (!response.ok) return;
      const fresh = (await response.json()) as SavedLoginList;
      if (request !== guideRequests.current.get(key)) return;
      const found = fresh.items.find((entry) => savedLoginKey(entry) === key);
      if (found) onGuide(key, found.guide);
    } catch {
      // 설명은 보조 정보라 오류를 띄우지 않는다(connection-guide spec DECISION7)
    }
  }

  const toggle = (row: RowRef, enabled: boolean) =>
    void change(row, () => setSavedLoginEnabled(row.site, enabled, row.kind));
  // 등급 구역 뒤에 서비스 이름 순으로 둔다(design 「PR3 연결 관리 화면」)
  const items = showItems
    ? [...list.items].sort((a, b) =>
        savedLoginTitle(a).localeCompare(savedLoginTitle(b), "ko"),
      )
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
                key={savedLoginKey(item)}
                item={item}
                pending={pending}
                onToggle={toggle}
                onExpand={() => void refreshGuide(item)}
                onDisconnect={() =>
                  setConfirming({
                    site: item.site,
                    kind: item.kind,
                    title: savedLoginTitle(item),
                    retry: false,
                  })
                }
                onMethod={(site, method) =>
                  void change({ site, kind: "LOGIN" }, () =>
                    setSavedLoginMethod(site, method),
                  )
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
              kind: item.kind,
              title: savedLoginTitle(item),
              retry: true,
            })
          }
        />
      ) : null}
      {confirming ? (
        <DeleteBrowserDialog
          title={
            confirming.retry
              ? `${confirming.title} 쿠키를 다시 지울까요?`
              : `${confirming.title} 연결을 끊을까요?`
          }
          description={`${
            confirming.retry
              ? "비서 브라우저에서 이 사이트의 쿠키를 다시 지워요."
              : confirming.kind === "SIMPLE_AUTH"
                ? "저장한 본인 정보를 지우고 비서 브라우저에서 이 사이트의 쿠키를 지워 로그아웃해요."
                : "저장한 로그인 정보를 지우고 비서 브라우저에서 이 사이트의 쿠키를 지워 로그아웃해요."
          } 브라우저가 꺼져 있으면 다음에 켤 때 쿠키를 지워요. 비서 브라우저가 지울 수 없는 쿠키는 남을 수 있어요.`}
          confirmLabel={confirming.retry ? "다시 지우기" : "끊기"}
          busyLabel={confirming.retry ? "지우는 중…" : "끊는 중…"}
          busy={pending === savedLoginKey(confirming)}
          onCancel={() => setConfirming(null)}
          onConfirm={() =>
            void change(confirming, () =>
              deleteSavedLogin(confirming.site, confirming.kind),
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
  onExpand,
  onDisconnect,
  onMethod,
}: {
  item: SavedLoginItem;
  pending: string | null;
  onToggle(row: RowRef, enabled: boolean): void;
  onExpand(): void;
  onDisconnect(): void;
  onMethod(site: string, method: string | null): void;
}) {
  const [open, setOpen] = useState(false);
  const status = savedLoginStatusView(item);
  const simpleAuth = item.kind === "SIMPLE_AUTH";
  // 간편 로그인으로 들어온 사이트는 아이디와 비밀번호가 없다
  const methodOnly = item.username === "" && providerMethod(item) !== null;
  const key = savedLoginKey(item);
  const title = savedLoginTitle(item);
  const detailsId = `saved-login-details-${item.kind}-${item.site}`;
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
          onClick={() => {
            if (!open) onExpand();
            setOpen(!open);
          }}
          className="flex min-w-0 flex-1 items-center gap-2 rounded-sm text-left focus-visible:outline-none focus-visible:ring-3 focus-visible:ring-ring/50"
        >
          <SiteName site={item.site} siteName={item.siteName} title={title}>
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
          aria-label={`${title} 끊기`}
        >
          끊기
        </Button>
      </div>
      {open ? (
        <div id={detailsId} className="space-y-2">
          <SavedLoginGuide guide={item.guide} />
          {simpleAuth ? null : (
            <SavedLoginMethod
              item={item}
              locked={pending !== null}
              onChange={onMethod}
            />
          )}
          <dl className="grid grid-cols-[auto_1fr] gap-x-3 gap-y-1 text-sm">
            {simpleAuth ? (
              <IdentityRows identity={item.identity} />
            ) : methodOnly ? null : (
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
            row={item}
            title={title}
            enabled={item.enabled}
            busy={pending === key}
            locked={pending !== null}
            onToggle={onToggle}
          />
          <RecentHistory history={item.history} kind={item.kind} />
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
  onToggle(row: RowRef, enabled: boolean): void;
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
            key={savedLoginKey(item)}
            data-testid="deleted-saved-login"
            className="space-y-2"
          >
            <SiteName
              site={item.site}
              siteName={item.siteName}
              title={savedLoginTitle(item)}
            />
            <EnabledSwitch
              row={item}
              title={savedLoginTitle(item)}
              enabled={item.enabled}
              busy={pending === savedLoginKey(item)}
              locked={pending !== null}
              onToggle={onToggle}
            />
            <RecentHistory history={item.history} kind={item.kind} />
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
                  aria-label={`${savedLoginTitle(item)} 쿠키 다시 지우기`}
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
