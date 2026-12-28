import { afterEach, describe, expect, test } from "bun:test";
import {
  existsSync,
  mkdirSync,
  mkdtempSync,
  readFileSync,
  statSync,
  symlinkSync,
  utimesSync,
  writeFileSync,
} from "node:fs";
import { dirname, join } from "node:path";
import {
  contextVersion,
  memoryBodyFingerprint,
  preferenceFingerprintVersion,
} from "../lib/career-store/context.ts";

/** 서버가 본문 "본문" 으로 만드는 지문과 같다. 선호 파일 글과는 다르게 둔다. */
const PREFERENCE_FINGERPRINT = memoryBodyFingerprint("본문");
import {
  cleanupCareerWorkspaces,
  createCareerWorkspace,
  writeContextDocument,
} from "../lib/career-store/test-support.ts";
import {
  prepareCandidateContext,
  type CandidateContextInputs,
} from "./candidate-context.ts";

afterEach(cleanupCareerWorkspaces);

function setup() {
  const { root } = createCareerWorkspace();
  const output = join(root, "candidate-context.json");
  mkdirSync(join(root, "inputs"));
  return {
    root,
    output,
    prepare: (inputs: CandidateContextInputs = {}) =>
      prepareCandidateContext({ candidateContext: output }, root, inputs),
    read: () => JSON.parse(readFileSync(output, "utf8")) as unknown,
    /** 스킬처럼 `inputs/position-*` 폴더 하나를 만들고 파일을 쓴다. */
    inputs(files: Record<string, string>): Record<string, string> {
      const directory = mkdtempSync(join(root, "inputs", "position-"));
      return Object.fromEntries(
        Object.entries(files).map(([name, body]) => {
          const file = join(directory, `${name}.md`);
          writeFileSync(file, body);
          return [name, file];
        }),
      );
    },
  };
}

describe("공고 추천의 후보자 맥락 준비", () => {
  test("확정된 선호와 지원 이력을 실행 폴더에 옮기고 입력 폴더를 지운다", () => {
    const fixture = setup();
    const files = fixture.inputs({
      preferences: "- 백엔드 플랫폼\r\n",
      state: "- 지원 중인 곳 없음",
    });
    const version = preferenceFingerprintVersion([PREFERENCE_FINGERPRINT]);

    expect(
      fixture.prepare({
        preferences: files.preferences,
        applicationState: files.state,
        preferenceFingerprints: [PREFERENCE_FINGERPRINT],
      }),
    ).toEqual({
      candidateContextVersion: version,
      basisKey: "position-preferences",
      basisEmpty: false,
      applicationStateReceived: true,
      reused: false,
    });
    expect(fixture.read()).toEqual({
      candidateContextVersion: version,
      basis: { key: "position-preferences", body: "- 백엔드 플랫폼" },
      applicationState: "- 지원 중인 곳 없음",
      preferenceFingerprints: [PREFERENCE_FINGERPRINT],
    });
    expect(statSync(fixture.output).mode & 0o777).toBe(0o600);
    expect(existsSync(dirname(files.preferences!))).toBe(false);
  });

  test("이번 기준은 글이 같아도 확정된 선호와 기준 버전이 다르다", () => {
    const fixture = setup();
    const files = fixture.inputs({ basis: "- 백엔드" });
    const result = fixture.prepare({ runBasis: files.basis });
    expect(result.candidateContextVersion).toBe(
      contextVersion("position-run-basis", "- 백엔드"),
    );
    expect(result.candidateContextVersion).not.toBe(
      contextVersion("position-preferences", "- 백엔드"),
    );
  });

  test("지원 이력은 기준 버전을 바꾸지 않는다", () => {
    const fixture = setup();
    const versions = ["- 회사 A 지원", "- 회사 B 지원"].map((state) => {
      const files = fixture.inputs({ preferences: "- 백엔드", state });
      return fixture.prepare({
        preferences: files.preferences,
        applicationState: files.state,
        preferenceFingerprints: [PREFERENCE_FINGERPRINT],
      }).candidateContextVersion;
    });
    expect(versions[0]).toBe(versions[1]!);
  });

  test("기준을 주지 않거나 비었으면 거절하지 않고 이번 기준의 빈 글로 본다. context/ 의 옛 파일은 읽지 않는다", () => {
    const fixture = setup();
    writeContextDocument(fixture.root, "application-state", "옛 지원 이력");
    writeFileSync(
      join(fixture.root, "context", "position-preferences.md"),
      "옛 역할 선호",
    );
    const files = fixture.inputs({ preferences: " \n\n" });
    for (const inputs of [{ preferences: files.preferences }, {}]) {
      expect(fixture.prepare(inputs)).toMatchObject({
        candidateContextVersion: contextVersion("position-run-basis", ""),
        basisEmpty: true,
        applicationStateReceived: false,
      });
      expect(fixture.read()).toEqual({
        candidateContextVersion: contextVersion("position-run-basis", ""),
        basis: { key: "position-run-basis", body: "" },
        applicationState: null,
        preferenceFingerprints: [],
      });
    }
  });

  test("파일 없이 다시 부르면 그 실행 폴더의 글을 다시 쓰고, 새 파일을 주면 바꾼다", () => {
    const fixture = setup();
    const first = fixture.inputs({ basis: "- 판교", state: "- 이력" });
    const version = fixture.prepare({
      runBasis: first.basis,
      applicationState: first.state,
    }).candidateContextVersion;
    expect(fixture.prepare()).toEqual({
      candidateContextVersion: version,
      basisKey: "position-run-basis",
      basisEmpty: false,
      applicationStateReceived: true,
      reused: true,
    });

    const next = fixture.inputs({ preferences: "- 백엔드" });
    expect(
      fixture.prepare({
        preferences: next.preferences,
        preferenceFingerprints: [PREFERENCE_FINGERPRINT],
      }),
    ).toMatchObject({
      candidateContextVersion: preferenceFingerprintVersion([
        PREFERENCE_FINGERPRINT,
      ]),
      reused: false,
      applicationStateReceived: false,
    });
  });

  test("남은 실행 폴더의 글과 기준 버전이 어긋나면 이어 쓰지 않는다", () => {
    const fixture = setup();
    writeFileSync(
      fixture.output,
      JSON.stringify({
        candidateContextVersion: contextVersion(
          "position-run-basis",
          "다른 글",
        ),
        basis: { key: "position-run-basis", body: "- 판교" },
        applicationState: null,
      }),
    );
    expect(() => fixture.prepare()).toThrow("다시 쓸 수 없다");
  });

  test("글이 달라도 지문이 같으면 같은 기준이고, 지문이 없거나 틀리면 수집하지 않는다", () => {
    const fixture = setup();
    const first = fixture.inputs({ preferences: "- 첫째 전사" });
    const version = fixture.prepare({
      preferences: first.preferences,
      preferenceFingerprints: [PREFERENCE_FINGERPRINT],
    }).candidateContextVersion;
    const same = fixture.inputs({ preferences: "- 둘째 전사" });
    expect(
      fixture.prepare({
        preferences: same.preferences,
        preferenceFingerprints: [PREFERENCE_FINGERPRINT],
      }).candidateContextVersion,
    ).toBe(version);
    const second = fixture.inputs({ preferences: "- 둘째 전사" });
    expect(
      fixture.prepare({
        preferences: second.preferences,
        preferenceFingerprints: [
          PREFERENCE_FINGERPRINT,
          PREFERENCE_FINGERPRINT,
        ],
      }).candidateContextVersion,
    ).not.toBe(version);
    const swapped = fixture.inputs({ preferences: "- 순서가 다른 전사" });
    const ordered = preferenceFingerprintVersion([
      memoryBodyFingerprint("가"),
      memoryBodyFingerprint("나"),
    ]);
    expect(
      fixture.prepare({
        preferences: swapped.preferences,
        preferenceFingerprints: [
          memoryBodyFingerprint("나"),
          memoryBodyFingerprint("가"),
        ],
      }).candidateContextVersion,
    ).toBe(ordered);
    expect(fixture.prepare()).toMatchObject({
      candidateContextVersion: ordered,
      reused: true,
    });

    const missing = fixture.inputs({ preferences: "- 지문 없음" });
    expect(() => fixture.prepare({ preferences: missing.preferences })).toThrow(
      "memory_read",
    );
    expect(() =>
      fixture.prepare({
        preferences: missing.preferences,
        preferenceFingerprints: ["9118bb57091cfe7374e011b9979c8fc8-00000000"],
      }),
    ).toThrow("memory_read");
    expect(existsSync(missing.preferences!)).toBe(true);
  });

  test("입력 폴더 밖의 파일과 심볼릭 링크는 거절하고 지우지 않는다", () => {
    const fixture = setup();
    const outside = join(fixture.root, "원본.md");
    writeFileSync(outside, "사용자 원본");
    const linkFolder = mkdtempSync(join(fixture.root, "inputs", "position-"));
    const link = join(linkFolder, "link.md");
    symlinkSync(outside, link);
    const wrongName = join(fixture.root, "inputs", "other");
    mkdirSync(wrongName);
    writeFileSync(join(wrongName, "a.md"), "이름이 다른 폴더");
    const nested = join(linkFolder, "nested");
    mkdirSync(nested);
    writeFileSync(join(nested, "a.md"), "더 깊은 파일");
    const originals = join(fixture.root, "originals");
    mkdirSync(originals);
    writeFileSync(join(originals, "a.md"), "폴더 원본");
    const linkedFolder = join(fixture.root, "inputs", "position-linked");
    symlinkSync(originals, linkedFolder);

    for (const file of [
      outside,
      link,
      join(wrongName, "a.md"),
      join(nested, "a.md"),
      join(linkedFolder, "a.md"),
      nested,
    ]) {
      expect(() => fixture.prepare({ preferences: file }), file).toThrow(
        "--preferences",
      );
      expect(existsSync(file), file).toBe(true);
    }
    expect(readFileSync(outside, "utf8")).toBe("사용자 원본");
    expect(existsSync(fixture.output)).toBe(false);
  });

  test("한 파일이라도 없으면 멈추고 함께 준 입력 폴더를 지우지 않는다", () => {
    const fixture = setup();
    const files = fixture.inputs({ preferences: "- 백엔드" });
    const missing = join(dirname(files.preferences!), "없음.md");
    expect(() =>
      fixture.prepare({
        preferences: files.preferences,
        applicationState: missing,
      }),
    ).toThrow("--application-state");
    expect(existsSync(files.preferences!)).toBe(true);
    expect(existsSync(fixture.output)).toBe(false);
  });

  test("만든 지 하루가 지난 입력 폴더만 지운다", () => {
    const fixture = setup();
    const old = dirname(fixture.inputs({ basis: "옛 글" }).basis!);
    const recent = dirname(fixture.inputs({ basis: "새 글" }).basis!);
    const unrelated = join(fixture.root, "inputs", "other");
    mkdirSync(unrelated);
    const past = new Date(Date.now() - 25 * 60 * 60 * 1000);
    utimesSync(old, past, past);
    utimesSync(unrelated, past, past);
    fixture.prepare();
    expect([old, recent, unrelated].map(existsSync)).toEqual([
      false,
      true,
      true,
    ]);
  });
});
