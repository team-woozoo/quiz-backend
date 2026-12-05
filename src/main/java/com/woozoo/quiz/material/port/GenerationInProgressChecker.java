package com.woozoo.quiz.material.port;

// 자료를 지워도 되는지 보려고 생성 작업을 묻는다. 생성 작업은 quiz 패키지가 맡아 그쪽에서 구현한다.
// material 이 quiz 를 직접 부르면 두 패키지가 서로를 참조하게 되어 포트로 뒤집었다
public interface GenerationInProgressChecker {

    // 이 자료를 읽고 있을 수 있는 진행 중인 생성 작업이 있는지 본다
    boolean existsInProgress(Long userId, long materialId);
}