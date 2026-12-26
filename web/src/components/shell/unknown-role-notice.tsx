import { Notice } from "@/components/ui/notice";

/** 역할을 읽지 못해 관리자만 여는 화면을 열지 못했을 때의 안내다. 관리자 영역과 「개발 문서」 가 함께 쓴다. */
export function UnknownRoleNotice() {
  return (
    <Notice variant="error" role="alert">
      계정 정보를 읽지 못했어요. 잠시 뒤 다시 열어 주세요.
    </Notice>
  );
}
