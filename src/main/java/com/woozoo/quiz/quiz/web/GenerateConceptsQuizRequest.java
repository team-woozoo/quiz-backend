package com.woozoo.quiz.quiz.web;

import com.woozoo.quiz.quiz.application.GenerateConceptsQuizCommand;
import com.woozoo.quiz.quiz.domain.Difficulty;
import com.woozoo.quiz.quiz.domain.QuizFormat;
import jakarta.validation.constraints.NotNull;

import java.util.List;

public record GenerateConceptsQuizRequest(
        @NotNull
        List<@NotNull Long> materialConceptIds,

        @NotNull
        QuizFormat format,

        @NotNull
        Difficulty difficulty
) {
    public GenerateConceptsQuizCommand toCommand(long userId) {
        return new GenerateConceptsQuizCommand(userId, materialConceptIds, format, difficulty);
    }
}
