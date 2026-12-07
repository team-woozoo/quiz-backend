package com.woozoo.quiz.quiz.application;

import com.woozoo.quiz.quiz.domain.ConceptQuestion;
import com.woozoo.quiz.quiz.domain.StoredOption;

import java.util.List;

// 개념별 문제 목록의 문제와 그 보기. 퀴즈 조회처럼 정답 보기도 함께 준다
public record ConceptQuestionDetail(ConceptQuestion question, List<StoredOption> options) {
}
