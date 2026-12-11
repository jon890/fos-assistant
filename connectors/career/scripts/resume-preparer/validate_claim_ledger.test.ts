import { afterEach, describe, expect, test } from "bun:test";
import { mkdtempSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { artifactTextSha256 } from "./artifact_identity.ts";
import type { ClaimLedger } from "./claim_ledger_schema.ts";
import { validateClaimLedger } from "./validate_claim_ledger.ts";

// `ClaimLedger` 는 `schemaVersion` 으로 갈라지는 discriminated union 이라
// 리터럴 `2` 로 만든 fixture 에는 `3` 을 다시 넣을 수 없다.
// 버전을 바꿔 가며 검증하는 테스트가 있으므로 그 자리만 `2 | 3` 으로 둔다.
type LedgerFixture = Omit<
  Extract<ClaimLedger, { schemaVersion: 3 }>,
  "schemaVersion"
> & {
  schemaVersion: 2 | 3;
};

const tempDirectories: string[] = [];

afterEach(() => {
  for (const directory of tempDirectories.splice(0)) {
    rmSync(directory, { force: true, recursive: true });
  }
});

function fixture() {
  const directory = mkdtempSync(join(tmpdir(), "claim-ledger-"));
  tempDirectories.push(directory);
  const artifact = join(directory, "resume.html");
  const evidence = join(directory, "evidence.md");
  const ledger = join(directory, "claim-ledger.json");

  writeFileSync(
    artifact,
    "<html><body><p>검색 파이프라인을 구현했습니다.</p></body></html>",
  );
  writeFileSync(
    evidence,
    "# 근거\n\n## 검색 파이프라인\n\n검색 파이프라인 구현 기록",
  );

  // 타입을 달지 않으면 `evidence: []` 가 `never[]` 로 추론돼 뒤에서 실제 근거를 넣을 수 없고,
  // 리터럴에 없는 `experienceDepth` 도 접근하지 못한다.
  const data: LedgerFixture = {
    schemaVersion: 2,
    artifact: "resume.html",
    artifactTextSha256: artifactTextSha256(artifact),
    generatedAt: "2026-08-12T00:00:00.000Z",
    claims: [
      {
        id: "claim-1",
        text: "검색 파이프라인을 구현했습니다.",
        location: "경력",
        type: "implementation",
        implementation: {
          status: "document_only",
          evidence: [
            { kind: "document", path: evidence, supports: "구현 기록" },
          ],
        },
        ownership: { status: "document_only", evidence: [] },
        outcome: { status: "not_claimed", evidence: [] },
        verdict: "safe",
        proposedText: "검색 파이프라인을 구현했습니다.",
      },
    ],
  };
  writeFileSync(ledger, JSON.stringify(data));
  return { artifact, data, directory, ledger };
}

describe("근거 locator", () => {
  test("버전 2 원장은 locator가 없어도 통과하고 경고만 남긴다", () => {
    const { artifact, ledger } = fixture();
    const result = validateClaimLedger(ledger, artifact);
    expect(result.passed).toBe(true);
    expect(result.warnings.join("\n")).toContain("locator 가 없어");
  });

  test("버전 3 원장은 document 근거에 locator를 요구한다", () => {
    const { artifact, data, ledger } = fixture();
    data.schemaVersion = 3;
    writeFileSync(ledger, JSON.stringify(data));
    const result = validateClaimLedger(ledger, artifact);
    expect(result.passed).toBe(false);
    expect(result.errors.join("\n")).toContain("locator 가 필요합니다");
  });

  test("버전 3 원장은 근거 파일에 실재하는 제목만 통과시킨다", () => {
    const { artifact, data, ledger } = fixture();
    data.schemaVersion = 3;
    data.claims[0].implementation.evidence[0].locator =
      "heading:검색 파이프라인";
    writeFileSync(ledger, JSON.stringify(data));
    expect(validateClaimLedger(ledger, artifact)).toMatchObject({
      passed: true,
      schemaVersion: 3,
    });

    data.claims[0].implementation.evidence[0].locator = "heading:없는 절 제목";
    writeFileSync(ledger, JSON.stringify(data));
    const missing = validateClaimLedger(ledger, artifact);
    expect(missing.passed).toBe(false);
    expect(missing.errors.join("\n")).toContain("그 제목이 없습니다");
  });

  test("버전 3 원장은 줄 번호와 인용 문구도 파일에서 확인한다", () => {
    const { artifact, data, ledger } = fixture();
    data.schemaVersion = 3;
    data.claims[0].implementation.evidence[0].locator = "lines:1-5";
    writeFileSync(ledger, JSON.stringify(data));
    expect(validateClaimLedger(ledger, artifact).passed).toBe(true);

    data.claims[0].implementation.evidence[0].locator = "lines:400-420";
    writeFileSync(ledger, JSON.stringify(data));
    expect(validateClaimLedger(ledger, artifact).errors.join("\n")).toContain(
      "줄을 가리킵니다",
    );

    data.claims[0].implementation.evidence[0].locator =
      "quote:검색 파이프라인 구현 기록";
    writeFileSync(ledger, JSON.stringify(data));
    expect(validateClaimLedger(ledger, artifact).passed).toBe(true);

    data.claims[0].implementation.evidence[0].locator =
      "quote:문서에 없는 문장";
    writeFileSync(ledger, JSON.stringify(data));
    expect(validateClaimLedger(ledger, artifact).errors.join("\n")).toContain(
      "그 문구가 없습니다",
    );
  });

  test("버전 3 원장은 형식에 없는 locator를 거부한다", () => {
    const { artifact, data, ledger } = fixture();
    data.schemaVersion = 3;
    data.claims[0].implementation.evidence[0].locator =
      "이력서 전면 개편에서 확인한 사실";
    writeFileSync(ledger, JSON.stringify(data));
    const result = validateClaimLedger(ledger, artifact);
    expect(result.passed).toBe(false);
    expect(result.errors.join("\n")).toContain("heading:");
  });

  test("코드 근거에는 locator를 요구하지 않는다", () => {
    const { artifact, data, ledger } = fixture();
    data.schemaVersion = 3;
    data.claims[0].implementation.evidence[0].kind = "code";
    writeFileSync(ledger, JSON.stringify(data));
    expect(validateClaimLedger(ledger, artifact).passed).toBe(true);
  });
});

describe("validateClaimLedger", () => {
  test("원장과 감사 대상 문구가 같으면 통과한다", () => {
    const { artifact, ledger } = fixture();
    expect(validateClaimLedger(ledger, artifact)).toMatchObject({
      passed: true,
    });
  });

  test("runtime 근거의 HTTPS URL을 허용한다", () => {
    const { artifact, data, ledger } = fixture();
    data.claims[0].outcome = {
      status: "measured",
      evidence: [
        {
          kind: "runtime",
          path: "https://api.example.com/metrics/downloads",
          supports: "실행 시점 다운로드 지표",
        },
      ],
    };
    writeFileSync(ledger, JSON.stringify(data));
    expect(validateClaimLedger(ledger, artifact)).toMatchObject({
      passed: true,
    });
  });

  test("runtime 근거라도 HTTP URL은 거부한다", () => {
    const { artifact, data, ledger } = fixture();
    data.claims[0].outcome = {
      status: "measured",
      evidence: [
        {
          kind: "runtime",
          path: "http://api.example.com/metrics/downloads",
          supports: "실행 시점 다운로드 지표",
        },
      ],
    };
    writeFileSync(ledger, JSON.stringify(data));
    const result = validateClaimLedger(ledger, artifact);
    expect(result.passed).toBe(false);
    expect(result.errors.join("\n")).toContain("근거 경로가 존재하지 않습니다");
  });

  test("runtime이 아닌 근거는 원격 URL을 사용할 수 없다", () => {
    const { artifact, data, ledger } = fixture();
    data.claims[0].implementation.evidence[0] = {
      kind: "document",
      path: "https://docs.example.com/claim",
      supports: "원격 문서",
    };
    writeFileSync(ledger, JSON.stringify(data));
    const result = validateClaimLedger(ledger, artifact);
    expect(result.passed).toBe(false);
    expect(result.errors.join("\n")).toContain("근거 경로가 존재하지 않습니다");
  });

  test("스키마에 없는 상태를 거부한다", () => {
    const { artifact, data, ledger } = fixture();
    data.claims[0].implementation.status = "probably_verified";
    writeFileSync(ledger, JSON.stringify(data));
    const result = validateClaimLedger(ledger, artifact);
    expect(result.passed).toBe(false);
    expect(result.errors.join("\n")).toContain("implementation.status");
  });

  test("원장이 다른 제출 파일을 가리키면 거부한다", () => {
    const { directory, ledger } = fixture();
    const otherArtifact = join(directory, "other.html");
    writeFileSync(
      otherArtifact,
      "<html><body><p>다른 이력서</p></body></html>",
    );
    const result = validateClaimLedger(ledger, otherArtifact);
    expect(result.passed).toBe(false);
    expect(result.errors.join("\n")).toContain(
      "감사 대상과 요청한 파일이 다릅니다",
    );
  });

  test("감사 뒤 제출 문구가 바뀌면 재감사를 요구한다", () => {
    const { artifact, ledger } = fixture();
    writeFileSync(
      artifact,
      "<html><body><p>전체 검색 플랫폼을 단독 설계했습니다.</p></body></html>",
    );
    const result = validateClaimLedger(ledger, artifact);
    expect(result.passed).toBe(false);
    expect(result.errors.join("\n")).toContain("제출 문구가 변경되었습니다");
  });

  test("사용자 확인이 남은 원장은 제출 준비 완료로 통과시키지 않는다", () => {
    const { artifact, data, ledger } = fixture();
    data.claims[0].verdict = "ask_user";
    writeFileSync(ledger, JSON.stringify(data));
    const result = validateClaimLedger(ledger, artifact);
    expect(result.passed).toBe(false);
    expect(result.errors.join("\n")).toContain("ask_user 판정이 남아 있어");
  });

  test("Kotlin 코드 기여만으로 Kotlin 운영 노하우를 통과시키지 않는다", () => {
    const { artifact, data, ledger } = fixture();
    writeFileSync(
      artifact,
      "<html><body><p>Kotlin 운영 노하우를 보유했습니다.</p></body></html>",
    );
    data.artifactTextSha256 = artifactTextSha256(artifact);
    data.claims[0].text = "Kotlin 운영 노하우를 보유했습니다.";
    data.claims[0].type = "technology";
    data.claims[0].experienceDepth = {
      status: "delivery_verified",
      evidence: [
        {
          kind: "git",
          path: data.claims[0].implementation.evidence[0].path,
          supports: "기능 커밋",
        },
      ],
    };
    writeFileSync(ledger, JSON.stringify(data));
    const result = validateClaimLedger(ledger, artifact);
    expect(result.passed).toBe(false);
    expect(result.errors.join("\n")).toContain("숙련도·운영 깊이 표현에는");
  });

  test("기술 숙련도 주장에 경험 깊이 판정이 없으면 거부한다", () => {
    const { artifact, data, ledger } = fixture();
    writeFileSync(
      artifact,
      "<html><body><p>Kotlin을 주력 기술로 사용했습니다.</p></body></html>",
    );
    data.artifactTextSha256 = artifactTextSha256(artifact);
    data.claims[0].text = "Kotlin을 주력 기술로 사용했습니다.";
    data.claims[0].type = "technology";
    writeFileSync(ledger, JSON.stringify(data));
    const result = validateClaimLedger(ledger, artifact);
    expect(result.passed).toBe(false);
    expect(result.errors.join("\n")).toContain("experienceDepth");
  });

  test("운영 노하우를 주장하면서 경험 깊이를 주장하지 않았다고 표시할 수 없다", () => {
    const { artifact, data, ledger } = fixture();
    writeFileSync(
      artifact,
      "<html><body><p>Kotlin 운영 노하우를 보유했습니다.</p></body></html>",
    );
    data.artifactTextSha256 = artifactTextSha256(artifact);
    data.claims[0].text = "Kotlin 운영 노하우를 보유했습니다.";
    data.claims[0].type = "technology";
    data.claims[0].experienceDepth = { status: "not_claimed", evidence: [] };
    writeFileSync(ledger, JSON.stringify(data));
    const result = validateClaimLedger(ledger, artifact);
    expect(result.passed).toBe(false);
    expect(result.errors.join("\n")).toContain("숙련도·운영 깊이 표현에는");
  });

  test("여러 기술에 하나의 경력 기간을 적용하면 기술별 분리를 요구한다", () => {
    const { artifact, data, ledger } = fixture();
    writeFileSync(
      artifact,
      "<html><body><p>7년 동안 Java와 Kotlin 백엔드를 개발했습니다.</p></body></html>",
    );
    data.artifactTextSha256 = artifactTextSha256(artifact);
    data.claims[0].text = "7년 동안 Java와 Kotlin 백엔드를 개발했습니다.";
    data.claims[0].type = "timeline";
    data.claims[0].experienceDepth = {
      status: "delivery_verified",
      evidence: [
        {
          kind: "git",
          path: data.claims[0].implementation.evidence[0].path,
          supports: "기능 커밋",
        },
      ],
    };
    writeFileSync(ledger, JSON.stringify(data));
    const result = validateClaimLedger(ledger, artifact);
    expect(result.passed).toBe(false);
    expect(result.errors.join("\n")).toContain("기술별로 분리해야 합니다");
  });
});
