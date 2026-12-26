import { randomBytes } from "node:crypto";
import {
  chmodSync,
  existsSync,
  mkdirSync,
  readFileSync,
  renameSync,
  rmSync,
  writeFileSync,
} from "node:fs";
import { dirname, join } from "node:path";

/** 파일이 없으면 undefined 다. JSON 이 아니면 던진다. */
export function readJsonFile(filePath: string): unknown {
  if (!existsSync(filePath)) return undefined;
  try {
    return JSON.parse(readFileSync(filePath, "utf8"));
  } catch {
    throw new Error(`사용량 파일이 계약과 다르다: ${filePath}`);
  }
}

/** 같은 디렉터리의 임시 파일에 쓰고 이름을 바꿔, 쓰다가 끊겨도 앞 기록이 남게 한다. 소유자만 읽고 쓴다. */
export function writeJsonFileAtomically(
  filePath: string,
  value: unknown,
  temporaryPrefix: string,
): void {
  const directory = dirname(filePath);
  if (!existsSync(directory))
    mkdirSync(directory, { recursive: true, mode: 0o700 });
  const temporary = join(
    directory,
    `${temporaryPrefix}.${process.pid}.${randomBytes(6).toString("hex")}.tmp`,
  );
  try {
    writeFileSync(temporary, `${JSON.stringify(value, null, 2)}\n`, {
      mode: 0o600,
      flag: "wx",
    });
    chmodSync(temporary, 0o600);
    renameSync(temporary, filePath);
  } catch (error) {
    rmSync(temporary, { force: true });
    throw error;
  }
}
