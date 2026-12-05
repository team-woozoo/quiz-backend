package com.woozoo.quiz.infrastructure.generation;

import com.woozoo.quiz.concept.domain.ConceptTag;
import com.woozoo.quiz.quiz.domain.CognitiveType;
import com.woozoo.quiz.quiz.port.AssignedConcept;
import com.woozoo.quiz.quiz.port.ConceptFocus;
import com.woozoo.quiz.quiz.port.ConceptSelection;
import com.woozoo.quiz.quiz.port.QuizGenerationRequest;
import com.woozoo.quiz.quiz.port.SourceChunk;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

// 요청마다 LLM 에 보낼 user 메시지를 만든다. 규칙은 system 프롬프트(prompts/quiz-generation-system.md)에 있고,
// 여기에는 강의 자료와, 이번 요청의 개념(약점 퀴즈나 고른 개념이면 이미 낸 문제도)과 조건만 넣는다.
// 자료와 나머지를 다른 메시지로 나눈다. 유형마다 따로 부르는 몫들은 프롬프트와 자료가 같고 개념과 조건만 달라,
// 같은 부분을 앞에 두어야 그 앞부분을 캐시로 나눠 쓸 수 있다.
// 태그는 모델이 구획을 나눠 읽게 하는 표시일 뿐 XML 로 파싱하지 않는다. 그래서 원문을 이스케이프하지 않는다.
// 이스케이프하면 모델이 바뀐 글자를 인용해 원문 대조에서 떨어진다
final class QuizGenerationUserMessage {

    private QuizGenerationUserMessage() {
    }

    // 문자열을 직접 이어 붙여 만든다. 템플릿 변수로 넘기면 강의 자료 속 { } 를 변수 자리로 읽어 실패한다
    static Parts from(QuizGenerationRequest request) {
        StringBuilder material = new StringBuilder();
        appendMaterial(material, request);

        StringBuilder instructions = new StringBuilder();
        if (request.selection() != null) {
            appendSelectedConcepts(instructions, request.assignedConcepts(), request.selection());
        } else if (request.focus() == null) {
            appendConcepts(instructions, request);
        } else {
            appendFocus(instructions, request.focus(), request.assignedConcepts().getFirst());
        }
        appendConditions(instructions, request);
        return new Parts(material.toString(), instructions.toString());
    }

    // material 은 몫마다 같은 앞부분이고, instructions 는 몫마다 달라지는 뒷부분이다. 어댑터가 이 순서로 보낸다
    record Parts(String material, String instructions) {
    }

    // 값은 enum 이름 그대로 쓴다. system 프롬프트가 같은 이름으로 규칙을 설명한다
    private static void appendConditions(StringBuilder message, QuizGenerationRequest request) {
        message.append("<conditions>\n")
                .append("format: ").append(request.format().name()).append('\n')
                .append("difficulty: ").append(request.difficulty().name()).append('\n')
                .append("questionCount: ").append(request.questionCount()).append('\n');
        appendCognitiveTypes(message, request.cognitiveTypeCounts());
        message.append("</conditions>\n");
    }

    // system 프롬프트 뒤쪽에 개수를 적었을 때는 모델이 지키지 않았다. 답을 쓰기 직전에 보는 메시지의 맨 끝에 둔다
    private static void appendCognitiveTypes(StringBuilder message, Map<CognitiveType, Integer> counts) {
        if (counts.isEmpty()) {
            return;
        }
        message.append("cognitiveTypes: ")
                .append(counts.entrySet().stream()
                        .map(entry -> entry.getKey().name() + " " + entry.getValue())
                        .collect(Collectors.joining(", ")))
                .append('\n');
    }

    // 생성기는 개념을 만들지 않고 이 목록의 no 로 가리킨다. 번호, 청크, 태그, 허용 유형, 문제 수는 짧은 값이라 속성에 두고,
    // 쉼표나 따옴표가 들어갈 수 있는 이름과 설명은 줄로 둔다. 값은 system 프롬프트가 설명한 이름 그대로 쓴다.
    // 허용 유형은 지킬 범위이고, 태그는 그 유형을 어떤 재료로 낼지 찾는 단서라 둘 다 보낸다
    private static void appendConcepts(StringBuilder message, QuizGenerationRequest request) {
        message.append("<concepts>\n");
        for (AssignedConcept concept : request.assignedConcepts()) {
            message.append("<concept no=\"").append(concept.no())
                    .append("\" chunkSeqs=\"").append(joined(concept.chunkSeqs()))
                    .append("\" tags=\"").append(tagsOf(concept.tags()))
                    .append("\" allowedTypes=\"").append(typesOf(concept.allowedTypes()))
                    .append("\" askedCount=\"").append(concept.askedQuestionCount()).append("\">\n")
                    .append("name: ").append(concept.name()).append('\n')
                    .append("description: ").append(concept.description()).append('\n')
                    .append("</concept>\n");
        }
        message.append("</concepts>\n\n");
    }

    private static String joined(List<Integer> chunkSeqs) {
        return chunkSeqs.stream().map(String::valueOf).collect(Collectors.joining(","));
    }

    // 빈 값만 두면 모델이 무엇을 기대하는지 헷갈릴 수 있어, 태그가 없으면 없다고 적는다
    private static String tagsOf(List<ConceptTag> tags) {
        if (tags.isEmpty()) {
            return "없음";
        }
        return tags.stream().map(ConceptTag::name).collect(Collectors.joining(","));
    }

    // 허용 유형은 EnumSet 에서 와 유형 순서대로 나간다. 같은 요청이면 늘 같은 메시지가 된다
    private static String typesOf(Set<CognitiveType> types) {
        return types.stream().map(CognitiveType::name).collect(Collectors.joining(","));
    }

    // 약점 퀴즈는 개념 하나로만 내고, 이미 낸 문제는 피할 목록으로 준다. 근거로 쓰지 않게 원문과 다른 태그에 둔다.
    // 태그와 허용 유형은 요청이 1번 배정 개념에 담은 값을 쓴다. 검증기도 같은 값으로 검사한다
    private static void appendFocus(StringBuilder message, ConceptFocus focus, AssignedConcept focusConcept) {
        message.append("<focus_concept tags=\"").append(tagsOf(focusConcept.tags()))
                .append("\" allowedTypes=\"").append(typesOf(focusConcept.allowedTypes())).append("\">\n")
                .append("name: ").append(focus.name()).append('\n')
                .append("description: ").append(focus.description()).append('\n')
                .append("</focus_concept>\n\n");
        appendAskedQuestions(message, focus.askedQuestions());
    }

    // 고른 개념들은 <concepts> 와 다른 태그에 둔다. <concepts> 는 개념마다 이미 낸 문제 수(askedCount)를 보내고,
    // 여기서는 낼 문제 수를 count 로 보낸다. 이미 낸 문제는 개념마다 나누지 않고 한 목록으로 준다
    private static void appendSelectedConcepts(StringBuilder message, List<AssignedConcept> concepts,
                                               ConceptSelection selection) {
        message.append("<selected_concepts>\n");
        for (AssignedConcept concept : concepts) {
            message.append("<concept no=\"").append(concept.no())
                    .append("\" chunkSeqs=\"").append(joined(concept.chunkSeqs()))
                    .append("\" tags=\"").append(tagsOf(concept.tags()))
                    .append("\" allowedTypes=\"").append(typesOf(concept.allowedTypes()))
                    .append("\" count=\"").append(selection.countOf(concept.no())).append("\">\n")
                    .append("name: ").append(concept.name()).append('\n')
                    .append("description: ").append(concept.description()).append('\n')
                    .append("</concept>\n");
        }
        message.append("</selected_concepts>\n\n");
        appendAskedQuestions(message, selection.askedQuestions());
    }

    private static void appendAskedQuestions(StringBuilder message, List<String> askedQuestions) {
        message.append("<asked_questions>\n");
        if (askedQuestions.isEmpty()) {
            message.append("없음\n");
        }
        for (String question : askedQuestions) {
            message.append("- ").append(question).append('\n');
        }
        message.append("</asked_questions>\n\n");
    }

    // 원문은 공백도 그대로 둔다. 검증기가 이 원문과 인용을 대조한다
    private static void appendMaterial(StringBuilder message, QuizGenerationRequest request) {
        message.append("<material>\n");
        for (SourceChunk chunk : request.chunks()) {
            message.append("<chunk seq=\"").append(chunk.seq()).append("\">\n")
                    .append(chunk.content()).append('\n')
                    .append("</chunk>\n");
        }
        message.append("</material>\n");
    }
}
