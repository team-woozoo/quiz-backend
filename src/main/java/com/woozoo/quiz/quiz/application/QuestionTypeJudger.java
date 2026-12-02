package com.woozoo.quiz.quiz.application;

import com.woozoo.quiz.quiz.domain.CognitiveType;
import com.woozoo.quiz.quiz.port.GeneratedQuestion;
import com.woozoo.quiz.quiz.port.GeneratedQuiz;
import com.woozoo.quiz.quiz.port.JudgedQuestionType;
import com.woozoo.quiz.quiz.port.QuestionToJudgeType;
import com.woozoo.quiz.quiz.port.QuestionTypeJudgeException;
import com.woozoo.quiz.quiz.port.QuestionTypeJudgePort;
import com.woozoo.quiz.quiz.port.SourceChunk;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

// 생성기가 붙인 유형을 다른 모델의 판정과 견준다. 유형이 틀리면 약점 분석이 틀린 진단을 내려서,
// 두 모델이 같은 유형을 붙인 문제만 남긴다
@Component
@Slf4j
public class QuestionTypeJudger {

    private static final Pattern WHITESPACE = Pattern.compile("\\s+");

    private final QuestionTypeJudgePort questionTypeJudgePort;

    public QuestionTypeJudger(QuestionTypeJudgePort questionTypeJudgePort) {
        this.questionTypeJudgePort = questionTypeJudgePort;
    }

    // 판정 호출이 실패하면 받은 퀴즈를 그대로 돌려준다. 문제는 규칙 검증을 통과했고 생성 비용도 이미 썼으니,
    // 유형을 확인하지 못했다고 작업까지 실패시키지 않는다
    public GeneratedQuiz keepMatched(List<SourceChunk> chunks, GeneratedQuiz quiz) {
        List<QuestionToJudgeType> questions = toQuestions(chunks, quiz);
        if (questions.isEmpty()) {
            return quiz;
        }
        try {
            return filterMatched(quiz, resolve(questions, questionTypeJudgePort.judge(questions)));
        } catch (QuestionTypeJudgeException e) {
            log.warn("유형 판정에 실패해 생성된 유형으로 저장한다", e);
            return quiz;
        }
    }

    // 저장 전이라 문제에 id 가 없고, 개념과 청크는 문제 여럿이 같이 쓴다. 그래서 임시 번호를 붙여 보낸다.
    // 번호는 개념, 문제 순서로 세고 filterMatched 도 같은 순서로 세어 같은 문제를 가리키게 한다
    private List<QuestionToJudgeType> toQuestions(List<SourceChunk> chunks, GeneratedQuiz quiz) {
        Map<Integer, String> chunksBySeq = chunks.stream()
                .collect(Collectors.toMap(SourceChunk::seq, SourceChunk::content));

        List<QuestionToJudgeType> questions = new ArrayList<>();

        int index = 0;
        for (GeneratedQuestion question : quiz.questions()) {
            String chunk = chunksBySeq.get(question.sourceChunkSeq());
            questions.add(new QuestionToJudgeType(index++, question.content(), question.sourceQuote(),
                    question.explanation(), question.options(), chunk));

        }
        return questions;
    }

    // 모델은 판정을 빠뜨리거나 순서를 바꿀 수 있어, 응답의 위치가 아니라 문제로 판정을 찾는다.
    // 번호만 믿으면 안 된다. 모델이 한 문제를 판정하고 옆 문제의 번호를 적은 적이 있다(이유와 유형은 한 문제의 것인데 번호만
    // 틀렸다). 번호와 따로, 모델이 판정하며 옮겨 적은 문제 첫머리(contentHead)로 그 판정이 실제로 어느 문제의 것인지 정한다
    private Resolved resolve(List<QuestionToJudgeType> questions, List<JudgedQuestionType> verdicts) {
        Map<Integer, List<JudgedQuestionType>> verdictsByIndex = new HashMap<>();
        int moved = 0;
        int dropped = 0;
        for (JudgedQuestionType verdict : verdicts) {
            Integer index = indexOf(verdict, questions);
            if (index == null) {
                dropped++;
                continue;
            }
            if (index != verdict.index()) {
                moved++;
                log.debug("판정을 옮겨 붙임: 적힌 번호 {} -> 첫머리가 맞는 번호 {}\n첫머리: {}\n이유: {}",
                        verdict.index(), index, verdict.contentHead(), verdict.reason());
            }
            verdictsByIndex.computeIfAbsent(index, key -> new ArrayList<>()).add(verdict);
        }
        // 두 판정이 한 문제를 가리키면 어느 쪽이 그 문제의 판정인지 알 수 없어, 그 문제는 판정이 없는 것으로 본다
        Map<Integer, JudgedQuestionType> judgedByIndex = new HashMap<>();
        int conflicted = 0;
        for (Map.Entry<Integer, List<JudgedQuestionType>> entry : verdictsByIndex.entrySet()) {
            if (entry.getValue().size() == 1) {
                judgedByIndex.put(entry.getKey(), entry.getValue().getFirst());
            } else {
                conflicted++;
            }
        }
        return new Resolved(judgedByIndex, moved, dropped, conflicted);
    }

    // 첫머리로 시작하는 문제를 후보로 모은다. 적힌 번호의 문제가 후보에 있으면 그 번호를 믿는다. 첫머리가 여러 문제와
    // 겹칠 때도 여기로 온다. 적힌 번호가 후보에 없을 때는 후보가 하나여야 그 문제로 옮겨 붙이고, 없거나 여럿이면 버린다.
    // 첫머리가 비어 있으면 대조할 것이 없어 번호만 믿는다. 빈 첫머리는 모든 문제와 맞아 엉뚱한 문제로 옮겨 붙을 수 있다
    private static Integer indexOf(JudgedQuestionType verdict, List<QuestionToJudgeType> questions) {
        String head = normalized(verdict.contentHead());
        if (head.isEmpty()) {
            return questions.stream().anyMatch(question -> question.index() == verdict.index()) ? verdict.index() : null;
        }
        List<Integer> candidates = questions.stream()
                .filter(question -> normalized(question.content()).startsWith(head))
                .map(QuestionToJudgeType::index)
                .toList();
        if (candidates.contains(verdict.index())) {
            return verdict.index();
        }
        return candidates.size() == 1 ? candidates.getFirst() : null;
    }

    // 모델이 옮겨 적으며 줄바꿈이나 여러 칸 공백을 한 칸으로 바꿀 수 있어, 양쪽 모두 공백을 한 칸으로 줄여 비교한다
    private static String normalized(String text) {
        return text == null ? "" : WHITESPACE.matcher(text).replaceAll(" ").strip();
    }

    // 판정이 없는 문제는 일치를 확인할 수 없어 뺀다. 문제가 다 빠진 개념은 저장하지 않는다.
    // 일치만 남기는 정책이 맞는지 판단하려고 생성 유형과 판정 유형의 조합별 개수를 남긴다. 강의 내용은 남기지 않는다.
    // 어느 쪽 유형이 맞는지 사람이 보려면 문제와 이유가 필요해, 강의 내용이 든 불일치 내용은 debug 로만 남긴다
    private GeneratedQuiz filterMatched(GeneratedQuiz quiz, Resolved resolved) {
        Map<Integer, JudgedQuestionType> judgedByIndex = resolved.judgedByIndex();

        List<GeneratedQuestion> matchedQuestions = new ArrayList<>();
        Map<String, Integer> typePairs = new TreeMap<>();
        int matchedCount = 0;

        int index = 0;

        for (GeneratedQuestion question : quiz.questions()) {
            JudgedQuestionType judged = judgedByIndex.get(index++);
            CognitiveType type = judged == null ? null : judged.cognitiveType();
            typePairs.merge(question.cognitiveType() + "->" + type, 1, Integer::sum);
            if (type == question.cognitiveType()) {
                matchedQuestions.add(question);
                matchedCount++;
            } else {
                log.debug("유형 불일치: {} -> {}\n문제: {}\n보기: {}\n인용: {}\n이유: {}",
                        question.cognitiveType(), type, question.content(), question.options(),
                        question.sourceQuote(), judged == null ? null : judged.reason());
            }
        }
        log.info("유형 판정 결과: 보낸 문제 {}개, 남긴 문제 {}개, 생성 유형->판정 유형 {}, 옮겨 붙인 판정 {}개, 버린 판정 {}개, 판정이 겹친 문제 {}개",
                index, matchedCount, typePairs, resolved.moved(), resolved.dropped(), resolved.conflicted());
        return new GeneratedQuiz(matchedQuestions);
    }

    // 문제 번호마다 그 문제의 판정과, 짝을 맞추며 옮기거나 버린 수
    private record Resolved(Map<Integer, JudgedQuestionType> judgedByIndex, int moved, int dropped, int conflicted) {
    }
}
