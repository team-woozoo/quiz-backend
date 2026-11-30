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
import static org.mockito.Mockito.verify;

// 운영 기본값처럼 심화를 끄면, HARD 도 근거 문제라 기억과 이해를 거르지 않고 HARD 가중치로 나누는지 본다
@Import({TestcontainersConfiguration.class, SyncTaskExecutorConfiguration.class})
@SpringBootTest(properties = {
        "quiz.generation.cognitive-weight.easy=REMEMBER:3,UNDERSTAND:3,APPLY:2,ANALYZE:1,EVALUATE:1",
        "quiz.generation.cognitive-weight.normal=REMEMBER:2,UNDERSTAND:2,APPLY:2,ANALYZE:2,EVALUATE:2",
        "quiz.generation.cognitive-weight.hard=REMEMBER:1,UNDERSTAND:1,APPLY:3,ANALYZE:3,EVALUATE:2",
        "quiz.generation.question-count=10",
        "quiz.generation.per-concept-cap=1",
        "quiz.generation.extended.enabled=false"
})
@Transactional
class ExtendedQuestionsOffTest {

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
    void HARD_도_근거_문제로_다섯_유형을_HARD_가중치로_요청한다() {
        QuizGenerationRequest sent = sentRequest(richMaterial(), Difficulty.HARD);

        assertThat(sent.scope()).isEqualTo(SourceScope.GROUNDED);
        assertThat(sent.cognitiveTypeCounts()).containsExactly(
                entry(CognitiveType.REMEMBER, 1), entry(CognitiveType.UNDERSTAND, 1), entry(CognitiveType.APPLY, 3),
                entry(CognitiveType.ANALYZE, 3), entry(CognitiveType.EVALUATE, 2));
    }

    // 근거 문제는 기억이 늘 허용돼, 태그가 없는 개념도 보낸다
    @Test
    void HARD_도_태그_없는_개념을_보낸다() {
        QuizGenerationRequest sent = sentRequest(materialWith(repeat(3, List.of())), Difficulty.HARD);

        assertThat(sent.assignedConcepts()).hasSize(3)
                .allSatisfy(concept -> assertThat(concept.allowedTypes()).containsExactly(CognitiveType.REMEMBER));
    }
}
