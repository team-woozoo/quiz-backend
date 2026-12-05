package com.woozoo.quiz.quiz.port;

import com.woozoo.quiz.concept.domain.ConceptTag;
import com.woozoo.quiz.quiz.domain.CognitiveType;

import java.util.List;
import java.util.Set;

public record AssignedConcept(int no, String name, String description,
                              List<Integer> chunkSeqs, List<ConceptTag> tags,
                              int askedQuestionCount, Set<CognitiveType> allowedTypes) {
}
