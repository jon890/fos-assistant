import assert from "node:assert/strict";
import { test } from "node:test";
import {
  fieldPill,
  reportFieldCountText,
  reportLinks,
  reportPending,
  safeSubtaskSteps,
  safeWorkReport,
  stepText,
  workElapsedText,
} from "../../src/lib/work-report.ts";

/** 일 카드 결과 보기의 값과 셈을 본다(docs/features/agent/multi-task-card/spec.md 의 REQ11, REQ12, DECISION47~DECISION56). */

/** 스펙 REQ11 의 LinkedIn 예시 보고다. */
const LINKEDIN = {
  kind: "profile",
  basis: "기준 원고",
  summary:
    "헤드라인을 원고대로 바꿨어요. 소개는 저장 직전에서 멈췄고, NHN 경력은 아직이에요",
  fields: [
    {
      name: "헤드라인",
      before: "백엔드 개발자",
      after: "8년차 자바 백엔드 개발자",
      state: "applied",
      waitLabel: null,
      sensitive: false,
    },
    {
      name: "소개",
      before: null,
      after: null,
      state: "waiting",
      waitLabel: "저장 기다림",
      sensitive: false,
    },
    {
      name: "NHN 경력",
      before: null,
      after: null,
      state: "not_yet",
      waitLabel: null,
      sensitive: false,
    },
  ],
  nextAction: {
    label: "소개 저장하러 가기",
    url: "https://www.linkedin.example/in/me/edit",
  },
  view: { site: "LinkedIn", url: "https://www.linkedin.example/in/me" },
};

test("보고를 읽어 칸 셈을 「3칸 가운데 1칸 반영」 으로 내고, 칸이 없는 보고는 셈이 없다", () => {
  const report = safeWorkReport(LINKEDIN);
  assert.ok(report);
  assert.equal(report.kind, "profile");
  assert.equal(reportFieldCountText(report), "3칸 가운데 1칸 반영");
  assert.equal(reportPending(report), true);

  const research = safeWorkReport({
    kind: "research",
    summary: "비교표를 정리했어요",
    fields: [],
  });
  assert.ok(research);
  assert.equal(reportFieldCountText(research), null);
  assert.equal(reportPending(research), false);
});

test("알약은 반영함이 초록, 기다림이 노랑과 맡은 에이전트의 글(없으면 「기다림」), 아직이 회색이다", () => {
  assert.deepEqual(fieldPill({ state: "applied", waitLabel: null }), {
    text: "반영함",
    variant: "success",
  });
  assert.deepEqual(fieldPill({ state: "waiting", waitLabel: "결제 기다림" }), {
    text: "결제 기다림",
    variant: "warning",
  });
  assert.deepEqual(fieldPill({ state: "waiting", waitLabel: null }), {
    text: "기다림",
    variant: "warning",
  });
  assert.deepEqual(fieldPill({ state: "not_yet", waitLabel: null }), {
    text: "아직",
    variant: "outline",
  });
});

test("모르는 일 종류는 기본 아이콘(null)이고, 가린 칸은 값이 와도 버린다", () => {
  const report = safeWorkReport({
    ...LINKEDIN,
    kind: "linkedin",
    fields: [
      {
        name: "연락처 이메일",
        before: "a@b.c",
        after: "d@e.f",
        state: "applied",
        sensitive: true,
      },
    ],
  });
  assert.ok(report);
  assert.equal(report.kind, null);
  assert.deepEqual(report.fields[0], {
    name: "연락처 이메일",
    before: null,
    after: null,
    state: "applied",
    waitLabel: null,
    sensitive: true,
    stage: null,
  });
});

test("단추는 다음 할 일과 「<사이트>에서 보기」 이고 https 가 아닌 주소의 단추는 없다", () => {
  const report = safeWorkReport(LINKEDIN);
  assert.ok(report);
  assert.deepEqual(reportLinks(report), [
    {
      key: "next",
      text: "소개 저장하러 가기",
      url: "https://www.linkedin.example/in/me/edit",
    },
    {
      key: "view",
      text: "LinkedIn에서 보기",
      url: "https://www.linkedin.example/in/me",
    },
  ]);

  const unsafe = safeWorkReport({
    ...LINKEDIN,
    nextAction: { label: "열기", url: "javascript:alert(1)" },
    view: { site: null, url: "http://plain.example" },
  });
  assert.ok(unsafe);
  assert.deepEqual(reportLinks(unsafe), []);
  const noSite = safeWorkReport({
    ...LINKEDIN,
    nextAction: null,
    view: { site: null, url: "https://site.example" },
  });
  assert.ok(noSite);
  assert.deepEqual(reportLinks(noSite), [
    { key: "view", text: "사이트에서 보기", url: "https://site.example" },
  ]);
});

test("모양이 틀린 보고는 null 이라 그 줄은 보고 없는 줄로 보인다", () => {
  assert.equal(safeWorkReport(null), null);
  assert.equal(safeWorkReport({ summary: "칸 목록 없음" }), null);
  assert.equal(
    safeWorkReport({ fields: [{ name: "헤드라인", state: "done" }] }),
    null,
  );
  assert.equal(
    safeWorkReport({ fields: [{ name: " ", state: "applied" }] }),
    null,
  );
});

test("일 카드의 지난 시간은 「방금 맡김」, 「N분째」, 「N시간 M분째」 다", () => {
  const start = "2026-12-06T00:00:00Z";
  const at = (seconds: number) => Date.parse(start) + seconds * 1000;
  assert.equal(workElapsedText(start, at(59)), "방금 맡김");
  assert.equal(workElapsedText(start, at(60)), "1분째");
  assert.equal(workElapsedText(start, at(59 * 60 + 59)), "59분째");
  assert.equal(workElapsedText(start, at(60 * 60)), "1시간 0분째");
  assert.equal(workElapsedText(start, at(125 * 60)), "2시간 5분째");
  assert.equal(workElapsedText("어제", at(0)), null);
});

test("작업 과정 줄은 맡은 에이전트가 적은 목적, 없으면 지금 도구 문구이고, 모양이 틀린 줄은 버린다", () => {
  const read = safeSubtaskSteps({
    steps: [
      {
        toolName: "browser_page_click",
        connector: null,
        purpose: "소개 수정 창 열기",
        detail: null,
        failed: false,
        blocked: false,
      },
      {
        toolName: "web_search",
        connector: null,
        purpose: null,
        detail: "제철 과일",
        failed: true,
        blocked: false,
      },
      { purpose: "이름 없는 줄" },
    ],
    truncated: true,
  });
  assert.ok(read);
  assert.equal(read.truncated, true);
  assert.equal(read.steps.length, 2);
  assert.equal(stepText(read.steps[0]), "소개 수정 창 열기");
  assert.notEqual(stepText(read.steps[1]), "");
  assert.notEqual(stepText(read.steps[1]), "web_search");
  assert.equal(read.steps[1].failed, true);
  assert.equal(safeSubtaskSteps({ truncated: false }), null);
});
