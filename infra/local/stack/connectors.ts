// 플러그인 묶음 이미지의 설치본과 가짜 플러그인을 Hermes 가 읽는 데이터 자리에 둔다.
import {
  cpSync,
  existsSync,
  mkdirSync,
  mkdtempSync,
  readFileSync,
  readdirSync,
  rmSync,
  writeFileSync,
} from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";

import { treeHash } from "./content-hash.ts";
import { stageFakePlugins } from "./fake-plugins.ts";
import { PATHS } from "./paths.ts";
import { sh, tryRun } from "./process.ts";
import { removeSandboxContainers } from "./side-containers.ts";

/**
 * 플러그인 묶음 이미지의 설치본과 로컬에서만 쓰는 가짜 플러그인(infra/local/fake-plugins)을 데이터 자리에 둔다.
 * 목록은 대시보드 plugin 이 이 폴더에서 스스로 만든다. 가짜까지 담은 표시가 달라지면 폴더를 비우고 다시 둔다.
 * 가짜의 내용 해시를 돌려준다. compose 라벨에 넣어, 가짜만 바뀌어도 Hermes 를 다시 만들게 한다.
 */
export function installConnectors(image: string): string {
  const fakes = mkdtempSync(join(tmpdir(), "fos-local-plugins-"));
  try {
    stageFakePlugins(fakes);
    const fakeTag = treeHash(fakes);
    const marker = join(PATHS.connectors, ".image");
    const installed = `${image} ${fakeTag}`;
    if (existsSync(marker) && readFileSync(marker, "utf-8") === installed)
      return fakeTag;
    const staging = mkdtempSync(join(tmpdir(), "fos-local-connectors-"));
    const id = sh("docker", ["create", image, "/none"]);
    try {
      sh("docker", ["cp", `${id}:/bundle/.`, staging]);
    } finally {
      tryRun("docker", ["rm", "-f", id]);
    }
    // Hermes 가 이 폴더를 바로 붙이고 있어 폴더 자체는 두고 안만 바꾼다. 묶음이 바뀌면 compose 가 Hermes 를 다시 만든다
    mkdirSync(PATHS.connectors, { recursive: true });
    for (const entry of readdirSync(PATHS.connectors))
      rmSync(join(PATHS.connectors, entry), { recursive: true, force: true });
    cpSync(join(staging, "hermes/connectors"), PATHS.connectors, {
      recursive: true,
    });
    cpSync(fakes, PATHS.connectors, { recursive: true });
    rmSync(staging, { recursive: true, force: true });
    // 실행 공간은 플러그인 하위 폴더를 하나씩 붙여 지워진 옛 폴더를 계속 본다. 내려 두면 Hermes 가 다음 사용 때 다시 만든다.
    // 작업 파일과 집은 데이터 자리에 붙인 것이라 남는다
    removeSandboxContainers();
    writeFileSync(marker, installed);
    return fakeTag;
  } finally {
    rmSync(fakes, { recursive: true, force: true });
  }
}
