package com.woozoo.quiz.quiz.domain;

// 개념 하나의 문제를 여러 퀴즈에서 모아 보여 줄 때의 한 문제.
// 퀴즈마다 형식이 달라 퀴즈 id 와 형식을 문제에 같이 담는다
public record ConceptQuestion(
        long id,
        long quizId,
        QuizFormat format,
        String content,
        CognitiveType cognitiveType,
        String explanation,
        String sourceQuote,
        Integer sourcePageNo,
        int totalPageCount) {
}
