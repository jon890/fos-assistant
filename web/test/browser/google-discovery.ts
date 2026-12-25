/**
 * 브라우저 검사의 웹 서버가 Google 로그인 설정(OIDC discovery)을 인터넷 없이 받게 한다. `web-server.ts` 가 서버를
 * 띄울 때 `--import` 로 먼저 읽힌다.
 *
 * <p>Auth.js 는 로그인을 시작할 때마다 Google 인증 화면의 주소를 이 문서에서 읽는다. 이 요청은 브라우저가 아니라 웹
 * 서버가 보내므로 `page.route` 로 가로챌 수 없다. 대역이 없으면 실제 Google 과의 연결이 한 번 끊길 때마다
 * `signin-server-action.spec.ts` 가 실패한다. 제품 코드에는 검사용 분기를 두지 않는다.
 */
const DISCOVERY_URL =
  "https://accounts.google.com/.well-known/openid-configuration";

const realFetch = globalThis.fetch;

globalThis.fetch = (input, init) => {
  const url = input instanceof Request ? input.url : String(input);
  if (url !== DISCOVERY_URL) return realFetch(input, init);
  return Promise.resolve(
    Response.json({
      issuer: "https://accounts.google.com",
      authorization_endpoint: "https://accounts.google.com/o/oauth2/v2/auth",
    }),
  );
};
