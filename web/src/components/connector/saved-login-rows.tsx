"use client";

import { ChevronDown } from "lucide-react";
import { Fragment, useState } from "react";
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
  savedLoginStatusView,
  setSavedLoginEnabled,
  setSavedLoginMethod,
  type SavedLoginGuide as Guide,
  type SavedLoginItem,
  type SavedLoginList,
} from "@/lib/saved-logins";
import { cn } from "@/lib/utils";
import { useGuideRefresh } from "./use-guide-refresh";
import { EnabledSwitch, RecentHistory, SiteName } from "./saved-login-parts";

/** 목록 제목의 요소 id 다. 연결을 끊은 뒤의 안내 링크(`/connections#saved-logins-title`)가 이 자리로 온다. */
export const SAVED_LOGINS_TITLE_ID = "saved-logins-title";

const SEND_FAILED = "요청을 보내지 못했어요. 잠시 뒤 다시 해 주세요.";
const BUSY = "지금은 끊을 수 없어요. 잠시 뒤 다시 해 주세요.";

type ConfirmDisconnect = {
  site: string;
  title: string;
  retry: boolean;
};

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
  onGuide,
  onReload,
}: {
  list: SavedLoginList;
  showItems: boolean;
  showDeleted: boolean;
  onList(next: SavedLoginList): void;
  /** 펼친 줄의 설명만 바꾼다. 다른 줄과 스위치 값은 건드리지 않는다 */
  onGuide(site: string, guide: Guide): void;
  /** 서버가 일을 반쯤 하고 실패했을 때 목록을 다시 읽는다 */
  onReload(): void;
}) {
  const [pending, setPending] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [confirming, setConfirming] = useState<ConfirmDisconnect | null>(null);
  const guides = useGuideRefresh(onGuide);

  /** 스위치와 끊기는 바뀐 목록을 돌려준다. */
  async function change(site: string, request: () => Promise<Response>) {
    // 응답이 목록 전체를 바꾸므로 한 번에 하나만 보낸다. 늦게 온 응답이 다른 사이트의 바뀐 값을 되돌리지 않게 한다
    if (pending !== null) return;
    guides.invalidate();
    setPending(site);
    setError(null);
    try {
      const response = await request();
      // 변경이 처리되는 동안 시작한 설명 조회도 바뀌기 전 목록을 읽었을 수 있어 끝날 때 한 번 더 올린다
      guides.invalidate();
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
        <section aria-labelledby={SAVED_LOGINS_TITLE_ID} className="space-y-3">
          <h2
            id={SAVED_LOGINS_TITLE_ID}
            className="scroll-mt-4 text-lg font-semibold"
          >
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
                onExpand={() => void guides.refresh(item.site)}
                onDisconnect={() =>
                  setConfirming({
                    site: item.site,
                    title: item.siteName,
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
              title: item.siteName,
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
  onExpand,
  onDisconnect,
  onMethod,
}: {
  item: SavedLoginItem;
  pending: string | null;
  onToggle(site: string, enabled: boolean): void;
  onExpand(): void;
  onDisconnect(): void;
  onMethod(site: string, method: string | null): void;
}) {
  const [open, setOpen] = useState(false);
  const status = savedLoginStatusView(item);
  const detailsId = `saved-login-details-${item.site}`;
  return (
    <li
      data-testid="saved-login"
      className="space-y-3 rounded-lg border border-border bg-card p-3"
    >
      <div className="flex flex-wrap items-center gap-x-2 gap-y-3">
        <button
          type="button"
          aria-expanded={open}
          aria-controls={detailsId}
          onClick={() => {
            if (!open) onExpand();
            setOpen(!open);
          }}
          className="touch-area flex min-w-0 flex-1 items-center gap-2 rounded-sm text-left focus-visible:outline-none focus-visible:ring-3 focus-visible:ring-ring/50"
        >
          <SiteName site={item.site} siteName={item.siteName}>
            {status ? (
              <Badge variant={status.variant}>{status.label}</Badge>
            ) : null}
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
          {item.guide ? <SavedLoginGuide guide={item.guide} /> : null}
          <SavedLoginMethod
            item={item}
            locked={pending !== null}
            onChange={onMethod}
          />
          <SavedLoginFacts item={item} />
          <EnabledSwitch
            site={item.site}
            title={item.siteName}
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

/** 아이디와 저장한 때, 마지막으로 쓴 때다. 값이 없는 칸은 이름표까지 그리지 않는다(ui-redesign 스펙 REQ10). */
function SavedLoginFacts({ item }: { item: SavedLoginItem }) {
  const facts = [
    // 간편 로그인으로 들어온 사이트는 아이디가 없다
    ["아이디", item.username],
    ["저장한 때", item.savedAt ? formatWhen(item.savedAt) : null],
    ["마지막으로 쓴 때", item.lastUsedAt ? formatWhen(item.lastUsedAt) : null],
  ].filter(([, value]) => value);
  if (facts.length === 0) return null;
  return (
    <dl className="grid grid-cols-[auto_1fr] gap-x-3 gap-y-1 text-sm">
      {facts.map(([label, value]) => (
        <Fragment key={label}>
          <dt className="text-muted-foreground">{label}</dt>
          <dd className="break-all">{value}</dd>
        </Fragment>
      ))}
    </dl>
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
    <section aria-labelledby="deleted-saved-logins-title" className="space-y-3">
      <h2 id="deleted-saved-logins-title" className="text-sm font-semibold">
        지운 로그인의 기록
      </h2>
      <ul className="space-y-3">
        {deleted.map((item) => (
          <li
            key={item.site}
            data-testid="deleted-saved-login"
            className="space-y-2 rounded-lg border border-border bg-card p-3"
          >
            <SiteName site={item.site} siteName={item.siteName} />
            <EnabledSwitch
              site={item.site}
              title={item.siteName}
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
