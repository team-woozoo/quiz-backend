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

// 열어 둔 유형은 태그와 상관없이 모든 개념이 허용해, 그 유형의 상한이 개념 수만큼 잡히고 모든 개념이 그 유형을 허용하는지 본다
@Import({TestcontainersConfiguration.class, SyncTaskExecutorConfiguration.class})
@SpringBootTest(properties = {
        "quiz.generation.cognitive-weight.normal=REMEMBER:0,UNDERSTAND:0,APPLY:0,ANALYZE:1,EVALUATE:1",
        "quiz.generation.question-count=4",
        "quiz.generation.per-concept-cap=1",
        "quiz.generation.extended.enabled=false",
        "quiz.generation.open-types=ANALYZE,EVALUATE"
})
@Transactional
class OpenCognitiveTypesTest {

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
        return quizGenerationService.requestGeneration(
                new GenerateQuizCommand(userId, materialId, QuizFormat.MULTIPLE_CHOICE, difficulty));
    }

    private QuizGenerationRequest sentRequest(long materialId, Difficulty difficulty) {
        request(materialId, difficulty);
        ArgumentCaptor<QuizGenerationRequest> sent = ArgumentCaptor.forClass(QuizGenerationRequest.class);
        verify(parallelQuizGenerator).generate(sent.capture());
        return sent.getValue();
    }

    // 태그로는 분석과 평가가 하나도 허용되지 않는 자료다
    @Test
    void 태그가_없어도_열어_둔_유형을_개념_수만큼의_상한으로_나눈다() {
        QuizGenerationRequest sent = sentRequest(materialWith(repeat(3, List.of(ConceptTag.RULE))), Difficulty.NORMAL);

        assertThat(sent.cognitiveTypeCounts()).containsExactly(
                entry(CognitiveType.ANALYZE, 2), entry(CognitiveType.EVALUATE, 2));
        assertThat(sent.assignedConcepts()).hasSize(3)
                .allSatisfy(concept -> assertThat(concept.allowedTypes())
                        .containsExactly(CognitiveType.REMEMBER, CognitiveType.APPLY, CognitiveType.ANALYZE, CognitiveType.EVALUATE));
    }
}
