package com.dosirock.price.domain;

// 소수점 첫째 자리로 반올림한 변동률의 부호에 따른 방향
public enum PriceChangeDirection {
    UP,       // 상승
    DOWN,     // 하락
    UNCHANGED // 변동 없음
}
