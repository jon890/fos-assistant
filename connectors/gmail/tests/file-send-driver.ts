import { runGmailServer } from "../src/server.ts";

// 파일 보내기 테스트가 띄우는 프로세스다. 인자로 받은 가짜 Google 만 부른다.
const url = process.argv[2]!;
await runGmailServer({
  tokenUrl: `${url}/token`,
  apiBase: `${url}/gmail`,
  uploadBase: `${url}/upload`,
});
