"use client";

import { Bell, Moon } from "lucide-react";
import { useCallback, useEffect, useRef, useState } from "react";
import { groupNotifications } from "@/lib/notification-groups";
import {
  NOTIFICATIONS_CHANGED_EVENT,
  useUnreadNotifications,
} from "./notifications-provider";
import { describeFailure } from "@/components/error-message";
import { Button } from "@/components/ui/button";
import { Notice } from "@/components/ui/notice";
import { PageFrame } from "@/components/ui/page-frame";
import { ListSkeleton, LoadFailure } from "@/components/ui/page-state";
import type { NotificationPage, NotificationView } from "@/lib/notification";
import { fetchNotifications } from "@/lib/notification-api";
import { NotificationRow } from "./notification-row";
import { formatClock, quietSince } from "./quiet-hours";
import { useStoredQuietHours } from "./use-stored-quiet-hours";

const PAGE_SIZE = 30;
/** 서버가 한 번에 주는 줄 수의 상한이다 */
const MAX_PAGE_SIZE = 100;
const READ_FAILED = "알림을 읽지 못했어요. 잠시 뒤 다시 시도해 주세요.";

/** 한 쪽을 읽는다. 읽지 못하면 화면에 보일 문장을 돌려준다. */
async function readPage(
  cursor: string | null,
  limit: number,
): Promise<NotificationPage | string> {
  try {
    const response = await fetchNotifications(cursor, limit);
    if (!response.ok) return await describeFailure(response);
    return (await response.json()) as NotificationPage;
  } catch {
    return READ_FAILED;
  }
}

/**
 * 처음부터 읽는다. 이미 편 `shown` 줄이 한 쪽을 넘으면 그만큼 다음 쪽을 이어 읽는다. `current` 가 거짓이 되면 더 읽지 않는다. 한 쪽이라도 읽지 못하면
 * 화면에 보일 문장을 돌려준다.
 */
async function readFirst(
  shown: number,
  current: () => boolean,
): Promise<NotificationPage | string> {
  let read = await readPage(
    null,
    Math.min(MAX_PAGE_SIZE, Math.max(PAGE_SIZE, shown)),
  );
  while (
    typeof read !== "string" &&
    read.nextCursor !== null &&
    read.items.length < shown &&
    current()
  ) {
    const items = read.items;
    const next = await readPage(
      read.nextCursor,
      Math.min(MAX_PAGE_SIZE, shown - items.length),
    );
    read =
      typeof next === "string"
        ? next
        : { ...next, items: [...items, ...next.items] };
  }
  return read;
}

/** 지난 알림을 최근 것부터 날짜로 묶어 보인다. 조용한 시간에 온 것은 「밤사이」 나 「조용한 시간」 으로 따로 묶는다. */
export function NotificationList({
  markAllRead,
}: {
  /** 내 알림을 모두 읽음으로 바꾸는 서버 액션이다. 바꾸지 못했으면 거짓이다 */
  markAllRead(): Promise<boolean>;
}) {
  const { refresh } = useUnreadNotifications();
  const [page, setPage] = useState<NotificationPage | null>(null);
  /** 목록을 읽은 때다. 「오늘」 과 조용한 시간인지를 이 때로 정한다 */
  const [now, setNow] = useState(() => new Date());
  const quiet = useStoredQuietHours();
  const [error, setError] = useState<string | null>(null);
  const [moreError, setMoreError] = useState<string | null>(null);
  /** 처음부터 다시 읽는 중이다. 그동안 「더 보기」 가 새 응답을 버리고 옛 줄에 잇지 않게 막는다 */
  const [reloading, setReloading] = useState(false);
  const [loadingMore, setLoadingMore] = useState(false);
  const [marking, setMarking] = useState(false);
  const [markFailed, setMarkFailed] = useState(false);
  /** 다시 읽을 때 이미 편 줄이 사라지지 않게 지금 보이는 줄 수를 든다 */
  const shown = useRef(0);
  /** 늦게 온 앞선 읽기의 응답을 버리는 번호다 */
  const ticket = useRef(0);

  const show = useCallback((next: NotificationPage) => {
    shown.current = next.items.length;
    setPage(next);
    setNow(new Date());
    setError(null);
    setMoreError(null);
  }, []);

  /** 처음부터 다시 읽는다. 보이던 목록은 새 응답이 올 때까지 둔다. */
  const load = useCallback(async () => {
    const mine = ++ticket.current;
    setReloading(true);
    setLoadingMore(false);
    const result = await readFirst(
      shown.current,
      () => mine === ticket.current,
    );
    if (mine !== ticket.current) return;
    setReloading(false);
    if (typeof result === "string") setError(result);
    else show(result);
  }, [show]);

  useEffect(() => {
    const reload = () => void load();
    const first = window.setTimeout(reload, 0);
    window.addEventListener(NOTIFICATIONS_CHANGED_EVENT, reload);
    return () => {
      window.clearTimeout(first);
      window.removeEventListener(NOTIFICATIONS_CHANGED_EVENT, reload);
      ticket.current += 1;
    };
  }, [load]);

  function retry() {
    setError(null);
    void load();
  }

  async function loadMore() {
    if (!page?.nextCursor || reloading || loadingMore) return;
    const mine = ++ticket.current;
    setLoadingMore(true);
    setMoreError(null);
    const result = await readPage(page.nextCursor, PAGE_SIZE);
    if (mine !== ticket.current) return;
    setLoadingMore(false);
    if (typeof result === "string") setMoreError(result);
    else show({ ...result, items: [...page.items, ...result.items] });
  }

  async function markAll() {
    if (marking) return;
    setMarking(true);
    setMarkFailed(false);
    const ok = await markAllRead().catch(() => false);
    setMarking(false);
    setMarkFailed(!ok);
    if (!ok) return;
    refresh();
    void load();
  }

  const since = quiet ? quietSince(quiet, now) : null;

  return (
    <PageFrame
      title="알림"
      action={
        page && page.unreadCount > 0 ? (
          <Button
            variant="ghost"
            size="sm"
            className="-mr-3 text-signal"
            disabled={marking}
            onClick={() => void markAll()}
          >
            모두 읽음
          </Button>
        ) : null
      }
    >
      {markFailed ? (
        <Notice variant="error" role="alert" className="mb-4">
          모두 읽음으로 바꾸지 못했어요. 잠시 뒤 다시 시도해 주세요.
        </Notice>
      ) : null}
      {quiet && since ? (
        <p
          data-testid="notification-quiet-now"
          className="mb-4 flex items-center gap-2.5 rounded-lg bg-primary-soft px-4 py-3 text-sm font-semibold text-primary-soft-foreground"
        >
          <Moon aria-hidden="true" className="size-5 shrink-0" />
          {formatClock(quiet.end)}까지 소리 없이 모아 둬요
        </p>
      ) : null}
      {page === null ? (
        error ? (
          <LoadFailure message={error} onRetry={retry} />
        ) : (
          <ListSkeleton />
        )
      ) : quiet === undefined ? (
        // 설정이 늦게 와 안내가 끼어들거나 묶음이 바뀌면 누르려던 줄이 밀린다.
        <ListSkeleton />
      ) : page.items.length === 0 ? (
        <p className="flex flex-col items-center gap-2.5 py-36 text-sm font-semibold text-muted-foreground">
          <Bell aria-hidden="true" className="size-9" />
          아직 온 알림이 없어요
        </p>
      ) : (
        <div className="flex flex-col gap-4">
          {groupNotifications(page.items, now, since).map((group) => (
            <section
              key={group.items[0].id}
              aria-label={group.name}
              data-testid={
                group.quiet ? "notification-quiet" : "notification-day"
              }
            >
              <h2 className="mb-2 flex items-center gap-1.5 px-1 text-sm font-semibold text-foreground-soft">
                {group.quiet ? (
                  <Moon aria-hidden="true" className="size-4" />
                ) : null}
                {group.name}
              </h2>
              <Rows items={group.items} />
            </section>
          ))}
          {moreError ? (
            <LoadFailure message={moreError} onRetry={() => void loadMore()} />
          ) : page.nextCursor ? (
            <Button
              variant="outline"
              size="sm"
              className="self-center"
              disabled={reloading || loadingMore}
              onClick={() => void loadMore()}
            >
              더 보기
            </Button>
          ) : null}
        </div>
      )}
    </PageFrame>
  );
}

function Rows({ items }: { items: NotificationView[] }) {
  return (
    <ul className="overflow-hidden rounded-lg bg-card py-1 shadow-card">
      {items.map((item) => (
        <li
          key={item.id}
          data-testid="notification-item"
          className="relative not-first:before:absolute not-first:before:inset-x-4 not-first:before:top-0 not-first:before:h-px not-first:before:bg-border"
        >
          <NotificationRow item={item} />
        </li>
      ))}
    </ul>
  );
}
