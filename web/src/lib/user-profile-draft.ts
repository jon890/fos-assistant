import type {
  ProfileFieldKey,
  UserProfilePatch,
  UserProfileView,
} from "./user-profile.ts";

/**
 * 칸 하나의 입력 상태다. 입력 칸은 글이라 숫자도 글로 들고, 저장할 때 `patchOf` 가 계약 모양으로 바꾼다.
 * 모든 입력이 비면 그 칸을 비우는 `null` 이 된다(스펙 REQ9 의 "칸을 지우면 그 칸이 빈다").
 */
export type AnniversaryDraft = {
  name: string;
  month: string;
  day: string;
  year: string;
};
export type ProfileDrafts = {
  name: string;
  tone: { formality: string; length: string };
  place: { region: string; timezone: string };
  dates: { month: string; day: string; anniversaries: AnniversaryDraft[] };
  work: { job: string; company: string };
};

const text = (value: number | null | undefined) =>
  value === null || value === undefined ? "" : String(value);

/** 서버 값으로 입력 상태를 만든다. 빈 칸은 빈 입력이다. */
export function draftOf<K extends ProfileFieldKey>(
  view: UserProfileView,
  field: K,
): ProfileDrafts[K] {
  const drafts: ProfileDrafts = {
    name: view.name.value ?? "",
    tone: {
      formality: view.tone.value?.formality ?? "",
      length: view.tone.value?.length ?? "",
    },
    place: {
      region: view.place.value?.region ?? "",
      timezone: view.place.value?.timezone ?? "",
    },
    dates: {
      month: text(view.dates.value?.birthday?.month),
      day: text(view.dates.value?.birthday?.day),
      anniversaries: (view.dates.value?.anniversaries ?? []).map((item) => ({
        name: item.name,
        month: String(item.month),
        day: String(item.day),
        year: text(item.year),
      })),
    },
    work: {
      job: view.work.value?.job ?? "",
      company: view.work.value?.company ?? "",
    },
  };
  return drafts[field];
}

const orNull = (value: string) => (value.trim() === "" ? null : value.trim());
const numberOrNull = (value: string) =>
  value.trim() === "" ? null : Number(value);

/** 이름이 빈 기념일 줄은 사용자가 더하다 만 줄이라 뺀다. 날짜만 적고 이름을 비운 줄은 서버가 까닭과 함께 거절한다. */
function filledAnniversaries(items: readonly AnniversaryDraft[]) {
  return items
    .filter((item) => [item.name, item.month, item.day].some((v) => v.trim()))
    .map((item) => ({
      name: item.name.trim(),
      month: Number(item.month),
      day: Number(item.day),
      year: numberOrNull(item.year),
    }));
}

/** 입력 상태를 `PATCH` 본문 하나로 바꾼다. 모든 입력이 비면 그 칸에 `null` 을 넣어 비운다. */
export function patchOf<K extends ProfileFieldKey>(
  field: K,
  draft: ProfileDrafts[K],
): UserProfilePatch {
  switch (field) {
    case "name":
      return { name: orNull(draft as string) };
    case "tone": {
      const { formality, length } = draft as ProfileDrafts["tone"];
      if (!formality && !length) return { tone: null };
      return {
        tone: {
          formality: (formality || null) as "POLITE" | "CASUAL" | null,
          length: (length || null) as "SHORT" | "DETAILED" | null,
        },
      };
    }
    case "place": {
      const { region, timezone } = draft as ProfileDrafts["place"];
      if (!orNull(region) && !orNull(timezone)) return { place: null };
      return { place: { region: orNull(region), timezone: orNull(timezone) } };
    }
    case "dates": {
      const { month, day, anniversaries } = draft as ProfileDrafts["dates"];
      const birthday =
        month.trim() || day.trim()
          ? { month: Number(month), day: Number(day) }
          : null;
      const items = filledAnniversaries(anniversaries);
      if (birthday === null && items.length === 0) return { dates: null };
      return { dates: { birthday, anniversaries: items } };
    }
    case "work": {
      const { job, company } = draft as ProfileDrafts["work"];
      if (!orNull(job) && !orNull(company)) return { work: null };
      return { work: { job: orNull(job), company: orNull(company) } };
    }
  }
  return {};
}

/** 입력이 서버 값과 다른지다. 같으면 저장 대신 확인(`confirm`)을 부른다. */
export function draftChanged<K extends ProfileFieldKey>(
  view: UserProfileView,
  field: K,
  draft: ProfileDrafts[K],
): boolean {
  return (
    JSON.stringify(patchOf(field, draft)) !==
    JSON.stringify(patchOf(field, draftOf(view, field)))
  );
}

/** 칸의 값을 한 줄로 적는다. 온보딩과 확인 안내가 쓴다. 빈 칸은 빈 글이다. */
export function valueSummary(
  view: UserProfileView,
  field: ProfileFieldKey,
): string {
  switch (field) {
    case "name":
      return view.name.value ?? "";
    case "tone": {
      const tone = view.tone.value;
      return [
        tone?.formality === "CASUAL"
          ? "반말"
          : tone?.formality === "POLITE"
            ? "존댓말"
            : null,
        tone?.length === "SHORT"
          ? "짧게"
          : tone?.length === "DETAILED"
            ? "자세히"
            : null,
      ]
        .filter(Boolean)
        .join(", ");
    }
    case "place":
      return [view.place.value?.region, view.place.value?.timezone]
        .filter(Boolean)
        .join(", ");
    case "dates": {
      const dates = view.dates.value;
      const birthday = dates?.birthday
        ? `생일 ${dates.birthday.month}월 ${dates.birthday.day}일`
        : null;
      return [
        birthday,
        ...(dates?.anniversaries ?? []).map(
          (item) => `${item.name} ${item.month}월 ${item.day}일`,
        ),
      ]
        .filter(Boolean)
        .join(", ");
    }
    case "work":
      return [view.work.value?.job, view.work.value?.company]
        .filter(Boolean)
        .join(", ");
  }
  return "";
}
