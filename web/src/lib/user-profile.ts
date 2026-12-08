import type { components } from "@/lib/contracts/generated/control-plane";
import { SERVICE_TIME_ZONE } from "../../packages/shared/src/lib/service-time.ts";

/**
 * 사용자 프로필 화면의 계약 타입과 호출 도우미다(docs/features/memory/user-profile/design.md 의 「화면 API(PR1, 기억 목록 칸은 PR2)」, 「화면(PR3)」).
 * Hermes 의 profile 과 다르다. 코드 이름은 늘 `user_profile` 이다.
 */
export type UserProfileView = components["schemas"]["UserProfileView"];
export type UserProfilePatch = components["schemas"]["UserProfilePatch"];
export type UserProfileFieldState =
  components["schemas"]["UserProfileFieldState"];
export type UserProfileTone = NonNullable<
  components["schemas"]["UserProfileTone"]
>;
export type UserProfilePlace = NonNullable<
  components["schemas"]["UserProfilePlace"]
>;
export type UserProfileDates = NonNullable<
  components["schemas"]["UserProfileDates"]
>;
export type UserProfileAnniversary =
  components["schemas"]["UserProfileAnniversary"];
export type UserProfileWork = NonNullable<
  components["schemas"]["UserProfileWork"]
>;
export type OnboardingView = components["schemas"]["OnboardingView"];

/** 칸 키다. 온보딩 단계도 같은 다섯 키이고 이 순서다(서버 `OnboardingSteps`). */
export const PROFILE_FIELDS = [
  "name",
  "tone",
  "place",
  "dates",
  "work",
] as const;
export type ProfileFieldKey = (typeof PROFILE_FIELDS)[number];

export function isProfileField(value: unknown): value is ProfileFieldKey {
  return (PROFILE_FIELDS as readonly unknown[]).includes(value);
}

/** 칸의 화면 이름이다. 기억 화면 표시("호칭은 프로필로 옮기는 중")도 이 이름을 쓴다. */
export const PROFILE_FIELD_LABELS: Record<ProfileFieldKey, string> = {
  name: "부를 이름",
  tone: "말투",
  place: "지역과 시간대",
  dates: "생일과 기념일",
  work: "직업과 회사",
};

/** 기억 화면 표시에 쓰는 짧은 이름이다. 조사 "은/는" 은 받침에 맞춘다. */
export const PROFILE_FIELD_TOPICS: Record<ProfileFieldKey, string> = {
  name: "호칭은",
  tone: "말투는",
  place: "지역과 시간대는",
  dates: "생일과 기념일은",
  work: "직업과 회사는",
};

/** 온보딩 단계의 질문이다(스펙 REQ2 의 "어떻게 불러드릴까요?"). 비서가 사용자에게 하는 말이라 높임을 쓴다. */
export const ONBOARDING_QUESTIONS: Record<ProfileFieldKey, string> = {
  name: "어떻게 불러드릴까요?",
  tone: "어떤 말투가 편하세요?",
  place: "어디에 사세요?",
  dates: "생일과 기념일을 알려 주시겠어요?",
  work: "어떤 일을 하세요?",
};

/** 지금 칸의 값이 있는지다. 빈 칸은 `EMPTY` 이고 값이 없다. */
export function fieldState(
  view: UserProfileView,
  field: ProfileFieldKey,
): UserProfileFieldState {
  return view[field].state;
}

const REASON_TEXT: Record<string, string> = {
  NAME_TOO_LONG: "부를 이름은 {name}자까지 쓸 수 있어요.",
  NAME_LINE_BREAK: "부를 이름에는 줄바꿈을 넣을 수 없어요.",
  REGION_TOO_LONG: "지역은 {region}자까지 쓸 수 있어요.",
  TIMEZONE_UNKNOWN: "목록에 있는 시간대를 골라 주세요.",
  DATE_INVALID: "없는 날짜예요. 달과 날을 다시 확인해 주세요.",
  ANNIVERSARY_LIMIT: "기념일은 {anniversaries}개까지 둘 수 있어요.",
  ANNIVERSARY_NAME_EMPTY: "기념일 이름을 적어 주세요.",
  ANNIVERSARY_NAME_TOO_LONG:
    "기념일 이름은 {anniversaryName}자까지 쓸 수 있어요.",
  ANNIVERSARY_NAME_DUPLICATE: "같은 이름의 기념일이 이미 있어요.",
  YEAR_INVALID: "연도는 1900년부터 올해까지 쓸 수 있어요.",
  JOB_TOO_LONG: "직업은 {job}자까지 쓸 수 있어요.",
  COMPANY_TOO_LONG: "회사는 {company}자까지 쓸 수 있어요.",
};

const DEFAULT_LIMITS: Record<string, number> = {
  name: 20,
  region: 30,
  anniversaryName: 15,
  anniversaries: 10,
  job: 40,
  company: 40,
};

/** 칸 상한이다. 서버가 낸 `limits` 가 있으면 그 값을 쓰고, 없으면 설계의 값이다. */
export function profileLimit(
  limits: Record<string, number> | undefined,
  key: keyof typeof DEFAULT_LIMITS,
): number {
  return limits?.[key] ?? DEFAULT_LIMITS[key];
}

type ErrorPayload = { code?: string; message?: string; reason?: string };

/**
 * 저장 실패를 사용자에게 보일 문장으로 바꾼다. 검사 실패(`VALIDATION_FAILED`)는 `reason` 의 `<칸 키>:<까닭>` 으로 까닭을 말한다
 * (스펙 REQ4 의 "저장할 때 화면이 까닭을 보이며 거절한다").
 */
export function profileErrorText(
  payload: ErrorPayload | null | undefined,
  limits?: Record<string, number>,
): string {
  if (payload?.code === "PROFILE_NOT_READY")
    return "아직 프로필을 고칠 수 없어요. 기억을 정리한 뒤에 다시 열어 주세요.";
  if (payload?.code === "PROFILE_FIELD_EMPTY")
    return "확인할 값이 없어요. 값을 적어 저장해 주세요.";
  const cause = payload?.reason?.split(":")[1];
  const text = cause ? REASON_TEXT[cause] : undefined;
  if (payload?.code === "VALIDATION_FAILED" && text)
    return text.replace(/\{(\w+)\}/g, (_, key: string) =>
      String(profileLimit(limits, key)),
    );
  if (payload?.code === "VALIDATION_FAILED")
    return "값을 저장하지 못했어요. 입력한 값을 다시 확인해 주세요.";
  return "저장하지 못했어요. 잠시 뒤 다시 시도해 주세요.";
}

/** 실패 응답의 본문을 읽어 문장으로 바꾼다. */
export async function profileErrorOf(
  response: Response,
  limits?: Record<string, number>,
): Promise<string> {
  const payload = (await response.json().catch(() => null)) as ErrorPayload;
  return profileErrorText(payload, limits);
}

/** 시간대 고르기의 기본 목록이다. 브라우저가 아는 모든 IANA 이름을 쓰고, 모르면 서비스 시간대와 흔한 몇 개만 둔다. */
export function timezoneOptions(): string[] {
  const fallback = [
    SERVICE_TIME_ZONE,
    "Asia/Tokyo",
    "America/New_York",
    "America/Los_Angeles",
    "Europe/London",
  ];
  try {
    const all = Intl.supportedValuesOf?.("timeZone");
    return all && all.length > 0 ? all : fallback;
  } catch {
    return fallback;
  }
}

/** "3월 2일" 처럼 달과 날을 적는다. */
export function monthDayText(value: { month: number; day: number }): string {
  return `${value.month}월 ${value.day}일`;
}

export function fetchUserProfile(): Promise<Response> {
  return fetch("/api/me/profile", { cache: "no-store" });
}

/** 본문에 있는 칸만 바꾼다. 칸에 `null` 을 주면 비운다. */
export function changeUserProfile(patch: UserProfilePatch): Promise<Response> {
  return fetch("/api/me/profile", {
    method: "PATCH",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify(patch),
  });
}

/** 확인 전 칸을 그 값으로 확인한다. */
export function confirmUserProfileField(
  field: ProfileFieldKey,
): Promise<Response> {
  return fetch(`/api/me/profile/${encodeURIComponent(field)}/confirm`, {
    method: "POST",
  });
}

/**
 * 이 탭에서 접속을 이미 셌는지 적는 `sessionStorage` 키다. 같은 탭의 새로 고침은 표시가 남아 다시 세지 않는다
 * (스펙 DECISION24). 로그아웃하면 지운다.
 */
export const ONBOARDING_VISIT_KEY = "fos.onboarding.visited";

/** 접속 한 번에 한 번 부른다. `autoOpen` 이 참이면 서버가 띄운 횟수를 올린다. */
export function visitOnboarding(): Promise<Response> {
  return fetch("/api/me/onboarding/visit", { method: "POST" });
}

/** 횟수를 올리지 않고 지금 진행을 읽는다. 띠가 쓴다. */
export function readOnboarding(): Promise<Response> {
  return fetch("/api/me/onboarding", { cache: "no-store" });
}

export function finishOnboardingStep(
  step: ProfileFieldKey,
  result: "DONE" | "SKIPPED",
): Promise<Response> {
  return fetch(`/api/me/onboarding/steps/${encodeURIComponent(step)}`, {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify({ result }),
  });
}

/** 응답의 남은 단계에서 아는 키만 순서대로 고른다. */
export function remainingSteps(view: OnboardingView): ProfileFieldKey[] {
  return PROFILE_FIELDS.filter((key) => view.remaining.includes(key));
}

/** 기억 목록 항목의 `profileMoving` 이다. */
export type ProfileMoving = { fields: readonly string[]; whole: boolean };
/** 기억 줄에 다는 표시 하나다. `field` 가 있으면 「내 프로필」 의 그 칸 확인으로 가는 링크다. */
export type ProfileMovingMark = { text: string; field?: ProfileFieldKey };

/**
 * 프로필로 옮기는 중인 기억의 표시다(docs/features/memory/user-profile/design.md 의 「기억 화면 표시(PR2 서버, PR3 화면)」).
 * 칸 내용뿐이거나 다시 나누기 전이면 표시 하나, 다른 내용이 남으면 칸마다 하나, 나누지 못했으면 링크 없는 표시 하나다.
 */
export function profileMovingMarks(
  moving: ProfileMoving | null | undefined,
): ProfileMovingMark[] {
  if (!moving) return [];
  const fields = PROFILE_FIELDS.filter((key) => moving.fields.includes(key));
  if (moving.whole && fields.length === 0)
    return [
      { text: "프로필로 옮기지 못해 비서에게 넣지 않음, 고치면 다시 나눔" },
    ];
  if (moving.whole)
    return [
      { text: "프로필로 옮기는 중, 비서에게 넣지 않음", field: fields[0] },
    ];
  return fields.map((field) => ({
    text: `${PROFILE_FIELD_TOPICS[field]} 프로필로 옮기는 중`,
    field,
  }));
}

/** 표시가 가리키는 「내 프로필」 의 확인 주소다. */
export function profileConfirmHref(field: ProfileFieldKey): string {
  return `/settings/profile?confirm=${field}`;
}
