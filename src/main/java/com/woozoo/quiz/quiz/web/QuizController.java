package com.woozoo.quiz.quiz.web;

import com.woozoo.quiz.quiz.application.QuizService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@Tag(name = "Quiz", description = "만든 퀴즈와 개념별 문제 조회")
@RestController
public class QuizController {

    private final QuizService quizService;

    public QuizController(QuizService quizService) {
        this.quizService = quizService;
    }

    @Operation(operationId = "getQuiz", summary = "퀴즈 조회",
            description = """
                    문제와 보기를 orderNo 순서로 준다. isCorrect 로 고르는 즉시 정답을 보여 줄 수 있고, 기록에 남는 채점은 제출할 때 서버가 한다.
                    sourceQuote 와 sourcePageNo 는 문제의 근거가 된 원문과 그 쪽 번호다.
                    오류: QUIZ_NOT_FOUND(404, 없거나 내 것이 아닌 퀴즈), UNAUTHORIZED(401)""")
    @GetMapping("/quizzes/{quizId}")
    public QuizResponse getQuiz(@AuthenticationPrincipal Long userId, @PathVariable long quizId) {
        return QuizResponse.from(quizService.getQuiz(userId, quizId));
    }

    @Operation(operationId = "getConceptQuestions", summary = "개념별 문제 목록",
            description = """
                    개념 하나로 만든 내 문제를 여러 퀴즈에서 모아, 최근 퀴즈부터 주고 같은 퀴즈 안에서는 문제 순서대로 준다.
                    conceptId 는 자료의 개념 목록이나 약한 개념이 주는 개념 id 다. 자료로 만든 퀴즈와 고른 개념으로 만든 퀴즈의 문제가 모두 나온다.
                    문제마다 퀴즈 형식(OX, MULTIPLE_CHOICE), 보기와 정답(isCorrect), 해설, 근거와 페이지를 준다. 풀이 기록은 주지 않는다.
                    개념은 있는데 만든 문제가 없으면 빈 목록이다.
                    오류: CONCEPT_NOT_FOUND(404, 없거나 내 것이 아닌 개념), UNAUTHORIZED(401)""")
    @GetMapping("/concepts/{conceptId}/questions")
    public List<ConceptQuestionResponse> getConceptQuestions(@AuthenticationPrincipal Long userId,
                                                             @PathVariable long conceptId) {
        return quizService.getConceptQuestions(userId, conceptId).stream()
                .map(ConceptQuestionResponse::from)
                .toList();
    }
}
