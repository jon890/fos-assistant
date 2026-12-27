할 일 응답에 결제를 이어 갈 수 없는 까닭인 `paymentWorkEnded`(맡긴 일이 끝남)와 `paymentWorkWaiting`(맡긴 일이 다른 확인을 기다림)을 더하고, 그런 결제의 "지금 하기" 를 거절하는 오류 code PAYMENT_WORK_ENDED 와 PAYMENT_WORK_WAITING(409)을 더한다.
