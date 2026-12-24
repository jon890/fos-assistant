"use client";

import { Plus, X } from "lucide-react";
import { useMemo } from "react";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import { NativeSelect } from "@/components/ui/native-select";
import { profileLimit, timezoneOptions } from "@/lib/user-profile";
import type { ProfileFieldKey } from "@/lib/user-profile";
import type { AnniversaryDraft, ProfileDrafts } from "@/lib/user-profile-draft";

const MONTHS = Array.from({ length: 12 }, (_, index) => String(index + 1));
const DAYS = Array.from({ length: 31 }, (_, index) => String(index + 1));

type InputsProps<K extends ProfileFieldKey> = {
  field: K;
  draft: ProfileDrafts[K];
  onChange(next: ProfileDrafts[K]): void;
  limits?: Record<string, number>;
  /** 같은 화면에 양식이 둘 이상 있어도 `id` 가 겹치지 않게 붙인다. */
  idPrefix: string;
  disabled?: boolean;
};

/**
 * 사용자 프로필 칸 하나의 입력이다. 설정의 「내 프로필」 과 온보딩 단계가 같이 쓴다
 * (docs/features/memory/user-profile/design.md 의 「칸과 검사(PR1)」). 상한은 서버 `limits` 를 따르고, 지역에는 주소 칸을 두지 않는다.
 */
export function ProfileFieldInputs<K extends ProfileFieldKey>(
  props: InputsProps<K>,
) {
  const { field, idPrefix, limits, disabled } = props;
  const id = (name: string) => `${idPrefix}-${name}`;
  const set = (next: unknown) => props.onChange(next as ProfileDrafts[K]);

  if (field === "name") {
    return (
      <div className="flex flex-col gap-1.5">
        <Label htmlFor={id("name")}>부를 이름</Label>
        <Input
          id={id("name")}
          value={props.draft as string}
          disabled={disabled}
          placeholder="예: 지수"
          onChange={(event) => set(event.target.value)}
        />
        <p className="text-xs text-muted-foreground">
          {profileLimit(limits, "name")}자까지 쓸 수 있어요.
        </p>
      </div>
    );
  }
  if (field === "tone") {
    const tone = props.draft as ProfileDrafts["tone"];
    return (
      <div className="grid gap-3 sm:grid-cols-2">
        <div className="flex flex-col gap-1.5">
          <Label htmlFor={id("formality")}>높임</Label>
          <NativeSelect
            id={id("formality")}
            value={tone.formality}
            disabled={disabled}
            onChange={(event) =>
              set({ ...tone, formality: event.target.value })
            }
          >
            <option value="">정하지 않음</option>
            <option value="POLITE">존댓말</option>
            <option value="CASUAL">반말</option>
          </NativeSelect>
        </div>
        <div className="flex flex-col gap-1.5">
          <Label htmlFor={id("length")}>길이</Label>
          <NativeSelect
            id={id("length")}
            value={tone.length}
            disabled={disabled}
            onChange={(event) => set({ ...tone, length: event.target.value })}
          >
            <option value="">정하지 않음</option>
            <option value="SHORT">짧게</option>
            <option value="DETAILED">자세히</option>
          </NativeSelect>
        </div>
      </div>
    );
  }
  if (field === "place") {
    return (
      <PlaceInputs
        draft={props.draft as ProfileDrafts["place"]}
        onChange={set}
        id={id}
        regionMax={profileLimit(limits, "region")}
        disabled={disabled}
      />
    );
  }
  if (field === "dates") {
    return (
      <DatesInputs
        draft={props.draft as ProfileDrafts["dates"]}
        onChange={set}
        id={id}
        maxCount={profileLimit(limits, "anniversaries")}
        disabled={disabled}
      />
    );
  }
  const work = props.draft as ProfileDrafts["work"];
  return (
    <div className="grid gap-3 sm:grid-cols-2">
      <div className="flex flex-col gap-1.5">
        <Label htmlFor={id("job")}>직업</Label>
        <Input
          id={id("job")}
          value={work.job}
          disabled={disabled}
          placeholder="예: 백엔드 개발자"
          onChange={(event) => set({ ...work, job: event.target.value })}
        />
      </div>
      <div className="flex flex-col gap-1.5">
        <Label htmlFor={id("company")}>회사</Label>
        <Input
          id={id("company")}
          value={work.company}
          disabled={disabled}
          onChange={(event) => set({ ...work, company: event.target.value })}
        />
      </div>
    </div>
  );
}

function PlaceInputs({
  draft,
  onChange,
  id,
  regionMax,
  disabled,
}: {
  draft: ProfileDrafts["place"];
  onChange(next: ProfileDrafts["place"]): void;
  id(name: string): string;
  regionMax: number;
  disabled?: boolean;
}) {
  const zones = useMemo(() => {
    const all = timezoneOptions();
    return draft.timezone && !all.includes(draft.timezone)
      ? [draft.timezone, ...all]
      : all;
  }, [draft.timezone]);
  return (
    <div className="grid gap-3 sm:grid-cols-2">
      <div className="flex flex-col gap-1.5">
        <Label htmlFor={id("region")}>사는 지역</Label>
        <Input
          id={id("region")}
          value={draft.region}
          disabled={disabled}
          placeholder="예: 서울 마포구"
          onChange={(event) =>
            onChange({ ...draft, region: event.target.value })
          }
        />
        <p className="text-xs text-muted-foreground">
          시와 구 정도까지만 적어요. {regionMax}자까지 쓸 수 있어요.
        </p>
      </div>
      <div className="flex flex-col gap-1.5">
        <Label htmlFor={id("timezone")}>시간대</Label>
        <NativeSelect
          id={id("timezone")}
          value={draft.timezone}
          disabled={disabled}
          onChange={(event) =>
            onChange({ ...draft, timezone: event.target.value })
          }
        >
          <option value="">정하지 않음</option>
          {zones.map((zone) => (
            <option key={zone} value={zone}>
              {zone}
            </option>
          ))}
        </NativeSelect>
        <p className="text-xs text-muted-foreground">
          비서가 참고만 해요. 예약 작업 시각은 한국 시간이에요.
        </p>
      </div>
    </div>
  );
}

function MonthDaySelects({
  month,
  day,
  onChange,
  id,
  label,
  disabled,
}: {
  month: string;
  day: string;
  onChange(next: { month: string; day: string }): void;
  id: string;
  label: string;
  disabled?: boolean;
}) {
  return (
    <div className="flex gap-2">
      <NativeSelect
        id={`${id}-month`}
        aria-label={`${label} 달`}
        value={month}
        disabled={disabled}
        className="w-24"
        onChange={(event) => onChange({ month: event.target.value, day })}
      >
        <option value="">달</option>
        {MONTHS.map((value) => (
          <option key={value} value={value}>
            {value}월
          </option>
        ))}
      </NativeSelect>
      <NativeSelect
        id={`${id}-day`}
        aria-label={`${label} 날`}
        value={day}
        disabled={disabled}
        className="w-24"
        onChange={(event) => onChange({ month, day: event.target.value })}
      >
        <option value="">날</option>
        {DAYS.map((value) => (
          <option key={value} value={value}>
            {value}일
          </option>
        ))}
      </NativeSelect>
    </div>
  );
}

function DatesInputs({
  draft,
  onChange,
  id,
  maxCount,
  disabled,
}: {
  draft: ProfileDrafts["dates"];
  onChange(next: ProfileDrafts["dates"]): void;
  id(name: string): string;
  maxCount: number;
  disabled?: boolean;
}) {
  const setItem = (index: number, next: AnniversaryDraft) =>
    onChange({
      ...draft,
      anniversaries: draft.anniversaries.map((item, at) =>
        at === index ? next : item,
      ),
    });
  return (
    <div className="flex flex-col gap-3">
      <div className="flex flex-col gap-1.5">
        <Label htmlFor={id("birthday-month")}>생일</Label>
        <MonthDaySelects
          id={id("birthday")}
          label="생일"
          month={draft.month}
          day={draft.day}
          disabled={disabled}
          onChange={(next) => onChange({ ...draft, ...next })}
        />
      </div>
      <fieldset className="flex flex-col gap-2">
        <legend className="mb-1.5 text-sm font-medium">기념일</legend>
        {draft.anniversaries.length === 0 ? (
          <p className="text-sm text-muted-foreground">아직 기념일이 없어요.</p>
        ) : null}
        <ul className="flex flex-col gap-2">
          {draft.anniversaries.map((item, index) => (
            <li
              key={index}
              className="flex flex-wrap items-center gap-x-2 gap-y-3"
            >
              <Input
                aria-label={`기념일 ${index + 1} 이름`}
                value={item.name}
                disabled={disabled}
                placeholder="예: 결혼기념일"
                className="w-40"
                onChange={(event) =>
                  setItem(index, { ...item, name: event.target.value })
                }
              />
              <MonthDaySelects
                id={id(`anniversary-${index}`)}
                label={`기념일 ${index + 1}`}
                month={item.month}
                day={item.day}
                disabled={disabled}
                onChange={(next) => setItem(index, { ...item, ...next })}
              />
              <Input
                aria-label={`기념일 ${index + 1} 연도`}
                inputMode="numeric"
                value={item.year}
                disabled={disabled}
                placeholder="연도(선택)"
                className="w-28"
                onChange={(event) =>
                  setItem(index, {
                    ...item,
                    year: event.target.value.replace(/\D/g, ""),
                  })
                }
              />
              <Button
                type="button"
                variant="ghost"
                size="icon-sm"
                aria-label={`기념일 ${index + 1} 빼기`}
                disabled={disabled}
                onClick={() =>
                  onChange({
                    ...draft,
                    anniversaries: draft.anniversaries.filter(
                      (_, at) => at !== index,
                    ),
                  })
                }
              >
                <X />
              </Button>
            </li>
          ))}
        </ul>
        <div>
          <Button
            type="button"
            variant="outline"
            size="sm"
            disabled={disabled || draft.anniversaries.length >= maxCount}
            onClick={() =>
              onChange({
                ...draft,
                anniversaries: [
                  ...draft.anniversaries,
                  { name: "", month: "", day: "", year: "" },
                ],
              })
            }
          >
            <Plus />
            기념일 더하기
          </Button>
        </div>
      </fieldset>
    </div>
  );
}
