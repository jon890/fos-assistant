"use client";

import { cn } from "cn";
import {
  SETTINGS_BUTTON,
  SETTINGS_CARD,
} from "@/components/settings/settings-style";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import { Notice } from "@/components/ui/notice";
import { Skeleton } from "@/components/ui/skeleton";
import { Switch } from "@/components/ui/switch";
import type { QuietHours } from "@/lib/push";
import { SERVICE_TIME_ZONE_LABEL } from "@/lib/service-time";
import { hasSameEnds, quietHoursSummary } from "./quiet-hours";
import { useQuietHours } from "./use-quiet-hours";

const SAME_ENDS_ERROR_ID = "quiet-hours-same-ends";

/**
 * 「알림」 화면의 조용한 시간이다(docs/features/proactive/attention/spec.md 의 REQ11).
 *
 * <p>기기 목록과 따로 읽는다. 기기 쪽을 읽지 못하거나 이 브라우저가 푸시를 받지 못해도 다른 기기의 조용한 시간은 정할 수 있다.
 */
export function QuietHoursSettings() {
  const quiet = useQuietHours();
  return (
    <section
      aria-labelledby="quiet-hours-title"
      className={cn("space-y-3", SETTINGS_CARD)}
    >
      <h2 id="quiet-hours-title" className="text-base font-semibold">
        조용한 시간
      </h2>
      {quiet.draft ? (
        <QuietHoursForm quiet={quiet} draft={quiet.draft} />
      ) : quiet.loadError ? (
        <Notice variant="error" role="alert">
          <p>{quiet.loadError}</p>
          <Button
            variant="outline"
            size="sm"
            className="mt-2"
            onClick={() => void quiet.reload()}
          >
            다시 읽기
          </Button>
        </Notice>
      ) : (
        <Skeleton aria-label="조용한 시간을 읽는 중" className="h-24 w-full" />
      )}
    </section>
  );
}

function QuietHoursForm({
  quiet,
  draft,
}: {
  quiet: ReturnType<typeof useQuietHours>;
  draft: QuietHours;
}) {
  const sameEnds = hasSameEnds(draft);
  const summary = quietHoursSummary(draft, quiet.briefingTime);
  return (
    <form
      className="space-y-3"
      onSubmit={(event) => {
        event.preventDefault();
        void quiet.save();
      }}
    >
      {quiet.saveError ? (
        <Notice variant="error" role="alert">
          {quiet.saveError}
        </Notice>
      ) : null}
      <div className="flex items-center justify-between gap-4">
        <Label htmlFor="quiet-hours-enabled">조용한 시간 쓰기</Label>
        <Switch
          id="quiet-hours-enabled"
          aria-label="조용한 시간 쓰기"
          checked={draft.enabled}
          onCheckedChange={quiet.toggle}
        />
      </div>
      <p className="text-sm text-muted-foreground">
        이 시간에는 휴대폰과 컴퓨터로 알림을 보내지 않아요. 알림은 웹의 알림
        목록에 남아요.
      </p>
      <div className="flex flex-wrap gap-3">
        <TimeField
          id="quiet-hours-start"
          label="시작"
          value={draft.start}
          disabled={!draft.enabled}
          invalid={sameEnds}
          onChange={(start) => quiet.change({ start })}
        />
        <TimeField
          id="quiet-hours-end"
          label="끝"
          value={draft.end}
          disabled={!draft.enabled}
          invalid={sameEnds}
          onChange={(end) => quiet.change({ end })}
        />
      </div>
      {sameEnds ? (
        <Notice variant="error" role="alert" id={SAME_ENDS_ERROR_ID}>
          시작과 끝을 다르게 정해 주세요.
        </Notice>
      ) : summary ? (
        <p className="text-sm text-muted-foreground">{summary}</p>
      ) : null}
      <div className="flex items-center gap-3">
        <Button
          type="submit"
          className={SETTINGS_BUTTON}
          disabled={sameEnds}
          loading={quiet.saving}
          loadingText="저장하는 중"
        >
          저장
        </Button>
        {quiet.saved ? (
          <span role="status" className="text-sm text-muted-foreground">
            저장했어요
          </span>
        ) : null}
      </div>
    </form>
  );
}

function TimeField({
  id,
  label,
  value,
  disabled,
  invalid,
  onChange,
}: {
  id: string;
  label: string;
  value: string;
  disabled: boolean;
  invalid: boolean;
  onChange: (value: string) => void;
}) {
  return (
    <div className="flex flex-col gap-1.5">
      <Label htmlFor={id}>
        {label}({SERVICE_TIME_ZONE_LABEL})
      </Label>
      <Input
        id={id}
        type="time"
        required
        // 글자가 커지면 시각이 시계 그림에 가리지 않게 함께 넓어진다.
        className="w-[max(8.5rem,8em)]"
        value={value}
        disabled={disabled}
        aria-invalid={invalid || undefined}
        aria-describedby={invalid ? SAME_ENDS_ERROR_ID : undefined}
        onChange={(event) => onChange(event.target.value)}
      />
    </div>
  );
}
