package com.woozoo.quiz.quiz.application;

import com.woozoo.quiz.TestHashes;
import com.woozoo.quiz.SyncTaskExecutorConfiguration;
import com.woozoo.quiz.TestcontainersConfiguration;
import com.woozoo.quiz.auth.domain.NewUser;
import com.woozoo.quiz.auth.persistence.UserRepository;
import com.woozoo.quiz.concept.domain.ConceptTag;
import com.woozoo.quiz.concept.persistence.MaterialConceptRepository;
import com.woozoo.quiz.global.error.BusinessException;
import com.woozoo.quiz.global.error.ErrorCode;
import com.woozoo.quiz.material.domain.FileType;
import com.woozoo.quiz.material.domain.MaterialChunk;
import com.woozoo.quiz.material.domain.NewMaterial;
import com.woozoo.quiz.material.domain.StoredChunk;
import com.woozoo.quiz.material.persistence.MaterialRepository;
import com.woozoo.quiz.quiz.domain.CognitiveType;
import com.woozoo.quiz.quiz.domain.Difficulty;
import com.woozoo.quiz.quiz.domain.GenerationJob;
import com.woozoo.quiz.quiz.domain.GenerationStatus;
import com.woozoo.quiz.quiz.domain.NewQuestion;
import com.woozoo.quiz.quiz.domain.NewQuiz;
import com.woozoo.quiz.quiz.domain.QuizFormat;
import com.woozoo.quiz.quiz.domain.QuizKind;
import com.woozoo.quiz.quiz.persistence.GenerationJobRepository;
import com.woozoo.quiz.quiz.persistence.QuizRepository;
import com.woozoo.quiz.quiz.port.AssignedConcept;
import com.woozoo.quiz.quiz.port.GeneratedOption;
import com.woozoo.quiz.quiz.port.GeneratedQuestion;
import com.woozoo.quiz.quiz.port.GeneratedQuiz;
import com.woozoo.quiz.quiz.port.QuizGenerationRequest;
import com.woozoo.quiz.quiz.port.SourceChunk;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.entry;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

// 고른 개념으로 퀴즈를 만들 때 생성기에 무엇을 보내고, 결과를 어디에 붙여 저장하는지 실제 DB 로 본다.
// 자료는 1·3·4쪽에 글자가 있고, "TCP 연결 과정" 은 1·4쪽, "UDP 특징" 은 3쪽에 나온다
@Import({TestcontainersConfiguration.class, SyncTaskExecutorConfiguration.class})
@SpringBootTest
@Transactional
class ConceptsQuizGenerationTest {

    private static final String PAGE_1 = "TCP는 연결 지향 프로토콜이다.";
    private static final String PAGE_3 = "UDP는 비연결형 프로토콜이다.";
    private static final String PAGE_4 = "TCP는 3-way handshake로 연결을 맺는다.";

    @MockitoBean
    ParallelQuizGenerator parallelQuizGenerator;

    @Autowired
    QuizGenerationService quizGenerationService;
    @Autowired
    UserRepository userRepository;
    @Autowired
    MaterialRepository materialRepository;
    @Autowired
    MaterialConceptRepository materialConceptRepository;
    @Autowired
    QuizRepository quizRepository;
    @Autowired
    GenerationJobRepository generationJobRepository;
    @Autowired
    JdbcClient jdbcClient;
    @Value("${quiz.generation.concepts.single-question-count}")
    int singleQuestionCount;
    @Value("${quiz.generation.concepts.per-concept-question-count}")
    int perConceptQuestionCount;
    @Value("${quiz.generation.concepts.max-count}")
    int maxCount;
    @Value("${quiz.generation.daily-limit}")
    int dailyLimit;

    long userId;
    long materialId;
    Map<Integer, Long> chunkIdByPage;
    long tcp;
    long udp;

    @BeforeEach
    void setup() {
        userId = userRepository.save(new NewUser("concepts@test.com", "1234", "홍길동"));
        materialId = materialRepository.save(new NewMaterial(userId, "네트워크 5강", "05.pdf", FileType.PDF, 30, TestHashes.unique()));
        materialRepository.saveChunks(materialId, List.of(
                new MaterialChunk(1, 1, PAGE_1), new MaterialChunk(2, 3, PAGE_3), new MaterialChunk(3, 4, PAGE_4)));
        List<StoredChunk> chunks = materialRepository.findChunks(materialId);
        chunkIdByPage = Map.of(1, chunks.get(0).id(), 3, chunks.get(1).id(), 4, chunks.get(2).id());

        // 두 개념 모두 기억, 이해, 적용을 허용한다
        tcp = materialConceptRepository.save(materialId, "TCP 연결 과정", "연결을 맺고 끊는 과정",
                List.of(ConceptTag.CONTRAST, ConceptTag.RULE));
        materialConceptRepository.linkChunk(tcp, chunkIdByPage.get(1));
        materialConceptRepository.linkChunk(tcp, chunkIdByPage.get(4));
        udp = materialConceptRepository.save(materialId, "UDP 특징", "비연결형 전송",
                List.of(ConceptTag.CONTRAST, ConceptTag.RULE));
        materialConceptRepository.linkChunk(udp, chunkIdByPage.get(3));
    }

    // 기본 판정기는 모두 REMEMBER 로 판정하므로, 판정에서 떨어지지 않게 같은 유형을 붙인다
    private static GeneratedQuestion question(int conceptNo, String content, String quote, int seq) {
        return new GeneratedQuestion(conceptNo, content, quote, CognitiveType.REMEMBER, "해설",
                List.of(new GeneratedOption("O", true), new GeneratedOption("X", false)), seq);
    }

    private void generatorAnswers(GeneratedQuestion... questions) {
        given(parallelQuizGenerator.generate(any())).willReturn(new GeneratedQuiz(List.of(questions)));
    }

    private GenerationJob request(Long... materialConceptIds) {
        long jobId = quizGenerationService.requestConceptsGeneration(
                new GenerateConceptsQuizCommand(userId, List.of(materialConceptIds), QuizFormat.OX, Difficulty.NORMAL));
        return quizGenerationService.getJob(userId, jobId);
    }

    private QuizGenerationRequest sentRequest() {
        ArgumentCaptor<QuizGenerationRequest> sent = ArgumentCaptor.forClass(QuizGenerationRequest.class);
        verify(parallelQuizGenerator).generate(sent.capture());
        return sent.getValue();
    }

    private static int sum(Map<CognitiveType, Integer> counts) {
        return counts.values().stream().mapToInt(Integer::intValue).sum();
    }

    @Test
    void 개념이_하나면_그_개념의_페이지만_새_번호로_보내고_이미_낸_문제를_넘긴다() {
        long earlierQuiz = quizRepository.save(new NewQuiz(userId, materialId, QuizKind.NORMAL, QuizFormat.OX, Difficulty.NORMAL));
        quizRepository.saveQuestion(new NewQuestion(earlierQuiz, 1, tcp, chunkIdByPage.get(1), PAGE_1,
                CognitiveType.REMEMBER, "이미 낸 TCP 문제 1", "해설"));
        quizRepository.saveQuestion(new NewQuestion(earlierQuiz, 2, udp, chunkIdByPage.get(3), PAGE_3,
                CognitiveType.REMEMBER, "UDP 문제", "해설"));
        quizRepository.saveQuestion(new NewQuestion(earlierQuiz, 3, tcp, chunkIdByPage.get(4), PAGE_4,
                CognitiveType.REMEMBER, "이미 낸 TCP 문제 2", "해설"));
        generatorAnswers(question(1, "1쪽 문제", PAGE_1, 1));

        request(tcp);

        QuizGenerationRequest request = sentRequest();
        // 자료의 seq(1, 3)가 아니라 보내는 순서대로 1, 2 다
        assertThat(request.chunks()).containsExactly(new SourceChunk(1, PAGE_1), new SourceChunk(2, PAGE_4));
        assertThat(request.questionCount()).isEqualTo(singleQuestionCount);
        assertThat(sum(request.cognitiveTypeCounts())).isEqualTo(singleQuestionCount);
        assertThat(request.assignedConcepts()).singleElement().satisfies(concept -> {
            assertThat(concept.no()).isEqualTo(1);
            assertThat(concept.name()).isEqualTo("TCP 연결 과정");
            assertThat(concept.chunkSeqs()).containsExactly(1, 2);
            assertThat(concept.tags()).containsExactly(ConceptTag.CONTRAST, ConceptTag.RULE);
            // 태그가 연 기억·이해·적용에, 모든 개념에 열어 둔 분석·평가가 더해진다
            assertThat(concept.allowedTypes()).containsExactly(CognitiveType.REMEMBER, CognitiveType.UNDERSTAND,
                    CognitiveType.APPLY, CognitiveType.ANALYZE, CognitiveType.EVALUATE);
        });
        assertThat(request.selection().countOf(1)).isEqualTo(singleQuestionCount);
        assertThat(request.selection().askedQuestions()).containsExactly("이미 낸 TCP 문제 2", "이미 낸 TCP 문제 1");
    }

    // 여러 개념은 개념마다 같은 수를 받고, 페이지는 보내는 순서대로 이어서 번호를 매긴다
    @Test
    void 개념이_여럿이면_개념마다_정한_수를_배분해_한_요청으로_보낸다() {
        generatorAnswers(question(1, "1쪽 문제", PAGE_1, 1));

        request(tcp, udp);

        QuizGenerationRequest request = sentRequest();
        assertThat(request.chunks()).containsExactly(
                new SourceChunk(1, PAGE_1), new SourceChunk(2, PAGE_4), new SourceChunk(3, PAGE_3));
        assertThat(request.assignedConcepts()).extracting(AssignedConcept::name)
                .containsExactly("TCP 연결 과정", "UDP 특징");
        assertThat(request.assignedConcepts()).extracting(AssignedConcept::chunkSeqs)
                .containsExactly(List.of(1, 2), List.of(3));
        assertThat(request.selection().countOf(1)).isEqualTo(perConceptQuestionCount);
        assertThat(request.selection().countOf(2)).isEqualTo(perConceptQuestionCount);
        assertThat(request.questionCount()).isEqualTo(perConceptQuestionCount * 2);
    }

    // 같은 페이지에 고른 개념 둘이 나오면 페이지는 한 번만 보내고 두 개념의 범위에 함께 넣는다
    @Test
    void 고른_개념들이_같은_페이지에_나오면_페이지를_한_번만_보낸다() {
        long handshake = materialConceptRepository.save(materialId, "핸드셰이크", "연결을 맺는 절차", List.of(ConceptTag.RULE));
        materialConceptRepository.linkChunk(handshake, chunkIdByPage.get(1));
        materialConceptRepository.linkChunk(handshake, chunkIdByPage.get(3));
        generatorAnswers(question(1, "1쪽 문제", PAGE_1, 1));

        request(tcp, handshake);

        QuizGenerationRequest request = sentRequest();
        assertThat(request.chunks()).containsExactly(
                new SourceChunk(1, PAGE_1), new SourceChunk(2, PAGE_4), new SourceChunk(3, PAGE_3));
        assertThat(request.assignedConcepts()).extracting(AssignedConcept::chunkSeqs)
                .containsExactly(List.of(1, 2), List.of(1, 3));
    }

    // UDP 특징은 3쪽 한 장에만 나와, 같은 사실을 돌려 쓰지 않게 페이지 수에 맞춰 덜 낸다
    @Test
    void 페이지가_적은_개념은_페이지_수에_맞춰_문제를_덜_요청한다() {
        generatorAnswers(question(1, "3쪽 문제", PAGE_3, 1));

        request(udp);

        QuizGenerationRequest request = sentRequest();
        assertThat(request.chunks()).containsExactly(new SourceChunk(1, PAGE_3));
        assertThat(request.questionCount()).isEqualTo(3);
    }

    // 태그가 없으면 기억만 낼 수 있다. 고른 개념이 빠지지 않게 남는 칸을 기억으로 채운다
    @Test
    void 태그_없는_개념은_기억으로_몫을_채운다() {
        long untagged = materialConceptRepository.save(materialId, "IP", "패킷 전달", List.of());
        materialConceptRepository.linkChunk(untagged, chunkIdByPage.get(1));
        materialConceptRepository.linkChunk(untagged, chunkIdByPage.get(4));
        generatorAnswers(question(1, "1쪽 문제", PAGE_1, 1));

        request(untagged);

        assertThat(sentRequest().cognitiveTypeCounts()).containsExactly(entry(CognitiveType.REMEMBER, singleQuestionCount));
    }

    @Test
    void 만든_문제는_자료_없는_퀴즈로_저장되고_가리킨_개념과_페이지에_붙는다() {
        generatorAnswers(
                question(1, "1쪽 문제", PAGE_1, 1),
                question(2, "3쪽 문제", PAGE_3, 3),
                question(1, "4쪽 문제", PAGE_4, 2),
                // 보내지 않은 번호를 가리킨 문제는 검증에서 버려진다
                question(3, "없는 개념 문제", PAGE_1, 1));

        GenerationJob job = request(tcp, udp);

        assertThat(job.status()).isEqualTo(GenerationStatus.DONE);
        record SavedQuiz(String kind, Long materialId) {
        }
        assertThat(jdbcClient.sql("SELECT kind, material_id FROM quiz WHERE id = :id")
                .param("id", job.quizId()).query(SavedQuiz.class).single())
                .isEqualTo(new SavedQuiz("WEAKNESS", null));
        assertThat(generationJobRepository.findTargetUserConceptIds(job.id())).hasSize(2);

        record SavedQuestion(String content, long materialConceptId, long sourceChunkId) {
        }
        assertThat(jdbcClient.sql("""
                        SELECT content, material_concept_id, source_chunk_id FROM question WHERE quiz_id = :id ORDER BY order_no
                        """)
                .param("id", job.quizId()).query(SavedQuestion.class).list())
                .containsExactly(
                        new SavedQuestion("1쪽 문제", tcp, chunkIdByPage.get(1)),
                        new SavedQuestion("3쪽 문제", udp, chunkIdByPage.get(3)),
                        new SavedQuestion("4쪽 문제", tcp, chunkIdByPage.get(4)));
    }

    // 1쪽은 두 개념의 페이지다. 페이지만으로 개념을 찾으면 앞 개념에 붙으니, 문제가 가리킨 개념 번호로 찾는다
    @Test
    void 같은_페이지의_문제는_가리킨_개념에_붙는다() {
        long handshake = materialConceptRepository.save(materialId, "핸드셰이크", "연결을 맺는 절차", List.of(ConceptTag.RULE));
        materialConceptRepository.linkChunk(handshake, chunkIdByPage.get(1));
        generatorAnswers(question(1, "TCP 문제", PAGE_1, 1), question(2, "핸드셰이크 문제", PAGE_1, 1));

        GenerationJob job = request(tcp, handshake);

        assertThat(jdbcClient.sql("SELECT material_concept_id FROM question WHERE quiz_id = :id ORDER BY order_no")
                .param("id", job.quizId()).query(Long.class).list())
                .containsExactly(tcp, handshake);
    }

    // 문제 수를 맞추려고 자르지 않는다. 생성기가 한 개념에 몫보다 많이 내도 그대로 저장한다
    @Test
    void 한_개념에_몫보다_많이_내도_자르지_않는다() {
        generatorAnswers(
                question(1, "1쪽 문제 1", PAGE_1, 1),
                question(1, "1쪽 문제 2", PAGE_1, 1),
                question(1, "4쪽 문제 1", PAGE_4, 2),
                question(1, "4쪽 문제 2", PAGE_4, 2));

        GenerationJob job = request(tcp, udp);

        assertThat(jdbcClient.sql("SELECT count(*) FROM question WHERE quiz_id = :id")
                .param("id", job.quizId()).query(Long.class).single()).isEqualTo(4L);
    }

    // 자료 개념마다 대표 개념은 하나다. 다시 요청해도 새로 만들지 않고 이어 둔 것을 쓴다
    @Test
    void 같은_개념으로_다시_요청하면_대표_개념을_새로_만들지_않는다() {
        generatorAnswers(question(1, "1쪽 문제", PAGE_1, 1));

        GenerationJob first = request(tcp);
        GenerationJob second = request(tcp);

        assertThat(generationJobRepository.findTargetUserConceptIds(second.id()))
                .isEqualTo(generationJobRepository.findTargetUserConceptIds(first.id()));
        assertThat(jdbcClient.sql("SELECT count(*) FROM user_concept WHERE user_id = :userId")
                .param("userId", userId).query(Long.class).single())
                .isEqualTo(1L);
    }

    @Test
    void 개념이_없거나_너무_많거나_겹치면_INVALID_INPUT_이고_작업을_만들지_않는다() {
        List<Long> tooMany = java.util.stream.LongStream.rangeClosed(1, maxCount + 1).boxed().toList();

        for (List<Long> ids : List.of(List.<Long>of(), tooMany, List.of(tcp, tcp))) {
            assertThatThrownBy(() -> quizGenerationService.requestConceptsGeneration(
                    new GenerateConceptsQuizCommand(userId, ids, QuizFormat.OX, Difficulty.NORMAL)))
                    .isInstanceOf(BusinessException.class)
                    .extracting("errorCode")
                    .isEqualTo(ErrorCode.INVALID_INPUT);
        }
        assertThat(jdbcClient.sql("SELECT count(*) FROM generation_job").query(Long.class).single()).isZero();
    }

    @Test
    void 남의_개념이나_없는_개념이_섞이면_CONCEPT_NOT_FOUND_이고_작업을_만들지_않는다() {
        long otherId = userRepository.save(new NewUser("other@test.com", "1234", "남"));

        assertThatThrownBy(() -> quizGenerationService.requestConceptsGeneration(
                new GenerateConceptsQuizCommand(otherId, List.of(tcp), QuizFormat.OX, Difficulty.NORMAL)))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.CONCEPT_NOT_FOUND);
        assertThatThrownBy(() -> request(tcp, Long.MAX_VALUE))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.CONCEPT_NOT_FOUND);
        assertThat(jdbcClient.sql("SELECT count(*) FROM generation_job").query(Long.class).single()).isZero();
    }

    @Test
    void 하루_생성_횟수는_자료로_만든_것과_함께_센다() {
        for (int i = 0; i < dailyLimit; i++) {
            jdbcClient.sql("""
                            INSERT INTO generation_job (user_id, material_id, kind, format, difficulty, status)
                            VALUES (:userId, :materialId, 'NORMAL', 'OX', 'NORMAL', 'DONE')
                            """)
                    .param("userId", userId)
                    .param("materialId", materialId)
                    .update();
        }

        assertThatThrownBy(() -> request(tcp, udp))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.DAILY_GENERATION_LIMIT_EXCEEDED);
    }

    // 업로드가 막아 일어나지 않지만, 보낼 페이지가 없으면 생성기를 부르지 않고 실패로 끝낸다
    @Test
    void 보낼_페이지가_없으면_생성기를_부르지_않고_NO_VALID_QUESTIONS_로_실패한다() {
        long pageless = materialConceptRepository.save(materialId, "페이지 없는 개념", "설명", List.of());

        GenerationJob job = request(pageless);

        assertThat(job.status()).isEqualTo(GenerationStatus.FAILED);
        assertThat(job.errorCode()).isEqualTo(ErrorCode.NO_VALID_QUESTIONS.name());
        verify(parallelQuizGenerator, never()).generate(any());
    }
}
