import Link from "next/link";
import {
  Bell,
  CircleAlert,
  Clock,
  Mail,
  Plug,
  Sun,
  TriangleAlert,
  type LucideIcon,
} from "lucide-react";
import { cn } from "cn";
import { formatFullTime, formatTimeOfDay } from "@/lib/format";
import { notificationHref, type NotificationView } from "@/lib/notification";

/** 종류를 알리는 그림이다. 답을 기다리는 것은 주의 색, 실패는 오류 색으로 칠한다 */
type Mark = { icon: LucideIcon; tone: string };

const PLAIN = "bg-pill text-pill-foreground";
const ASK: Mark = { icon: CircleAlert, tone: "bg-warning-soft text-warning" };
const FAILED: Mark = {
  icon: TriangleAlert,
  tone: "bg-destructive-soft text-destructive",
};
const DONE: Mark = { icon: Clock, tone: PLAIN };
const CONNECTION: Mark = { icon: Plug, tone: PLAIN };
const OTHER: Mark = { icon: Bell, tone: PLAIN };

const MARKS: Partial<Record<NotificationView["kind"], Mark>> = {
  APPROVAL_REQUESTED: ASK,
  HANDOFF_REQUESTED: ASK,
  DELEGATED_QUESTION: ASK,
  TASK_SUCCEEDED: DONE,
  TASK_SKIPPED: DONE,
  TASK_FAILED: FAILED,
  QUALITY_CHECK_FAILED: FAILED,
  MORNING_BRIEFING: { icon: Sun, tone: PLAIN },
  EVENT_CHECK_REPORTED: { icon: Mail, tone: PLAIN },
  EVENT_WATCH_FAILED: CONNECTION,
  CONNECTOR_REINSTALLED: CONNECTION,
  CONNECTOR_RECONNECT_REQUIRED: CONNECTION,
  CONNECTOR_OAUTH_APP_REJECTED: CONNECTION,
};

const ROW = "flex items-start gap-3 px-4 py-3";

/**
 * 알림 한 줄이다. 제목 아래에 본문 한 줄과 시각을 두고, 넘치는 글은 말줄임으로 끝낸다. 갈 곳이 있으면 읽음으로 바꾸고 그곳으로 넘기는
 * `/n/<id>` 를 연다. 없으면 누를 수 없다.
 */
export function NotificationRow({ item }: { item: NotificationView }) {
  const unread = item.readAt === null;
  const { icon: Icon, tone } = MARKS[item.kind] ?? OTHER;
  const content = (
    <>
      <span
        aria-hidden="true"
        className={cn(
          "flex size-9 shrink-0 items-center justify-center rounded-md",
          unread ? tone : "bg-muted text-muted-foreground",
        )}
      >
        <Icon className="size-4.5" />
      </span>
      <span className="min-w-0 flex-1">
        {unread ? <span className="sr-only">읽지 않음, </span> : null}
        <span
          className={cn(
            "block truncate text-base leading-snug",
            unread ? "font-semibold" : "text-muted-foreground",
          )}
        >
          {item.title}
        </span>
        <span className="mt-px flex gap-3 text-sm text-muted-foreground">
          {item.body ? (
            <span data-testid="notification-body" className="min-w-0 truncate">
              {item.body}
            </span>
          ) : null}
          <time
            dateTime={item.createdAt}
            title={formatFullTime(item.createdAt)}
            className="shrink-0 tabular-nums"
          >
            {formatTimeOfDay(item.createdAt)}
          </time>
        </span>
      </span>
      {unread ? (
        <span
          aria-hidden="true"
          className="mt-1.5 size-2 shrink-0 rounded-full bg-signal"
        />
      ) : null}
    </>
  );
  return notificationHref(item) === null ? (
    <div className={ROW}>{content}</div>
  ) : (
    <Link
      href={`/n/${item.id}`}
      prefetch={false}
      className={cn(ROW, "hover:bg-accent")}
    >
      {content}
    </Link>
  );
}
