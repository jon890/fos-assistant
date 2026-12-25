// Docker 빌드 캐시를 상한까지만 줄인다.
import { tryBuildLock } from "./locks.ts";
import { ROOT } from "./paths.ts";
import { StackError, log, reason, sh } from "./process.ts";

/** 빌드 캐시 상한의 기본값(GB)이다. 같은 Docker 를 쓰는 다른 저장소의 캐시까지 합한 크기다. */
const BUILD_CACHE_GB = 20;

/** Docker 가 크기를 적는 단위다. 1000 배씩 커진다. */
const SIZE_UNITS = ["B", "kB", "MB", "GB", "TB"];

function sizeBytes(text: string): number {
  const match = /^([\d.]+)([kMGT]?B)$/.exec(text);
  if (!match) throw new StackError(`빌드 캐시 크기를 읽지 못했다: ${text}`);
  return Number(match[1]) * 1000 ** SIZE_UNITS.indexOf(match[2]);
}

export type CachePruneSteps = {
  /** 줄일 수 있는 캐시의 크기다. `47.85GB` 꼴이다. */
  size: () => string;
  /** 빌드 잠금을 잡고 푸는 함수를 돌려준다. 다른 빌드가 쥐고 있으면 기다리지 않고 undefined 다. */
  tryLock: () => (() => void) | undefined;
  prune: (keepBytes: number) => void;
  log: (message: string) => void;
};

/**
 * 빌드 캐시가 상한을 넘으면 오래 쓰지 않은 것부터 상한까지만 줄인다. `limitGb` 는 FOS_LOCAL_BUILD_CACHE_GB 의 값이다.
 * 띄우는 일은 이미 끝났으므로 실패는 한 줄로 알리기만 한다. 줄이는 동안 빌드 잠금을 쥐어 다른 슬롯의 빌드와 겹치지 않는다.
 */
export function pruneBuildCache(steps: CachePruneSteps, limitGb = ""): void {
  try {
    const gb = limitGb.trim() === "" ? BUILD_CACHE_GB : Number(limitGb);
    // 0 에 가까운 값은 캐시를 모두 비우게 된다
    if (!Number.isFinite(gb) || gb < 1)
      throw new StackError(
        `FOS_LOCAL_BUILD_CACHE_GB 는 1 이상의 숫자(GB)다: ${limitGb}`,
      );
    const limit = Math.floor(gb * 1000 ** 3);
    const size = steps.size();
    if (sizeBytes(size) <= limit) return;
    const release = steps.tryLock();
    if (!release) {
      steps.log(
        `빌드 캐시가 ${size} 로 상한 ${gb}GB 를 넘었지만 다른 슬롯이 빌드하는 중이라 줄이지 않는다. 다음 up 이 다시 본다`,
      );
      return;
    }
    try {
      steps.prune(limit);
    } finally {
      release();
    }
    steps.log(
      `빌드 캐시가 ${size} 라 오래 쓰지 않은 것부터 ${gb}GB 까지 줄였다`,
    );
  } catch (error) {
    steps.log(
      `빌드 캐시를 정리하지 못했다. 스택에는 영향이 없다: ${reason(error)}`,
    );
  }
}

/** 캐시 크기를 읽는 시간과 줄이는 시간의 상한이다. 줄이다 끊기면 그때까지 지운 만큼만 줄고, 다음 `up` 이 이어서 줄인다. */
const CACHE_SIZE_MS = 60_000;

const CACHE_PRUNE_MS = 3 * 60_000;

export const DOCKER_CACHE_STEPS: CachePruneSteps = {
  // 이미지와 나눠 쓰는 캐시는 prune 이 세지도 지우지도 않는다. 그것을 뺀 RECLAIMABLE 을 읽어야 상한과 견주는 값이 같다(실측)
  size: () =>
    sh(
      "docker",
      ["system", "df", "--format", "{{.Type}}\t{{.Reclaimable}}"],
      ROOT,
      CACHE_SIZE_MS,
    )
      .split("\n")
      .find((line) => line.startsWith("Build Cache\t"))
      ?.split("\t")[1] ?? "없음",
  tryLock: () => tryBuildLock(),
  prune: (keepBytes) =>
    void sh(
      "docker",
      ["builder", "prune", "-f", "--keep-storage", String(keepBytes)],
      ROOT,
      CACHE_PRUNE_MS,
    ),
  log,
};
