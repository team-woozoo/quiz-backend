package com.woozoo.quiz.material.port;

// 자료를 지운 뒤 문제가 남지 않은 약점 퀴즈를 지운다. 퀴즈는 quiz 패키지가 맡아 그쪽에서 구현한다
public interface EmptyWeaknessQuizCleaner {

    int deleteEmptyWeaknessQuizzes(long userId);
}
