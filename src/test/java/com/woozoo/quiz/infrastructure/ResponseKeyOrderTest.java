package com.woozoo.quiz.infrastructure;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class ResponseKeyOrderTest {

    @Test
    void 첫_항목의_키를_원문에_나온_순서대로_돌려준다() {
        String json = """
                {"questions": [{"cognitiveType": "APPLY", "conceptNo": 3, "content": "문제"},
                               {"content": "둘째", "conceptNo": 1}]}
                """;

        assertThat(ResponseKeyOrder.ofFirstItem(json, "questions"))
                .containsExactly("cognitiveType", "conceptNo", "content");
    }

    // 보기 같은 안쪽 객체의 키는 문제의 속성이 아니다
    @Test
    void 안쪽_객체와_배열의_키는_넣지_않는다() {
        String json = """
                {"questions": [{"content": "문제", "options": [{"content": "O", "isCorrect": true}], "explanation": "해설"}]}
                """;

        assertThat(ResponseKeyOrder.ofFirstItem(json, "questions"))
                .containsExactly("content", "options", "explanation");
    }

    // 문제 문장에 따옴표나 쉼표, 중괄호가 들어 있어도 키로 읽지 않는다
    @Test
    void 값_안의_따옴표와_기호는_키로_보지_않는다() {
        String json = """
                {"verdicts": [{"index": 0, "contentHead": "\\"a\\", {b}: c", "reason": "이유", "cognitiveType": "REMEMBER"}]}
                """;

        assertThat(ResponseKeyOrder.ofFirstItem(json, "verdicts"))
                .containsExactly("index", "contentHead", "reason", "cognitiveType");
    }

    @Test
    void 배열이_없거나_비었으면_빈_목록이다() {
        assertThat(ResponseKeyOrder.ofFirstItem("{\"questions\": []}", "questions")).isEmpty();
        assertThat(ResponseKeyOrder.ofFirstItem("{}", "questions")).isEmpty();
        assertThat(ResponseKeyOrder.ofFirstItem(null, "questions")).isEmpty();
    }
}
