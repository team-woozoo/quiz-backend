package com.woozoo.quiz.quiz.application;

import com.woozoo.quiz.SyncTaskExecutorConfiguration;
import com.woozoo.quiz.TestHashes;
import com.woozoo.quiz.TestcontainersConfiguration;
import com.woozoo.quiz.auth.domain.NewUser;
import com.woozoo.quiz.auth.persistence.UserRepository;
import com.woozoo.quiz.concept.domain.ConceptTag;
import com.woozoo.quiz.concept.persistence.MaterialConceptRepository;
import com.woozoo.quiz.material.domain.FileType;
import com.woozoo.quiz.material.domain.MaterialChunk;
import com.woozoo.quiz.material.domain.NewMaterial;
import com.woozoo.quiz.material.domain.StoredChunk;
import com.woozoo.quiz.material.persistence.MaterialRepository;
import com.woozoo.quiz.quiz.domain.CognitiveType;
import com.woozoo.quiz.quiz.domain.Difficulty;
import com.woozoo.quiz.quiz.domain.QuizFormat;
import com.woozoo.quiz.quiz.port.QuizGenerationException;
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
import static org.mockito.Mockito.verify;

// 난이도 가중치와 개념의 태그로 정한 유형별 문제 수가 생성 요청에 담기는지 본다.
// 생성 결과는 보지 않아 생성기는 실패하게 둔다
@Import({TestcontainersConfiguration.class, SyncTaskExecutorConfiguration.class})
@SpringBootTest(properties = {
        "quiz.generation.cognitive-weight.easy=REMEMBER:3,UNDERSTAND:3,APPLY:2,ANALYZE:1,EVALUATE:1",
        "quiz.generation.cognitive-weight.normal=REMEMBER:2,UNDERSTAND:2,APPLY:2,ANALYZE:2,EVALUATE:2",
        "quiz.generation.cognitive-weight.hard=REMEMBER:1,UNDERSTAND:1,APPLY:3,ANALYZE:3,EVALUATE:2",
        "quiz.generation.question-count=10",
        "quiz.generation.per-concept-type-cap=1",
        "quiz.generation.ox-skipped-types=ANALYZE,EVALUATE",
        // 태그로 정하는 유형을 본다. 열어 둔 유형은 OpenCognitiveTypesTest 가 본다
        "quiz.generation.open-types="
})
@Transactional
class DifficultyTypeMixTest {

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

    long userId;

    @BeforeEach
    void setup() {
        userId = userRepository.save(new NewUser("mix@test.com", "1234", "홍길동"));
        given(parallelQuizGenerator.generate(any())).willThrow(new QuizGenerationException("확인만 한다"));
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
        return request(materialId, difficulty, QuizFormat.MULTIPLE_CHOICE);
    }

    private long request(long materialId, Difficulty difficulty, QuizFormat format) {
        return quizGenerationService.requestGeneration(
                new GenerateQuizCommand(userId, materialId, format, difficulty));
    }

    private QuizGenerationRequest sentRequest(long materialId, Difficulty difficulty) {
        return sentRequest(materialId, difficulty, QuizFormat.MULTIPLE_CHOICE);
    }

    private QuizGenerationRequest sentRequest(long materialId, Difficulty difficulty, QuizFormat format) {
        request(materialId, difficulty, format);
        ArgumentCaptor<QuizGenerationRequest> sent = ArgumentCaptor.forClass(QuizGenerationRequest.class);
        verify(parallelQuizGenerator).generate(sent.capture());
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
    }

    @Test
    void 재료가_넉넉하면_NORMAL_은_다섯_유형을_고르게_나눈다() {
        QuizGenerationRequest sent = sentRequest(richMaterial(), Difficulty.NORMAL);

        assertThat(sent.cognitiveTypeCounts()).containsExactly(
                entry(CognitiveType.REMEMBER, 2), entry(CognitiveType.UNDERSTAND, 2), entry(CognitiveType.APPLY, 2),
                entry(CognitiveType.ANALYZE, 2), entry(CognitiveType.EVALUATE, 2));
    }

    // 난이도는 유형을 거르지 않고 비율만 기울인다. HARD 도 다섯 유형을 HARD 가중치로 나눈다
    @Test
    void 재료가_넉넉하면_HARD_는_다섯_유형을_HARD_가중치로_나눈다() {
        QuizGenerationRequest sent = sentRequest(richMaterial(), Difficulty.HARD);

        assertThat(sent.cognitiveTypeCounts()).containsExactly(
                entry(CognitiveType.REMEMBER, 1), entry(CognitiveType.UNDERSTAND, 1), entry(CognitiveType.APPLY, 3),
                entry(CognitiveType.ANALYZE, 3), entry(CognitiveType.EVALUATE, 2));
    }

    // 기억은 늘 허용돼, HARD 에서도 태그가 없는 개념을 보낸다
    @Test
    void HARD_도_태그_없는_개념을_보낸다() {
        QuizGenerationRequest sent = sentRequest(materialWith(repeat(3, List.of())), Difficulty.HARD);

        assertThat(sent.assignedConcepts()).hasSize(3)
                .allSatisfy(concept -> assertThat(concept.allowedTypes()).containsExactly(CognitiveType.REMEMBER));
    }

    // OX 는 분석과 평가를 내지 않고, 그 몫을 남은 유형이 나눠 받는다. 재료가 넉넉해도 같다
    @Test
    void OX_는_분석과_평가를_빼고_남은_유형에_문제_수를_나눈다() {
        QuizGenerationRequest sent = sentRequest(richMaterial(), Difficulty.HARD, QuizFormat.OX);

        assertThat(sent.cognitiveTypeCounts())
                .containsOnlyKeys(CognitiveType.REMEMBER, CognitiveType.UNDERSTAND, CognitiveType.APPLY);
        assertThat(sent.questionCount()).isEqualTo(10);
    }

    // 개념의 허용 유형은 그대로 둔다. 판정이 분석으로 본 OX 문제도 그 유형으로 저장된다
    @Test
    void OX_여도_개념의_허용_유형은_줄이지_않는다() {
        QuizGenerationRequest sent = sentRequest(richMaterial(), Difficulty.NORMAL, QuizFormat.OX);

        assertThat(sent.assignedConcepts()).allSatisfy(concept -> assertThat(concept.allowedTypes())
                .contains(CognitiveType.ANALYZE, CognitiveType.EVALUATE));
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
}
