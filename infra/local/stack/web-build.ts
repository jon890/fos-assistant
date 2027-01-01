// 웹 이미지에 넣는 빌드 원본과 이미지 이름을 함께 정한다.
import { randomUUID } from "node:crypto";

import { composeArgs } from "./compose.ts";
import { contentHash } from "./content-hash.ts";
import { imageExists } from "./images.ts";
import { ROOT } from "./paths.ts";
import { StackError, longRun, sh, tryRun } from "./process.ts";
import { type SourceBuild, sourceBuild } from "./source-build.ts";

export function webBuild(root = ROOT): SourceBuild {
  return sourceBuild(contentHash(["web", "contracts"], root), root);
}

/** 셸 환경에 같은 이름이 있어도 이번 계획의 태그와 빌드 인자를 Compose 에 준다. */
export function webComposeEnv(
  build: SourceBuild,
  tag = build.sourceTag,
  env = process.env,
): NodeJS.ProcessEnv {
  return { ...env, WEB_TAG: tag, WEB_SOURCE_COMMIT: build.sourceCommit };
}

const imageName = (tag: string) => `fos-local-web:${tag}`;

type WebImageSteps = {
  exists: (image: string) => boolean;
  current: () => SourceBuild;
  build: (tag: string, plan: SourceBuild) => void;
  promote: (from: string, to: string) => void;
  discard: (image: string) => void;
};

/** 빌드 잠금 안에서 쓴다. 원본이 바뀐 빌드는 다시 쓸 이름에 올리지 않는다. */
export function ensureWebImage(
  plan: SourceBuild,
  steps: WebImageSteps = WEB_IMAGE_STEPS,
): void {
  const target = imageName(plan.sourceTag);
  if (steps.exists(target)) return;
  const checkSource = () => {
    const now = steps.current();
    if (
      now.sourceTag !== plan.sourceTag ||
      now.sourceCommit !== plan.sourceCommit
    )
      throw new StackError("웹 빌드의 원본이 바뀌었다. 다시 up 한다");
  };
  checkSource();
  const temporaryTag = `pending-${randomUUID()}`;
  const temporary = imageName(temporaryTag);
  try {
    steps.build(temporaryTag, plan);
    checkSource();
    steps.promote(temporary, target);
  } finally {
    steps.discard(temporary);
  }
}

const WEB_IMAGE_STEPS: WebImageSteps = {
  exists: imageExists,
  current: () => webBuild(),
  build: (tag, plan) =>
    longRun(
      "build-web",
      "docker",
      composeArgs(["build", "web"]),
      ROOT,
      webComposeEnv(plan, tag),
    ),
  promote: (from, to) => void sh("docker", ["image", "tag", from, to]),
  discard: (image) => void tryRun("docker", ["image", "rm", image]),
};
