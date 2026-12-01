package com.woozoo.quiz.quiz.port;

public interface QuizGenerationPort {
    /**
     * 청크로 개념과 개념별 문제를 만든다.
     * 근거는 받은 청크의 seq 와 원문 인용으로 가리킨다.
     * 내용 규칙(보기 수, 정답 수, 근거가 원문에 있는지)은 확인하지 않는다. 그건 서비스가 한다.
     *
     * @throws QuizGenerationException AI 호출이 실패했거나 응답을 읽을 수 없을 때
     */
    GeneratedQuiz generateQuiz(QuizGenerationRequest request);

    /**
     * 유형별로 나눈 몫들이 함께 읽을 앞부분(프롬프트와 자료)을 미리 한 번 읽혀 캐시에 올린다.
     * 몫들이 동시에 출발하면 아무도 캐시를 읽지 못해, 몫을 보내기 전에 부른다.
     * 캐시가 없는 생성기는 할 일이 없어 기본은 비어 있다. 실패해도 예외를 던지지 않는다. 몫들은 캐시 없이 가면 된다
     */
    default void warmup(QuizGenerationRequest request) {
    }
}
