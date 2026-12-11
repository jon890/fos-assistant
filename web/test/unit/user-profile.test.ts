import assert from "node:assert/strict";
import test from "node:test";
import {
  ONBOARDING_QUESTIONS,
  profileErrorText,
  profileMovingMarks,
  remainingSteps,
} from "../../src/lib/user-profile.ts";
import {
  draftChanged,
  draftOf,
  patchOf,
} from "../../src/lib/user-profile-draft.ts";

const EMPTY = { value: null, state: "EMPTY" } as const;

function view(overrides: Record<string, unknown> = {}) {
  return {
    active: true,
    name: EMPTY,
    tone: EMPTY,
    place: EMPTY,
    dates: EMPTY,
    work: EMPTY,
    limits: {
      name: 20,
      region: 30,
      anniversaryName: 15,
      anniversaries: 10,
      job: 40,
      company: 40,
    },
    ...overrides,
  } as Parameters<typeof draftOf>[0];
}

test("검사 실패는 reason 의 까닭과 서버 상한으로 문장을 만든다", () => {
  assert.equal(
    profileErrorText(
      { code: "VALIDATION_FAILED", reason: "name:NAME_TOO_LONG" },
      { name: 20 },
    ),
    "부를 이름은 20자까지 쓸 수 있어요.",
  );
  assert.equal(
    profileErrorText({
      code: "VALIDATION_FAILED",
      reason: "dates:DATE_INVALID",
    }),
    "없는 날짜예요. 달과 날을 다시 확인해 주세요.",
  );
});

test("모르는 까닭과 다른 오류는 할 일만 알리고 내부 코드를 보이지 않는다", () => {
  const unknown = profileErrorText({
    code: "VALIDATION_FAILED",
    reason: "name:NEW_CAUSE",
  });
  assert.doesNotMatch(unknown, /NEW_CAUSE|VALIDATION/);
  assert.match(
    profileErrorText({ code: "PROFILE_NOT_READY" }),
    /아직 프로필을 고칠 수 없어요/,
  );
  assert.match(profileErrorText(null), /잠시 뒤 다시 시도해 주세요/);
});

test("모든 입력을 비우면 그 칸을 비우는 null 을 보낸다", () => {
  assert.deepEqual(patchOf("name", "  "), { name: null });
  assert.deepEqual(patchOf("tone", { formality: "", length: "" }), {
    tone: null,
  });
  assert.deepEqual(patchOf("place", { region: "", timezone: "" }), {
    place: null,
  });
  assert.deepEqual(
    patchOf("dates", { month: "", day: "", anniversaries: [] }),
    { dates: null },
  );
  assert.deepEqual(patchOf("work", { job: " ", company: "" }), { work: null });
});

test("입력 글을 계약 모양으로 바꾸고 더하다 만 기념일 줄은 뺀다", () => {
  assert.deepEqual(patchOf("tone", { formality: "CASUAL", length: "" }), {
    tone: { formality: "CASUAL", length: null },
  });
  assert.deepEqual(
    patchOf("dates", {
      month: "3",
      day: "2",
      anniversaries: [
        { name: "결혼기념일", month: "5", day: "20", year: "2015" },
        { name: "", month: "", day: "", year: "" },
      ],
    }),
    {
      dates: {
        birthday: { month: 3, day: 2 },
        anniversaries: [{ name: "결혼기념일", month: 5, day: 20, year: 2015 }],
      },
    },
  );
});

test("서버 값과 같은 입력은 바뀌지 않은 것으로 본다", () => {
  const current = view({
    name: { value: "지수", state: "PENDING" },
    dates: {
      value: { birthday: { month: 3, day: 2 }, anniversaries: [] },
      state: "CONFIRMED",
    },
  });
  assert.equal(draftChanged(current, "name", draftOf(current, "name")), false);
  assert.equal(draftChanged(current, "name", "하늘"), true);
  assert.equal(
    draftChanged(current, "dates", draftOf(current, "dates")),
    false,
  );
});

test("온보딩 남은 단계는 아는 키만 칸 순서대로 고르고 호칭 단계는 어떻게 부를지 묻는다", () => {
  assert.deepEqual(
    remainingSteps({
      active: true,
      remaining: ["work", "name", "unknown"],
      autoOpen: true,
      banner: false,
    }),
    ["name", "work"],
  );
  assert.equal(ONBOARDING_QUESTIONS.name, "어떻게 불러드릴까요?");
});

test("기억 화면 표시: 칸 내용뿐이면 하나, 남는 내용이 있으면 칸마다, 나누지 못했으면 링크 없는 하나", () => {
  assert.deepEqual(profileMovingMarks({ fields: ["name"], whole: true }), [
    {
      text: "프로필로 옮기는 중, 비서에게 넣지 않음",
      href: "/settings/profile?confirm=name",
    },
  ]);
  assert.deepEqual(
    profileMovingMarks({ fields: ["work", "name"], whole: false }),
    [
      {
        text: "호칭은 프로필로 옮기는 중",
        href: "/settings/profile?confirm=name",
      },
      {
        text: "직업과 회사는 프로필로 옮기는 중",
        href: "/settings/profile?confirm=work",
      },
    ],
  );
  assert.deepEqual(profileMovingMarks({ fields: [], whole: true }), [
    { text: "프로필로 옮기지 못해 비서에게 넣지 않음, 고치면 다시 나눔" },
  ]);
  assert.deepEqual(profileMovingMarks(null), []);
});

test("칸 내용뿐인 기억이 칸 여럿을 담으면 한 칸이 아니라 내 프로필 전체로 보낸다", () => {
  assert.deepEqual(
    profileMovingMarks({ fields: ["work", "name"], whole: true }),
    [
      {
        text: "프로필로 옮기는 중, 비서에게 넣지 않음",
        href: "/settings/profile",
      },
    ],
  );
});
