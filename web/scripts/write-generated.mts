import { randomUUID } from "node:crypto";
import { readFile, rename, rm, writeFile } from "node:fs/promises";

/** 생성한 글을 파일에 쓴다. 내용이 같으면 그대로 두고, 함께 도는 빌드가 쓰다 만 파일을 읽지 않게 이름을 바꿔 넣는다. */
export async function writeGenerated(
  directory: URL,
  name: string,
  source: string,
) {
  const target = new URL(name, directory);
  const current = await readFile(target, "utf8").catch(
    (error: NodeJS.ErrnoException) => {
      if (error.code !== "ENOENT") throw error;
    },
  );
  if (current === source) return;

  const temporary = new URL(`.${name}.${randomUUID()}.tmp`, directory);
  try {
    await writeFile(temporary, source);
    await rename(temporary, target);
  } finally {
    await rm(temporary, { force: true });
  }
}
