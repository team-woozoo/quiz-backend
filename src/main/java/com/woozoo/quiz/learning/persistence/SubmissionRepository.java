package com.woozoo.quiz.learning.persistence;

import com.woozoo.quiz.learning.domain.NewSubmission;
import com.woozoo.quiz.learning.domain.QuestionResult;
import com.woozoo.quiz.learning.domain.QuizSummary;
import com.woozoo.quiz.material.port.EmptyReviewSubmissionCleaner;
import com.woozoo.quiz.quiz.domain.Difficulty;
import com.woozoo.quiz.quiz.domain.QuizFormat;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.List;

@Repository
public class SubmissionRepository implements EmptyReviewSubmissionCleaner {

    private final JdbcClient jdbcClient;

    public SubmissionRepository(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    public long save(NewSubmission newSubmission) {
        return jdbcClient.sql("""
                INSERT INTO submission (user_id, quiz_id)
                VALUES (:userId, :quizId)
                RETURNING id
                """)
                .param("userId", newSubmission.userId())
                .param("quizId", newSubmission.quizId())
                .query(Long.class)
                .single();
    }

    // 오답 노트 복습은 여러 퀴즈의 문제를 한 번에 보내 퀴즈 없이 남긴다
    public long saveReview(long userId) {
        return jdbcClient.sql("""
                INSERT INTO submission (user_id, kind)
                VALUES (:userId, 'REVIEW')
                RETURNING id
                """)
                .param("userId", userId)
                .query(Long.class)
                .single();
    }

    public void saveAnswers(long submissionId, List<QuestionResult> results) {
        for(QuestionResult questionResult : results) {
            jdbcClient.sql("""
                    INSERT INTO submission_answer (submission_id, question_id, selected_option_id, is_correct)
                    VALUES (:submissionId, :questionId, :selectedOptionId, :isCorrect)
                    """)
                    .param("submissionId", submissionId)
                    .param("questionId", questionResult.questionId())
                    .param("selectedOptionId", questionResult.selectedOptionId())
                    .param("isCorrect", questionResult.correct())
                    .update();
        }
    }

    // 퀴즈마다 따로 조회하지 않고 한 번에 가져온다. LATERAL 로 퀴즈마다 가장 최근 제출 하나를 붙이고,
    // 안 푼 퀴즈는 그 제출이 없어 null 이 된다. 자료 없이 만든 퀴즈도 빠지지 않게 자료는 LEFT JOIN 한다.
    // 같은 순간에 제출이 둘이면(같은 트랜잭션 등) id 가 큰 것을 최근으로 본다.
    // materialId 가 null 이면 모든 퀴즈를, 아니면 그 자료로 만든 퀴즈만 준다. null 이면 타입을 알 수 없어 BIGINT 로 알려 준다
    public List<QuizSummary> findQuizSummaries(long userId, Long materialId) {
        return jdbcClient.sql("""
                        SELECT q.id, q.material_id, m.title AS material_title, q.format, q.difficulty, q.created_at,
                               (SELECT count(*) FROM question qu WHERE qu.quiz_id = q.id) AS question_count,
                               (SELECT count(*) FROM submission s WHERE s.quiz_id = q.id) AS submission_count,
                               last.submitted_at AS last_submitted_at,
                               (SELECT count(*) FROM submission_answer sa
                                WHERE sa.submission_id = last.id AND sa.is_correct) AS last_correct_count
                        FROM quiz q
                        LEFT JOIN material m ON m.id = q.material_id
                        LEFT JOIN LATERAL (
                            SELECT s.id, s.submitted_at
                            FROM submission s
                            WHERE s.quiz_id = q.id
                            ORDER BY s.submitted_at DESC, s.id DESC
                            LIMIT 1
                        ) last ON true
                        WHERE q.user_id = :userId
                          AND (CAST(:materialId AS BIGINT) IS NULL OR q.material_id = :materialId)
                        ORDER BY q.id DESC
                        """)
                .param("userId", userId)
                .param("materialId", materialId)
                .query((rs, rowNum) -> toQuizSummary(rs))
                .list();
    }

    // Postgres 드라이버는 timestamptz 를 Instant 로 바로 주지 않아 OffsetDateTime 으로 받아 바꾼다
    private static QuizSummary toQuizSummary(ResultSet rs) throws SQLException {
        OffsetDateTime lastSubmittedAt = rs.getObject("last_submitted_at", OffsetDateTime.class);
        QuizSummary.LastSubmission lastSubmission = lastSubmittedAt == null
                ? null
                : new QuizSummary.LastSubmission(rs.getInt("last_correct_count"), lastSubmittedAt.toInstant());

        return new QuizSummary(
                rs.getLong("id"),
                rs.getObject("material_id", Long.class),
                rs.getString("material_title"),
                QuizFormat.valueOf(rs.getString("format")),
                Difficulty.valueOf(rs.getString("difficulty")),
                rs.getInt("question_count"),
                rs.getObject("created_at", OffsetDateTime.class).toInstant(),
                rs.getInt("submission_count"),
                lastSubmission);
    }

    // 오답노트 복습 제출은 퀴즈가 없어 퀴즈를 따라 지워지지 않는다. 자료를 지워 답이 모두 사라진 복습 제출을 지운다
    @Override
    public int deleteEmptyReviewSubmissions(long userId) {
        return jdbcClient.sql("""
                        DELETE FROM submission s
                        WHERE s.user_id = :userId
                          AND s.kind = 'REVIEW'
                          AND NOT EXISTS (SELECT 1 FROM submission_answer WHERE submission_id = s.id)
                        """)
                .param("userId", userId)
                .update();
    }
}
