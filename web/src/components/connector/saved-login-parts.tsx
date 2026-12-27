"use client";

import { Label } from "@/components/ui/label";
import { Switch } from "@/components/ui/switch";
import { formatWhen } from "@/lib/format";
import {
  RECENT_HISTORY,
  savedLoginHistoryText,
  type SavedLoginHistory,
} from "@/lib/saved-logins";

export function EnabledSwitch({
  site,
  title,
  enabled,
  busy,
  locked,
  onToggle,
}: {
  site: string;
  title: string;
  enabled: boolean;
  busy: boolean;
  locked: boolean;
  onToggle(site: string, enabled: boolean): void;
}) {
  const id = `saved-login-enabled-${site}`;
  const label = "저장과 자동 다시 로그인";
  return (
    <div className="flex items-center justify-between gap-4">
      <Label htmlFor={id}>{label}</Label>
      <Switch
        id={id}
        aria-label={`${title} ${label}`}
        checked={enabled}
        disabled={locked}
        loading={busy}
        onCheckedChange={(next) => onToggle(site, next)}
      />
    </div>
  );
}

export function RecentHistory({
  history,
}: {
  history: readonly SavedLoginHistory[];
}) {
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

/** 도메인과 다른 이름이 있으면 이름 옆에 사이트를 함께 보인다. 긴 이름과 도메인은 자르지 않고 줄을 바꾼다. */
export function SiteName({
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
      <span className="min-w-0 text-base font-medium wrap-anywhere">
        {siteName}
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
