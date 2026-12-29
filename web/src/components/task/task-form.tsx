"use client";

import { useEffect, useState, type FormEvent } from "react";
import { useRouter } from "next/navigation";
import { describeFailure } from "@/components/error-message";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import { NativeSelect } from "@/components/ui/native-select";
import { Notice } from "@/components/ui/notice";
import { Textarea } from "@/components/ui/textarea";
import { fetchChatAgents } from "@/lib/chat-api";
import {
  getModelTiers,
  MODEL_TIER_LABELS,
  tierModelLine,
  type ModelTierCode,
} from "@/lib/model-tiers";
import { SERVICE_TIME_ZONE_LABEL } from "@/lib/service-time";
import { createTask, updateTask } from "@/lib/task-api";
import {
  choiceOf,
  hasSeconds,
  scheduleRequestOf,
  WEEKDAY_LABELS,
  type MissedPolicy,
  type MonthDay,
  type NotifyPolicy,
  type ScheduleChoice,
  type TaskRequest,
  type TaskView,
} from "@/lib/task";

const INSTRUCTION_MAX = 8000;
const MONTH_DAYS = Array.from({ length: 31 }, (_, index) => index + 1);

type AgentOption = { code: string; name: string };

const KIND_LABELS: Record<ScheduleChoice["kind"], string> = {
  daily: "매일",
  weekly: "매주",
  monthly: "매달",
  once: "한 번",
  cron: "직접 입력",
};

/** 입력칸과 이름표를 묶는다. */
function Field({
  id,
  label,
  children,
}: {
  id: string;
  label: string;
  children: React.ReactNode;
}) {
  return (
    <div className="flex flex-col gap-1.5">
      <Label htmlFor={id}>{label}</Label>
      {children}
    </div>
  );
}

/**
 * 예약 작업을 만들거나 고치는 폼이다. `task` 가 null 이면 새 작업이다.
 *
 * <p>만들면 그 작업 화면으로 가고, 고치면 `onSaved` 로 저장된 작업을 넘긴다.
 */
export function TaskForm({
  task,
  onSaved,
}: {
  task: TaskView | null;
  onSaved?: (saved: TaskView) => void;
}) {
  const router = useRouter();
  // 지켜보기는 알림, 놓친 실행, 모델 단계를 종류가 정하고 되풀이하는 시각만 받는다. 지시문은 대화에서만 바꾼다.
  const watch = task?.kind === "WATCH";
  const initial = task ? choiceOf(task.schedule) : null;
  const [title, setTitle] = useState(task?.title ?? "");
  const [instruction, setInstruction] = useState(task?.instruction ?? "");
  const [kind, setKind] = useState<ScheduleChoice["kind"]>(
    initial?.kind ?? "daily",
  );
  const [time, setTime] = useState(
    initial && "time" in initial ? initial.time : "09:00",
  );
  const [weekday, setWeekday] = useState(
    initial?.kind === "weekly" ? initial.weekday : 1,
  );
  const [day, setDay] = useState<MonthDay>(
    initial?.kind === "monthly" ? initial.day : 1,
  );
  const [date, setDate] = useState(
    initial?.kind === "once" ? initial.date : "",
  );
  const [endDate, setEndDate] = useState(task?.schedule.endDate ?? "");
  const [cron, setCron] = useState(
    initial?.kind === "cron" ? initial.cron : "",
  );
  const [missedPolicy, setMissedPolicy] = useState<MissedPolicy>(
    task?.missedPolicy ?? "RUN_ONCE",
  );
  const [notify, setNotify] = useState<NotifyPolicy>(task?.notify ?? "ALWAYS");
  const [modelTier, setModelTier] = useState<ModelTierCode | "">(
    task?.modelTier ?? "",
  );
  /**
   * 폼에 채운 값을 읽은 때의 지문이다. 멈추거나 다시 켜서 `task` 가 새로 와도 폼의 값은 그대로이므로 이것도 그대로 둔다.
   */
  const [baseHash, setBaseHash] = useState(task?.contentHash ?? "");
  /** 관리자가 채운 단계의 `<모델> · <강도>` 다. 읽지 못했거나 비운 단계는 없다 */
  const [tierLines, setTierLines] = useState<
    Partial<Record<ModelTierCode, string>>
  >({});
  const [saving, setSaving] = useState(false);
  const [error, setError] = useState<string | null>(null);

  useEffect(() => {
    let cancelled = false;
    fetchChatAgents()
      .then((response) => (response.ok ? response.json() : []))
      .then((data: AgentOption[]) => {
        if (cancelled) return;
        // 단계 정의는 그룹의 값이라 어느 에이전트로 읽어도 같다. 작업의 에이전트는 꺼져 있을 수 있어, 대화를 시작할 수
        // 있는 첫 에이전트로 한 번만 읽는다. 읽지 못하면 단계 이름만 보인다.
        const first = data[0]?.code;
        if (!first) return;
        void getModelTiers(first).then((result) => {
          if (cancelled || !result.ok) return;
          const lines: Partial<Record<ModelTierCode, string>> = {};
          for (const tier of result.data.tiers) {
            const line = tierModelLine(tier);
            if (line !== null) lines[tier.tier] = line;
          }
          setTierLines(lines);
        });
      })
      .catch(() => {
        // 읽지 못하면 단계 이름만 보인다.
      });
    return () => {
      cancelled = true;
    };
  }, []);

  function choice(): ScheduleChoice {
    switch (kind) {
      case "daily":
        return { kind, time };
      case "weekly":
        return { kind, weekday, time };
      case "monthly":
        return { kind, day, time };
      case "once":
        return { kind, date, time };
      case "cron":
        return { kind, cron };
    }
  }

  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (saving) return;
    const body: TaskRequest = {
      title: title.trim(),
      instruction,
      schedule: scheduleRequestOf(
        kind === "once" &&
          initial?.kind === "once" &&
          initial.date === date &&
          initial.time === time &&
          task?.schedule.fireAt
          ? { kind, date, time: task.schedule.fireAt.slice(11) }
          : choice(),
        endDate,
      ),
      missedPolicy,
      notify,
      modelTier: modelTier === "" ? null : modelTier,
    };
    setSaving(true);
    setError(null);
    try {
      const response = task
        ? await updateTask(task.id, { ...body, baseHash })
        : await createTask(body);
      if (!response.ok) {
        setError(await describeFailure(response));
        return;
      }
      const saved = (await response.json()) as TaskView;
      if (task) {
        setBaseHash(saved.contentHash);
        onSaved?.(saved);
      } else router.push(`/tasks/${saved.id}`);
    } catch {
      setError("작업을 저장하지 못했어요. 잠시 뒤 다시 시도해 주세요.");
    } finally {
      setSaving(false);
    }
  }

  return (
    <form
      onSubmit={(event) => void submit(event)}
      className="flex flex-col gap-4 rounded-lg border border-border bg-card p-4"
    >
      {error ? (
        <Notice variant="error" role="alert">
          {error}
        </Notice>
      ) : null}
      <Field id="task-title" label="이름">
        <Input
          id="task-title"
          required
          maxLength={100}
          value={title}
          onChange={(event) => setTitle(event.target.value)}
        />
      </Field>
      <Field id="task-instruction" label="지시">
        <Textarea
          id="task-instruction"
          required
          maxLength={INSTRUCTION_MAX}
          readOnly={watch}
          value={instruction}
          aria-describedby="task-instruction-hint"
          onChange={(event) => setInstruction(event.target.value)}
        />
        {/* 지시 맨 앞을 글자 그대로 읽는다. 고르는 목록은 두지 않는다(docs/features/chat/assistant-hub/spec.md 의 DECISION27). */}
        <p id="task-instruction-hint" className="text-xs text-muted-foreground">
          {watch ? (
            "조건은 대화에서 바꿔 주세요"
          ) : (
            <>
              맨 앞에 <code>/스킬</code> 을 쓰면 비서가 그 스킬로,{" "}
              <code>/에이전트 이름 · 스킬</code> 을 쓰면 그 에이전트가 그 스킬로
              해요.
            </>
          )}
        </p>
      </Field>
      <Field id="task-kind" label="시각">
        <NativeSelect
          id="task-kind"
          value={kind}
          onChange={(event) =>
            setKind(event.target.value as ScheduleChoice["kind"])
          }
        >
          {(Object.keys(KIND_LABELS) as ScheduleChoice["kind"][])
            .filter((value) => !watch || value !== "once")
            .map((value) => (
              <option key={value} value={value}>
                {KIND_LABELS[value]}
              </option>
            ))}
        </NativeSelect>
      </Field>
      {kind === "weekly" ? (
        <Field id="task-weekday" label="요일">
          <NativeSelect
            id="task-weekday"
            value={weekday}
            onChange={(event) => setWeekday(Number(event.target.value))}
          >
            {WEEKDAY_LABELS.map((label, index) => (
              <option key={label} value={index}>
                {label}
              </option>
            ))}
          </NativeSelect>
        </Field>
      ) : null}
      {kind === "monthly" ? (
        <Field id="task-day" label="날짜(일)">
          <NativeSelect
            id="task-day"
            value={String(day)}
            onChange={(event) =>
              setDay(
                event.target.value === "last"
                  ? "last"
                  : Number(event.target.value),
              )
            }
          >
            {MONTH_DAYS.map((value) => (
              <option key={value} value={value}>
                {value}일
              </option>
            ))}
            <option value="last">말일</option>
          </NativeSelect>
        </Field>
      ) : null}
      {kind === "once" ? (
        <Field id="task-date" label="날짜">
          <Input
            id="task-date"
            type="date"
            required
            value={date}
            onChange={(event) => setDate(event.target.value)}
          />
        </Field>
      ) : null}
      {kind === "cron" ? (
        <Field id="task-cron" label="cron 식">
          <Input
            id="task-cron"
            aria-describedby="task-cron-zone"
            required
            maxLength={100}
            placeholder="0 9 * * 1"
            value={cron}
            onChange={(event) => setCron(event.target.value)}
          />
          <p id="task-cron-zone" className="text-xs text-muted-foreground">
            {SERVICE_TIME_ZONE_LABEL} 기준
          </p>
        </Field>
      ) : (
        <Field id="task-time" label="시각(시:분)">
          <Input
            id="task-time"
            aria-describedby="task-time-zone-note"
            step={kind === "once" && hasSeconds(time) ? 1 : undefined}
            type="time"
            required
            value={time}
            onChange={(event) => setTime(event.target.value)}
          />
          <p id="task-time-zone-note" className="text-xs text-muted-foreground">
            {SERVICE_TIME_ZONE_LABEL} 기준
          </p>
        </Field>
      )}
      {kind === "once" ? null : (
        <Field id="task-end-date" label="종료일(선택)">
          <Input
            id="task-end-date"
            type="date"
            max="9999-12-31"
            aria-describedby="task-end-date-note"
            value={endDate}
            onChange={(event) => setEndDate(event.target.value)}
          />
          <p id="task-end-date-note" className="text-xs text-muted-foreground">
            그날까지 하고 끝나요. 비우면 계속해요.
          </p>
        </Field>
      )}
      {watch ? null : (
        <>
          <Field id="task-missed-policy" label="놓친 실행">
            <NativeSelect
              id="task-missed-policy"
              value={missedPolicy}
              onChange={(event) =>
                setMissedPolicy(event.target.value as MissedPolicy)
              }
            >
              <option value="RUN_ONCE">한 번만 실행</option>
              <option value="SKIP">건너뛰기</option>
            </NativeSelect>
          </Field>
          <Field id="task-notify" label="알림">
            <NativeSelect
              id="task-notify"
              value={notify}
              onChange={(event) =>
                setNotify(event.target.value as NotifyPolicy)
              }
            >
              <option value="ALWAYS">늘 알림</option>
              <option value="ON_FAILURE">실패만 알림</option>
              <option value="NEVER">알리지 않음</option>
            </NativeSelect>
          </Field>
          <Field id="task-model-tier" label="모델 단계">
            <NativeSelect
              id="task-model-tier"
              value={modelTier}
              onChange={(event) =>
                setModelTier(event.target.value as ModelTierCode | "")
              }
            >
              <option value="">기본값</option>
              {(Object.keys(MODEL_TIER_LABELS) as ModelTierCode[]).map(
                (code) => (
                  <option key={code} value={code}>
                    {tierLines[code] === undefined
                      ? MODEL_TIER_LABELS[code]
                      : `${MODEL_TIER_LABELS[code]} · ${tierLines[code]}`}
                  </option>
                ),
              )}
            </NativeSelect>
          </Field>
        </>
      )}
      <div>
        <Button
          type="submit"
          className="touch-area md:h-9"
          loading={saving}
          loadingText="저장하는 중"
        >
          저장
        </Button>
      </div>
    </form>
  );
}
