import {
  existsSync,
  lstatSync,
  readdirSync,
  readFileSync,
  realpathSync,
  rmSync,
  writeFileSync,
} from "node:fs";
import { basename, dirname, join, resolve } from "node:path";
import { z } from "zod";
import { assertOutsideRepository } from "../candidate-context/repository-guard.ts";
import {
  contextVersion,
  isPreferenceFingerprint,
  normalizeContextBody,
  POSITION_BASIS_KEYS,
  preferenceFingerprintVersion,
  type PositionBasisKey,
} from "../lib/career-store/context.ts";

/** 스킬이 `collect` 에 넘길 파일을 쓰는 폴더의 이름 앞머리다. 작업 폴더 `inputs/` 의 직접 자식이다. */
const INPUT_FOLDER_PREFIX = "position-";
const INPUT_FOLDER_MAX_AGE_MS = 24 * 60 * 60 * 1000;

/** `collect` 가 받은 파일 경로다. 확정된 선호와 이번 기준은 하나만 온다. */
export type CandidateContextInputs = {
  preferences?: string;
  runBasis?: string;
  applicationState?: string;
  /** 확정된 선호 문서의 지문. 문서가 여럿이면 여러 개다. 파일 글에서 다시 계산하지 않는다. */
  preferenceFingerprints?: string[];
};

export type CandidateContextSummary = {
  candidateContextVersion: string;
  basisKey: PositionBasisKey;
  basisEmpty: boolean;
  applicationStateReceived: boolean;
  /** 새 파일을 받지 않고 이 실행 폴더에 남은 글을 다시 썼으면 참이다. */
  reused: boolean;
};

const candidateContextSchema = z
  .object({
    candidateContextVersion: z.string(),
    basis: z
      .object({ key: z.enum(POSITION_BASIS_KEYS), body: z.string() })
      .strict(),
    applicationState: z.string().nullable(),
    /** 확정된 선호를 다시 쓸 때 버전을 계산하는 지문. 이번만의 기준은 빈 배열이다. */
    preferenceFingerprints: z.array(z.string()).default([]),
  })
  .strict();
type CandidateContext = z.infer<typeof candidateContextSchema>;

/**
 * 이번 명령에 준 파일을 읽어 실행 폴더의 `candidate-context.json` 에 옮기고 입력 폴더를 지운다.
 * 옮기기 전에 실패하면 입력 폴더를 지우지 않아 같은 명령을 다시 부를 수 있다.
 * 파일을 하나도 주지 않으면 이 실행 폴더에 남은 글을 다시 쓰고, 그것도 없으면 빈 기준으로 이어 간다.
 *
 * 확정된 선호는 지문을 정렬해 이은 글의 해시가 기준 버전이다. 이번만의 기준은 글의 해시다.
 * 지원 이력은 버전에 들지 않는다(ADR-146).
 * 개인 맥락이므로 저장소 안 경로에는 쓰지 않는다.
 */
export function prepareCandidateContext(
  paths: { candidateContext: string },
  workspaceRoot: string,
  inputs: CandidateContextInputs,
): CandidateContextSummary {
  const output = assertOutsideRepository(
    paths.candidateContext,
    "candidate-context.json",
  );
  const received = Object.values(inputs).some((file) => file !== undefined);
  const reused = !received && existsSync(output);
  let context: CandidateContext;
  if (reused) {
    context = readPreviousContext(output);
  } else {
    const folders = new Set<string>();
    const read = (option: string, file: string | undefined) => {
      if (file === undefined) return undefined;
      const input = readInputFile(option, file, workspaceRoot);
      folders.add(input.folder);
      return input.body;
    };
    const preferences = read("--preferences", inputs.preferences);
    const runBasis = read("--run-basis", inputs.runBasis);
    const applicationState = read(
      "--application-state",
      inputs.applicationState,
    );
    const fingerprints = inputs.preferenceFingerprints ?? [];
    // 빈 선호는 받지 않은 것과 같다. 기준이 없는 실행끼리 같은 버전을 쓴다.
    const key = preferences ? "position-preferences" : "position-run-basis";
    const body = preferences || runBasis || "";
    const preferenceFingerprints =
      key === "position-preferences" ? [...fingerprints].sort() : [];
    if (key === "position-preferences") {
      if (
        preferenceFingerprints.length === 0 ||
        preferenceFingerprints.some((value) => !isPreferenceFingerprint(value))
      ) {
        throw new Error(
          "확정된 선호에는 memory_read 의 지문이 필요합니다. 지문이 없거나 틀리면 수집하지 않고 memory_read 부터 다시 합니다.",
        );
      }
    } else if (fingerprints.length > 0) {
      throw new Error(
        "--preferences-fingerprint는 확정된 선호 파일과 함께 지정할 수 있습니다.",
      );
    }
    context = {
      candidateContextVersion:
        key === "position-preferences"
          ? preferenceFingerprintVersion(preferenceFingerprints)
          : contextVersion(key, body),
      basis: { key, body },
      applicationState: applicationState || null,
      preferenceFingerprints,
    };
    writeFileSync(output, `${JSON.stringify(context, null, 2)}\n`, {
      encoding: "utf8",
      mode: 0o600,
    });
    for (const folder of folders)
      rmSync(folder, { recursive: true, force: true });
  }
  removeOldInputFolders(workspaceRoot);
  return {
    candidateContextVersion: context.candidateContextVersion,
    basisKey: context.basis.key,
    basisEmpty: context.basis.body === "",
    applicationStateReceived: context.applicationState !== null,
    reused,
  };
}

function readPreviousContext(file: string): CandidateContext {
  const failure =
    "이 실행 폴더에 남은 candidate-context.json 을 다시 쓸 수 없다. 기준 파일을 다시 넘긴다.";
  let context: CandidateContext;
  try {
    context = candidateContextSchema.parse(
      JSON.parse(readFileSync(file, "utf8")),
    );
  } catch (error) {
    throw new Error(failure, { cause: error });
  }
  const fingerprints = context.preferenceFingerprints;
  const preferences = context.basis.key === "position-preferences";
  // 지문이 없는 옛 확정 선호는 글 해시와 섞지 않고 다시 받는다.
  if (
    preferences &&
    (fingerprints.length === 0 ||
      fingerprints.some((value) => !isPreferenceFingerprint(value)))
  ) {
    throw new Error(failure);
  }
  if (!preferences && fingerprints.length > 0) throw new Error(failure);
  const version = preferences
    ? preferenceFingerprintVersion(fingerprints)
    : contextVersion(context.basis.key, context.basis.body);
  if (version !== context.candidateContextVersion) throw new Error(failure);
  return context;
}

/** 읽은 뒤 폴더를 지우므로 입력 폴더 안의 보통 파일만 받는다. 사용자의 원본은 읽기 전에 거절한다. */
function readInputFile(
  option: string,
  file: string,
  workspaceRoot: string,
): { folder: string; body: string } {
  const path = resolve(file);
  const folder = dirname(path);
  const inputs = join(workspaceRoot, "inputs");
  const stat = lstatSync(path, { throwIfNoEntry: false });
  if (!stat)
    throw new Error(
      `${option} 파일이 없다: ${path}. 입력 폴더에 파일을 쓴 뒤 다시 실행한다.`,
    );
  if (
    !stat.isFile() ||
    !lstatSync(folder).isDirectory() ||
    !basename(folder).startsWith(INPUT_FOLDER_PREFIX) ||
    !lstatSync(inputs, { throwIfNoEntry: false })?.isDirectory() ||
    realpathSync(dirname(folder)) !== realpathSync(inputs)
  )
    throw new Error(
      `${option} 파일은 작업 폴더 inputs/ 아래 ${INPUT_FOLDER_PREFIX}* 폴더에 있는 보통 파일만 받는다. 심볼릭 링크와 다른 자리의 파일은 받지 않는다.`,
    );
  try {
    return { folder, body: normalizeContextBody(readFileSync(path, "utf8")) };
  } catch (error) {
    throw new Error(`${option} 파일을 읽지 못했다: ${path}`, { cause: error });
  }
}

/** `collect` 를 부르지 못하고 끝난 실행이 남긴 입력 폴더를 지운다. 파일을 쓴 때를 만든 때로 본다. */
function removeOldInputFolders(workspaceRoot: string): void {
  const inputs = join(workspaceRoot, "inputs");
  if (!lstatSync(inputs, { throwIfNoEntry: false })?.isDirectory()) return;
  const oldest = Date.now() - INPUT_FOLDER_MAX_AGE_MS;
  for (const name of readdirSync(inputs)) {
    if (!name.startsWith(INPUT_FOLDER_PREFIX)) continue;
    const folder = join(inputs, name);
    // 함께 도는 다른 실행이 먼저 지웠을 수 있다.
    const stat = lstatSync(folder, { throwIfNoEntry: false });
    if (stat?.isDirectory() && stat.mtimeMs < oldest)
      rmSync(folder, { recursive: true, force: true });
  }
}
