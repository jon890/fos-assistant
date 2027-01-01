// 실제 모델 회귀 슬롯과 겹치지 않는 합성 검증 전용 이름과 보관 자리다.
import { createHash } from "node:crypto";
import { lstatSync, readlinkSync, realpathSync } from "node:fs";
import { homedir } from "node:os";
import {
  basename,
  dirname,
  isAbsolute,
  join,
  relative,
  resolve,
} from "node:path";

const GENERATION =
  /^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/;
const SLOT = /^rfx-[0-9a-f]{16}$/;

export function disposableSlotName(generation: string): string {
  if (!GENERATION.test(generation))
    throw new Error("검증 세대는 소문자 UUID v4 여야 한다");
  return (
    "rfx-" + createHash("sha256").update(generation).digest("hex").slice(0, 16)
  );
}

export function isDisposableSlotName(name: string): boolean {
  return SLOT.test(name);
}

/** 일반 명령은 합성 슬롯을 고르거나 기존 슬롯으로 이어받지 못한다. */
export function requireOrdinarySlotName(name: string): void {
  if (isDisposableSlotName(name))
    throw new Error(
      "합성 검증 전용 슬롯은 infra/local/stack/disposable-slot.ts 로만 다룬다",
    );
}

export function disposableRoot(): string {
  return join(homedir(), ".local/share/fos-assistant/local-regress-disposable");
}

/** 아직 없는 자리도 남아 있는 링크를 푼다. 로그인 전의 빈 파일을 가리키는 정상 링크도 대상 경로를 대조한다. */
function canonicalPath(path: string, seen = new Set<string>()): string {
  const absolute = resolve(path);
  // 번호표처럼 여러 프로세스가 만들고 지우는 경로는 읽기 사이에 바뀔 수 있다.
  // 있는 경로를 없는 것으로 보지 않고, 다시 나타난 링크도 실제 대상을 확인한다.
  for (let attempt = 0; attempt < 8; attempt++) {
    try {
      return realpathSync(absolute);
    } catch (error) {
      if ((error as NodeJS.ErrnoException).code !== "ENOENT") throw error;
      const entry = lstatSync(absolute, { throwIfNoEntry: false });
      if (entry?.isSymbolicLink()) {
        if (seen.has(absolute))
          throw new Error("로컬 데이터 경로의 대상을 확인할 수 없다");
        let target: string;
        try {
          target = readlinkSync(absolute);
        } catch (linkError) {
          if ((linkError as NodeJS.ErrnoException).code === "ENOENT") continue;
          throw linkError;
        }
        seen.add(absolute);
        return canonicalPath(resolve(dirname(absolute), target), seen);
      }
      // realpath 에서 없었던 항목이 지금 일반 파일/디렉터리로 보이면 다시 본다.
      if (entry) continue;
      const parent = dirname(absolute);
      if (parent === absolute) throw error;
      const candidate = join(canonicalPath(parent, seen), basename(absolute));
      if (!lstatSync(absolute, { throwIfNoEntry: false })) return candidate;
    }
  }
  throw new Error("로컬 데이터 경로의 대상을 확인할 수 없다");
}

function contains(parent: string, child: string): boolean {
  const path = relative(parent, child);
  return (
    path === "" ||
    (!isAbsolute(path) && path !== ".." && !path.startsWith("../"))
  );
}

/** 일반 슬롯의 환경 변수로 합성 데이터나 인증 자리를 가리키는 것도 금지한다. */
export function requireOrdinaryDataRoot(path: string): void {
  const own = canonicalPath(path);
  const reserved = canonicalPath(disposableRoot());
  if (contains(reserved, own) || contains(own, reserved))
    throw new Error("일반 슬롯은 합성 검증 전용 데이터 자리를 쓸 수 없다");
}
