package com.woozoo.quiz.infrastructure;

import java.util.ArrayList;
import java.util.List;

// 모델이 구조화 출력의 속성을 어떤 순서로 썼는지 응답 원문에서 읽는다. 모델은 앞에 쓴 것을 보고 뒤를 정하므로, 이름표를
// 먼저 쓰는지 근거를 먼저 쓰는지가 결과를 바꾼다. 응답을 레코드로 읽으면 이 순서가 사라져 원문에서 직접 본다.
// 강의 내용을 남기지 않으려고 값은 읽지 않고 키 이름만 모은다
public final class ResponseKeyOrder {

    private ResponseKeyOrder() {
    }

    // arrayKey 배열의 첫 항목에서, 그 항목 바로 아래 키 이름을 나온 순서대로 돌려준다. 보기처럼 안쪽 객체의 키는 넣지 않는다.
    // 배열이 없거나 비었으면 빈 목록이다
    public static List<String> ofFirstItem(String json, String arrayKey) {
        if (json == null) {
            return List.of();
        }
        int keyAt = json.indexOf("\"" + arrayKey + "\"");
        int arrayAt = keyAt < 0 ? -1 : json.indexOf('[', keyAt);
        int itemAt = arrayAt < 0 ? -1 : json.indexOf('{', arrayAt);
        if (itemAt < 0) {
            return List.of();
        }
        List<String> keys = new ArrayList<>();
        int depth = 0;
        boolean expectKey = true;
        for (int i = itemAt; i < json.length(); i++) {
            char c = json.charAt(i);
            if (c == '"') {
                int end = endOfString(json, i);
                if (depth == 1 && expectKey) {
                    keys.add(json.substring(i + 1, end));
                    expectKey = false;
                }
                i = end;
            } else if (c == '{' || c == '[') {
                depth++;
            } else if (c == '}' || c == ']') {
                depth--;
                if (depth == 0) {
                    break;
                }
            } else if (c == ',' && depth == 1) {
                expectKey = true;
            }
        }
        return keys;
    }

    // 문자열 안의 \" 는 문자열의 끝이 아니다
    private static int endOfString(String json, int start) {
        for (int i = start + 1; i < json.length(); i++) {
            char c = json.charAt(i);
            if (c == '\\') {
                i++;
            } else if (c == '"') {
                return i;
            }
        }
        return json.length() - 1;
    }
}
