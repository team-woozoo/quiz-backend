package com.woozoo.quiz.quiz.domain;

import java.util.List;

public record NewGenerationJob(
        long userId,
        // 약점 퀴즈(WEAKNESS)는 자료 없이 만들어 null 이다
        Long materialId,
        QuizKind kind,
        QuizFormat format,
        Difficulty difficulty,
        // 퀴즈가 겨냥하는 대표 개념들. 일반 퀴즈는 비어 있다
        List<Long> userConceptIds) {

    public NewGenerationJob(long userId, Long materialId, QuizKind kind, QuizFormat format, Difficulty difficulty) {
        this(userId, materialId, kind, format, difficulty, List.of());
    }
}
