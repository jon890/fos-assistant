#!/usr/bin/env bun

import { existsSync, readFileSync } from "node:fs";
import { runCli, UsageError } from "../lib/cli.ts";
import { basename } from "node:path";
import {
  SUBMISSION_HTML_CONTRACTS,
  type SubmissionDocumentKind,
} from "./resume_html_contract.ts";

export type Check = {
  name: string;
  passed: boolean;
  detail: string;
};

export function inferDocumentKind(path: string): SubmissionDocumentKind {
  return basename(path) === "career-description.html"
    ? "career-description"
    : "resume";
}

export function checkResumeHtml(
  path: string,
  documentKind: SubmissionDocumentKind = inferDocumentKind(path),
) {
  const html = readFileSync(path, "utf8");
  const contract = SUBMISSION_HTML_CONTRACTS[documentKind];
  const pageBlocks = [
    ...html.matchAll(
      /(<main\b[^>]*class=["'][^"']*\bresume-page\b[^"']*["'][^>]*>)([\s\S]*?)<\/main>/gi,
    ),
  ];
  const pageTags = pageBlocks.map((match) => match[1]);
  const pageCount = pageTags.length;
  const pageNumberWidth = Math.max(2, String(pageCount).length);
  const hasSequentialPageLabels = pageTags.every((tag, index) => {
    const ordinal = String(index + 1).padStart(pageNumberWidth, "0");
    const total = String(pageCount).padStart(pageNumberWidth, "0");
    return new RegExp(`data-page=["']${ordinal} / ${total}["']`, "i").test(tag);
  });
  const everyPageHasText = pageBlocks.every(
    (match) =>
      match[2]
        .replace(/<[^>]+>/g, " ")
        .replace(/&(?:nbsp|#160);/gi, " ")
        .replace(/\s+/g, " ")
        .trim().length > 0,
  );
  const checks: Check[] = [
    {
      name: "한국어 문서 선언",
      passed: /<html[^>]+lang=["']ko["']/i.test(html),
      detail: 'html lang="ko"가 필요합니다.',
    },
    {
      name: "독립 실행 메타데이터",
      passed:
        /<meta[^>]+charset=["']?utf-8/i.test(html) &&
        /<meta[^>]+name=["']viewport["']/i.test(html),
      detail: "UTF-8 charset과 viewport가 필요합니다.",
    },
    {
      name: "A4 인쇄 규칙",
      passed:
        /@page\s*{[^}]*size\s*:\s*A4/is.test(html) &&
        /@media\s+print/i.test(html),
      detail: "@page size: A4와 @media print가 필요합니다.",
    },
    {
      name: "페이지 구조",
      passed: pageCount >= contract.minimumPageCount,
      detail: `${contract.label}에는 resume-page가 최소 ${contract.minimumPageCount}개 필요합니다. 현재 ${pageCount}개입니다.`,
    },
    {
      name: "페이지별 정보 위계",
      passed:
        /class=["'][^"']*\bresume-header\b[^"']*["']/i.test(html) &&
        pageTags[0]?.includes("resume-page--first") === true &&
        hasSequentialPageLabels,
      detail:
        "첫 페이지의 이름·역할 header와 실제 페이지 수에 맞는 순차 표지가 필요합니다.",
    },
    {
      name: "빈 페이지 없음",
      passed: pageCount > 0 && everyPageHasText,
      detail: "각 resume-page에는 제출 문서의 실제 텍스트가 있어야 합니다.",
    },
    {
      name: "필수 섹션",
      passed: contract.requiredSectionIds.every((id) =>
        new RegExp(`id=["']${id}["']`).test(html),
      ),
      detail: `${contract.label} 필수 id: ${contract.requiredSectionIds.join(", ")}`,
    },
    {
      name: "연락 수단",
      passed:
        /mailto:[^"']+@[^"']+/i.test(html) &&
        /https:\/\/github\.com\//i.test(html),
      detail: "이메일과 GitHub 링크가 필요합니다.",
    },
    {
      name: "외부 렌더 자산 없음",
      passed:
        !/<script[^>]+src=["']https?:/i.test(html) &&
        !/<link[^>]+href=["']https?:/i.test(html) &&
        !/url\(\s*["']?https?:/i.test(html),
      detail: "외부 스크립트, 스타일시트, 글꼴 URL에 의존하지 않아야 합니다.",
    },
    {
      name: "내부 근거 경로 비노출",
      passed: contract.internalLeakPatterns.every(
        (pattern) => !pattern.test(html),
      ),
      detail:
        "로컬 경로, 근거 저장소명, 내부 검토 토큰을 제출물에 포함하지 않습니다.",
    },
    {
      name: "인쇄 색상 보존",
      passed: /print-color-adjust\s*:\s*exact/i.test(html),
      detail: "인쇄 시 강조색이 유지되도록 print-color-adjust를 설정합니다.",
    },
  ];

  const failed = checks.filter((check) => !check.passed);
  return {
    passed: failed.length === 0,
    file: path,
    documentKind,
    checks,
    summary: {
      passed: checks.length - failed.length,
      failed: failed.length,
      total: checks.length,
    },
  };
}

export async function main(): Promise<never> {
  return runCli(
    {
      name: "check_resume_html.ts",
      summary:
        "제출 HTML 이 독립 실행, A4 인쇄와 대비 기준을 지키는지 검사한다.",
      positional: [{ name: "<제출 HTML>", description: "검사할 HTML 경로" }],
      options: {
        "--document-type": {
          value: true,
          description:
            "resume 또는 career-description. 주지 않으면 파일명으로 판정한다",
          pattern: /^(resume|career-description)$/,
        },
      },
    },
    ({ positional, options }) => {
      const path = positional[0];
      if (!existsSync(path))
        throw new UsageError(`제출 HTML 을 찾을 수 없습니다: ${path}`);
      const kind = options["--document-type"] as
        | SubmissionDocumentKind
        | undefined;
      return checkResumeHtml(path, kind);
    },
  );
}

if (import.meta.main) await main();
