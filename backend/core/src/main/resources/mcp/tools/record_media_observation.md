현재 대화에서 직접 확인한 사진의 모델 관찰만 제출한다.
확인 범위를 coverage에 적는다.
provider/model은 UNKNOWN으로 보존되고 MODEL_UNVERIFIED다.
사용자 정정을 바꾸지 못한다.
충돌은 currentRevision을 다시 읽고 판단한다.
권한 오류는 새 대화에서 재시도한다.
