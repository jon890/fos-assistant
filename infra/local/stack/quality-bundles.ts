// Control Plane 이 기동 때 읽을 품질 묶음 자리를 채운다.
import { mkdirSync, rmSync, writeFileSync } from "node:fs";
import { join } from "node:path";

import { readQualityBundles } from "../shared/quality-bundles.ts";
import { treeHash } from "./content-hash.ts";
import { PATHS } from "./paths.ts";

/** 묶음과 모든 문항의 rev 를 같은 값으로 적는다. */
function withRev(text: string, rev: number): string {
  const bundle = JSON.parse(text) as { questions: object[] };
  return JSON.stringify({
    ...bundle,
    rev,
    questions: bundle.questions.map((question) => ({ ...question, rev })),
  });
}

/**
 * 품질 묶음 자리를 만든다. 운영 묶음에 로컬 시나리오 묶음을 더한다. Control Plane 은 평가 DB 에 붙을 때만 읽는다.
 *
 * 슬롯의 평가 DB 는 다시 띄워도 남아, 문항을 고치고 rev 를 그대로 두면 옛 글로 돈다. 고치는 동안 rev 를 올리지 않아도 되게 부를 때마다 커지는 값을 적는다.
 * 글이 그대로면 서버는 새 버전을 만들지 않는다.
 *
 * @returns 바뀐 묶음이 있는지 견주는 값. 때마다 달라지는 rev 는 넣지 않는다
 */
export function writeBundles(
  bundleDir: string = PATHS.bundles,
  rev = Math.floor(Date.now() / 1000),
): string {
  const { files } = readQualityBundles();
  rmSync(bundleDir, { recursive: true, force: true });
  mkdirSync(bundleDir, { recursive: true });
  for (const [name, text] of files) writeFileSync(join(bundleDir, name), text);
  const hash = treeHash(bundleDir);
  for (const [name, text] of files)
    writeFileSync(join(bundleDir, name), withRev(text, rev));
  return hash;
}
