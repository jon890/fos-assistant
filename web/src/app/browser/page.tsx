import { redirect } from "next/navigation";

/**
 * 예전 「내 브라우저」 화면의 주소다. 화면을 없앴으므로 「외부 서비스 연결」 화면의 브라우저 칸으로 보낸다. 검색어(`url`, `tab`)는 버린다
 * (handoff-screen 스펙 REQ9, DECISION16).
 */
export default function BrowserPage() {
  redirect("/connections#browser");
}
