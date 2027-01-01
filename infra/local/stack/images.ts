// 로컬 이미지의 이름을 정하고, 쓰지 않는 옛 이미지를 고르고 지운다.
import { existsSync, readFileSync, readdirSync, statSync } from "node:fs";
import { join } from "node:path";

import {
  DEFAULT_DATA_ROOT,
  SLOTS_ROOT,
  parseEnvFile,
  isOrdinarySlotData,
} from "../shared/config.ts";
import { requireOrdinaryDataRoot } from "../shared/disposable-namespace.ts";
import { IMAGE_LOCK } from "./compose.ts";
import { isLocalProject } from "./containers.ts";
import { withBuildLock } from "./locks.ts";
import { COMPOSE_ENV } from "./paths.ts";
import { StackError, log, reason, sh, tryRun } from "./process.ts";

export function imageExists(image: string): boolean {
  return tryRun("docker", ["image", "inspect", image]);
}

/**
 * 종류마다 남길 최근 이미지 수다. 여기 없는 이름의 이미지는 지우지 않는다. 쓰는 중인 이미지는 이 수와 상관없이 남는다.
 * 브랜치마다 바뀌는 web, browser, connectors 는 없어져도 1~2분이면 다시 만들어 최근 셋만 남긴다.
 * 드물게 바뀌고 한 벌이 수 GB 인 나머지는 지금 것과 바로 앞의 것만 남긴다.
 */
export const KEPT_IMAGES: Record<string, number> = {
  "fos-local-web": 3,
  "fos-local-browser": 3,
  "fos-local-connectors": 3,
  "fos-local-hermes": 2,
  "fos-local-hermes-base": 2,
  "fos-local-sandbox": 2,
};

/** compose.env 에서 이미지 이름을 정하는 칸이다. */
export type ImageTags = {
  HERMES_TAG: string;
  HERMES_DOCKERFILE_TAG: string;
  BROWSER_BASE_IMAGE: string;
  BROWSER_IMAGE: string;
  CONNECTORS_TAG: string;
  SANDBOX_IMAGE: string;
  WEB_TAG: string;
};

/** compose.env 의 값이 가리키는 이미지 이름이다. 열쇠는 compose 의 서비스 이름이다. */
export function stackImages(values: ImageTags) {
  return {
    "hermes-base": `fos-local-hermes-base:${values.HERMES_TAG}`,
    hermes: `fos-local-hermes:${values.HERMES_TAG}-${values.HERMES_DOCKERFILE_TAG}`,
    browser: values.BROWSER_BASE_IMAGE,
    "browser-user": values.BROWSER_IMAGE,
    connectors: `fos-local-connectors:${values.CONNECTORS_TAG}`,
    sandbox: values.SANDBOX_IMAGE,
    web: `fos-local-web:${values.WEB_TAG}`,
  };
}

export type LocalImage = { name: string; created: number };

/** `stackImages` 가 지은 이름에서 그 이미지를 만들 때 쓴 바탕 이미지의 이름을 꺼낸다. 바탕이 없으면 빈 배열이다. */
function baseImage(name: string): string[] {
  const hermes = /^fos-local-hermes:([^-]+)-/.exec(name);
  if (hermes) return [`fos-local-hermes-base:${hermes[1]}`];
  const browser = /^(fos-local-browser:.+)-u\d+$/.exec(name);
  return browser ? [browser[1]] : [];
}

/**
 * 지울 이미지 이름이다. 종류마다 최근 것과 `used` 에 있는 것, 그 둘의 바탕 이미지를 뺀 나머지다.
 * 바탕은 컨테이너가 직접 쓰지 않지만, 없으면 그 슬롯의 다음 `up` 이 다시 만든다. hermes-base 는 5~9분이 걸린다.
 */
export function staleImages(images: LocalImage[], used: string[]): string[] {
  const kinds = Object.entries(KEPT_IMAGES).map(([kind, keep]) => {
    const names = images
      .filter(
        ({ name }) => name.startsWith(`${kind}:`) && !name.endsWith(":<none>"),
      )
      .sort((a, b) => b.created - a.created)
      .map(({ name }) => name);
    return { recent: names.slice(0, keep), old: names.slice(keep) };
  });
  const kept = [...used, ...kinds.flatMap(({ recent }) => recent)];
  const keptOrBase = new Set([...kept, ...kept.flatMap(baseImage)]);
  return kinds
    .flatMap(({ old }) => old)
    .filter((name) => !keptOrBase.has(name));
}

/** compose.env 를 적고 이 시간이 지나지 않은 슬롯은 아직 `up` 이 도는 중일 수 있다고 본다. 첫 빌드 30분과 빌드 차례를 기다리는 시간보다 넉넉하게 둔다. */
const UP_WINDOW_MS = 6 * 60 * 60 * 1000;

/**
 * 최근에 적은 compose.env 들이 가리키는 이미지다. `up` 은 이미지가 있는지 보기 전에 이 파일을 적으므로,
 * 막 만들었거나 곧 쓸 이미지가 아직 컨테이너가 없어도 여기 있다.
 */
export function recentStackImages(
  composeEnvs: string[],
  now = Date.now(),
): string[] {
  return composeEnvs.flatMap((file) => {
    const written = statSync(file, { throwIfNoEntry: false })?.mtimeMs;
    if (written === undefined || now - written > UP_WINDOW_MS) return [];
    // 다른 브랜치가 적은 파일에는 없는 칸이 있을 수 있다. 빈 이름은 아래에서 뺀다
    const values = Object.fromEntries(
      parseEnvFile(readFileSync(file, "utf-8")),
    ) as ImageTags;
    return Object.values(stackImages(values)).filter(Boolean);
  });
}

/** 모든 슬롯의 compose.env 자리다. */
function slotComposeEnvs(): string[] {
  requireOrdinaryDataRoot(SLOTS_ROOT);
  const slots = existsSync(SLOTS_ROOT) ? readdirSync(SLOTS_ROOT) : [];
  const roots = [
    DEFAULT_DATA_ROOT,
    ...slots
      .filter((name) => isOrdinarySlotData(name, join(SLOTS_ROOT, name)))
      .map((name) => join(SLOTS_ROOT, name)),
  ];
  return [
    ...new Set([COMPOSE_ENV, ...roots.map((r) => join(r, "run/compose.env"))]),
  ];
}

function localImages(): LocalImage[] {
  return sh("docker", [
    "images",
    "--filter",
    "reference=fos-local-*",
    "--format",
    "{{.Repository}}:{{.Tag}}\t{{.CreatedAt}}",
  ])
    .split("\n")
    .filter(Boolean)
    .map((line) => {
      // 시각은 "2026-01-02 03:04:05 +0900 KST" 꼴이다. 끝의 시간대 이름은 Date 가 읽지 못해 뺀다
      const [name, at] = line.split("\t");
      const created = Date.parse(at.split(" ").slice(0, 3).join(" "));
      if (Number.isNaN(created))
        throw new StackError(`이미지를 만든 시각을 읽지 못했다: ${line}`);
      return { name, created };
    });
}

/**
 * 어느 컨테이너든(멈춘 것도) 쓰는 이미지와, 슬롯의 컨테이너가 나중에 띄울 이미지다.
 * 브라우저와 실행 공간은 쓸 때 컨테이너를 만들어, 그 전에는 backend 와 docker-proxy 의 환경 변수에만 이름이 있다.
 */
function containerImages(): string[] {
  const containers = sh("docker", [
    "ps",
    "-a",
    "--format",
    '{{.ID}}\t{{.Image}}\t{{.Label "com.docker.compose.project"}}',
  ])
    .split("\n")
    .filter(Boolean)
    .map((line) => line.split("\t"));
  const slots = containers
    // 마지막 줄의 컨테이너에 라벨이 없으면 끝의 빈 칸이 잘려 셋째 값이 없다
    .filter(([, , project = ""]) => isLocalProject(project))
    .map(([id]) => id);
  // 환경 변수에는 비밀값도 있어 이미지 이름 둘만 꺼낸다
  const later =
    slots.length === 0
      ? ""
      : sh("docker", [
          "inspect",
          "--format",
          '{{range .Config.Env}}{{$e := split . "="}}{{if or (eq (index $e 0) "ASSISTANT_BROWSER_IMAGE") (eq (index $e 0) "SANDBOX_IMAGE")}}{{println (index $e 1)}}{{end}}{{end}}',
          ...slots,
        ]);
  return [
    ...containers.map(([, image]) => image),
    ...later.split("\n").filter(Boolean),
  ];
}

export type PruneSteps = {
  locked: (run: () => void) => void;
  images: () => LocalImage[];
  used: () => string[];
  remove: (image: string) => void;
  log: (message: string) => void;
};

/** 쓰지 않는 옛 이미지를 지운다. 띄우는 일은 이미 끝났으므로 실패는 한 줄로 알리기만 한다. */
export function pruneImages(steps: PruneSteps): void {
  try {
    steps.locked(() => {
      const removed: string[] = [];
      const failed: string[] = [];
      let why = "";
      for (const image of staleImages(steps.images(), steps.used()))
        try {
          steps.remove(image);
          removed.push(image);
        } catch (error) {
          failed.push(image);
          why ||= reason(error);
        }
      if (removed.length > 0)
        steps.log(
          `쓰지 않는 옛 이미지 ${removed.length}개를 지웠다: ${removed.join(", ")}`,
        );
      if (failed.length > 0)
        steps.log(
          `옛 이미지 ${failed.length}개를 지우지 못했다. 스택에는 영향이 없다: ${failed.join(", ")}. 첫 까닭: ${why}`,
        );
    });
  } catch (error) {
    steps.log(
      `옛 이미지를 정리하지 못했다. 스택에는 영향이 없다: ${reason(error)}`,
    );
  }
}

/** Docker 와 모든 슬롯의 지금 상태를 읽어 정리하는 단계다. 강제 선택지를 쓰지 않아 컨테이너가 쓰는 이미지는 Docker 도 거절한다. */
export const DOCKER_PRUNE_STEPS: PruneSteps = {
  locked: (run) => withBuildLock("옛 이미지 정리", run, IMAGE_LOCK),
  images: localImages,
  used: () => [...recentStackImages(slotComposeEnvs()), ...containerImages()],
  remove: (image) => void sh("docker", ["image", "rm", image]),
  log,
};
