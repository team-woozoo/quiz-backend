package com.woozoo.quiz.quiz.web;

import com.woozoo.quiz.TestHashes;
import com.woozoo.quiz.TestcontainersConfiguration;
import com.woozoo.quiz.auth.persistence.UserRepository;
import com.woozoo.quiz.concept.persistence.MaterialConceptRepository;
import com.woozoo.quiz.global.security.JwtProvider;
import com.woozoo.quiz.learning.QuizFixture;
import com.woozoo.quiz.material.domain.FileType;
import com.woozoo.quiz.material.domain.NewMaterial;
import com.woozoo.quiz.material.persistence.MaterialRepository;
import com.woozoo.quiz.quiz.persistence.QuizRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

// 한 개념으로 자료 퀴즈(OX 2문제)를 만든 뒤 고른 개념 퀴즈(객관식 1문제)를 또 만든 상태에서 시작한다.
// 같은 사용자의 다른 개념 문제도 하나 있어, 요청한 개념의 문제만 모이는지 본다
@Import(TestcontainersConfiguration.class)
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class ConceptQuestionControllerTest {

    @Autowired
    MockMvc mockMvc;
    @Autowired
    JwtProvider jwtProvider;
    @Autowired
    UserRepository userRepository;
    @Autowired
    MaterialRepository materialRepository;
    @Autowired
    MaterialConceptRepository materialConceptRepository;
    @Autowired
    QuizRepository quizRepository;

    QuizFixture fixture;
    QuizFixture.Created oxQuiz;
    QuizFixture.Created conceptQuiz;
    String token;

    @BeforeEach
    void setup() {
        fixture = new QuizFixture(userRepository, materialRepository, materialConceptRepository, quizRepository);
        oxQuiz = fixture.createQuiz("concept@test.com", 2);
        conceptQuiz = fixture.createMultipleChoiceQuizOn(oxQuiz, 1);
        fixture.createQuiz(oxQuiz.userId(), 1);
        token = jwtProvider.createAccessToken(oxQuiz.userId());
    }

    private ResultActions getQuestions(long conceptId, String token) throws Exception {
        return mockMvc.perform(get("/concepts/{conceptId}/questions", conceptId)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token));
    }

    @Test
    void 개념의_문제를_최근_퀴즈부터_형식_보기_정답_해설_근거와_함께_준다() throws Exception {
        long multipleChoice = conceptQuiz.questionIds().getFirst();
        long ox1 = oxQuiz.questionIds().get(0);
        long ox2 = oxQuiz.questionIds().get(1);

        getQuestions(oxQuiz.conceptId(), token)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(3))
                .andExpect(jsonPath("$[0].questionId").value(multipleChoice))
                .andExpect(jsonPath("$[0].quizId").value(conceptQuiz.quizId()))
                .andExpect(jsonPath("$[0].format").value("MULTIPLE_CHOICE"))
                .andExpect(jsonPath("$[0].content").value("객관식 1"))
                .andExpect(jsonPath("$[0].cognitiveType").value("APPLY"))
                .andExpect(jsonPath("$[0].explanation").value("객관식 해설"))
                .andExpect(jsonPath("$[0].sourceQuote").value("TCP는 연결 지향 프로토콜이다."))
                .andExpect(jsonPath("$[0].sourcePageNo").value(1))
                .andExpect(jsonPath("$[0].totalPageCount").value(30))
                .andExpect(jsonPath("$[0].options.length()").value(4))
                .andExpect(jsonPath("$[0].options[0].optionId").value(conceptQuiz.correctOptionOf(multipleChoice)))
                .andExpect(jsonPath("$[0].options[0].orderNo").value(1))
                .andExpect(jsonPath("$[0].options[0].isCorrect").value(true))
                .andExpect(jsonPath("$[0].options[1].isCorrect").value(false))
                // 같은 퀴즈 안에서는 문제 순서대로 나온다
                .andExpect(jsonPath("$[1].questionId").value(ox1))
                .andExpect(jsonPath("$[1].quizId").value(oxQuiz.quizId()))
                .andExpect(jsonPath("$[1].format").value("OX"))
                .andExpect(jsonPath("$[1].options.length()").value(2))
                .andExpect(jsonPath("$[2].questionId").value(ox2));
    }

    @Test
    void 문제가_아직_없는_내_개념이면_빈_목록이다() throws Exception {
        long materialId = materialRepository.save(new NewMaterial(oxQuiz.userId(), "네트워크 6강", "06.pdf",
                FileType.PDF, 10, TestHashes.unique()));
        long emptyConceptId = materialConceptRepository.save(materialId, "UDP", "비연결 전송", List.of());

        getQuestions(emptyConceptId, token)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(0));
    }

    @Test
    void 남의_개념이면_404_CONCEPT_NOT_FOUND_이다() throws Exception {
        String otherToken = jwtProvider.createAccessToken(fixture.createUser("other@test.com"));

        getQuestions(oxQuiz.conceptId(), otherToken)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("CONCEPT_NOT_FOUND"));
    }

    @Test
    void 없는_개념이면_404_CONCEPT_NOT_FOUND_이다() throws Exception {
        getQuestions(Long.MAX_VALUE, token)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("CONCEPT_NOT_FOUND"));
    }

    @Test
    void 토큰이_없으면_401_이다() throws Exception {
        mockMvc.perform(get("/concepts/{conceptId}/questions", oxQuiz.conceptId()))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));
    }
}
