ALTER TABLE delegated_subtask
    ADD COLUMN delegation_guidance_text TEXT NULL COMMENT '모델이 맡긴 원래 지시와 별도로 저장하는 선택 보조 브리프. 값이 비어 있으면 별도 안내가 없다';
