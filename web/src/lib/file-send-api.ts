/** 누를 때마다 새로 만드는 번호다. 평문 HTTP 에서도 돌게 `crypto.randomUUID` 를 쓰지 않는다. */
function newRequestId(): string {
  const bytes = crypto.getRandomValues(new Uint8Array(16));
  bytes[6] = (bytes[6] & 0x0f) | 0x40;
  bytes[8] = (bytes[8] & 0x3f) | 0x80;
  const hex = Array.from(bytes, (byte) =>
    byte.toString(16).padStart(2, "0"),
  ).join("");
  return hex.replace(/^(.{8})(.{4})(.{4})(.{4})(.{12})$/, "$1-$2-$3-$4-$5");
}

export function fetchFileSendTargets(signal: AbortSignal): Promise<Response> {
  return fetch("/api/file-sends/targets", { cache: "no-store", signal });
}

/** 내 파일을 연결한 본인에게 보낸다. 받는 사람은 넘기지 않는다. 응답을 읽고 문구로 바꾸는 일은 부르는 쪽이 한다. */
export function sendFile(
  connectorId: string,
  fileId: number,
): Promise<Response> {
  return fetch("/api/file-sends", {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify({ connectorId, fileId, requestId: newRequestId() }),
  });
}
