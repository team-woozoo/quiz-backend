package com.woozoo.quiz.quiz.application;

import com.woozoo.quiz.SyncTaskExecutorConfiguration;
import com.woozoo.quiz.TestHashes;
import com.woozoo.quiz.TestcontainersConfiguration;
import com.woozoo.quiz.auth.domain.NewUser;
import com.woozoo.quiz.auth.persistence.UserRepository;
import com.woozoo.quiz.concept.domain.ConceptTag;
import com.woozoo.quiz.concept.persistence.MaterialConceptRepository;
import com.woozoo.quiz.global.error.ErrorCode;
import com.woozoo.quiz.material.domain.FileType;
import com.woozoo.quiz.material.domain.MaterialChunk;
import com.woozoo.quiz.material.domain.NewMaterial;
import com.woozoo.quiz.material.domain.StoredChunk;
import com.woozoo.quiz.material.persistence.MaterialRepository;
import com.woozoo.quiz.quiz.domain.CognitiveType;
import com.woozoo.quiz.quiz.domain.Difficulty;
import com.woozoo.quiz.quiz.domain.QuizFormat;
import com.woozoo.quiz.quiz.domain.SourceScope;
import com.woozoo.quiz.quiz.port.QuizGenerationException;
import com.woozoo.quiz.quiz.port.QuizGenerationPort;
import com.woozoo.quiz.quiz.port.QuizGenerationRequest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.entry;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

// 난이도 가중치와 개념의 태그로 정한 유형별 문제 수가 생성 요청에 담기는지 본다. 심화를 켠 상태다.
// 생성 결과는 보지 않아 생성기는 실패하게 둔다
@Import({TestcontainersConfiguration.class, SyncTaskExecutorConfiguration.class})
@SpringBootTest(properties = {
        "quiz.generation.cognitive-weight.easy=REMEMBER:3,UNDERSTAND:3,APPLY:2,ANALYZE:1,EVALUATE:1",
        "quiz.generation.cognitive-weight.normal=REMEMBER:2,UNDERSTAND:2,APPLY:2,ANALYZE:2,EVALUATE:2",
        "quiz.generation.cognitive-weight.hard=REMEMBER:1,UNDERSTAND:1,APPLY:3,ANALYZE:3,EVALUATE:2",
        "quiz.generation.question-count=10",
        "quiz.generation.per-concept-cap=1",
        "quiz.generation.extended.enabled=true"
})
@Transactional
class DifficultyTypeMixTest {

    @MockitoBean
    QuizGenerationPort quizGenerationPort;

    @Autowired
    QuizGenerationService quizGenerationService;
    @Autowired
    UserRepository userRepository;
    @Autowired
    MaterialRepository materialRepository;
    @Autowired
    MaterialConceptRepository materialConceptRepository;

    long userId;

    @BeforeEach
    void setup() {
        userId = userRepository.save(new NewUser("mix@test.com", "1234", "홍길동"));
        given(quizGenerationPort.generateQuiz(any())).willThrow(new QuizGenerationException("확인만 한다"));
    }

    // 개념마다 청크 하나를 두고, 받은 태그를 붙여 저장한 자료를 만든다
    private long materialWith(List<List<ConceptTag>> tagsByConcept) {
        long materialId = materialRepository.save(
                new NewMaterial(userId, "네트워크 5강", "05.pdf", FileType.PDF, tagsByConcept.size(), TestHashes.unique()));
        List<MaterialChunk> chunks = new ArrayList<>();
        for (int i = 0; i < tagsByConcept.size(); i++) {
            chunks.add(new MaterialChunk(i + 1, i + 1, (i + 1) + "쪽 내용이다."));
        }
        materialRepository.saveChunks(materialId, chunks);
        List<StoredChunk> stored = materialRepository.findChunks(materialId);
        for (int i = 0; i < tagsByConcept.size(); i++) {
            long conceptId = materialConceptRepository.save(materialId, "개념 " + (i + 1), "설명", tagsByConcept.get(i));
            materialConceptRepository.linkChunk(conceptId, stored.get(i).id());
        }
        return materialId;
    }

    private static List<List<ConceptTag>> repeat(int count, List<ConceptTag> tags) {
        return Collections.nCopies(count, tags);
    }

    private long request(long materialId, Difficulty difficulty) {
        return quizGenerationService.requestGeneration(
                new GenerateQuizCommand(userId, materialId, QuizFormat.MULTIPLE_CHOICE, difficulty));
    }

    private QuizGenerationRequest sentRequest(long materialId, Difficulty difficulty) {
        request(materialId, difficulty);
        ArgumentCaptor<QuizGenerationRequest> sent = ArgumentCaptor.forClass(QuizGenerationRequest.class);
        verify(quizGenerationPort).generateQuiz(sent.capture());
        return sent.getValue();
    }

    // 모든 유형의 재료가 넉넉한 자료. 개념마다 다섯 유형을 모두 허용한다
    private long richMaterial() {
        return materialWith(repeat(10, List.of(ConceptTag.CONTRAST, ConceptTag.RULE, ConceptTag.FACTORS, ConceptTag.TRADEOFF)));
    }

    @Test
    void 재료가_넉넉하면_EASY_는_가중치_비율대로_나눈다() {
        QuizGenerationRequest sent = sentRequest(richMaterial(), Difficulty.EASY);

        assertThat(sent.cognitiveTypeCounts()).containsExactly(
                entry(CognitiveType.REMEMBER, 3), entry(CognitiveType.UNDERSTAND, 3), entry(CognitiveType.APPLY, 2),
                entry(CognitiveType.ANALYZE, 1), entry(CognitiveType.EVALUATE, 1));
        assertThat(sent.scope()).isEqualTo(SourceScope.GROUNDED);
    }

    @Test
    void 재료가_넉넉하면_NORMAL_은_다섯_유형을_고르게_나눈다() {
        QuizGenerationRequest sent = sentRequest(richMaterial(), Difficulty.NORMAL);

        assertThat(sent.cognitiveTypeCounts()).containsExactly(
                entry(CognitiveType.REMEMBER, 2), entry(CognitiveType.UNDERSTAND, 2), entry(CognitiveType.APPLY, 2),
                entry(CognitiveType.ANALYZE, 2), entry(CognitiveType.EVALUATE, 2));
        assertThat(sent.scope()).isEqualTo(SourceScope.GROUNDED);
    }

    // 심화 프롬프트는 기억과 이해를 내지 않아, 개념의 허용 유형에서 빼고 남은 세 유형에 HARD 가중치로 나눈다
    @Test
    void 심화_HARD_는_적용_분석_평가만_요청한다() {
        QuizGenerationRequest sent = sentRequest(richMaterial(), Difficulty.HARD);

        assertThat(sent.scope()).isEqualTo(SourceScope.EXTENDED);
        assertThat(sent.cognitiveTypeCounts()).containsExactly(
                entry(CognitiveType.APPLY, 4), entry(CognitiveType.ANALYZE, 4), entry(CognitiveType.EVALUATE, 2));
        assertThat(sent.assignedConcepts()).allSatisfy(concept -> assertThat(concept.allowedTypes())
                .containsExactly(CognitiveType.APPLY, CognitiveType.ANALYZE, CognitiveType.EVALUATE));
    }

    // 분석과 평가의 재료가 없는 자료는 그 몫을 재료가 있는 유형이 나눠 받는다
    @Test
    void 재료가_없는_유형은_빠지고_다른_유형이_몫을_받는다() {
        QuizGenerationRequest sent = sentRequest(materialWith(repeat(5, List.of(ConceptTag.RULE))), Difficulty.NORMAL);

        assertThat(sent.cognitiveTypeCounts()).containsExactly(
                entry(CognitiveType.REMEMBER, 5), entry(CognitiveType.APPLY, 5));
        assertThat(sent.questionCount()).isEqualTo(10);
    }

    // 개념이 적어 상한을 다 써도 모자라면, 유형별 개수의 합을 문제 수로 보낸다
    @Test
    void 재료가_모자라면_문제_수를_줄여_보낸다() {
        QuizGenerationRequest sent = sentRequest(materialWith(repeat(3, List.of())), Difficulty.NORMAL);

        assertThat(sent.cognitiveTypeCounts()).containsExactly(entry(CognitiveType.REMEMBER, 3));
        assertThat(sent.questionCount()).isEqualTo(3);
    }

    // 심화에서 낼 유형이 없는 개념은 보내지 않고, 남은 개념끼리 번호를 1부터 매긴다
    @Test
    void 심화에서_낼_유형이_없는_개념은_보내지_않는다() {
        QuizGenerationRequest sent = sentRequest(
                materialWith(List.of(List.of(), List.of(ConceptTag.RULE), List.of(ConceptTag.CONTRAST))), Difficulty.HARD);

        assertThat(sent.assignedConcepts()).singleElement().satisfies(concept -> {
            assertThat(concept.no()).isEqualTo(1);
            assertThat(concept.name()).isEqualTo("개념 2");
            assertThat(concept.allowedTypes()).containsExactly(CognitiveType.APPLY);
        });
        assertThat(sent.cognitiveTypeCounts()).containsExactly(entry(CognitiveType.APPLY, 1));
    }

    @Test
    void 심화로_낼_개념이_하나도_없으면_생성기를_부르지_않는다() {
        long jobId = request(materialWith(repeat(3, List.of(ConceptTag.CONTRAST))), Difficulty.HARD);

        assertThat(quizGenerationService.getJob(userId, jobId).errorCode()).isEqualTo(ErrorCode.NO_VALID_QUESTIONS.name());
        verify(quizGenerationPort, never()).generateQuiz(any());
    }
}
