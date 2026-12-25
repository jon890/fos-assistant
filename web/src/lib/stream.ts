/** 정한 시간 동안 주석 줄도 오지 않아 끊긴 것으로 본 스트림이다. */
export class StreamSilentError extends Error {}

/** 다음 조각을 읽는다. `silentMs` 를 주면 그동안 아무것도 오지 않을 때 읽기를 그만두고 예외를 던진다. */
async function readChunk(
  reader: ReadableStreamDefaultReader<Uint8Array>,
  silentMs: number | undefined,
) {
  if (silentMs === undefined) return reader.read();
  let timer: ReturnType<typeof setTimeout> | undefined;
  const silent = new Promise<never>((_, reject) => {
    timer = setTimeout(
      () => reject(new StreamSilentError("응답 연결이 조용해요.")),
      silentMs,
    );
  });
  try {
    return await Promise.race([reader.read(), silent]);
  } catch (reason) {
    void reader.cancel().catch(() => {});
    throw reason;
  } finally {
    clearTimeout(timer);
  }
}

export async function readEventStream<T>(
  response: Response,
  /** `name` 은 `event:` 줄의 이름이다. 없으면 `message` 다. */
  onEvent: (event: T, name: string) => void | Promise<void>,
  {
    silentMs,
    onChunk,
  }: {
    /** 서버가 주석 줄을 주기로 보내는 스트림에서, 이만큼 조용하면 끊긴 것으로 본다. 사건을 처리하는 시간은 세지 않는다 */
    silentMs?: number;
    /** 주석 줄을 포함해 무엇이든 받을 때마다 부른다 */
    onChunk?: () => void;
  } = {},
): Promise<void> {
  if (!response.body) throw new Error("응답 연결이 없어요.");

  const reader = response.body.getReader();
  const decoder = new TextDecoder();
  let buffer = "";
  let data: string[] = [];
  let name = "message";

  const flush = async () => {
    const event = name;
    name = "message";
    if (data.length === 0) return;
    const payload = data.join("\n");
    data = [];
    await onEvent(JSON.parse(payload) as T, event);
  };

  const consumeLine = async (line: string) => {
    if (line === "") {
      await flush();
    } else if (!line.startsWith(":") && line.startsWith("data:")) {
      data.push(line.slice(5).trimStart());
    } else if (line.startsWith("event:")) {
      name = line.slice(6).trim();
    }
  };

  while (true) {
    const { value, done } = await readChunk(reader, silentMs);
    onChunk?.();
    buffer += decoder.decode(value, { stream: !done });
    const lines = buffer.split(/\r?\n/);
    buffer = lines.pop() ?? "";
    for (const line of lines) await consumeLine(line);
    if (done) break;
  }
  if (buffer.length > 0) await consumeLine(buffer);
  await flush();
}
