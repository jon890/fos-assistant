"use client";

import { Label } from "@/components/ui/label";
import { Switch } from "@/components/ui/switch";
import { formatWhen } from "@/lib/format";
import {
  RECENT_HISTORY,
  savedLoginHistoryText,
  type SavedLoginHistory,
  type SavedLoginItem,
  type SavedLoginKind,
} from "@/lib/saved-logins";

/** 스위치와 끊기가 가리키는 줄이다. */
export type RowRef = { site: string; kind: SavedLoginKind };

export function EnabledSwitch({
  row,
  title,
  enabled,
  busy,
  locked,
  onToggle,
}: {
  row: RowRef;
  title: string;
  enabled: boolean;
  busy: boolean;
  locked: boolean;
  onToggle(row: RowRef, enabled: boolean): void;
}) {
  const id = `saved-login-enabled-${row.kind}-${row.site}`;
  // 간편인증 줄은 저장한 본인 정보로 인증을 저절로 요청한다(스펙 REQ17)
  const label =
    row.kind === "SIMPLE_AUTH" ? "저장과 자동 요청" : "저장과 자동 다시 로그인";
  return (
    <div className="flex items-center justify-between gap-4">
      <Label htmlFor={id}>{label}</Label>
      <Switch
        id={id}
        aria-label={`${title} ${label}`}
        checked={enabled}
        disabled={locked}
        loading={busy}
        onCheckedChange={(next) =>
          onToggle({ site: row.site, kind: row.kind }, next)
        }
      />
    </div>
  );
}

export function RecentHistory({
  history,
  kind,
}: {
  history: readonly SavedLoginHistory[];
  kind: SavedLoginKind;
}) {
  if (history.length === 0) return null;
  return (
    <ul aria-label="최근 기록" className="space-y-0.5 text-sm">
      {history.slice(0, RECENT_HISTORY).map((entry) => (
        <li
          key={`${entry.day}-${entry.kind}-${entry.result ?? ""}`}
          className="text-muted-foreground"
        >
          {formatWhen(entry.lastAt)} {savedLoginHistoryText(entry, kind)}
        </li>
      ))}
    </ul>
  );
}

/** 간편인증 줄의 본인 정보다. 이름, 휴대폰 뒤 네 자리, 인증 앱만 응답에 있다. 풀지 못했으면 칸마다 「-」 다. */
export function IdentityRows({
  identity,
}: {
  identity: SavedLoginItem["identity"];
}) {
  return (
    <>
      <dt className="text-muted-foreground">이름</dt>
      <dd className="break-all">{identity?.name || "-"}</dd>
      <dt className="text-muted-foreground">휴대폰</dt>
      <dd>
        {identity?.phoneLast4 ? `뒤 네 자리 ${identity.phoneLast4}` : "-"}
      </dd>
      <dt className="text-muted-foreground">인증 앱</dt>
      <dd className="break-all">{identity?.app || "-"}</dd>
    </>
  );
}

/** 도메인과 다른 이름이 있으면 이름 옆에 사이트를 함께 보인다. 긴 이름과 도메인은 자르지 않고 줄을 바꾼다. */
export function SiteName({
  site,
  siteName,
  title,
  children,
}: {
  site: string;
  siteName: string;
  /** 줄의 이름이다. 없으면 사이트 이름이다. 간편인증 줄은 「○○ 간편인증」 이다 */
  title?: string;
  children?: React.ReactNode;
}) {
  return (
    <span className="flex min-w-0 flex-wrap items-center gap-2">
      <span className="min-w-0 font-medium wrap-anywhere">
        {title ?? siteName}
      </span>
      {siteName !== site ? (
        <span className="min-w-0 text-sm wrap-anywhere text-muted-foreground">
          {site}
        </span>
      ) : null}
      {children}
    </span>
  );
}
