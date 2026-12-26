/** 내 파일을 연결한 본인에게 보내는 서버 라우트를 부른다. 응답을 읽고 문구로 바꾸는 일은 부르는 쪽이 한다. */
function post(path: string, body: object): Promise<Response> {
  return fetch(path, {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify(body),
  });
}

export function fetchFileSendTargets(signal: AbortSignal): Promise<Response> {
  return fetch("/api/file-sends/targets", { cache: "no-store", signal });
}

export function previewFileSend(
  connectorId: string,
  fileId: number,
): Promise<Response> {
  return post("/api/file-sends/previews", { connectorId, fileId });
}

/** 받는 사람과 파일은 넘기지 않는다. 확인 창을 열 때 받은 표만 준다. */
export function sendFile(ticket: string): Promise<Response> {
  return post("/api/file-sends", { ticket });
}
