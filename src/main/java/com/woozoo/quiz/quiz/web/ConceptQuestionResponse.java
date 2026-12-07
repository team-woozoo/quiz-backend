package com.woozoo.quiz.quiz.web;

import com.woozoo.quiz.quiz.application.ConceptQuestionDetail;
import com.woozoo.quiz.quiz.domain.CognitiveType;
import com.woozoo.quiz.quiz.domain.ConceptQuestion;
import com.woozoo.quiz.quiz.domain.QuizFormat;
import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;

// 오답 노트의 문제와 같은 이름과 뜻으로 맞춰, 앱이 같은 문제 화면을 쓸 수 있게 한다.
// 개념과 자료는 요청한 개념 하나로 정해져 문제마다 반복하지 않는다
public record ConceptQuestionResponse(
        long questionId,
        long quizId,
        @Schema(description = "이 문제가 들어 있는 퀴즈의 형식. 퀴즈마다 달라 문제마다 준다")
        QuizFormat format,
        String content,
        CognitiveType cognitiveType,
        String explanation,
        String sourceQuote,
        @Schema(nullable = true, description = "근거가 있는 PDF 페이지 번호(1부터)")
        Integer sourcePageNo,
        @Schema(description = "근거가 있는 PDF 의 전체 쪽수. 글자 없는 페이지도 센다")
        int totalPageCount,
        @Schema(description = "orderNo 순서. 정답 보기는 isCorrect 가 true 다")
        List<QuizResponse.OptionResponse> options) {

    public static ConceptQuestionResponse from(ConceptQuestionDetail detail) {
        ConceptQuestion question = detail.question();
        return new ConceptQuestionResponse(
                question.id(),
                question.quizId(),
                question.format(),
                question.content(),
                question.cognitiveType(),
                question.explanation(),
                question.sourceQuote(),
                question.sourcePageNo(),
                question.totalPageCount(),
                detail.options().stream().map(QuizResponse.OptionResponse::from).toList());
    }
}
