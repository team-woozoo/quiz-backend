package com.woozoo.quiz.material.application;

import com.woozoo.quiz.TestHashes;
import com.woozoo.quiz.TestcontainersConfiguration;
import com.woozoo.quiz.global.error.BusinessException;
import com.woozoo.quiz.global.error.ErrorCode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

// 자료 삭제는 cascade 에 맡기고, cascade 가 남기는 빈 행(문제 없는 약점 퀴즈, 답 없는 복습 제출, 매핑 없는 개념)을
// 서비스가 지운다. 뒷정리 쿼리를 진짜 DB 에 돌려 확인한다
@Import(TestcontainersConfiguration.class)
@SpringBootTest
@Transactional
class MaterialDeletionTest {

    @Autowired
    MaterialService materialService;
    @Autowired
    JdbcClient jdbcClient;

    private long userId;

    @BeforeEach
    void setUp() {
        userId = insertUser("owner@test.com");
    }

    @Test
    void 자료를_지우면_자료에서_나온_것과_함께_빈_약점_퀴즈와_복습_제출과_개념을_지운다() {
        MaterialFixture deleted = insertMaterial(userId, "3주차");
        Long weaknessQuizId = insertWeaknessQuiz(userId, deleted.userConceptId());
        Long questionId = insertQuestion(weaknessQuizId, deleted);
        Long reviewId = insertReviewSubmission(userId, questionId);

        materialService.delete(userId, deleted.materialId());

        assertThat(countWhere("material", "id", deleted.materialId())).isZero();
        assertThat(countWhere("quiz", "id", weaknessQuizId)).isZero();
        assertThat(countWhere("weakness_target", "quiz_id", weaknessQuizId)).isZero();
        assertThat(countWhere("submission", "id", reviewId)).isZero();
        assertThat(countWhere("user_concept", "id", deleted.userConceptId())).isZero();
    }

    // 약점 퀴즈와 복습 제출은 여러 자료에 걸칠 수 있다. 다른 자료의 문제와 답이 남아 있으면 지우지 않는다
    @Test
    void 다른_자료의_문제와_답이_남은_약점_퀴즈와_복습_제출은_남긴다() {
        MaterialFixture deleted = insertMaterial(userId, "3주차");
        MaterialFixture kept = insertMaterial(userId, "4주차");
        Long weaknessQuizId = insertWeaknessQuiz(userId, deleted.userConceptId());
        Long questionFromDeleted = insertQuestion(weaknessQuizId, deleted, 1);
        Long questionFromKept = insertQuestion(weaknessQuizId, kept, 2);
        Long reviewId = insertReviewSubmission(userId, questionFromDeleted);
        insertAnswer(reviewId, questionFromKept);

        materialService.delete(userId, deleted.materialId());

        assertThat(countWhere("quiz", "id", weaknessQuizId)).isOne();
        assertThat(countWhere("question", "quiz_id", weaknessQuizId)).isOne();
        assertThat(countWhere("submission", "id", reviewId)).isOne();
        assertThat(countWhere("user_concept", "id", kept.userConceptId())).isOne();
        assertThat(countWhere("material", "id", kept.materialId())).isOne();
    }

    // 뒷정리는 사용자 단위로 돈다. 다른 사용자의 빈 행은 건드리지 않는다
    @Test
    void 다른_사용자의_빈_행은_지우지_않는다() {
        MaterialFixture deleted = insertMaterial(userId, "3주차");
        long otherId = insertUser("other@test.com");
        Long otherConceptId = insert("INSERT INTO user_concept (user_id, name, description) VALUES (?, '개념', '설명') RETURNING id",
                otherId);
        Long otherQuizId = insertWeaknessQuiz(otherId, otherConceptId);

        materialService.delete(userId, deleted.materialId());

        assertThat(countWhere("user_concept", "id", otherConceptId)).isOne();
        assertThat(countWhere("quiz", "id", otherQuizId)).isOne();
    }

    @Test
    void 남의_자료는_찾을_수_없다고_하고_지우지_않는다() {
        MaterialFixture others = insertMaterial(insertUser("other@test.com"), "3주차");

        Throwable thrown = catchThrowable(() -> materialService.delete(userId, others.materialId()));

        assertErrorCode(thrown, ErrorCode.MATERIAL_NOT_FOUND);
        assertThat(countWhere("material", "id", others.materialId())).isOne();
    }

    @Test
    void 없는_자료는_찾을_수_없다고_한다() {
        assertErrorCode(catchThrowable(() -> materialService.delete(userId, Long.MAX_VALUE)),
                ErrorCode.MATERIAL_NOT_FOUND);
    }

    // 생성은 자료를 읽은 뒤 그 자료를 가리키는 문제를 저장한다. 그 사이 자료가 지워지면 저장이 외래 키에 걸린다
    @Test
    void 그_자료로_생성_중이면_지우지_않는다() {
        MaterialFixture material = insertMaterial(userId, "3주차");
        insert("INSERT INTO generation_job (user_id, material_id, kind, format, difficulty, status) VALUES (?, ?, 'NORMAL', 'OX', 'NORMAL', 'PROCESSING') RETURNING id",
                userId, material.materialId());

        Throwable thrown = catchThrowable(() -> materialService.delete(userId, material.materialId()));

        assertErrorCode(thrown, ErrorCode.GENERATION_IN_PROGRESS);
        assertThat(countWhere("material", "id", material.materialId())).isOne();
    }

    // 약점 작업은 자료를 가리키지 않아 어느 자료의 개념을 읽는지 알 수 없다. 짧은 동안이라 모든 자료의 삭제를 막는다
    @Test
    void 약점_퀴즈를_생성_중이면_지우지_않는다() {
        MaterialFixture material = insertMaterial(userId, "3주차");
        insert("INSERT INTO generation_job (user_id, kind, format, difficulty, status) VALUES (?, 'WEAKNESS', 'OX', 'NORMAL', 'PENDING') RETURNING id",
                userId);

        Throwable thrown = catchThrowable(() -> materialService.delete(userId, material.materialId()));

        assertErrorCode(thrown, ErrorCode.GENERATION_IN_PROGRESS);
        assertThat(countWhere("material", "id", material.materialId())).isOne();
    }

    @Test
    void 다른_자료로_생성_중이면_지울_수_있다() {
        MaterialFixture deleted = insertMaterial(userId, "3주차");
        MaterialFixture generating = insertMaterial(userId, "4주차");
        insert("INSERT INTO generation_job (user_id, material_id, kind, format, difficulty, status) VALUES (?, ?, 'NORMAL', 'OX', 'NORMAL', 'PROCESSING') RETURNING id",
                userId, generating.materialId());

        materialService.delete(userId, deleted.materialId());

        assertThat(countWhere("material", "id", deleted.materialId())).isZero();
    }

    @Test
    void 끝난_작업은_삭제를_막지_않는다() {
        MaterialFixture material = insertMaterial(userId, "3주차");
        insert("INSERT INTO generation_job (user_id, material_id, kind, format, difficulty, status) VALUES (?, ?, 'NORMAL', 'OX', 'NORMAL', 'DONE') RETURNING id",
                userId, material.materialId());

        materialService.delete(userId, material.materialId());

        assertThat(countWhere("material", "id", material.materialId())).isZero();
    }

    private record MaterialFixture(Long materialId, Long chunkId, Long conceptId, Long userConceptId) {
    }

    private long insertUser(String email) {
        return insert("INSERT INTO users (email, password_hash, nickname) VALUES (?, 'hash', 'tester') RETURNING id", email);
    }

    private MaterialFixture insertMaterial(long ownerId, String title) {
        Long materialId = insert("INSERT INTO material (owner_id, title, original_filename, file_type, total_page_count, content_hash) VALUES (?, ?, ?, 'PDF', 10, ?) RETURNING id",
                ownerId, title, title + ".pdf", TestHashes.unique());
        Long chunkId = insert("INSERT INTO material_chunk (material_id, seq, page_no, content) VALUES (?, 1, 1, '본문') RETURNING id",
                materialId);
        Long conceptId = insert("INSERT INTO material_concept (material_id, name, description, tags) VALUES (?, '개념', '설명', '{}') RETURNING id",
                materialId);
        Long userConceptId = insert("INSERT INTO user_concept (user_id, name, description) VALUES (?, '개념', '설명') RETURNING id",
                ownerId);
        execute("INSERT INTO concept_mapping (material_concept_id, user_concept_id) VALUES (?, ?)", conceptId, userConceptId);
        return new MaterialFixture(materialId, chunkId, conceptId, userConceptId);
    }

    private Long insertWeaknessQuiz(long ownerId, Long userConceptId) {
        Long quizId = insert("INSERT INTO quiz (user_id, kind, format, difficulty) VALUES (?, 'WEAKNESS', 'OX', 'NORMAL') RETURNING id",
                ownerId);
        insert("INSERT INTO weakness_target (quiz_id, user_concept_id) VALUES (?, ?) RETURNING id", quizId, userConceptId);
        return quizId;
    }

    private Long insertQuestion(Long quizId, MaterialFixture material) {
        return insertQuestion(quizId, material, 1);
    }

    private Long insertQuestion(Long quizId, MaterialFixture material, int orderNo) {
        return insert("""
                INSERT INTO question (quiz_id, order_no, material_concept_id, source_chunk_id, source_quote, cognitive_type, content, explanation)
                VALUES (?, ?, ?, ?, '본문', 'REMEMBER', '문제', '해설')
                RETURNING id
                """, quizId, orderNo, material.conceptId(), material.chunkId());
    }

    private Long insertReviewSubmission(long ownerId, Long questionId) {
        Long submissionId = insert("INSERT INTO submission (user_id, kind) VALUES (?, 'REVIEW') RETURNING id", ownerId);
        insertAnswer(submissionId, questionId);
        return submissionId;
    }

    private void insertAnswer(Long submissionId, Long questionId) {
        insert("INSERT INTO submission_answer (submission_id, question_id, is_correct) VALUES (?, ?, false) RETURNING id",
                submissionId, questionId);
    }

    private Long insert(String sql, Object... params) {
        return jdbcClient.sql(sql).params(params).query(Long.class).single();
    }

    private void execute(String sql, Object... params) {
        jdbcClient.sql(sql).params(params).update();
    }

    // 테이블과 열 이름은 이 파일의 문자열에서만 온다
    private Long countWhere(String table, String column, Long value) {
        return jdbcClient.sql("SELECT COUNT(*) FROM " + table + " WHERE " + column + " = ?")
                .params(value)
                .query(Long.class)
                .single();
    }

    private static void assertErrorCode(Throwable thrown, ErrorCode errorCode) {
        assertThat(thrown).isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(errorCode);
    }
}
