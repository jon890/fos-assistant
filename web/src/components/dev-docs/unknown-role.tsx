import { Notice } from "@/components/ui/notice";

/** 역할을 읽지 못해 「개발 문서」 를 열지 못했을 때의 안내다. 관리자 영역의 안내와 같은 글이고 문서는 싣지 않는다. */
export function DevDocsUnknownRole() {
  return (
    <Notice variant="error" role="alert">
      계정 정보를 읽지 못했어요. 잠시 뒤 다시 열어 주세요.
    </Notice>
  );
}
