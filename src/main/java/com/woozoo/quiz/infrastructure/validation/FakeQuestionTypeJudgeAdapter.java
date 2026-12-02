package com.woozoo.quiz.infrastructure.validation;

import com.woozoo.quiz.quiz.port.JudgedQuestionType;
import com.woozoo.quiz.quiz.port.QuestionToJudgeType;
import com.woozoo.quiz.quiz.domain.CognitiveType;
import com.woozoo.quiz.quiz.port.QuestionTypeJudgePort;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.List;

// 로컬과 테스트의 기본 검증기다. AI 를 부르지 않아 비용이 들지 않는다
@Component
@ConditionalOnProperty(name = "quiz.generation.judge", havingValue = "fake")
public class FakeQuestionTypeJudgeAdapter implements QuestionTypeJudgePort {

    private static final String MISMATCHED_HEAD = "가짜 판정이 일부러 다르게 적은 첫머리";
    private static final int HEAD_LENGTH = 50;
    private final int rejectEvery;

    public FakeQuestionTypeJudgeAdapter(@Value("${quiz.generation.fake-judge-reject-every}")
                                        int rejectEvery) {
        this.rejectEvery = rejectEvery;
    }

    @Override
    public List<JudgedQuestionType> judge(List<QuestionToJudgeType> questions) {
        return questions.stream()
                .map(question -> new JudgedQuestionType(question.index(), headOf(question), null,
                        CognitiveType.REMEMBER))
                .toList();
    }

    private String headOf(QuestionToJudgeType question) {
        boolean rejected = rejectEvery > 0 && (question.index() + 1) % rejectEvery == 0;
        if (rejected) {
            return MISMATCHED_HEAD;
        }
        String content = question.content();
        return content.substring(0, Math.min(HEAD_LENGTH, content.length()));
    }
}
