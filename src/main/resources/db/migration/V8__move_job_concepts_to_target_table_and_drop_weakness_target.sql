CREATE TABLE generation_job_target (
    job_id          BIGINT NOT NULL REFERENCES generation_job (id) ON DELETE CASCADE,
    user_concept_id BIGINT NOT NULL REFERENCES user_concept (id) ON DELETE CASCADE,
    PRIMARY KEY (job_id, user_concept_id)
);
CREATE INDEX idx_generation_job_target_user_concept_id ON generation_job_target (user_concept_id);

DROP TABLE weakness_target;

-- 이전 작업의 대상 개념도 연결 테이블로 옮긴 뒤 칸을 지운다
INSERT INTO generation_job_target (job_id, user_concept_id)
SELECT id, user_concept_id FROM generation_job WHERE user_concept_id IS NOT NULL;

ALTER TABLE generation_job
    DROP CONSTRAINT ck_generation_job_user_concept,
    DROP COLUMN user_concept_id;
