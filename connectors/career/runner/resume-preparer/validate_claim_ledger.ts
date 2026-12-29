#!/usr/bin/env bun

import { existsSync, readFileSync, realpathSync } from "node:fs";
import { dirname, isAbsolute, resolve } from "node:path";
import { artifactTextSha256 } from "./artifact_identity.ts";
import { runCli, UsageError } from "../lib/cli.ts";
import {
  ClaimLedgerSchema,
  CURRENT_CLAIM_LEDGER_SCHEMA_VERSION,
  requiresEvidenceLocator,
  type ClaimLedger,
} from "./claim_ledger_schema.ts";
import {
  parseEvidenceLocator,
  resolveEvidenceLocator,
  EVIDENCE_LOCATOR_FORMAT_HINT,
} from "./evidence_locator.ts";

export type ClaimLedgerValidation = {
  passed: boolean;
  file: string;
  artifact: string;
  schemaVersion: number | null;
  summary: {
    totalClaims: number;
    safe: number;
    soften: number;
    askUser: number;
    remove: number;
    errors: number;
    warnings: number;
  };
  errors: string[];
  warnings: string[];
};

function resolveLedgerArtifact(ledgerPath: string, artifact: string): string {
  return isAbsolute(artifact)
    ? artifact
    : resolve(dirname(resolve(ledgerPath)), artifact);
}

function resolveEvidenceFile(path: string): string | undefined {
  if (existsSync(path)) return path;
  if (!isAbsolute(path)) {
    const fromCwd = resolve(process.cwd(), path);
    if (existsSync(fromCwd)) return fromCwd;
  }
  return undefined;
}

function evidencePathExists(path: string, kind: string): boolean {
  if (/^https?:\/\//i.test(path)) {
    try {
      const url = new URL(path);
      return (
        kind === "runtime" &&
        url.protocol === "https:" &&
        !url.username &&
        !url.password
      );
    } catch {
      return false;
    }
  }
  return resolveEvidenceFile(path) !== undefined;
}

/**
 * 경로만 검사하면 파일은 있고 인용한 내용은 없는 원장이 통과한다.
 * 그래서 `document` 와 `user` 근거는 locator 가 그 파일에 실재하는지까지 본다.
 * 버전 3 부터 어긋남을 오류로 올리고, 이미 제출한 버전 2 원장은 경고만 남긴다.
 */
function locatorFinding(
  claimId: string,
  evidence: { kind: string; path: string; locator?: string },
): string | undefined {
  if (!requiresEvidenceLocator(evidence.kind as never)) return undefined;
  const file = resolveEvidenceFile(evidence.path);
  if (!file) return undefined;

  if (!evidence.locator) {
    return `${claimId}: ${evidence.path} 근거에 locator 가 없어 인용한 자리를 대조하지 못했습니다. ${EVIDENCE_LOCATOR_FORMAT_HINT}`;
  }
  const locator = parseEvidenceLocator(evidence.locator);
  if (!locator) {
    return `${claimId}: locator 를 읽을 수 없습니다: ${evidence.locator}. ${EVIDENCE_LOCATOR_FORMAT_HINT}`;
  }
  let source: string;
  try {
    source = readFileSync(file, "utf8");
  } catch {
    return `${claimId}: 근거 파일을 읽을 수 없습니다: ${evidence.path}`;
  }
  const resolution = resolveEvidenceLocator(source, locator);
  return resolution.resolved
    ? undefined
    : `${claimId}: ${evidence.path} 의 ${resolution.reason}`;
}

/**
 * 원장의 형식과 모델이 적은 값끼리의 어긋남만 본다.
 * 근거가 문장을 뒷받침하는지는 모델이 근거를 다시 읽고 판정하며, 문장의 낱말로 그 판정을 뒤집지 않는다.
 */
function contextualFindings(ledger: ClaimLedger): {
  errors: string[];
  warnings: string[];
} {
  const errors: string[] = [];
  const warnings: string[] = [];
  const enforcesEvidence =
    ledger.schemaVersion >= CURRENT_CLAIM_LEDGER_SCHEMA_VERSION;
  const ids = new Set<string>();

  for (const claim of ledger.claims) {
    if (ids.has(claim.id)) errors.push(`중복 claim id: ${claim.id}`);
    ids.add(claim.id);

    const axes = [claim.implementation, claim.ownership, claim.outcome];
    const statuses = axes.map((axis) => axis.status);
    const hasBlockingStatus = statuses.some(
      (status) => status === "unsupported" || status === "contradicted",
    );
    if (claim.verdict === "safe" && hasBlockingStatus) {
      errors.push(
        `${claim.id}: unsupported 또는 contradicted 상태는 safe일 수 없습니다.`,
      );
    }

    if (claim.verdict !== "safe") {
      errors.push(
        `${claim.id}: ${claim.verdict} 판정이 남아 있어 제출 준비가 끝나지 않았습니다.`,
      );
    }

    const experience = claim.experienceDepth;
    if (
      claim.verdict === "safe" &&
      experience &&
      ["unsupported", "contradicted"].includes(experience.status)
    ) {
      errors.push(
        `${claim.id}: 경험 깊이가 ${experience.status}이면 safe일 수 없습니다.`,
      );
    }

    const allEvidence = [...axes, ...(experience ? [experience] : [])].flatMap(
      (axis) => axis.evidence,
    );
    if (allEvidence.length === 0) {
      (enforcesEvidence ? errors : warnings).push(
        `${claim.id}: 근거가 비어 있습니다. 문장마다 근거를 하나 이상 적어야 합니다.`,
      );
    }

    if (
      (claim.type === "outcome" || claim.type === "causal") &&
      claim.verdict === "safe" &&
      claim.outcome.status === "not_claimed"
    ) {
      errors.push(
        `${claim.id}: type 이 ${claim.type} 인데 outcome 이 not_claimed 입니다. 둘을 맞춰야 합니다.`,
      );
    }

    for (const evidence of allEvidence) {
      if (!evidencePathExists(evidence.path, evidence.kind)) {
        errors.push(
          `${claim.id}: 근거 경로가 존재하지 않습니다: ${evidence.path}`,
        );
        continue;
      }
      const finding = locatorFinding(claim.id, evidence);
      if (finding) (enforcesEvidence ? errors : warnings).push(finding);
    }
  }
  return { errors, warnings };
}

export function validateClaimLedger(
  ledgerPath: string,
  expectedArtifactPath: string,
): ClaimLedgerValidation {
  const errors: string[] = [];
  const warnings: string[] = [];
  let ledger: ClaimLedger | undefined;

  try {
    const parsed = ClaimLedgerSchema.safeParse(
      JSON.parse(readFileSync(ledgerPath, "utf8")),
    );
    if (!parsed.success) {
      errors.push(
        ...parsed.error.issues.map(
          (issue) => `${issue.path.join(".") || "root"}: ${issue.message}`,
        ),
      );
    } else {
      ledger = parsed.data;
    }
  } catch (error) {
    errors.push(`claim ledger를 읽을 수 없습니다: ${error}`);
  }

  if (ledger) {
    const ledgerArtifactPath = resolveLedgerArtifact(
      ledgerPath,
      ledger.artifact,
    );
    if (!existsSync(ledgerArtifactPath)) {
      errors.push(
        `ledger의 감사 대상 파일이 존재하지 않습니다: ${ledger.artifact}`,
      );
    } else if (!existsSync(expectedArtifactPath)) {
      errors.push(
        `요청한 감사 대상 파일이 존재하지 않습니다: ${expectedArtifactPath}`,
      );
    } else {
      if (
        realpathSync(ledgerArtifactPath) !== realpathSync(expectedArtifactPath)
      ) {
        errors.push(
          `ledger 감사 대상과 요청한 파일이 다릅니다: ${ledger.artifact}`,
        );
      }
      const currentDigest = artifactTextSha256(expectedArtifactPath);
      if (ledger.artifactTextSha256 !== currentDigest) {
        errors.push(
          "감사 이후 제출 문구가 변경되었습니다. 현재 파일을 다시 감사해야 합니다.",
        );
      }
    }
    const findings = contextualFindings(ledger);
    errors.push(...findings.errors);
    warnings.push(...findings.warnings);
  }

  const claims = ledger?.claims ?? [];
  return {
    passed: errors.length === 0,
    file: ledgerPath,
    artifact: expectedArtifactPath,
    schemaVersion: ledger?.schemaVersion ?? null,
    summary: {
      totalClaims: claims.length,
      safe: claims.filter((claim) => claim.verdict === "safe").length,
      soften: claims.filter((claim) => claim.verdict === "soften").length,
      askUser: claims.filter((claim) => claim.verdict === "ask_user").length,
      remove: claims.filter((claim) => claim.verdict === "remove").length,
      errors: errors.length,
      warnings: warnings.length,
    },
    errors,
    warnings,
  };
}

export async function main(): Promise<never> {
  return runCli(
    {
      name: "validate_claim_ledger.ts",
      summary:
        "주장 원장의 형식, 근거 자리와 감사한 제출 HTML 이 맞는지 검사한다.",
      positional: [
        { name: "<claim-ledger.json>", description: "검사할 주장 원장" },
      ],
      options: {
        "--artifact": { value: true, description: "원장이 가리키는 제출 HTML" },
      },
    },
    ({ positional, options }) => {
      const ledgerPath = positional[0];
      const artifactPath = options["--artifact"] as string | undefined;
      if (!artifactPath) throw new UsageError("--artifact 가 필요합니다.");
      if (!existsSync(ledgerPath))
        throw new UsageError(`원장을 찾을 수 없습니다: ${ledgerPath}`);
      return validateClaimLedger(ledgerPath, artifactPath);
    },
  );
}

if (import.meta.main) await main();
