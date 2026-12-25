// Control Plane 이 기동 때 읽을 품질 묶음 자리를 채운다.
import { mkdirSync, rmSync, writeFileSync } from "node:fs";
import { join } from "node:path";

import { readQualityBundles } from "../shared/quality-bundles.ts";
import { treeHash } from "./content-hash.ts";
import { PATHS } from "./paths.ts";

/** 품질 묶음 자리를 만든다. 운영 묶음에 로컬 시나리오 묶음을 더한다. Control Plane 은 기동 때만 읽는다. */
export function writeBundles(bundleDir: string = PATHS.bundles): string {
  const { files } = readQualityBundles();
  rmSync(bundleDir, { recursive: true, force: true });
  mkdirSync(bundleDir, { recursive: true });
  for (const [name, text] of files) writeFileSync(join(bundleDir, name), text);
  return treeHash(bundleDir);
}
