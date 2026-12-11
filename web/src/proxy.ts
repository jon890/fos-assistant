// 서버 액션 헤더(`Next-Action`)의 값이 Next 가 만드는 ID 모양이 아닌 POST 를 앱에 닿기 전에 400 으로 돌려보낸다.
// 외부 스캐너가 아무 값(`x` 등)을 넣어 보내면 Next 는 "The Server Reference ID did not match the expected format"
// 에러 로그를 남기고 운영 에러 알림이 울린다. 여기서 막으면 Next 의 액션 처리까지 가지 않아 그 로그가 남지 않는다.
// 로그인 화면이 서버 액션을 쓰므로 헤더가 있는 요청을 모두 막지 않고 모양이 틀린 값만 막는다.

// Next 16.4.6 의 서버 액션 ID 는 정보 바이트 1개와 SHA-1 해시를 소문자 16진수로 이은 42자다.
// Next 는 `next/dist/shared/lib/server-reference-info.js` 의 `mightBeServerReferenceId` 로 길이 42 만 보고,
// 틀리면 위 에러를 만든다. Next 버전을 올리면 그 파일에서 길이가 그대로인지 확인한다.
const SERVER_ACTION_ID = /^[0-9a-f]{42}$/;

const ACTION_HEADER = "next-action";

/** proxy 가 막은 응답에 다는 헤더다. Next 가 직접 낸 400 과 구분한다. */
export const REJECTED_HEADER = "x-proxy-rejected";

/** 서버 액션으로 처리될 POST 인데 ID 모양이 틀렸으면 true 다. Next 는 POST 만 액션으로 처리한다. */
export function isMalformedServerAction(request: Request): boolean {
  if (request.method !== "POST") return false;
  const actionId = request.headers.get(ACTION_HEADER);
  return actionId !== null && !SERVER_ACTION_ID.test(actionId);
}

export function proxy(request: Request): Response | undefined {
  if (isMalformedServerAction(request)) {
    // Next 가 같은 경우에 돌려주는 상태와 본문을 따른다. 로그는 남기지 않는다.
    // Next 도 400 을 돌려주므로, 브라우저 테스트가 proxy 에서 막혔는지 알 수 있게 표시 헤더를 단다.
    return new Response("Invalid Server Action request.", {
      status: 400,
      headers: {
        "content-type": "text/plain; charset=utf-8",
        [REJECTED_HEADER]: "malformed-action-id",
      },
    });
  }
  return undefined;
}

// Next 가 빌드할 때 읽으므로 값을 상수 대신 글자로 둔다. 서버 액션 헤더가 있는 요청에서만 proxy 를 돌린다. 그 밖의 요청은 proxy 를 거치지 않는다.
export const config = {
  matcher: [
    {
      source: "/:path*",
      has: [{ type: "header", key: "next-action" }],
    },
  ],
};
