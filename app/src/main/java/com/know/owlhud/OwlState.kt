package com.know.owlhud

/** 부엉이 비서의 표정·동작 상태. */
enum class OwlState {
    IDLE,       // 대기: 총총 · 깜빡임
    LISTENING,  // 청취: 지팡이 끝 반짝 · 귀 쫑긋
    THINKING,   // 처리 중: 지팡이 빙글 · 눈 굴리기
    DONE,       // 완료: 지팡이 톡 · 웃는 눈
    ERROR,      // 오류: 물음표 · 고개 갸웃
    SLEEP,      // 자리비움: 구석에서 눈 감고 반투명
    GREET       // 인사: 눈 맞추고 가볍게 인사
}
