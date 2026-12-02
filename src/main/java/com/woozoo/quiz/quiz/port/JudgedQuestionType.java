package com.woozoo.quiz.quiz.port;

import com.fasterxml.jackson.annotation.JsonPropertyOrder;
import com.woozoo.quiz.quiz.domain.CognitiveType;

// index 는 판정을 요청한 QuestionToJudgeType 의 index 다.
// contentHead 는 모델이 판정한 문제의 첫머리를 옮긴 것이다. 모델이 번호를 잘못 적어도 어느 문제의 판정인지 대조하려고 받는다.
// reason 은 판정 근거를 보려고 받는다. 판정에는 쓰지 않고, 모델이 이유를 먼저 쓰게 유형 앞에 둔다.
// 모델은 스키마의 속성 순서대로 쓰는데, 스키마는 순서를 정하지 않으면 이름의 알파벳 순서로 나가 유형이 맨 앞에 왔다.
// 문제를 옮기고, 이유를 쓰고, 유형을 정하는 순서를 여기서 정한다
@JsonPropertyOrder({"index", "contentHead", "reason", "cognitiveType"})
public record JudgedQuestionType(int index, String contentHead, String reason, CognitiveType cognitiveType) {
}
