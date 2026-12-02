package com.woozoo.quiz.quiz.port;

import com.woozoo.quiz.quiz.domain.CognitiveType;

import java.util.List;

public record GeneratedQuestion(int conceptNo, String content, String sourceQuote,
                                CognitiveType cognitiveType, String explanation,
                                List<GeneratedOption> options,
                                int sourceChunkSeq) {

    public GeneratedQuestion withJudgedType(CognitiveType type) {
        return new GeneratedQuestion(conceptNo, content, sourceQuote,
                type, explanation, options, sourceChunkSeq);
    }
}
