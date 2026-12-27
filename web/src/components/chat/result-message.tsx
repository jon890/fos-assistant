"use client";

import { useEffect, useState } from "react";
import Link from "next/link";
import {
  CircleCheckBig,
  Ellipsis,
  Eye,
  FileText,
  Globe,
  ListTodo,
  MessageCircleQuestion,
  Terminal,
  TriangleAlert,
  type LucideIcon,
} from "lucide-react";
import { cn } from "cn";
import { LINK_CLASS } from "@/lib/link-class";
import { Button } from "@/components/ui/button";
import { ConnectorIcon } from "@/components/connector/connector-identity";
import {
  readConnectorIcons,
  type ConnectorIconEntry,
} from "@/lib/connector-icons";
import { formatWhen } from "@/lib/format";
import {
  ROOM_RESULT_UNREADABLE,
  roomResultExcerpt,
  roomResultLinkKind,
  type RoomResult,
  type RoomResultLine,
} from "@/lib/room";
import { AnswerBody } from "./answer-body";
import { AssistantRow } from "./assistant-row";
import { elsewhereHref } from "./elsewhere-section";
import { useResultTodos } from "./result-todos";
import type { Turn } from "./message-types";
import { WatchActions } from "./watch-actions";
import { revealedTime } from "./variants";

/** 줄 종류마다 정한 아이콘이다. 출처가 있는 줄은 출처 아이콘을 쓴다 */
const TYPE_ICONS: Record<string, LucideIcon> = {
  QUESTION: MessageCircleQuestion,
  QUESTION_MORE: Ellipsis,
  FINDING_MORE: Ellipsis,
  CHECKED_MORE: Ellipsis,
  APPROVALS: CircleCheckBig,
  SUGGESTIONS: ListTodo,
  SHELL: Terminal,
  WATCH_TITLE: Eye,
  WATCH_NOTICE: FileText,
};

/** 플러그인이 아닌 출처의 아이콘이다. 웹, 출처를 모르는 줄(일반), 플러그인을 모르는 실패(경고) */
const SOURCE_ICONS: Record<string, LucideIcon> = {
  WEB: Globe,
  UNKNOWN: FileText,
  WARNING: TriangleAlert,
};

/**
 * 기본 대화의 결과 메시지다(check-result-message 설계 「화면」). 회색 가운데 줄이 아니라 저장한 에이전트 이름표를 단 답 줄로 그린다.
 *
 * <p>줄 글은 Control Plane 이 만든 평문이라 텍스트 노드로만 그린다. 링크는 원문, 연결 화면, 승인 자리 세 종류만 그리고 모르는 종류는 글만
 * 그린다. 단추는 답장하기와 자세히 보기만 두고(스펙 DECISION20), 지켜보기 결과만 이어서 하기와 그만 지켜보기를 더한다. 그 아래에 이 결과의 할 일 제안 카드를 그리고, 자세히 보기는 접어 둔다.
 *
 * <p>승인 뒤 이어진 답에 결과 블록이 없거나 블록에 요약만 있는 `CHECK_ANSWER` 는 줄 대신 답의 첫 카드 앞까지를 화면 폭으로 접힌 세 줄 높이로 보인다(스펙
 * DECISION29). 카드는 바로 보이는 곳에 그리지 않고, 전문은 자세히 보기에 있다.
 */
export function ResultMessage({
  turn,
  result,
  onReply,
}: {
  turn: Turn;
  result: RoomResult | { unreadable: true };
  onReply?(): void;
}) {
  const todosFor = useResultTodos();
  const [open, setOpen] = useState(false);
  const readable = "unreadable" in result ? null : result;
  const icons = useConnectorIcons(
    readable?.lines.some((line) => line.source?.kind === "PLUGIN") ?? false,
  );
  const sentAt = turn.createdAt ? formatWhen(turn.createdAt) : null;
  const todos = readable ? todosFor(readable.rootExecutionId) : [];
  const excerpt = readable ? roomResultExcerpt(readable) : "";
  return (
    <AssistantRow
      data-testid="result-message"
      data-message-id={turn.id}
      agent={readable?.agent}
      room
      header={
        sentAt ? (
          <time dateTime={turn.createdAt} className={revealedTime()}>
            {sentAt}
          </time>
        ) : null
      }
    >
      {readable === null ? (
        <p className="text-sm text-muted-foreground">
          {ROOM_RESULT_UNREADABLE}
        </p>
      ) : readable.lines.length > 0 ? (
        <ul className="flex flex-col gap-1.5 text-sm leading-6">
          {readable.lines.map((line, index) => (
            <li
              key={index}
              data-testid="result-line"
              data-type={line.type}
              className="flex min-w-0 items-start gap-2"
            >
              <LineIcon line={line} icons={icons} />
              <span className="min-w-0 break-words">
                {line.text}
                <LineLink
                  line={line}
                  rootExecutionId={readable.rootExecutionId}
                />
              </span>
            </li>
          ))}
        </ul>
      ) : null}
      {excerpt ? (
        <div
          data-testid="result-excerpt"
          className="line-clamp-3 max-h-18 overflow-hidden text-sm leading-6 [&_*:first-child]:mt-0"
        >
          <AnswerBody content={excerpt} streaming={false} density="compact" />
        </div>
      ) : null}
      {readable?.watch ? (
        <WatchActions messageId={turn.id} watch={readable.watch} />
      ) : null}
      <div className="mt-2 flex flex-wrap gap-1">
        {onReply ? (
          <Button
            type="button"
            variant="ghost"
            size="xs"
            data-testid="result-reply"
            onClick={onReply}
          >
            답장하기
          </Button>
        ) : null}
        {readable?.detail ? (
          <Button
            type="button"
            variant="ghost"
            size="xs"
            data-testid="result-detail-toggle"
            aria-expanded={open}
            onClick={() => setOpen((value) => !value)}
          >
            자세히 보기
          </Button>
        ) : null}
      </div>
      {todos.length > 0 ? (
        <div className="mt-2 flex flex-col gap-2">{todos}</div>
      ) : null}
      {open && readable ? (
        <div
          data-testid="result-detail"
          className="mt-2 rounded-lg border border-border px-3 py-2 text-sm"
        >
          <AnswerBody
            content={readable.detail}
            streaming={false}
            density="compact"
          />
        </div>
      ) : null}
    </AssistantRow>
  );
}

/** 출처 아이콘이다. 실패한 플러그인 줄은 그 플러그인 아이콘에 경고 표시를 겹친다 */
function LineIcon({
  line,
  icons,
}: {
  line: RoomResultLine;
  icons: ReadonlyMap<string, ConnectorIconEntry>;
}) {
  const source = line.source;
  if (source?.kind === "PLUGIN") {
    const entry = source.connectorId
      ? icons.get(source.connectorId)
      : undefined;
    return (
      <span
        data-testid="result-line-icon"
        data-kind="PLUGIN"
        data-connector={source.connectorId}
        className="relative mt-1 shrink-0"
      >
        <ConnectorIcon icon={entry?.icon} className="size-4 rounded-sm" />
        {line.type === "SOURCE_FAILURE" ? (
          <TriangleAlert
            aria-hidden
            className="absolute -right-1 -bottom-1 size-3 text-destructive"
          />
        ) : null}
      </span>
    );
  }
  const Icon =
    (source ? SOURCE_ICONS[source.kind] : undefined) ??
    TYPE_ICONS[line.type] ??
    FileText;
  return (
    <Icon
      data-testid="result-line-icon"
      data-kind={source?.kind ?? line.type}
      aria-hidden
      className="mt-1 size-4 shrink-0 text-muted-foreground"
    />
  );
}

/** 줄 끝 링크다. 정해진 네 종류만 그리고, 원문 주소는 `http`, `https` 만 받는다 */
function LineLink({
  line,
  rootExecutionId,
}: {
  line: RoomResultLine;
  rootExecutionId: number | null | undefined;
}) {
  const kind = roomResultLinkKind(line);
  const className = cn(LINK_CLASS, "ml-1.5");
  if (kind === "ORIGINAL") {
    const href = originalHref(line.link?.url);
    return href ? (
      <a
        href={href}
        target="_blank"
        rel="noopener noreferrer"
        data-testid="result-line-link"
        className={className}
      >
        원문
      </a>
    ) : null;
  }
  if (kind === "EXECUTION")
    return rootExecutionId ? (
      <Link
        href={`/executions/${rootExecutionId}`}
        prefetch={false}
        data-testid="result-line-link"
        className={className}
      >
        실행 기록
      </Link>
    ) : null;
  if (kind === "CONNECTIONS")
    return (
      <Link
        href="/connections"
        prefetch={false}
        data-testid="result-line-link"
        className={className}
      >
        연결 확인
      </Link>
    );
  const approvalHref =
    kind === "APPROVAL" && line.link?.conversationId
      ? elsewhereHref(line.link.conversationId)
      : null;
  if (approvalHref)
    return (
      <Link
        href={approvalHref}
        prefetch={false}
        data-testid="result-line-link"
        className={className}
      >
        승인 카드로 가기
      </Link>
    );
  return null;
}

/** 로그인 정보가 없는 `http`, `https` 주소만 링크로 쓴다 */
function originalHref(url: string | undefined): string | null {
  if (!url) return null;
  try {
    const parsed = new URL(url);
    if (
      (parsed.protocol !== "http:" && parsed.protocol !== "https:") ||
      parsed.username ||
      parsed.password
    )
      return null;
    return parsed.href;
  } catch {
    return null;
  }
}

/** 플러그인 id 마다의 이름과 아이콘이다. 플러그인 줄이 없는 결과 메시지면 읽지 않는다 */
function useConnectorIcons(
  enabled: boolean,
): ReadonlyMap<string, ConnectorIconEntry> {
  const [icons, setIcons] = useState<ReadonlyMap<string, ConnectorIconEntry>>(
    () => new Map(),
  );
  useEffect(() => {
    if (!enabled) return;
    let stale = false;
    void readConnectorIcons().then((found) => {
      if (!stale) setIcons(found);
    });
    return () => {
      stale = true;
    };
  }, [enabled]);
  return icons;
}
