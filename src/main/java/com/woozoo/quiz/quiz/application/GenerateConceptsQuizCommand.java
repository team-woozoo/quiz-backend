package com.woozoo.quiz.quiz.application;

import com.woozoo.quiz.quiz.domain.Difficulty;
import com.woozoo.quiz.quiz.domain.QuizFormat;

import java.util.List;

public record GenerateConceptsQuizCommand(long userId, List<Long> materialConceptIds, QuizFormat format, Difficulty difficulty) {
}
